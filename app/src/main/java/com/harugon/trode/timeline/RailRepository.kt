package com.harugon.trode.timeline

import com.harugon.trode.data.local.ImportedSegmentDao
import com.harugon.trode.data.local.RailDecisionDao
import com.harugon.trode.data.local.RailDecisionEntity
import com.harugon.trode.data.local.VehicleKindCorrectionDao
import com.harugon.trode.time.AppClock
import dagger.hilt.android.scopes.ActivityRetainedScoped
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.util.WeakHashMap
import javax.inject.Inject

/**
 * 同梱した線路と、日ごとに乗った鉄道
 *
 * 線路との照らし合わせはすべて端末の中で行い、何も送らない。結果は画面を開いている間だけメモリに持つ。
 * 「電車・車の自動判別」がオフでも調べる（前に地図で見分けた結果を材料に使わないだけ）。
 */
@ActivityRetainedScoped
class RailRepository @Inject constructor(
    private val sections: SectionKindRepository,
    private val corrections: VehicleKindCorrectionDao,
    private val imported: ImportedSegmentDao,
    private val decisions: RailDecisionDao,
    private val clock: AppClock
) {
    private class Cached(val known: List<RailMatcher.Known>, val matches: List<RailTripMatch>)

    /**
     * 線路と照らし合わせる材料（どれかが変われば調べ直す）
     *
     * @property path 経路の中身（平滑化の設定を変えて作り直すと、時刻と点の数は同じで位置だけが変わる。途中で止まった場所もここから決まる）
     */
    private data class TripKey(
        val start: Long, val end: Long, val path: Int, val meters: Double, val inferred: Boolean, val known: RailMatcher.Known, val zone: ZoneId
    )

    private val lock = Mutex()

    // 全部の日を調べている間（[match]）も、タイムラインが線路を使えるように分ける
    private val networkLock = Mutex()

    /** タイムラインで開いた日の移動（新しく調べた順に少しだけ持つ。乗っていなければ値は null） */
    private val trips = object : LinkedHashMap<TripKey, RailTripMatch?>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TripKey, RailTripMatch?>) = size > MAX_TRIPS
    }
    private val tripLock = Mutex()
    private var loaded: RailNetwork? = null

    // 経路は HeatmapRepository が日ごとに同じものを返す。経路が捨てられたら、ここからも消える
    private val cache = WeakHashMap<MovementLines.Day, Cached>()
    private var cacheZone: ZoneId? = null

    suspend fun network(): RailNetwork = networkLock.withLock {
        loaded ?: withContext(Dispatchers.Default) { RailNetwork.load() }.also { loaded = it }
    }

    fun observeDecisions(): Flow<List<RailDecisionEntity>> = decisions.observeAll()

    /**
     * 1日の移動の路線（移動の始まりの時刻ごと。鉄道に乗っていなさそうな移動は入らない）
     *
     * 場所タブの「鉄道」と同じ選び方・同じ決定を使うので、どちらの画面でも同じ路線になる。
     */
    suspend fun checks(entries: List<TimelineEntry>, kinds: VehicleKinds, decisions: List<RailDecisionEntity>): Map<Long, RailCheck> {
        val vehicles = entries.filter { (it.segment as? TripSegment)?.mode == MovementMode.VEHICLE }
        if (vehicles.isEmpty()) return emptyMap()
        val network = network()
        val zone = clock.zone()
        return withContext(Dispatchers.Default) {
            val matcher = RailMatcher(network)
            val learning = RailLearning(network, decisions)
            tripLock.withLock {
                vehicles.mapNotNull { entry ->
                    currentCoroutineContext().ensureActive()
                    val trip = entry.segment as TripSegment
                    val key = TripKey(
                        trip.startTime, trip.endTime, pathHash(trip), trip.distanceMeters, trip.inference != null, kinds.of(trip.startTime, trip.endTime, trip.isCorrected), zone
                    )
                    if (key !in trips) trips[key] = RailTripMatch.of(MovementLines.day(listOf(entry)), matcher, kinds, zone).firstOrNull()
                    trips[key]?.let { trip.startTime to RailCheck.of(network, it, learning) }
                }.toMap()
            }
        }
    }

    /** 日ごとの移動を線路と照らし合わせる（[progress] は調べた日の数と全体） */
    suspend fun match(days: List<MovementLines.Day>, progress: (Int, Int) -> Unit): List<RailTripMatch> {
        val matcher = RailMatcher(network())
        val zone = clock.zone()
        val kinds = VehicleKinds(
            sections.savedRoutes(), corrections.getAll(), imported.getAllTrips(), CarLinks(corrections.getCarLinks(0, Long.MAX_VALUE))
        )
        return lock.withLock {
            withContext(Dispatchers.Default) {
                if (zone != cacheZone) cache.clear()
                cacheZone = zone
                days.flatMapIndexed { i, day ->
                    currentCoroutineContext().ensureActive()
                    if (i % 20 == 0) progress(i + 1, days.size)
                    // 電車・車を直した日だけ調べ直す
                    val known = day.vehicles.map { kinds.of(it.startTime, it.endTime, it.isModeCorrected) }
                    val found = cache[day]?.takeIf { it.known == known }
                        ?: Cached(known, RailTripMatch.of(day, matcher, kinds, zone)).also { cache[day] = it }
                    found.matches
                }
            }
        }
    }

    private fun pathHash(trip: TripSegment): Int = trip.points.fold(trip.points.size) { hash, p ->
        ((hash * 31 + p.latitude.hashCode()) * 31 + p.longitude.hashCode()) * 31 + p.fixTime.hashCode()
    }

    private companion object {
        /** タイムラインで開いた日の移動を持っておく数（数日分） */
        const val MAX_TRIPS = 60
    }
}
