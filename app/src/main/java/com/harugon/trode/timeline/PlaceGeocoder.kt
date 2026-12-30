package com.harugon.trode.timeline

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.util.Log
import com.harugon.trode.BuildConfig
import com.harugon.trode.data.local.EventGeocodeDao
import com.harugon.trode.data.local.PlaceDao
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.time.AppClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * 場所の住所を補完する
 *
 * 1. 記録中に取得済みの住所キャッシュ（event_geocode）が近くにあれば再利用（通信なし）
 * 2. なければ Android Geocoder で逆ジオコード
 *
 * 失敗しても geocodeAttemptedAt を記録し、一定時間は再試行しない。
 *
 * 取り込んだだけの場所（PlaceEntity.importedAt）は、ユーザーが「住所を調べる」を押したときのほかは 1 だけを行い、
 * 座標を外へ送らない（何年分もの過去の居場所を、知らないうちに送らない）。
 */
@Singleton
class PlaceGeocoder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val placeDao: PlaceDao,
    private val eventGeocodeDao: EventGeocodeDao,
    private val applicationScope: CoroutineScope,
    private val clock: AppClock
) {
    companion object {
        private const val TAG = "PlaceGeocoder"
        private const val RETRY_INTERVAL_MS = 6 * 60 * 60 * 1000L

        /**
         * 場所の詳細を開いたときに、住所の取得をやり直すまでの間（ユーザーが住所を見たいときなので、ふだんより短く。
         * 開き直すたびに問い合わせないよう、少しは空ける）
         */
        const val ON_DEMAND_RETRY_INTERVAL_MS = 5 * 60 * 1000L
        private const val TIMEOUT_MS = 5000L

        /** 住所キャッシュを再利用する最大距離（メートル） */
        private const val CACHE_REUSE_DISTANCE_M = 80.0

        /** 住所の言語。日本語の端末では、これまでどおり日本の書き方で受け取る */
        fun addressLocale(device: Locale = Locale.getDefault()): Locale =
            if (device.language == Locale.JAPANESE.language) Locale.JAPAN else device

        /** 約100mに相当する緯度経度の幅（矩形検索用） */
        private const val BOX_DEGREES = 0.001
    }

    private val geocoder by lazy { Geocoder(context, addressLocale()) }
    private val inFlight = ConcurrentHashMap.newKeySet<Long>()

    /**
     * 逆ジオコードを1件ずつにする
     *
     * 確定処理が過去の日をまとめて処理すると新しい場所が一度にたくさんでき、
     * 並行に問い合わせると端末のジオコーダー（ネットワーク）に負担をかけるため。
     */
    private val mutex = Mutex()

    /**
     * 住所が未取得の場所について、バックグラウンドで住所を補完する
     *
     * @param retryIntervalMs 前に試してから、やり直すまでの間（失敗した場所を何度も問い合わせない）
     * @param requested ユーザーが「住所を調べる」を押したか（押したときだけ、取り込んだ場所も問い合わせる）
     */
    fun ensureAddresses(places: Collection<PlaceEntity>, retryIntervalMs: Long = RETRY_INTERVAL_MS, requested: Boolean = false) {
        val now = clock.millis()
        val (offline, online) = places.filter { it.address == null }.partition { it.importedAt != null && !requested }
        if (offline.isNotEmpty()) applicationScope.launch {
            try {
                offline.forEach { reuseCached(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "住所キャッシュを読めませんでした: ${e.message}", e)
            }
        }
        online
            .filter { it.geocodeAttemptedAt == null || now - it.geocodeAttemptedAt > retryIntervalMs }
            .forEach { place ->
                if (!inFlight.add(place.placeId)) return@forEach
                applicationScope.launch {
                    try {
                        mutex.withLock { resolve(place) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // 補完できなくても次の確定処理で再び試す
                        Log.w(TAG, "住所の補完に失敗: placeId=${place.placeId} ${e.message}", e)
                    } finally {
                        inFlight.remove(place.placeId)
                    }
                }
            }
    }

    /**
     * 1つの場所の住所を、ユーザーに頼まれて調べる（取り込んだ場所も、座標を端末の住所検索へ送る）
     *
     * @return 住所が分かったか
     */
    suspend fun lookUpAddress(place: PlaceEntity): Boolean {
        mutex.withLock { resolve(place) }
        return placeDao.getPlace(place.placeId)?.address != null
    }

    /** 記録中に取得済みの住所が近くにあれば、それを付ける（通信しない） */
    private suspend fun reuseCached(place: PlaceEntity): Boolean {
        val cached = GeoMath.longitudeRanges(place.longitude - BOX_DEGREES, place.longitude + BOX_DEGREES).flatMap { range ->
            eventGeocodeDao.getGeocodesInBox(
                place.latitude - BOX_DEGREES, place.latitude + BOX_DEGREES,
                range.start, range.endInclusive
            )
        }.minByOrNull { GeoMath.distance(place.latitude, place.longitude, it.latitude, it.longitude) }
            ?.takeIf { GeoMath.distance(place.latitude, place.longitude, it.latitude, it.longitude) <= CACHE_REUSE_DISTANCE_M }
            ?: return false
        placeDao.updateAddress(
            place.placeId,
            address = cached.getFormattedAddress(),
            addressShort = AddressText.join(listOf(cached.city, cached.town)),
            attemptedAt = clock.millis()
        )
        return true
    }

    private suspend fun resolve(place: PlaceEntity) {
        if (reuseCached(place)) return
        val now = clock.millis()

        if (!Geocoder.isPresent()) {
            placeDao.markGeocodeAttempted(place.placeId, now)
            return
        }

        val address = reverseGeocode(place.latitude, place.longitude)
        if (address == null) {
            placeDao.markGeocodeAttempted(place.placeId, now)
            return
        }

        placeDao.updateAddress(
            place.placeId,
            address = formatFull(address),
            addressShort = formatShort(address),
            attemptedAt = now
        )
        if (BuildConfig.DEBUG) Log.d(TAG, "場所の住所を取得: placeId=${place.placeId} ${formatShort(address)}")
    }

    private suspend fun reverseGeocode(latitude: Double, longitude: Double): Address? {
        return withTimeoutOrNull(TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                try {
                    geocoder.getFromLocation(latitude, longitude, 1, object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) {
                            if (continuation.isActive) continuation.resume(addresses.firstOrNull())
                        }

                        override fun onError(errorMessage: String?) {
                            Log.w(TAG, "逆ジオコード失敗: $errorMessage")
                            if (continuation.isActive) continuation.resume(null)
                        }
                    })
                } catch (e: Exception) {
                    Log.w(TAG, "逆ジオコード例外: ${e.message}")
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }
    }

    /** 例: 千代田区丸の内1丁目 */
    private fun formatShort(address: Address): String? {
        return AddressText.join(
            listOf(address.locality ?: address.subAdminArea, address.subLocality, address.thoroughfare)
        ) ?: address.adminArea
    }

    /** 例: 東京都千代田区丸の内1丁目9−1（国名・郵便番号は除く） */
    private fun formatFull(address: Address): String? {
        val line = address.getAddressLine(0) ?: return formatShort(address)
        return line
            .removePrefix("日本、")
            .replace(Regex("^〒\\d{3}-\\d{4}\\s*"), "")
            .trim()
            .ifEmpty { null }
    }
}
