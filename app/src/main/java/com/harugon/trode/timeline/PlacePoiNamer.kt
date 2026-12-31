package com.harugon.trode.timeline

import android.content.Context
import android.util.Log
import com.harugon.trode.analytics.NetworkTimer
import com.harugon.trode.data.local.PlaceDao
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.time.AppClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 周辺施設の検索結果
 */
sealed interface PoiSearchResult {
    /** 問い合わせに成功した（近い順。空なら見つからなかった。source は問い合わせた検索先） */
    data class Found(val candidates: List<PoiCandidate>, val source: PoiSource) : PoiSearchResult

    /** サーバーが混雑している */
    data object Busy : PoiSearchResult

    /** 通信や解析に失敗した */
    data object Failed : PoiSearchResult
}

/**
 * 場所に周辺施設の名前（例: スターバックス 丸の内店）を自動で付ける
 *
 * 自動取得は設定で選んだ検索先（PoiSource）に問い合わせる。どれも無料・APIキー不要:
 * - FSQ OS Places（既定）: 地域データとして入れたか、自分で取り込んだ Foursquare の公開データ（[FsqPlacesStore]）。通信しない
 * - OpenPOI API: 日本国内の施設。応答が速い
 * - OpenStreetMap の Overpass API: 世界中の施設と駅。応答が遅いことがある
 * - Wikipedia の GeoSearch: ランドマーク。記事の座標は入口とは限らないので、ユーザーが候補から選ぶときだけ使う
 *
 * FSQ OS Places を選んでいるときは、どのデータで調べるかを場所のある国で決める（[sourceFor]）。
 *
 * 公開サーバーの利用ルールに沿って、次のように控えめに使う:
 * - 1つの場所につき1回だけ問い合わせ、結果を places に保存する（見つからなければ30日は再試行しない。
 *   検索先を切り替えたときは、それより前に見つからなかった場所を新しい検索先で調べ直す）
 * - 問い合わせは検索先ごとに直列にし、間隔を空ける。1日の回数にも検索先ごとに上限を設ける
 *   （応答の遅い検索先を待っている間も、ほかの検索先には問い合わせられる）
 *   （プロセスが再起動しても数え直さない）
 * - 混雑（429 / 504）や通信失敗のときは、その検索先をしばらく休む
 *   （Overpass は移動の経路の照合と OverpassClient を共有し、問い合わせの順番と混雑の休みも共有する）
 * - アプリを識別できる User-Agent を付ける
 *
 * 自宅の座標は外部に送らないよう、自宅と判定された場所に加えて、自宅と推定される前の
 * 「夜に過ごした場所」も自動では問い合わせない（自宅の推定には複数日の実績が要るため）。
 * 判定に必要な夜の滞在が記録されるよう、できたばかりの場所は1日待ってから問い合わせる。
 * 端末の中で探すときは位置を送らないので、その場所を離れていれば待たない（[needsLookup]）。ただし、自宅がまだ分からない間は、
 * 自宅に近所の店の名前が付かないよう、同じように1日待つ。
 * 近くに似た距離の施設がいくつもある・店の集まる場所なら、名前を付けずに住所で表示する（[FacilityChooser]）。
 * 名前を選び直す画面では、ユーザーの操作をきっかけに近くの施設を一覧する（searchNearby。検索先と半径は画面で選ぶ）。
 * 取得した名前は表示名の候補にとどめ、ユーザーが付けた名前を上書きしない。
 */
