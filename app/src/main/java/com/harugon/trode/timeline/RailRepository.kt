package com.harugon.trode.timeline

import com.harugon.trode.data.local.ImportedSegmentDao
import com.harugon.trode.data.local.RailDecisionDao
import com.harugon.trode.data.local.RailDecisionEntity
import com.harugon.trode.data.local.TripRouteDao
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
 */
@ActivityRetainedScoped
class RailRepository @Inject constructor(
    private val routes: TripRouteDao,
    private val corrections: VehicleKindCorrectionDao,
    private val imported: ImportedSegmentDao,
    private val decisions: RailDecisionDao,
    private val clock: AppClock
) {
    private class Cached(val known: List<RailMatcher.Known>, val matches: List<RailTripMatch>)

    private val lock = Mutex()
    private var loaded: RailNetwork? = null

    // 経路は HeatmapRepository が日ごとに同じものを返す。経路が捨てられたら、ここからも消える
    private val cache = WeakHashMap<MovementLines.Day, Cached>()
    private var cacheZone: ZoneId? = null

    suspend fun network(): RailNetwork = lock.withLock {
        loaded ?: withContext(Dispatchers.Default) { RailNetwork.load() }.also { loaded = it }
    }

    fun observeDecisions(): Flow<List<RailDecisionEntity>> = decisions.observeAll()

    /** 日ごとの移動を線路と照らし合わせる（[progress] は調べた日の数と全体） */
    suspend fun match(days: List<MovementLines.Day>, progress: (Int, Int) -> Unit): List<RailTripMatch> {
        val matcher = RailMatcher(network())
        val zone = clock.zone()
        val kinds = VehicleKinds(routes.getAllNames(), corrections.getAll(), imported.getAllTrips())
        return lock.withLock {
            withContext(Dispatchers.Default) {
                if (zone != cacheZone) cache.clear()
                cacheZone = zone
                days.flatMapIndexed { i, day ->
                    currentCoroutineContext().ensureActive()
                    if (i % 20 == 0) progress(i + 1, days.size)
                    // 電車・車を直した日だけ調べ直す
                    val known = day.vehicles.map { kinds.of(it.startTime, it.endTime) }
                    val found = cache[day]?.takeIf { it.known == known }
                        ?: Cached(known, RailTripMatch.of(day, matcher, kinds, zone)).also { cache[day] = it }
                    found.matches
                }
            }
        }
    }
}
