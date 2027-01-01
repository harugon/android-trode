package com.harugon.trode.timeline

import com.harugon.trode.data.local.TripRouteDao
import com.harugon.trode.data.local.TripRouteEntity
import com.harugon.trode.data.local.VehicleKindCorrectionDao
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import com.harugon.trode.time.AppClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 同じ区間のほかの移動から電車か車かを推定する根拠（[SectionKinds]）を、保存した記録から読む
 *
 * 読むだけで、何も保存せず、何も送らない。推定は「電車・車の自動判別」の一部なので、設定がオフの間は推定しない
 * （手直しは、その移動だけにそのまま出す）。
 */
@Singleton
class SectionKindRepository @Inject constructor(
    private val timeline: TimelineRepository,
    private val tripRouteDao: TripRouteDao,
    private val correctionDao: VehicleKindCorrectionDao,
    private val settingsStore: TimelineSettingsStore,
    private val clock: AppClock
) {
    private data class Evidence(val routes: List<TripRouteEntity>, val corrections: List<VehicleKindCorrectionEntity>)

    /**
     * 今の根拠（手直し・取り消し・照合の結果・日の確定や作り直しで変わるたびに、読み直して流す）
     *
     * 記録中の位置が増えただけでは読み直さない（根拠になるのは終わった移動だけ）。
     *
     * 設定がオフの間は null を流し、読んでいる間は何も流さない。「根拠がない」（[SectionKinds.NONE]）と区別するため
     * （取り違えると、オンに戻した直後に、送らなくてよい移動を地図へ問い合わせてしまう）。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(): Flow<SectionKinds?> = settingsStore.routeLookupEnabled.flatMapLatest { enabled ->
        if (!enabled) flowOf(null) else combine(
            tripRouteDao.observeKinds().distinctUntilChanged(),
            correctionDao.observeAll().distinctUntilChanged(),
            ::Evidence
        ).flatMapLatest { evidence ->
            flow { emit(rangesOf(evidence)) }.flatMapLatest { ranges ->
                if (ranges.isEmpty()) flowOf(SectionKinds.NONE)
                else timeline.observeStatsChanges(ranges.first().start, ranges.last().endInclusive, liveIntervalMs = null)
                    .mapLatest { build(evidence, ranges) }
            }
        }
    }.flowOn(Dispatchers.Default)

    /**
     * 前に地図と照らし合わせた結果のすべて（経路と手がかりは読まない。設定がオフなら空）
     *
     * 設定の説明で「オフにすると調べた結果も非表示になる」と約束している。タイムラインのほか、全部の日を見る画面
     * （鉄道・ここにいつ来た・履歴に聞く）も、DAO をじかに読まずにここから読む。
     */
    suspend fun savedRoutes(): List<TripRouteEntity> = if (settingsStore.routeLookupEnabled.value) tripRouteDao.getAllNames() else emptyList()

    /** [start]〜[end] に重なる、前に地図と照らし合わせた結果（設定がオフなら空。[savedRoutes] と同じ決まり） */
    suspend fun savedRoutes(start: Long, end: Long): List<TripRouteEntity> =
        if (settingsStore.routeLookupEnabled.value) tripRouteDao.getOverlapping(start, end) else emptyList()

    /** 今の根拠を1回だけ読む（設定がオフなら、根拠なし） */
    suspend fun load(): SectionKinds = observe().first() ?: SectionKinds.NONE

    private suspend fun build(evidence: Evidence, ranges: List<ClosedRange<LocalDate>>): SectionKinds = SectionKinds(
        ranges.flatMap { range ->
            timeline.daysForStats(range.start, range.endInclusive).flatMap { (_, entries) -> SectionKinds.tripsOf(entries) }
        },
        evidence.routes,
        evidence.corrections
    )

    /** 根拠のある日（古い順）。離れた日の間は読まない（何年も前の1回の手直しのために、間の日をすべて読まない） */
    private suspend fun rangesOf(evidence: Evidence): List<ClosedRange<LocalDate>> {
        val index = timeline.dayIndex(clock.zone())
        // 決めきれなかった結果だけの日は、根拠にならないので読まない
        val dates = (evidence.routes.filter { it.kind != null }.map { it.startTime } + evidence.corrections.map { it.startTime })
            .map(index::dateOf).distinct().sorted()
        val ranges = mutableListOf<ClosedRange<LocalDate>>()
        for (date in dates) {
            val last = ranges.lastOrNull()
            if (last != null && date <= last.endInclusive.plusDays(MAX_JOIN_DAYS)) ranges[ranges.lastIndex] = last.start..date
            else ranges += date..date
        }
        return ranges
    }

    private companion object {
        /** 根拠のある日の間がこの日数までなら、まとめて読む */
        const val MAX_JOIN_DAYS = 14L
    }
}
