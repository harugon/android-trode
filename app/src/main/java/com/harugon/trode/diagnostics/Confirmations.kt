package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.ConfirmationEntity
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
        QualityKind.VISIT -> Target(ConfirmationEntity.VISIT, issue.start, issue.end, placeId = issue.placeId)
        QualityKind.MODE -> Target(ConfirmationEntity.TRIP, issue.start, issue.end, mode = issue.mode)
        else -> Target(issue.kind.name, issue.start, issue.end)
    }

    /** その日の滞在・移動（記録なしは入れない） */
    fun segments(entries: List<TimelineEntry>): List<Target> = entries.mapNotNull { entry ->
        when (val s = entry.segment) {
            is VisitSegment -> Target(ConfirmationEntity.VISIT, s.startTime, s.endTime, placeId = entry.place?.placeId)
            is TripSegment -> Target(ConfirmationEntity.TRIP, s.startTime, s.endTime, mode = s.mode.name)
            else -> null
        }
    }

    /** 1日まとめて確かめるときの対象（その日の滞在・移動と、途切れなど区間ではない候補） */
    fun ofDay(quality: QualityDay): List<Target> =
        quality.segments + quality.issues.map(::of).filterNot { it.isSegment }

    /**
     * [mark] が [target] を確かめたものか
     *
     * 場所が決まる前に確かめた滞在（placeId が null）は、あとで場所が付いても同じ滞在とみなす。
     */
    fun matches(mark: ConfirmationEntity, target: Target): Boolean {
        if (mark.target != target.target || mark.mode != target.mode) return false
        if (mark.placeId != null && mark.placeId != target.placeId) return false
        val overlap = min(mark.endTime, target.end) - max(mark.startTime, target.start)
        return overlap >= 0 && overlap * 2 >= mark.endTime - mark.startTime && overlap * 2 >= target.end - target.start
    }

    fun isConfirmed(issue: QualityIssue, marks: List<ConfirmationEntity>): Boolean {
        val target = of(issue)
        return marks.any { matches(it, target) }
    }

    /** [date] をまとめて確かめたあとに、今の滞在・移動 [segments] が変わっていないか */
    fun dayState(date: LocalDate, segments: List<Target>, marks: List<ConfirmationEntity>): DayState {
        val own = marks.filter { it.localDate == date.toEpochDay() }
        if (own.none { it.target == ConfirmationEntity.DAY }) return DayState.NONE
        val kept = own.filter { it.target == ConfirmationEntity.VISIT || it.target == ConfirmationEntity.TRIP }
        // 増えた・変わった区間と、なくなった区間のどちらも見る
        val same = segments.all { s -> kept.any { matches(it, s) } } && kept.all { mark -> segments.any { matches(mark, it) } }
        return if (same) DayState.CONFIRMED else DayState.CHANGED
    }

    /**
     * [target] を確かめたときに、入れ替える古い印
     *
     * 滞在・移動は、同じ時間帯の古い判定に付けた印を残さない（1つの時間帯に2つの答えを持たない）。
     */
    fun replacedBy(target: Target, marks: List<ConfirmationEntity>): List<ConfirmationEntity> = marks.filter { mark ->
        val overlap = min(mark.endTime, target.end) - max(mark.startTime, target.start)
        when {
            !target.isSegment -> matches(mark, target)
            mark.target == ConfirmationEntity.VISIT || mark.target == ConfirmationEntity.TRIP ->
                matches(mark, target) || (overlap > 0 && overlap * 2 >= mark.endTime - mark.startTime)
            else -> false
        }
    }

    /** 保存する印 */
    fun mark(target: Target, date: LocalDate, now: Long) = ConfirmationEntity(
        target = target.target, localDate = date.toEpochDay(), startTime = target.start, endTime = target.end,
        placeId = target.placeId, mode = target.mode, createdAt = now
    )
}
