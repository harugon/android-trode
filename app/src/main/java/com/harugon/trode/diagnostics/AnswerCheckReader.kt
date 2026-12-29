package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.ActivityDao
import com.harugon.trode.data.local.ConfirmationDao
import com.harugon.trode.data.local.DiagnosticsDao
import com.harugon.trode.data.local.ImportedSegmentDao
import com.harugon.trode.data.local.LocationDao
import com.harugon.trode.data.local.TimelineItemEntity
import com.harugon.trode.data.local.TimelineSnapshotDao
import com.harugon.trode.time.AppClock
import com.harugon.trode.time.today
import com.harugon.trode.timeline.DriftProfiles
import com.harugon.trode.timeline.PlaceMatching
import com.harugon.trode.timeline.PressureEvidence
import com.harugon.trode.timeline.StepEvidence
import com.harugon.trode.timeline.TimeRange
import com.harugon.trode.timeline.TimelineConfig
import com.harugon.trode.timeline.TimelineEngine
import com.harugon.trode.timeline.TimelineSettingsStore
import com.harugon.trode.timeline.recorded
import com.harugon.trode.timeline.resolveDay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import javax.inject.Inject

/**
 * 答え合わせに使う記録を読み、日ごとに判定し直して比べる（読むだけで、何も保存せず、何も送らない）
 *
 * 判定には手直しを渡さない（答えを見せずに判定させる）。取り込んだ日には判定がないので飛ばす。
 */
class AnswerCheckReader @Inject constructor(
    private val locationDao: LocationDao,
    private val activityDao: ActivityDao,
    private val snapshotDao: TimelineSnapshotDao,
    private val confirmationDao: ConfirmationDao,
    private val importedSegmentDao: ImportedSegmentDao,
    private val diagnosticsDao: DiagnosticsDao,
    private val pressureSampleStore: PressureSampleStore,
    private val placeMatching: PlaceMatching,
    private val settingsStore: TimelineSettingsStore,
    private val clock: AppClock
) {
    /**
     * 昨日までの [DAYS] 日を見比べる
     *
     * @param onProgress 終わった日の数（1日終わるごと）
     */
    suspend fun check(onProgress: (Int) -> Unit = {}): AnswerCheckReport = withContext(Dispatchers.Default) {
        val zone = clock.zone()
        val today = clock.today()
        val dates = (1..DAYS).map { today.minusDays(it.toLong()) }
        val days = dates.associateWith { date -> snapshotDao.resolveDay(date, zone).day.let { TimeRange(it.start, it.end) } }
        val samples = driftSamples(TimeRange(days.values.minOf { it.start }, days.values.maxOf { it.end }))

        var checked = 0
        var answeredDays = 0
        var answerCount = 0
        var driftPlaces = false
        val scores = JudgementVariant.entries.associateWithTo(LinkedHashMap()) { AnswerScore() }
        val walks = mutableListOf<JudgementChange>()
        val drift = mutableListOf<JudgementChange>()
        dates.forEachIndexed { i, date ->
            val day = days.getValue(date)
            // その日のずれは、ほかの日から覚えたものだけで試す
            val profiles = DriftProfiles.learn(samples.filterNot { it.start in day.start..day.end })
            val judged = judge(day, profiles)
            if (judged != null) {
                checked++
                driftPlaces = driftPlaces || profiles != null
                val answers = AnswerCheck.answers(
                    day, confirmationDao.getBetween(day.start, day.end),
                    snapshotDao.getCorrections(day.start, day.end), snapshotDao.getVisitCorrections(day.start, day.end)
                )
                if (answers.size > 0) answeredDays++
                answerCount += answers.size
                judged.forEach { (variant, segments) -> scores[variant] = scores.getValue(variant) + AnswerCheck.score(answers, segments) }
                val current = judged.getValue(JudgementVariant.CURRENT)
                walks += AnswerCheck.changes(date, judged.getValue(JudgementVariant.BEFORE), current)
                drift += AnswerCheck.changes(date, current, judged.getValue(JudgementVariant.DRIFT))
            }
            onProgress(i + 1)
        }
        AnswerCheckReport(checked, answeredDays, answerCount, scores, walks, drift, driftPlaces)
    }

    /** [day] を、判定のしかたごとに判定し直す（記録のない日・取り込んだ日は null） */
    private suspend fun judge(day: TimeRange, drift: DriftProfiles?): Map<JudgementVariant, List<SegmentOutline>>? {
        val loadStart = day.start - TimelineConfig.DAY_LOOKBACK_MS
        val loadEnd = day.end + TimelineConfig.DAY_LOOKAHEAD_MS
        val locations = locationDao.getAdoptedLocationsBetween(loadStart, loadEnd).recorded()
        if (locations.none { it.fixTime in day.start..day.end } || importedSegmentDao.getBetween(day.start, day.end).isNotEmpty()) return null
        val activities = activityDao.getActivitiesBetween(loadStart, loadEnd)
        val coarse = locationDao.getCoarseLocations(loadStart, loadEnd, TimelineConfig.COARSE_MAX_ACCURACY_M)
        val steps = StepEvidence.load(diagnosticsDao, loadStart, loadEnd)
        val pressure = PressureEvidence.load(pressureSampleStore, loadStart, loadEnd)
        val wifi = placeMatching.wifi.held(day)
        fun build(walks: Boolean, drift: DriftProfiles?) = TimelineEngine.build(
            locations = locations, activities = activities, rangeStart = day.start, rangeEnd = day.end, now = clock.millis(),
            params = settingsStore.params.value, coarseLocations = coarse, steps = steps, pressure = pressure, wifi = wifi, walks = walks, drift = drift
        ).map(SpeedAccuracyCheck::outline)
        val current = build(walks = true, drift = null)
        return mapOf(
            JudgementVariant.BEFORE to build(walks = false, drift = null),
            JudgementVariant.CURRENT to current,
            JudgementVariant.DRIFT to if (drift == null) current else build(walks = true, drift = drift)
        )
    }

    /** 確定した日の、場所の付いた滞在ごとに、位置のずれを拾う */
    private suspend fun driftSamples(range: TimeRange): List<DriftProfiles.Sample> =
        snapshotDao.getItemsForDaysStartingBetween(range.start, range.end)
            .filter { it.kind == TimelineItemEntity.KIND_VISIT && it.endTime - it.startTime >= MIN_DRIFT_STAY_MS }
            .mapNotNull { item ->
                val placeId = item.placeId ?: return@mapNotNull null
                val latitude = item.latitude ?: return@mapNotNull null
                val longitude = item.longitude ?: return@mapNotNull null
                val points = locationDao.getAdoptedLocationsBetween(item.startTime, item.endTime).recorded()
                    .filter { (it.accuracy ?: Float.MAX_VALUE) <= settingsStore.params.value.maxAccuracyM }
                DriftProfiles.sample(
                    placeId, item.startTime, latitude, longitude, points, StepEvidence.load(diagnosticsDao, item.startTime, item.endTime)
                )
            }

    companion object {
        /** 見比べる日の数 */
        const val DAYS = 28

        /** ずれを覚えるのに使う滞在の長さの下限（短い滞在は、着く途中・出る途中の点の割合が多い） */
        private const val MIN_DRIFT_STAY_MS = 30 * 60_000L
    }
}
