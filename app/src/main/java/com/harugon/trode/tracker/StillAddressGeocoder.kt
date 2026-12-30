package com.harugon.trode.tracker

import android.content.Context
import android.location.Geocoder
import android.location.Location
import android.util.Log
import com.harugon.trode.BuildConfig
import com.harugon.trode.data.local.EventGeocodeDao
import com.harugon.trode.data.local.EventGeocodeEntity
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.AddressText
import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.timeline.PlaceGeocoder
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * StillAddressGeocoder: 記録中（静止時）の逆ジオコード専任
 *
 * WorkManager の Worker ではなく、記録サービスの動作中だけ TrackerController の
 * ジオコードリクエストを受け取って処理する。結果は住所キャッシュ（event_geocode）に保存し、
 * 場所の住所の補完（PlaceGeocoder）で再利用する。
 *
 * 設計原則:
 * - ネットワーク・APIコールはここに集約
 * - レート制限とキャッシュ判定を担当
 * - PersistenceWriterに直接保存（Channel不使用）
 *
 * 責務:
 * - GeocodeRequestの条件検証
 * - Android Geocoder APIの呼び出し
 * - 成功時はPersistenceWriter.persistGeocode()を直接呼び出して保存
 * - 失敗時はログ出力のみ（致命的ではない）
 */
