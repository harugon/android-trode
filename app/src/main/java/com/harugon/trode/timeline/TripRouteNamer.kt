package com.harugon.trode.timeline

import android.content.Context
import android.util.Log
import com.harugon.trode.data.local.TripRouteDao
import com.harugon.trode.data.local.TripRouteEntity
import com.harugon.trode.data.local.VehicleKindCorrectionDao
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import com.harugon.trode.diagnostics.PressureSampleStore
import com.harugon.trode.time.AppClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 「車/電車」の移動を地図（OpenStreetMap の Overpass API）と照らし合わせ、電車か車か・経由した道を調べる
 *
 * 判定そのもの（TimelineEngine）は変えず、表示のときに結果を重ねる（結果は trip_routes に残す）。
 * 公開サーバーの利用ルールに沿って、PlacePoiNamer と同じく控えめに使う:
 * - 1つの移動につき1回だけ問い合わせる（決めきれなかったときも結果を残し、問い合わせ直さない）
 * - 画面で開いた日の移動だけを調べる（過去の記録をまとめて問い合わせない）
 * - 1日の回数に上限を設ける（プロセスが再起動しても数え直さない）
 * - 問い合わせの順番・間隔・混雑（429 / 504）の休みは、施設名の検索と共有する（OverpassClient）
 * - 通信に失敗したときは、しばらく休む
 *
 * 送るのは経路から間隔を空けて選んだ点だけで、移動の両端（滞在先のそば）の点は送らない（TripRoutes.samplePoints）。
 *
 * 応答の線路の形を使って、移動のすべての点を線路の上に乗せた経路も端末の中で求めて残す（RailPathMatcher。
 * 外へは送らない）。表示で乗り物が電車のときだけ使う（手で電車に直した移動にも使えるよう、照合の結果に関わらず求める）。
 */