@Singleton
class PlacePoiNamer @Inject constructor(
    @ApplicationContext context: Context,
    private val placeDao: PlaceDao,
    private val settingsStore: TimelineSettingsStore,
    private val applicationScope: CoroutineScope,
    private val clock: AppClock,
    private val overpassClient: OverpassClient,
    private val fsqPlacesStore: FsqPlacesStore,
    private val chooser: FacilityChooser,
    private val countries: CountryFinder = CountryFinder()
) {
    companion object {
        private const val TAG = "PlacePoiNamer"

        private const val USER_AGENT = OverpassClient.USER_AGENT
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 20_000

        /** 混雑を告げられたときに休む時間 */
        private const val BUSY_COOLDOWN_MS = 10 * 60 * 1000L

        /** 通信に失敗したときに休む時間 */
        private const val FAILURE_COOLDOWN_MS = 30 * 60 * 1000L

        /** 施設が見つからなかった場所を再び問い合わせるまでの間隔（OSM に追加されるのを待つ） */
        private const val NOT_FOUND_RETRY_MS = 30L * 24 * 60 * 60 * 1000L

        /** 検索半径（場所の半径をこの範囲に収める） */
        private const val MIN_SEARCH_RADIUS_M = 30.0
        private const val MAX_SEARCH_RADIUS_M = 60.0

        /** 場所 [place] に自動で付ける名前を探す半径（メートル） */
        internal fun searchRadius(place: PlaceEntity): Double = place.radiusMeters.coerceIn(MIN_SEARCH_RADIUS_M, MAX_SEARCH_RADIUS_M)

        /** 夜に過ごした場所で、自宅かもしれないか（[visits] はその場所の訪問） */
        internal fun isHomeCandidate(visits: List<VisitEntity>, timeZone: TimeZone): Boolean =
            visits.sumOf { PlaceInference.nightOverlapMs(it.startTime, it.endTime, timeZone) } >= HOME_CANDIDATE_NIGHT_MS

        /** ユーザーが候補から選ぶときに選べる検索半径（メートル。最初は先頭） */
        val NEARBY_RADII_M = listOf(100, 300, 500, 1_000)

        /** ユーザーが候補から選ぶときの表示件数 */
        const val NEARBY_MAX_CANDIDATES = 30

        /** ユーザーが候補から選ぶときに Overpass から受け取る件数（近い順に打ち切られないので、多めに受け取って並べ替える） */
        private const val NEARBY_OVERPASS_RESULTS = 200

        private const val DAY_MS = 24 * 60 * 60 * 1000L

        /** できたばかりの場所を問い合わせるまで待つ時間（その間に夜の滞在があれば自宅の候補とわかる） */
        private const val MIN_PLACE_AGE_MS = DAY_MS

        /** 夜間の滞在がこれ以上ある場所は、自宅の候補として問い合わせない */
        private const val HOME_CANDIDATE_NIGHT_MS = 2 * 60 * 60 * 1000L

        /** 取り込んだ場所のうち、夜間の滞在がこれ以上ある場所（およそ3泊。昔の自宅・実家など）には、近くの施設の名前を付けない */
        private const val IMPORTED_HOME_NIGHT_MS = 20 * 60 * 60 * 1000L

        private const val PREFS_NAME = "poi_lookup"

        /**
         * 連続した問い合わせの最小間隔
         */
        private fun minIntervalMs(source: PoiSource): Long = when (source) {
            PoiSource.OPEN_POI -> 1_000L
            PoiSource.OPEN_STREET_MAP -> 2_000L
            PoiSource.WIKIPEDIA -> 1_000L
            PoiSource.FSQ_OS_PLACES -> 0L
        }

        /**
         * 1日に自動で問い合わせる最大回数
         *
         * Overpass は公開サーバーの「定期利用は控えめに」に合わせる。
         * OpenPOI は利用者ごとの制限がないが、1台のアプリとして控えめな回数にとどめる。
         * Wikipedia は自動取得に使わない（[PoiSource.autoLookup]）。
         * FSQ OS Places は端末の中で引くので、サーバーへの配慮は要らない（念のため十分大きな上限だけ置く）。
         */
        private fun dailyRequestLimit(source: PoiSource): Int = when (source) {
            PoiSource.OPEN_POI -> 300
            PoiSource.OPEN_STREET_MAP -> 50
            PoiSource.WIKIPEDIA -> 0
            PoiSource.FSQ_OS_PLACES -> 10_000
        }

        /** 1日の問い合わせ回数を保存するキー */
        private fun requestDayKey(source: PoiSource) = "${source.key}_request_day"

        private fun requestsTodayKey(source: PoiSource) = "${source.key}_requests_today"

        /**
         * 問い合わせが必要か（ユーザー命名済み・取得済み・施設名を使わない・自宅・取り込んだだけの場所・できたばかり・再試行待ちは除く）
         *
         * 取り込んだ滞在だけでできた場所は、一度に何百か所もでき、昔の自宅や実家も含まれるので、座標を外の検索先へ送らない
         * （端末内のデータで名前を付ける。[nameImportedPlaces]）。
         *
         * 夜の滞在による自宅候補の判定は、訪問の読み込みが要るので lookup で行う。
         *
         * @param sourceChangedAt 検索先を切り替えた時刻。これより前に見つからなかった場所は待たずに調べ直す
         * @param skipsWait できたばかりの場所でも待たないか（離れた場所を、端末の中で探すとき）
         */
        fun needsLookup(place: PlaceEntity, now: Long, sourceChangedAt: Long = 0L, skipsWait: Boolean = false): Boolean {
            if (place.name != null || place.poiName != null) return false
            if (place.poiDismissedAt != null) return false
            if (place.importedAt != null) return false
            if (place.effectiveCategory == PlaceEntity.CATEGORY_HOME) return false
            if (!skipsWait && now - place.createdAt < MIN_PLACE_AGE_MS) return false
            val attemptedAt = place.poiAttemptedAt ?: return true
            return attemptedAt < sourceChangedAt || now - attemptedAt > NOT_FOUND_RETRY_MS
        }

        /**
         * 1日のタイムライン [entries] のうち、もう離れた場所
         *
         * 最後にいる場所は、まだいるかもしれないので含めない。滞在中でも測位が途切れれば [VisitSegment.isOngoing] は外れ、
         * 日をまたぐ滞在は日付で切れるので、その後に移動か別の場所の滞在が続いていることで見分ける。
         */
        internal fun leftPlaceIds(entries: List<TimelineEntry>): Set<Long> {
            val last = entries.lastOrNull { it.segment !is GapSegment }?.place?.placeId
            return entries.mapNotNullTo(HashSet()) { it.place?.placeId }.apply { remove(last) }
        }
    }

    private sealed interface FetchResult {
        data class Success(val body: String) : FetchResult
        data object Busy : FetchResult
        data object Failed : FetchResult
    }

    /** 問い合わせを検索先ごとに直列にする（以下の検索先ごとの状態も、その検索先のロック内でだけ読み書きする） */
    private val mutexes = PoiSource.entries.associateWith { Mutex() }
    private val inFlight = ConcurrentHashMap.newKeySet<Long>()

    /** 待っているユーザー操作の検索の数（自動取得はその間は譲る） */
    private val pendingUserSearches = AtomicInteger(0)

    /** 検索先ごとの休止の期限（切り替えた先まで休ませない） */
    private val busyUntil = ConcurrentHashMap<PoiSource, Long>()
    private val failedUntil = ConcurrentHashMap<PoiSource, Long>()
    private val lastRequestAt = ConcurrentHashMap<PoiSource, Long>()

    /** 1日の問い合わせ回数（プロセスの再起動で上限が戻らないよう保存する） */
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * 施設名が未取得の場所について、バックグラウンドで施設名を補完する
     *
     * @param left もう離れたと分かっている場所（[leftPlaceIds]。端末の中で探せれば、できたばかりでも待たない）
     */
    fun ensurePoiNames(places: Collection<PlaceEntity>, left: Set<Long> = emptySet()) {
        if (!settingsStore.poiLookupEnabled.value) return
        if (!settingsStore.poiSource.value.autoLookup) return
        val now = clock.millis()
        val sourceChangedAt = settingsStore.poiSourceChangedAt
        places
            .filter { needsLookup(it, now, sourceChangedAt, skipsWait = it.placeId in left) }
            .forEach { place ->
                if (!inFlight.add(place.placeId)) return@forEach
                applicationScope.launch {
                    try {
                        val source = sourceFor(place.latitude, place.longitude) ?: return@launch
                        mutexes.getValue(source).withLock {
                            // ユーザーが待っている検索を先に通す（譲った場所は次の再計算で再び試す）
                            if (pendingUserSearches.get() == 0) lookup(place.placeId, source, hasLeft = place.placeId in left)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "施設名の補完に失敗: placeId=${place.placeId} ${e.message}", e)
                    } finally {
                        inFlight.remove(place.placeId)
                    }
                }
            }
    }

    /**
     * 自動取得で、その場所を調べる検索先
     *
     * 自分で選んだ外の検索先なら、どこでもそれを使う。FSQ OS Places なら、ユーザーの国ではなく場所のある国で決める:
     * - 端末内にその国のデータがある: 端末の中で探す
     * - データを用意している国だが、まだ端末にない: 調べない（調べたことにもしない。入れた後に調べる）
     * - データを用意していない国: 同意していれば OpenStreetMap、していなければ調べない
     *
     * @return 調べないなら null（住所で表示する）
     */
    suspend fun sourceFor(latitude: Double, longitude: Double): PoiSource? {
        val chosen = settingsStore.poiSource.value
        if (chosen != PoiSource.FSQ_OS_PLACES) return chosen.takeIf(settingsStore::isAllowed)
        return when (coverageAt(latitude, longitude)) {
            FsqCoverage.READY -> PoiSource.FSQ_OS_PLACES
            FsqCoverage.NOT_INSTALLED -> null
            FsqCoverage.NO_DATA -> PoiSource.OPEN_STREET_MAP.takeIf { settingsStore.osmFallback.value }
        }
    }

    /**
     * ユーザーの操作で、指定した座標の近くの施設を一覧する（名前を選び直すとき用）
     *
     * 検索先と半径は編集画面で選んだもの（自動取得の設定は変えない）。
     * 自動取得の1日の上限には数えない。通信失敗による休止も無視するが、
     * サーバーから混雑を告げられている間は問い合わせない。
     */
    suspend fun searchNearby(latitude: Double, longitude: Double, source: PoiSource, radiusM: Int): PoiSearchResult {
        pendingUserSearches.incrementAndGet()
        try {
            return mutexes.getValue(source).withLock {
                if (isBusy(source)) return@withLock PoiSearchResult.Busy
                val limit = if (source == PoiSource.OPEN_STREET_MAP) NEARBY_OVERPASS_RESULTS else null
                when (val result = query(source, latitude, longitude, radiusM.toDouble(), limit) ?: PoiSearchResult.Failed) {
                    is PoiSearchResult.Found -> result.copy(candidates = result.candidates.take(NEARBY_MAX_CANDIDATES))
                    else -> result
                }
            }
        } finally {
            pendingUserSearches.decrementAndGet()
        }
    }

    /** 取り込んだ場所に、端末内のデータで名前を付けられるか（地域データか、取り込んだデータがあるか） */
    val canNameOffline: Boolean get() = fsqPlacesStore.isAvailable

    /**
     * 取り込んだ場所に、端末内の FSQ OS Places で施設の名前を付ける（通信しない）
     *
     * 自動取得の設定（検索先・オンとオフ）とは別に、取り込みの確認画面で選んだときだけ行う。
     * 取り込み元で自宅だった場所 [homeIds] と、何泊もした場所には付けない（家に近所の店の名前が付かないようにする）。
     *
     * @param onProgress 調べ終えた数と、全体の数
     * @return 名前の付いた場所の数
     */
    suspend fun nameImportedPlaces(homeIds: Set<Long>, onProgress: (Int, Int) -> Unit = { _, _ -> }): Int {
        if (!canNameOffline) return 0
        val timeZone = TimeZone.getTimeZone(clock.zone())
        val targets = placeDao.getPlaces().filter {
            it.importedAt != null && it.name == null && it.poiName == null && it.poiDismissedAt == null &&
                    it.effectiveCategory == PlaceEntity.CATEGORY_NONE && it.placeId !in homeIds
        }
        var named = 0
        targets.forEachIndexed { i, place ->
            onProgress(i, targets.size)
            val nightMs = placeDao.getVisitsForPlace(place.placeId).sumOf { PlaceInference.nightOverlapMs(it.startTime, it.endTime, timeZone) }
            if (nightMs >= IMPORTED_HOME_NIGHT_MS) return@forEachIndexed
            val radius = searchRadius(place)
            val best = (queryFsq(place.latitude, place.longitude, radius) as? PoiSearchResult.Found)?.candidates?.firstOrNull()
                ?: return@forEachIndexed
            placeDao.updatePoi(place.placeId, best.name, best.type, best.attribution, clock.millis())
            placeDao.updatePoiWikidata(place.placeId, best.wikidata)
            named++
        }
        return named
    }

    private suspend fun lookup(placeId: Long, source: PoiSource, hasLeft: Boolean) {
        // 待っている間に命名・種別変更・取得済みになっていることがあるので読み直す
        val place = placeDao.getPlace(placeId) ?: return
        val now = clock.millis()
        // 待っている間に検索先を切り替えたら、新しい検索先で次の再計算のときに調べる
        if (source != sourceFor(place.latitude, place.longitude)) return
        val skipsWait = hasLeft && !source.sendsLocation && isHomeKnown()
        if (!settingsStore.poiLookupEnabled.value || !needsLookup(place, now, settingsStore.poiSourceChangedAt, skipsWait)) return
        if (isBusy(source) || now < (failedUntil[source] ?: 0L)) return
        if (requestsUsedToday(source, now) >= dailyRequestLimit(source)) return

        val timeZone = TimeZone.getTimeZone(clock.zone())
        if (isHomeCandidate(placeDao.getVisitsForPlace(placeId), timeZone)) {
            // 自宅かもしれないので送らない。30日後に見直す（その頃には自宅の推定が済んでいる）
            placeDao.markPoiAttempted(placeId, now)
            Log.d(TAG, "夜に過ごした場所のため施設名を問い合わせません: placeId=$placeId")
            return
        }

        countRequest(source, now)

        val radius = searchRadius(place)
        // 窓口の順番待ちや、本家の応答待ちの間（予備へ送り直す前）に、設定をオフにした・検索先を変えた・
        // 場所を消した・名前を付けたなら送らない
        val result = query(source, place.latitude, place.longitude, radius) {
            source == sourceFor(place.latitude, place.longitude) && settingsStore.poiLookupEnabled.value &&
                    placeDao.getPlace(placeId)?.let { needsLookup(it, clock.millis(), settingsStore.poiSourceChangedAt) } == true
        } ?: return
        if (result is PoiSearchResult.Found) {
            // 決められなければ、名前を付けずに候補を残し、住所で表示する（場所の中心が訪問から定まってきた頃に調べ直す）
            val choice = chooser.choose(result.candidates, place.latitude, place.longitude)
            val best = (choice as? FacilityChoice.Named)?.facility
            val held = (choice as? FacilityChoice.Held)?.let { FacilityChooser.encode(it.facilities) }
            placeDao.updatePoi(placeId, best?.name, best?.type, best?.attribution, clock.millis(), held)
            // 有名な施設なら Wikidata の ID で場所の画像を引ける（PlaceImageFetcher。位置は送らない）
            placeDao.updatePoiWikidata(placeId, best?.wikidata)
            Log.d(TAG, "施設名を取得: placeId=$placeId ${best?.name ?: if (held != null) "（決めきれず）" else "（見つからず）"}")
        }
    }

    /**
     * 場所 [placeId] の施設名の調べ具合（名前の分かっている場所・消えた場所は null。読むだけで、問い合わせない）
     *
     * @param hasLeft もう離れたか（[leftPlaceIds]）
     */
    fun observeLookup(placeId: Long, hasLeft: Boolean): Flow<PlaceLookup?> =
        combine(placeDao.observePlace(placeId), settingsStore.poiLookupEnabled, settingsStore.poiSource, settingsStore.osmFallback) { place, _, _, _ ->
            place?.let { lookupOf(it, hasLeft) }
        }.distinctUntilChanged()

    /** [lookup] と同じ条件を、同じ順に見る */
    private suspend fun lookupOf(place: PlaceEntity, hasLeft: Boolean): PlaceLookup? {
        if (place.isIdentified) return null
        if (place.poiDismissedAt != null) return PlaceLookup.Dismissed
        if (place.importedAt != null) return PlaceLookup.Imported
        if (!settingsStore.poiLookupEnabled.value) return PlaceLookup.Off
        if (isHomeCandidate(placeDao.getVisitsForPlace(place.placeId), TimeZone.getTimeZone(clock.zone()))) return PlaceLookup.MaybeHome
        val held = FacilityChooser.heldFacilities(place)
        if (held.isNotEmpty()) return PlaceLookup.Undecided(held.map { it.name })

        val now = clock.millis()
        val sourceChangedAt = settingsStore.poiSourceChangedAt
        if (!needsLookup(place, now, sourceChangedAt, skipsWait = true)) return PlaceLookup.NotFound
        val source = sourceFor(place.latitude, place.longitude)
            ?: return if (settingsStore.poiSource.value != PoiSource.FSQ_OS_PLACES) null
            else if (coverageAt(place.latitude, place.longitude) == FsqCoverage.NOT_INSTALLED) PlaceLookup.NeedsRegionData
            else PlaceLookup.NoCountryData
        val canSkipWait = !source.sendsLocation && isHomeKnown()
        return when {
            needsLookup(place, now, sourceChangedAt, skipsWait = canSkipWait && hasLeft) -> PlaceLookup.Soon
            canSkipWait -> PlaceLookup.AfterLeaving
            else -> PlaceLookup.Waiting(place.createdAt + MIN_PLACE_AGE_MS)
        }
    }

    private suspend fun coverageAt(latitude: Double, longitude: Double): FsqCoverage = withContext(Dispatchers.Default) {
        fsqPlacesStore.coverage(countries.spot(latitude, longitude), latitude, longitude)
    }

    /** 自宅が分かっているか（指定したか、推定できたか） */
    private suspend fun isHomeKnown(): Boolean = placeDao.getPlaces().any { it.effectiveCategory == PlaceEntity.CATEGORY_HOME }

    /**
     * 検索先に問い合わせて候補を返す（その検索先の mutex の内側で呼ぶ）
     *
     * @param limit 受け取る最大件数（null なら検索先ごとの標準）
     * @param stillWanted 送る直前（Overpass は予備へ送り直す直前も）に確かめる。false なら送らずに null を返す
     */
    private suspend fun query(
        source: PoiSource,
        latitude: Double,
        longitude: Double,
        radius: Double,
        limit: Int? = null,
        stillWanted: suspend () -> Boolean = { true }
    ): PoiSearchResult? {
        if (source == PoiSource.FSQ_OS_PLACES) return queryFsq(latitude, longitude, radius)

        val wait = (lastRequestAt[source] ?: 0L) + minIntervalMs(source) - clock.millis()
        if (wait > 0) delay(wait)
        if (source != PoiSource.OPEN_STREET_MAP && !stillWanted()) return null

        val result = when (source) {
            PoiSource.OPEN_POI -> fetch(source, OpenPoiApi.buildUrl(latitude, longitude, radius))
            PoiSource.OPEN_STREET_MAP -> {
                // 順番・間隔・混雑の休みは、移動の経路の照合と共有する窓口に任せる
                val query = OverpassPoi.buildQuery(latitude, longitude, radius, limit ?: OverpassPoi.MAX_RESULTS)
                when (val r = overpassClient.post(query, stillWanted)) {
                    is OverpassResult.Success -> FetchResult.Success(r.body)
                    OverpassResult.Busy -> FetchResult.Busy
                    OverpassResult.Failed -> FetchResult.Failed
                    null -> return null
                }
            }
            PoiSource.WIKIPEDIA -> fetch(
                source,
                WikipediaGeoSearch.buildUrl(latitude, longitude, radius, limit ?: WikipediaGeoSearch.MAX_RESULTS)
            )
            PoiSource.FSQ_OS_PLACES -> error("FSQ OS Places は queryFsq で引く")
        }
        val requestedAt = clock.millis()
        lastRequestAt[source] = requestedAt

        return when (result) {
            is FetchResult.Success -> try {
                PoiSearchResult.Found(
                    when (source) {
                        PoiSource.OPEN_POI -> OpenPoiApi.parse(result.body, latitude, longitude, radius)
                        PoiSource.OPEN_STREET_MAP -> OverpassPoi.parse(result.body, latitude, longitude, radius)
                        PoiSource.WIKIPEDIA -> WikipediaGeoSearch.parse(result.body, latitude, longitude, radius)
                        PoiSource.FSQ_OS_PLACES -> error("FSQ OS Places は queryFsq で引く")
                    },
                    source
                )
            } catch (e: JSONException) {
                Log.w(TAG, "施設情報の解析に失敗: ${source.label} ${e.message}")
                failedUntil[source] = requestedAt + FAILURE_COOLDOWN_MS
                PoiSearchResult.Failed
            }
            FetchResult.Busy -> {
                Log.w(TAG, "${source.label} が混雑しているため休止します")
                busyUntil[source] = requestedAt + BUSY_COOLDOWN_MS
                PoiSearchResult.Busy
            }
            FetchResult.Failed -> {
                failedUntil[source] = requestedAt + FAILURE_COOLDOWN_MS
                PoiSearchResult.Failed
            }
        }
    }

    /**
     * 端末内の FSQ OS Places から引く（通信しないので、間隔・混雑・失敗の休みは使わない）
     *
     * データがない・読めないときは Failed（見つからなかったことにはしない）。
     */
    private suspend fun queryFsq(latitude: Double, longitude: Double, radius: Double): PoiSearchResult {
        val rows = fsqPlacesStore.queryNearby(latitude, longitude, radius) ?: return PoiSearchResult.Failed
        return PoiSearchResult.Found(FsqOsPlaces.toCandidates(rows, latitude, longitude, radius), PoiSource.FSQ_OS_PLACES)
    }

    /** 混雑を告げられて休んでいる間か（Overpass は経路の照合で告げられた混雑も含む） */
    private fun isBusy(source: PoiSource): Boolean =
        clock.millis() < (busyUntil[source] ?: 0L) || (source == PoiSource.OPEN_STREET_MAP && overpassClient.isBusy())

    private fun requestsUsedToday(source: PoiSource, now: Long): Int =
        if (prefs.getLong(requestDayKey(source), -1L) == now / DAY_MS) prefs.getInt(requestsTodayKey(source), 0) else 0

    private fun countRequest(source: PoiSource, now: Long) {
        prefs.edit()
            .putLong(requestDayKey(source), now / DAY_MS)
            .putInt(requestsTodayKey(source), requestsUsedToday(source, now) + 1)
            .apply()
    }

    /**
     * OpenPOI・Wikipedia に GET で問い合わせる（Overpass は OverpassClient）
     */
    private suspend fun fetch(source: PoiSource, url: String): FetchResult = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        val timing = NetworkTimer.start(url)
        try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", USER_AGENT)
            }

            when (val code = connection.responseCode.also(timing::responseCode)) {
                HttpURLConnection.HTTP_OK ->
                    FetchResult.Success(connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
                429, HttpURLConnection.HTTP_GATEWAY_TIMEOUT -> FetchResult.Busy
                else -> {
                    Log.w(TAG, "${source.label} がエラーを返しました: HTTP $code")
                    FetchResult.Failed
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "${source.label} への接続に失敗: ${e.message}")
            FetchResult.Failed
        } finally {
            timing.stop()
            connection?.disconnect()
        }
    }
}