@Singleton
class StillAddressGeocoder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val eventGeocodeDao: EventGeocodeDao,
    private val trackerController: TrackerController,
    private val persistenceWriter: PersistenceWriter,
    private val applicationScope: CoroutineScope,
    private val clock: AppClock
) {
    companion object {
        private const val TAG = "StillAddressGeocoder"
    }

    private val geocoder: Geocoder by lazy { Geocoder(context, PlaceGeocoder.addressLocale()) }
    private var workerJob: Job? = null
    private var isListening = false

    // ═══════════════════════════════════════════════════════════
    // Lifecycle
    // ═══════════════════════════════════════════════════════════

    /**
     * ジオコードリクエストリスナーを開始
     */
    fun startListening() {
        if (isListening) return
        isListening = true

        workerJob = applicationScope.launch {
            trackerController.geocodeRequests.collect { request ->
                try {
                    processGeocodeRequest(request)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 1件の失敗で購読が止まり、プロセスごと落ちないようにする
                    Log.e(TAG, "ジオコードリクエストの処理失敗: ${e.message}", e)
                }
            }
        }

        Log.d(TAG, "ジオコード開始")
    }

    /**
     * ジオコードリクエストリスナーを停止
     */
    fun stopListening() {
        isListening = false
        workerJob?.cancel()
        workerJob = null
        Log.d(TAG, "ジオコード停止")
    }

    // ═══════════════════════════════════════════════════════════
    // Request Processing
    // ═══════════════════════════════════════════════════════════

    private suspend fun processGeocodeRequest(request: GeocodeRequest) {
        // 条件検証
        val validationResult = validateRequest(request)
        if (validationResult != null) {
            Log.d(TAG, "ジオコードスキップ: ${validationResult}")
            return
        }

        // 代表点を選定
        val representativeLocation = selectRepresentativeLocation(
            request.stillLocations,
            request.currentLocation
        )

        // Geocoder APIを呼び出し
        val addressComponents = getAddressComponentsAsync(
            representativeLocation.latitude,
            representativeLocation.longitude
        )

        // 住所が取得できた場合のみ保存コマンド発行
        if (addressComponents.prefecture != null || addressComponents.city != null) {
            val geocodeEntity = EventGeocodeEntity(
                eventId = request.eventId,
                fixTime = representativeLocation.time,
                latitude = representativeLocation.latitude,
                longitude = representativeLocation.longitude,
                accuracy = if (representativeLocation.hasAccuracy()) representativeLocation.accuracy else null,
                prefecture = addressComponents.prefecture,
                city = addressComponents.city,
                town = addressComponents.town,
                fullAddress = addressComponents.fullAddress,
                geocodeProvider = EventGeocodeEntity.PROVIDER_ANDROID_GEOCODER,
                generatedAt = clock.millis()
            )

            // PersistenceWriterに直接保存（Channel不使用 → kill時のデータ消失リスク排除）
            persistenceWriter.persistGeocode(geocodeEntity)

            // 住所は機微な情報なので、リリースビルドのログには出さない
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "ジオコード成功: ${geocodeEntity.getFormattedAddress()} eventId=${request.eventId.take(8)}")
            }
        } else {
            Log.d(TAG, "ジオコード結果なし: eventId=${request.eventId.take(8)}")
        }
    }

    // ═══════════════════════════════════════════════════════════
    // Validation
    // ═══════════════════════════════════════════════════════════

    /**
     * ジオコード条件を検証
     *
     * @return エラー理由（nullなら条件OK）
     */
    private suspend fun validateRequest(request: GeocodeRequest): String? {
        val nowElapsed = clock.elapsedRealtime()

        // 静止時間チェック
        val stillDuration = nowElapsed - request.stillStartElapsedMs
        if (stillDuration < TrackingConfig.GEOCODE_MIN_STILL_DURATION_MS) {
            return "静止時間不足: ${stillDuration / 1000}秒 < ${TrackingConfig.GEOCODE_MIN_STILL_DURATION_MS / 1000}秒"
        }

        // 精度チェック（メディアン精度）
        val medianAccuracy = calculateMedianAccuracy(request.stillLocations)
        if (medianAccuracy != null && medianAccuracy > TrackingConfig.GEOCODE_ACCURACY_THRESHOLD) {
            return "精度不足: median=${medianAccuracy.format(1)}m > ${TrackingConfig.GEOCODE_ACCURACY_THRESHOLD}m"
        }

        // レート制限チェック
        val lastGeocodeInfo = eventGeocodeDao.getLatestGeocodeLocation()
        if (lastGeocodeInfo != null) {
            val timeSinceLast = clock.millis() - lastGeocodeInfo.generatedAt
            val distanceFromLast = GeoMath.distance(
                request.currentLocation.latitude,
                request.currentLocation.longitude,
                lastGeocodeInfo.latitude,
                lastGeocodeInfo.longitude
            )

            // 時間もしくは距離の条件を満たさなければスキップ
            if (timeSinceLast < TrackingConfig.GEOCODE_MIN_INTERVAL_MS &&
                distanceFromLast < TrackingConfig.GEOCODE_MIN_DISTANCE_M
            ) {
                return "レート制限: ${timeSinceLast / 1000}秒前, ${distanceFromLast.format(0)}m離"
            }
        }

        return null
    }

    // ═══════════════════════════════════════════════════════════
    // Helper Methods
    // ═══════════════════════════════════════════════════════════

    /**
     * 代表点を選定（中央値点）
     */
    private fun selectRepresentativeLocation(
        stillLocations: List<Location>,
        fallback: Location
    ): Location {
        if (stillLocations.isEmpty()) return fallback

        // 精度の良い点（50m以下）のみを対象
        val goodLocations = stillLocations.filter {
            it.hasAccuracy() && it.accuracy <= TrackingConfig.GEOCODE_ACCURACY_THRESHOLD
        }

        if (goodLocations.isEmpty()) return fallback

        // 中央値点を選定（緯度と経度の中央値に最も近い点）
        val medianLat = goodLocations.map { it.latitude }.sorted().let {
            it[it.size / 2]
        }
        val originLon = goodLocations.first().longitude
        val medianLon = goodLocations.map { GeoMath.unwrapLongitude(originLon, it.longitude) }.sorted().let {
            it[it.size / 2]
        }

        return goodLocations.minByOrNull { loc ->
            val dLat = loc.latitude - medianLat
            val dLon = GeoMath.longitudeDelta(medianLon, loc.longitude)
            dLat * dLat + dLon * dLon
        } ?: fallback
    }

    /**
     * メディアン精度を計算
     */
    private fun calculateMedianAccuracy(locations: List<Location>): Float? {
        val accuracies = locations
            .filter { it.hasAccuracy() }
            .map { it.accuracy }
            .sorted()

        return if (accuracies.isNotEmpty()) {
            accuracies[accuracies.size / 2]
        } else {
            null
        }
    }

    /**
     * 非同期Geocoder APIで住所を取得
     */
    private suspend fun getAddressComponentsAsync(
        latitude: Double,
        longitude: Double
    ): AddressComponents {
        return withTimeoutOrNull(TrackingConfig.GEOCODER_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                try {
                    geocoder.getFromLocation(
                        latitude,
                        longitude,
                        1,
                        object : Geocoder.GeocodeListener {
                            override fun onGeocode(addresses: MutableList<android.location.Address>) {
                                if (addresses.isNotEmpty()) {
                                    val addr = addresses[0]
                                    val components = AddressComponents(
                                        prefecture = addr.adminArea,
                                        city = addr.locality ?: addr.subAdminArea,
                                        town = listOfNotNull(
                                            addr.subLocality,
                                            addr.thoroughfare,
                                            addr.subThoroughfare
                                        ).let(AddressText::join),
                                        fullAddress = addr.getAddressLine(0)
                                    )
                                    resumeSafely(continuation, components)
                                } else {
                                    resumeSafely(continuation, AddressComponents())
                                }
                            }

                            override fun onError(errorMessage: String?) {
                                Log.w(TAG, "Geocoder API エラー: $errorMessage")
                                resumeSafely(continuation, AddressComponents())
                            }
                        }
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "Geocoder例外: ${e.message}")
                    resumeSafely(continuation, AddressComponents())
                }
            }
        } ?: AddressComponents()
    }

    private fun resumeSafely(
        continuation: CancellableContinuation<AddressComponents>,
        result: AddressComponents
    ) {
        if (continuation.isActive) {
            continuation.resume(result)
        }
    }

    private fun Float.format(digits: Int): String = "%.${digits}f".format(this)
    private fun Double.format(digits: Int): String = "%.${digits}f".format(this)

    /**
     * 住所コンポーネント
     */
    data class AddressComponents(
        val prefecture: String? = null,
        val city: String? = null,
        val town: String? = null,
        val fullAddress: String? = null
    )
}
