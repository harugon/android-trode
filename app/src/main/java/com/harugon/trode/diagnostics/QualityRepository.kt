package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.ConfirmationDao
import com.harugon.trode.data.local.ConfirmationEntity
import com.harugon.trode.data.local.LocationDao
import com.harugon.trode.data.local.VehicleKindCorrectionDao
import com.harugon.trode.timeline.SectionKinds
import com.harugon.trode.timeline.TimelineDay
import com.harugon.trode.timeline.TimelineEntry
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
    private val confirmations: ConfirmationDao,
    private val judgements: JudgementRepository
) {
    fun observeFixIssues(day: TimelineDay): Flow<List<QualityIssue>> =
        locations.observeQualityFixes(day.start, day.end)
            .map(RecordingQuality::fixIssues)
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    /** [start]〜[end] にかかる確認済みの印 */
    fun observeConfirmations(start: Long, end: Long): Flow<List<ConfirmationEntity>> =
        confirmations.observeBetween(start, end).distinctUntilChanged()

    /** 記録の候補 [issues] に、自動の判定（場所・電車か車か・路線）の候補と理由を足す */
    suspend fun withJudgements(
        issues: List<QualityIssue>, day: TimelineDay, entries: List<TimelineEntry>, zone: ZoneId, sections: SectionKinds
    ): List<QualityIssue> = judgements.addTo(issues, day, entries, zone) { sections }

    /** 時刻 [start] に始まる滞在の場所を、自動で選んだ理由（自分で選んだ滞在などでは空） */
    suspend fun placeReasons(day: TimelineDay, entries: List<TimelineEntry>, start: Long, zone: ZoneId): List<String> =
        judgements.placeReasons(day, entries, start, zone)

    /** まだ答えていない候補（候補のある日だけ） */
    suspend fun report(end: LocalDate, days: Int, zone: ZoneId): Map<LocalDate, List<QualityIssue>> =
        load(end, days, zone).mapNotNull { quality ->
            val marks = confirmations.getBetween(quality.day.start, quality.day.end)
            val issues = Confirmations.inOrder(quality.issues, marks).filter { Confirmations.isOpen(it, marks) }
            if (issues.isEmpty()) null else quality.day.date to issues
        }.toMap()

    /** 新しい日から並べる。一覧は開いた時点の値で固定。日ごとの位置と歩数は集計後に手放す。 */
    suspend fun load(end: LocalDate, days: Int, zone: ZoneId): List<QualityDay> {
        val places = timeline.getPlaces()
        var loaded: SectionKinds? = null
        val sections: suspend () -> SectionKinds = { loaded ?: judgements.sections().also { loaded = it } }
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
                add(QualityDay(day, judgements.addTo(issues, day, entries, zone, sections), Confirmations.segments(entries)))
            }
        }
    }
}
