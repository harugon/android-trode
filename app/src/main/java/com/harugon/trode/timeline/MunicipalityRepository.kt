package com.harugon.trode.timeline

import com.harugon.trode.region.countryName
import com.harugon.trode.time.AppClock
import dagger.hilt.android.scopes.ActivityRetainedScoped
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.util.Locale
import java.util.WeakHashMap
import javax.inject.Inject

/**
 * 市区町村と国の境界と、日ごとに通過した市区町村・国
 *
 * 画面を開いている間だけメモリに持つ。通過した所は、もとの経路が同じ日なら調べ直さない。
 */
@ActivityRetainedScoped
class MunicipalityRepository @Inject constructor(private val clock: AppClock, private val countries: CountryFinder) {
    private val lock = Mutex()
    private var loaded: MunicipalityMap? = null
    private var world: Pair<Locale, MunicipalityMap>? = null

    // 経路は HeatmapRepository が日ごとに同じものを返す。経路が捨てられたら、ここからも消える
    private val passes = WeakHashMap<MovementLines.Day, List<MunicipalityEvent>>()
    private val countryPasses = WeakHashMap<MovementLines.Day, List<MunicipalityEvent>>()
    private var passesZone: ZoneId? = null

    suspend fun map(): MunicipalityMap = lock.withLock {
        loaded ?: withContext(Dispatchers.Default) { MunicipalityMap.load() }.also { loaded = it }
    }

    /** 国の塗り分けに使う境界（名前は、いまの表示言語） */
    suspend fun world(): MunicipalityMap = lock.withLock {
        val locale = Locale.getDefault()
        world?.takeIf { it.first == locale }?.second
            ?: withContext(Dispatchers.Default) { countries.map().paintable(::countryName) }.also { world = locale to it }
    }

    /** 経路が通った市区町村（[progress] は調べた日の数と全体） */
    suspend fun passes(days: List<MovementLines.Day>, progress: (Int, Int) -> Unit): List<MunicipalityEvent> {
        val map = map()
        return check(days, passes, progress) { day, zone -> MunicipalityVisits.passes(day, map, zone) }
    }

    /** 経路が通った国 */
    suspend fun countryPasses(days: List<MovementLines.Day>, progress: (Int, Int) -> Unit): List<MunicipalityEvent> {
        val map = world()
        return check(days, countryPasses, progress) { day, zone -> MunicipalityVisits.countryPasses(day, map, zone) }
    }

    private suspend fun check(
        days: List<MovementLines.Day>,
        known: WeakHashMap<MovementLines.Day, List<MunicipalityEvent>>,
        progress: (Int, Int) -> Unit,
        find: (MovementLines.Day, ZoneId) -> List<MunicipalityEvent>
    ): List<MunicipalityEvent> {
        val zone = clock.zone()
        return lock.withLock {
            withContext(Dispatchers.Default) {
                if (zone != passesZone) { passes.clear(); countryPasses.clear() }
                passesZone = zone
                days.flatMapIndexed { i, day ->
                    currentCoroutineContext().ensureActive()
                    if (i % 20 == 0) progress(i + 1, days.size)
                    known.getOrPut(day) { find(day, zone) }
                }
            }
        }
    }
}
