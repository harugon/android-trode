package com.harugon.trode.diagnostics

import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.timeline.GapSegment
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VisitSegment

/**
 * タイムラインの1区間と、その間の歩数（診断情報の画面で、今の判定と歩数を見比べるため）
 *
 * @property label 滞在先の名前・移動手段・「記録なし」
 * @property steps いつ歩いたかが分かる歩数（いつ歩いたか分からない歩数・異常は、どの区間にも当てない。
 *   区間より長い間に増えたものを、重なる区間ごとに出すと、何度も歩いたように見えるため。日の合計に出す）
 * @property medianSpeedMps 移動の速さの中央値（GPS。移動のときだけ）
 */
data class StepComparisonRow(
    val start: Long,
    val end: Long,
    val kind: Kind,
    val label: String,
    val steps: Double,
    val medianSpeedMps: Double? = null
) {
    enum class Kind { VISIT, TRIP, GAP }

    /** 1分あたりの歩数 */
    val stepsPerMinute: Double get() = if (end > start) steps / ((end - start) / 60_000.0) else 0.0
}

/**
 * 1日のタイムラインの各区間に歩数を当てる（判定は変えない。比べるだけ）
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object StepComparison {

    fun rows(entries: List<TimelineEntry>, intervals: List<StepInterval>): List<StepComparisonRow> =
        entries.map { entry ->
            val segment = entry.segment
            val steps = StepCounts.counted(intervals, segment.startTime, segment.endTime)
            when (segment) {
                is VisitSegment -> StepComparisonRow(
                    segment.startTime, segment.endTime, StepComparisonRow.Kind.VISIT,
                    txt(R.string.stay, entry.place?.displayName ?: txt(R.string.no_place)), steps
                )
                is TripSegment -> StepComparisonRow(
                    segment.startTime, segment.endTime, StepComparisonRow.Kind.TRIP,
                    txt(R.string.trip, segment.displayLabel), steps, segment.medianSpeedMps
                )
                is GapSegment -> StepComparisonRow(
                    segment.startTime, segment.endTime, StepComparisonRow.Kind.GAP, txt(R.string.no_records), steps
                )
            }
        }
}
