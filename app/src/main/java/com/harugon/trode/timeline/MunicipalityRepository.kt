package com.harugon.trode.timeline

import com.harugon.trode.time.AppClock
import dagger.hilt.android.scopes.ActivityRetainedScoped
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.util.WeakHashMap
import javax.inject.Inject

/**
 * 市区町村の境界と、日ごとに通過した市区町村
 *
 * 画面を開いている間だけメモリに持つ。通過した市区町村は、もとの経路が同じ日なら調べ直さない。
 */
@ActivityRetainedScoped
class MunicipalityRepository @Inject constructor(private val clock: AppClock) {
    private val lock = Mutex()
    private var loaded: MunicipalityMap? = null

    // 経路は HeatmapRepository が日ごとに同じものを返す。経路が捨てられたら、ここからも消える
    private val passes = WeakHashMap<MovementLines.Day, List<MunicipalityEvent>>()
    private var passesZone: ZoneId? = null

    suspend fun map(): MunicipalityMap = lock.withLock {
        loaded ?: withContext(Dispatchers.Default) { MunicipalityMap.load() }.also { loaded = it }
    }

    /** 経路が通った市区町村（[progress] は調べた日の数と全体） */
    suspend fun passes(days: List<MovementLines.Day>, progress: (Int, Int) -> Unit): List<MunicipalityEvent> {
        val map = map()
        val zone = clock.zone()
        return lock.withLock {
            withContext(Dispatchers.Default) {
                if (zone != passesZone) passes.clear()
                passesZone = zone
                days.flatMapIndexed { i, day ->
                    currentCoroutineContext().ensureActive()
                    if (i % 20 == 0) progress(i + 1, days.size)
                    passes.getOrPut(day) { MunicipalityVisits.passes(day, map, zone) }
                }
            }
        }
    }
}
