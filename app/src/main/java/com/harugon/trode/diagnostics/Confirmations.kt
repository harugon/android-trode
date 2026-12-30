package com.harugon.trode.diagnostics

import com.harugon.trode.R
import com.harugon.trode.data.local.ConfirmationEntity
import com.harugon.trode.i18n.txt
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VisitSegment
import java.time.LocalDate
import kotlin.math.max
import kotlin.math.min

/**
 * 確認済みの印の付け先の決め方（android.* に依存しない。JVMユニットテストで検証できる）
 *
 * 印は、種類と場所・移動手段が同じで、時間帯が互いに半分以上重なるものにだけ当てはめる。
 * 判定の作り直しや修正で場所・手段・時間帯が変わったら当てはまらなくなり、また候補に出る（違う区間には引き継がない）。
 */
object Confirmations {

    /** 確かめる対象（滞在・移動、または途切れなど区間ではない候補） */
    data class Target(
        val target: String,
        val start: Long,
        val end: Long,
        val placeId: Long? = null,
        val mode: String? = null
    ) {
        val isSegment: Boolean get() = target == ConfirmationEntity.VISIT || target == ConfirmationEntity.TRIP
    }

    /** 1日まとめての確認の状態 */
    enum class DayState {
        /** まだ確かめていない */
        NONE,

        /** 確かめたときのまま */
        CONFIRMED,

        /** 確かめたあとに、滞在・移動が変わった */
        CHANGED
    }

    /** 候補が指しているもの（滞在・移動の候補は、その区間そのもの） */
    fun of(issue: QualityIssue): Target = when (issue.kind) {
        QualityKind.VISIT, QualityKind.PLACE -> Target(ConfirmationEntity.VISIT, issue.start, issue.end, placeId = issue.placeId)
        QualityKind.MODE, QualityKind.VEHICLE, QualityKind.RAIL -> Target(ConfirmationEntity.TRIP, issue.start, issue.end, mode = issue.mode)
        else -> Target(issue.kind.name, issue.start, issue.end)
    }

    /** 「今回は保留する」の印の付け先（場所や移動手段が変わったら、また候補に出る） */
    fun skipOf(issue: QualityIssue): Target = of(issue).let {
        it.copy(target = if (it.target == ConfirmationEntity.VISIT) ConfirmationEntity.SKIP_VISIT else ConfirmationEntity.SKIP_TRIP)
    }

    /** その日の滞在・移動（記録なしは入れない） */
    fun segments(entries: List<TimelineEntry>): List<Target> = entries.mapNotNull { entry ->
        when (val s = entry.segment) {
            is VisitSegment -> Target(ConfirmationEntity.VISIT, s.startTime, s.endTime, placeId = entry.place?.placeId)
            is TripSegment -> Target(ConfirmationEntity.TRIP, s.startTime, s.endTime, mode = s.mode.name)
            else -> null
        }
    }

    /** 1日まとめて確かめた滞在・移動の印の付け先（1つずつの「合っている」と分け、ほかの日の場所の選び方には使わない） */
    fun ofDayMark(target: Target): Target = when (target.target) {
        ConfirmationEntity.VISIT -> target.copy(target = ConfirmationEntity.DAY_VISIT)
        ConfirmationEntity.TRIP -> target.copy(target = ConfirmationEntity.DAY_TRIP)
        else -> target
    }

    /** 印 [mark] が答えているもの（まとめて確かめた滞在・移動も、その滞在・移動として扱う） */
    private fun answered(mark: ConfirmationEntity): String = when (mark.target) {
        ConfirmationEntity.DAY_VISIT -> ConfirmationEntity.VISIT
        ConfirmationEntity.DAY_TRIP -> ConfirmationEntity.TRIP
        else -> mark.target
    }

    /** 1日まとめて確かめるときの対象（その日の滞在・移動。途切れなどは表示するだけなので入れない） */
    fun ofDay(quality: QualityDay): List<Target> = quality.segments

    /**
     * [mark] が [target] を確かめたものか
     *
     * 場所が決まる前に確かめた滞在（placeId が null）は、あとで場所が付いても同じ滞在とみなす。
     */
    fun matches(mark: ConfirmationEntity, target: Target): Boolean {
        if (answered(mark) != target.target || mark.mode != target.mode) return false
        if (mark.placeId != null && mark.placeId != target.placeId) return false
        val overlap = min(mark.endTime, target.end) - max(mark.startTime, target.start)
        return overlap >= 0 && overlap * 2 >= mark.endTime - mark.startTime && overlap * 2 >= target.end - target.start
    }