@Singleton
class TripRouteNamer @Inject constructor(
    @ApplicationContext context: Context,
    private val tripRouteDao: TripRouteDao,
    private val settingsStore: TimelineSettingsStore,
    private val applicationScope: CoroutineScope,
    private val clock: AppClock,
    private val overpassClient: OverpassClient,
    private val correctionDao: VehicleKindCorrectionDao,
    private val pressureSampleStore: PressureSampleStore
) {
    companion object {
        private const val TAG = "TripRouteNamer"

        /** 1日に問い合わせる最大回数 */
        private const val DAILY_REQUEST_LIMIT = 60

        /** 通信に失敗したときに休む時間 */
        private const val FAILURE_COOLDOWN_MS = 30 * 60 * 1000L

        /** 調べる移動の最短距離（短い移動は道の名前を出すほどでもない） */
        const val MIN_DISTANCE_M = 2_000.0

        private const val DAY_MS = 24 * 60 * 60 * 1000L
        private const val PREFS_NAME = "trip_route_lookup"
        private const val KEY_REQUEST_DAY = "request_day"
        private const val KEY_REQUESTS_TODAY = "requests_today"

        /**
         * 調べる移動か（「車/電車」で、終わっていて、位置から推定した区間ではなく、十分に長い）
         *
         * 地下・トンネルで推定した移動（「乗り物（推定）」）は、測った点がほとんどないので調べない。
         * 取り込んだ移動も、点がまばらで照らし合わせられず、乗り物は取り込み元で分かっているので調べない（外へも送らない）。
         */
        fun isEligible(trip: TripSegment): Boolean =
            trip.mode == MovementMode.VEHICLE && !trip.isOngoing && trip.inference == null &&
                    trip.distanceMeters >= MIN_DISTANCE_M && trip.points.none { it.isImported } &&
                    trip.carrier != VehicleKind.PLANE && trip.carrier != VehicleKind.SHIP &&
                    // 「記録なし」を手で移動にしたものは、両端のほかに測った点がない
                    !(trip.isCorrected && trip.points.size <= 2 && trip.inferredSpans.isNotEmpty())
    }

    private val mutex = Mutex()

    /** 問い合わせ待ち・問い合わせ中の移動（開始時刻） */
    private val inFlight = ConcurrentHashMap.newKeySet<Long>()

    @Volatile private var failedUntil = 0L

    /**
     * 調べた結果をすべて消すたびに進める世代
     *
     * 消す前に始めた問い合わせの結果を、消した後に保存しない（問い合わせの前に控え、保存の直前に確かめる）。
     */
    @Volatile private var generation = 0L

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** [start]〜[end] に重なる照合結果 */
    fun observe(start: Long, end: Long): Flow<List<TripRouteEntity>> = tripRouteDao.observeOverlapping(start, end)

    /** [start]〜[end] に重なる乗り物の手直し（照合の設定がオフでも出す） */
    fun observeCorrections(start: Long, end: Long): Flow<List<VehicleKindCorrectionEntity>> =
        correctionDao.observeOverlapping(start, end)

    /** [start]〜[end] に Android Auto につながっていた時間（照合の設定がオフでも出す） */
    fun observeCarLinks(start: Long, end: Long): Flow<CarLinks> = correctionDao.observeCarLinks(start, end).map(::CarLinks)

    /**
     * 調べた結果をすべて消す（設定の「調べた結果を消す」）
     *
     * 問い合わせ中の結果も保存しない。移動の記録は消さないので、設定がオンなら画面で開いた日の移動を調べ直す。
     */
    suspend fun clearAll() {
        generation++
        tripRouteDao.deleteAll()
    }

    /**
     * まだ調べていない移動を、裏で地図と照らし合わせる（結果は trip_routes の更新として届く）
     */
    fun ensureRoutes(trips: List<TripSegment>) {
        if (!settingsStore.routeLookupEnabled.value) return
        val candidates = trips.filter(::isEligible)
        if (candidates.isEmpty()) return
        if (requestsUsedToday(clock.millis()) >= DAILY_REQUEST_LIMIT) return
        candidates.forEach { trip -> start(trip, again = false) }
    }

    /** 調べ直しを頼んだ結果 */
    enum class RelookupResult {
        /** 裏で調べ直し始めた（結果は trip_routes の更新として届く） */
        STARTED,

        /** その移動をもう調べている（裏で調べている・調べ直しを頼んだばかり） */
        ALREADY_RUNNING,

        /** 設定でオフにしている */
        DISABLED,

        /** 調べない移動（短い・推定した移動など。[isEligible]） */
        NOT_ELIGIBLE,

        /** サーバーが混んでいる・通信に失敗したばかりで休んでいる */
        RESTING,

        /** 今日の問い合わせの回数を使い切った */
        LIMIT_REACHED
    }

    /**
     * 移動を調べ直す（ユーザーが頼んだとき。[ensureRoutes] と違い、調べた結果があっても問い合わせる）
     *
     * 調べ直せたときだけ前の結果と入れ替える（混んでいて調べられなければ、前の結果を残す）。
     * 1日の回数の上限や、混雑・通信失敗のときの休みは、裏で調べるときと同じく守る。
     */
    fun relookup(trip: TripSegment): RelookupResult {
        if (!settingsStore.routeLookupEnabled.value) return RelookupResult.DISABLED
        if (!isEligible(trip)) return RelookupResult.NOT_ELIGIBLE
        val now = clock.millis()
        if (overpassClient.isBusy() || now < failedUntil) return RelookupResult.RESTING
        if (requestsUsedToday(now) >= DAILY_REQUEST_LIMIT) return RelookupResult.LIMIT_REACHED
        return if (start(trip, again = true)) RelookupResult.STARTED else RelookupResult.ALREADY_RUNNING
    }

    /** @return 調べ始めたか（その移動をもう調べているときは false） */
    private fun start(trip: TripSegment, again: Boolean): Boolean {
        if (!inFlight.add(trip.startTime)) return false
        applicationScope.launch {
            try {
                mutex.withLock { lookup(trip, again) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "経路の照合に失敗: ${e.message}", e)
            } finally {
                inFlight.remove(trip.startTime)
            }
        }
        return true
    }

    /**
     * @param again 調べ直す（調べた結果があっても問い合わせ、結果を入れ替える）
     */
    private suspend fun lookup(trip: TripSegment, again: Boolean) {
        val startGeneration = generation
        if (!settingsStore.routeLookupEnabled.value) return
        // 待っている間に記録が削除されていたら、その移動の位置は送らない
        if (!tripRouteDao.hasLocationsBetween(trip.startTime, trip.endTime)) return
        // 照合している間に、移動の一部の位置だけを削除したことも見分ける（送る前と、残す前に比べる）
        val fingerprint = tripRouteDao.locationFingerprint(trip.startTime, trip.endTime)
        val existing = tripRouteDao.getOverlapping(trip.startTime, trip.endTime)
        val previous = TripRoutes.findRecord(existing, trip.startTime, trip.endTime)
        if (previous != null && !again) return
        val replacing = previous?.routeId

        val now = clock.millis()
        if (overpassClient.isBusy() || now < failedUntil) return
        if (requestsUsedToday(now) >= DAILY_REQUEST_LIMIT) return

        // 照合も、判定と同じ3秒ほどの間隔の点で行う（1秒ごとに測った移動でも、止まった場所や道の近さの数え方を変えない）
        val points = DenseFixes.thin(trip.points)
        val samples = withContext(Dispatchers.Default) { TripRoutes.samplePoints(points) }
        if (samples.size < TripRoutes.MIN_SAMPLES) {
            // 送れる点が少ない（短い・精度の粗い点ばかり）。問い合わせずに「決めきれない」として残す。
            // 調べ直しでは前の結果を残す（調べ直せたときだけ入れ替える）
            if (replacing == null) save(trip, TripRoute.UNKNOWN, RouteEvidence(samples.size), null, startGeneration, null, fingerprint)
            return
        }

        val query = TripRoutes.buildQuery(samples)
        // 窓口の順番待ちや、本家の応答待ちの間（予備へ送り直す前）に、設定をオフにした・記録を削除したなら送らない
        val result = overpassClient.post(query) {
            settingsStore.routeLookupEnabled.value && generation == startGeneration &&
                    tripRouteDao.locationFingerprint(trip.startTime, trip.endTime) == fingerprint
        }
        if (result == null) return
        countRequest(now)
        val requestedAt = clock.millis()

        when (result) {
            is OverpassResult.Success -> try {
                val pressure = PressureEvidence.load(pressureSampleStore, trip.startTime, trip.endTime)
                val (matched, path) = withContext(Dispatchers.Default) {
                    val map = TripRoutes.parse(result.body)
                    // 止まった場所・重なった道路の見分け・線路に乗せた経路は、端末の記録だけで求める（外へは送らない）
                    val matched = TripRoutes.evaluate(samples, map, TripRoutes.findStops(points), points, pressure)
                    val route = matched.first
                    val lines = if (route.kind == VehicleKind.TRAIN) route.names else emptyList()
                    matched to RailPathMatcher.match(points, map.ways.filter { it.isRail }, lines, map.undergroundRails)?.let(RailPaths::encode)
                }
                val (route, evidence) = matched
                save(trip, route, evidence, path, startGeneration, replacing, fingerprint)
                Log.d(TAG, "経路を照合: ${route.kind?.label ?: "（決めきれず）"} ${route.viaLabel.orEmpty()} " +
                        evidence.encode() + if (path != null) "（線路に乗せた）" else "")
            } catch (e: JSONException) {
                Log.w(TAG, "経路の照合結果の解析に失敗: ${e.message}")
                failedUntil = requestedAt + FAILURE_COOLDOWN_MS
            }
            // 混雑の休みは OverpassClient が受け持つ（施設名の検索も一緒に休む）
            OverpassResult.Busy -> Unit
            OverpassResult.Failed -> failedUntil = requestedAt + FAILURE_COOLDOWN_MS
        }
    }

    /**
     * 照合結果を残す（調べ直したときは、前の結果 [replacing] と入れ替える）
     *
     * 問い合わせている間に設定をオフにした・結果を消した・記録を削除した（一部の位置だけでも）ときは残さない
     * （記録の確認と保存は1つのトランザクション。TripRouteDao.insertIfRecorded）。
     */
    private suspend fun save(
        trip: TripSegment,
        route: TripRoute,
        evidence: RouteEvidence,
        path: String?,
        startGeneration: Long,
        replacing: Long?,
        fingerprint: String
    ) {
        if (!settingsStore.routeLookupEnabled.value || generation != startGeneration) return
        tripRouteDao.insertIfRecorded(
            TripRouteEntity(
                startTime = trip.startTime,
                endTime = trip.endTime,
                kind = route.kind?.name,
                names = route.names.joinToString("\n"),
                checkedAt = clock.millis(),
                path = path,
                evidence = evidence.encode()
            ),
            replacing = replacing,
            fingerprint = fingerprint
        )
    }

    private fun requestsUsedToday(now: Long): Int =
        if (prefs.getLong(KEY_REQUEST_DAY, -1L) == now / DAY_MS) prefs.getInt(KEY_REQUESTS_TODAY, 0) else 0

    private fun countRequest(now: Long) {
        prefs.edit()
            .putLong(KEY_REQUEST_DAY, now / DAY_MS)
            .putInt(KEY_REQUESTS_TODAY, requestsUsedToday(now) + 1)
            .apply()
    }
}
