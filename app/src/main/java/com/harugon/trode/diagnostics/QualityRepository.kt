package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.ConfirmationDao
import com.harugon.trode.data.local.ConfirmationEntity
import com.harugon.trode.data.local.LocationDao
import com.harugon.trode.data.local.VehicleKindCorrectionDao
import com.harugon.trode.timeline.TimelineDay
import com.harugon.trode.timeline.TimelineRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/**
 * 1日分の確認の手がかり
 *
 * @property issues 確認候補（確かめたものも含む）
 * @property segments その日の滞在・移動（1日まとめて確かめるときの対象）
 */
data class QualityDay(
    val day: TimelineDay,
    val issues: List<QualityIssue>,
    val segments: List<Confirmations.Target>
)

class QualityRepository @Inject constructor(
    private val timeline: TimelineRepository,
    private val locations: LocationDao,
    private val gaps: RecordingGapRepository,
    private val steps: StepIntervalRepository,
    private val corrections: VehicleKindCorrectionDao,
    private val confirmations: ConfirmationDao
) {
    fun observeFixIssues(day: TimelineDay): Flow<List<QualityIssue>> =
        locations.observeQualityFixes(day.start, day.end)
            .map(RecordingQuality::fixIssues)
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    /** [start]〜[end] にかかる確認済みの印 */
    fun observeConfirmations(start: Long, end: Long): Flow<List<ConfirmationEntity>> =
        confirmations.observeBetween(start, end).distinctUntilChanged()

    /** まだ確かめていない候補（候補のある日だけ） */
    suspend fun report(end: LocalDate, days: Int, zone: ZoneId): Map<LocalDate, List<QualityIssue>> =
        load(end, days, zone).mapNotNull { quality ->
            val marks = confirmations.getBetween(quality.day.start, quality.day.end)
            val issues = quality.issues.filterNot { Confirmations.isConfirmed(it, marks) }
            if (issues.isEmpty()) null else quality.day.date to issues
        }.toMap()

    /** 新しい日から並べる。一覧は開いた時点の値で固定。日ごとの位置と歩数は集計後に手放す。 */
    suspend fun load(end: LocalDate, days: Int, zone: ZoneId): List<QualityDay> {
        val places = timeline.getPlaces()
        return buildList {
            for (offset in 0 until days) {
                val date = end.minusDays(offset.toLong())
                val day = timeline.resolveDay(date, zone)
                val entries = timeline.buildDay(date, places, zone)
                val issues = RecordingQuality.check(
                    entries,
                    gaps.observeGaps(day.start, day.end).first(),
                    steps.observeDay(day.start, day.end).first(),
                    observeFixIssues(day).first(),
                    corrections.getOverlapping(day.start, day.end)
                )
                add(QualityDay(day, issues, Confirmations.segments(entries)))
            }
        }
    }
}