    /**
     * 確かめた候補か
     *
     * 電車か車か・路線は、移動を「合っている」としても（1日まとめてでも）答えたことにならない。選んで決めれば候補でなくなる。
     * 途切れなどは表示するだけなので、前の版で付けた印があっても隠さない。
     */
    fun isConfirmed(issue: QualityIssue, marks: List<ConfirmationEntity>): Boolean {
        if (!issue.kind.hasAnswer) return false
        val target = of(issue)
        return marks.any { matches(it, target) }
    }

    /** 前に確かめたのに、判定が変わって聞き直すことになった候補なら、変わったところ（前に確かめていなければ null） */
    fun changedSince(issue: QualityIssue, marks: List<ConfirmationEntity>): String? {
        if (!issue.kind.hasAnswer) return null
        val target = of(issue)
        val mark = marks.filter { answered(it) == target.target && !matches(it, target) && overlaps(it, target) }.maxByOrNull { it.createdAt } ?: return null
        return when {
            mark.placeId != null && mark.placeId != target.placeId -> txt(R.string.place_stayed)
            mark.mode != target.mode -> txt(R.string.travel_mode)
            else -> txt(R.string.time_range)
        }
    }

    /** 印と対象の、短いほうの半分以上が重なるか */
    private fun overlaps(mark: ConfirmationEntity, target: Target): Boolean {
        val overlap = min(mark.endTime, target.end) - max(mark.startTime, target.start)
        return overlap > 0 && overlap * 2 >= min(mark.endTime - mark.startTime, target.end - target.start)
    }

    /** 「今回は保留する」とした候補か */
    fun isSkipped(issue: QualityIssue, marks: List<ConfirmationEntity>): Boolean {
        if (!issue.kind.isJudgement) return false
        val target = skipOf(issue)
        return marks.any { matches(it, target) }
    }

    /** まだ答えていない候補か（表示するだけの途切れなどは、いつも true） */
    fun isOpen(issue: QualityIssue, marks: List<ConfirmationEntity>): Boolean = !isConfirmed(issue, marks) && !isSkipped(issue, marks)

    /** 今聞くもの（電車か車か・路線は、同じ移動の移動手段が正しいと分かってから聞く） */
    fun inOrder(issues: List<QualityIssue>, marks: List<ConfirmationEntity>): List<QualityIssue> {
        val first = issues.filter { it.kind == QualityKind.MODE && !isConfirmed(it, marks) }.mapTo(HashSet()) { it.start }
        return issues.filterNot { it.kind.isJudgement && !it.kind.hasAnswer && it.start in first }
    }

    /** 候補 [issue] を「未確認」に戻すときに外す印の付け先（電車か車か・路線には「合っている」がないので、移動に付けた「合っている」は残す） */
    fun answersTo(issue: QualityIssue): List<Target> = listOfNotNull(of(issue).takeIf { issue.kind.hasAnswer }, skipOf(issue))

    /** [date] をまとめて確かめたあとに、今の滞在・移動 [segments] が変わっていないか */
    fun dayState(date: LocalDate, segments: List<Target>, marks: List<ConfirmationEntity>): DayState {
        val own = marks.filter { it.localDate == date.toEpochDay() }
        if (own.none { it.target == ConfirmationEntity.DAY }) return DayState.NONE
        val kept = own.filter { it.target == ConfirmationEntity.DAY_VISIT || it.target == ConfirmationEntity.DAY_TRIP }
        // 増えた・変わった区間と、なくなった区間のどちらも見る
        val same = segments.all { s -> own.any { matches(it, s) } } && kept.all { mark -> segments.any { matches(mark, it) } }
        return if (same) DayState.CONFIRMED else DayState.CHANGED
    }

    /**
     * [target] を確かめたときに、入れ替える古い印
     *
     * 滞在・移動は、同じ時間帯の古い判定に付けた印を残さない（1つの時間帯に2つの答えを持たない）。
     * 1つずつ付けた印と1日まとめて付けた印は、同じ答えなら両方残す（どちらかを取り消しても、もう一方が残る）。
     */
    fun replacedBy(target: Target, marks: List<ConfirmationEntity>): List<ConfirmationEntity> = marks.filter { mark ->
        val overlap = min(mark.endTime, target.end) - max(mark.startTime, target.start)
        when {
            !target.isSegment -> matches(mark, target)
            answered(mark) == ConfirmationEntity.VISIT || answered(mark) == ConfirmationEntity.TRIP ->
                if (matches(mark, target)) mark.target == target.target else (overlap > 0 && overlap * 2 >= mark.endTime - mark.startTime)
            else -> false
        }
    }

    /** 保存する印 */
    fun mark(target: Target, date: LocalDate, now: Long) = ConfirmationEntity(
        target = target.target, localDate = date.toEpochDay(), startTime = target.start, endTime = target.end,
        placeId = target.placeId, mode = target.mode, createdAt = now
    )
}
