package com.harugon.trode.timeline

import com.harugon.trode.data.local.VisitCorrectionEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** 直す滞在の範囲と場所（[placeId] が null なら、位置から場所を当てはめる） */
data class VisitSpan(val start: Long, val end: Long, val placeId: Long?, val ongoing: Boolean = false) {
    val durationMs: Long get() = end - start
}

/**
 * 滞在の1回の編集（TimelineRepository.correctVisits に渡すもの）
 *
 * @property range 直す範囲（この中にある前の修正は置き換わる）
 */
data class VisitEdit(val range: TimeRange, val corrections: List<VisitCorrectionEntity>)

/**
 * 滞在の編集（時刻・分割・結合・移動の一部にする）を、修正の範囲に直す純粋な計算
 *
 * 編集画面の見通しと保存で同じものを使い、画面に出した結果と保存した結果がずれないようにする。
 * 範囲に収まらない時刻は、黙って切り詰めずに [RetimeProblem] として画面に返す。
 */
object VisitEdits {

    /** 直した滞在の最短の長さ */
    const val MIN_VISIT_MS = 60_000L

    enum class RetimeProblem {
        /** 出発が到着の1分後より早い */
        TOO_SHORT,

        /** 到着が、直せる範囲より前 */
        BEFORE_RANGE,

        /** 出発が、直せる範囲（その日の終わりか今）より後 */
        AFTER_RANGE
    }

    /** 到着・出発を置ける範囲（表示中の日の中で、今まで） */
    fun retimeRange(day: TimeRange, now: Long): TimeRange = TimeRange(day.start, max(day.start, min(day.end, now)))

    /** [start]〜[end] に直せないわけ（直せるなら null。動かしていない端は確かめない） */
    fun retimeProblem(span: VisitSpan, start: Long, end: Long, allowed: TimeRange): RetimeProblem? = when {
        start != span.start && start < allowed.start -> RetimeProblem.BEFORE_RANGE
        end != span.end && end > allowed.end -> RetimeProblem.AFTER_RANGE
        end - start < MIN_VISIT_MS -> RetimeProblem.TOO_SHORT
        else -> null
    }

    /** 到着・出発を直す（変わらなければ null。場所はいまのまま、進行中の滞在の出発は動かさない） */
    fun retime(span: VisitSpan, start: Long, end: Long): VisitEdit? {
        val newEnd = if (span.ongoing) span.end else end
        if (start == span.start && newEnd == span.end) return null
        return VisitEdit(
            TimeRange(min(start, span.start), max(newEnd, span.end)),
            listOf(correction(start, newEnd, span.placeId, span.ongoing))
        )
    }

    /** 分ける時刻を置ける範囲（前半・後半がそれぞれ1分以上。分けられなければ null） */
    fun splitRange(span: VisitSpan): TimeRange? =
        TimeRange(span.start + MIN_VISIT_MS, span.end - MIN_VISIT_MS).takeIf { it.start <= it.end }

    /** 初めに選んでおく分ける時刻（真ん中。画面に出る時刻と境目が一致するよう、分の始まりにそろえる） */
    fun splitDefault(span: VisitSpan): Long? = splitRange(span)?.let { range ->
        val middle = (span.start + span.end) / 2
        (middle - Math.floorMod(middle, MIN_VISIT_MS)).coerceIn(range.start, range.end)
    }

    /** [at] で2つに分ける（前半はいまの場所のまま、後半は位置から場所を当てはめ直す） */
    fun split(span: VisitSpan, at: Long): VisitEdit = VisitEdit(
        TimeRange(span.start, span.end),
        listOf(correction(span.start, at, span.placeId), correction(at, span.end, null, span.ongoing))
    )

    /** 残す場所を選ばなかったときに残る滞在（長い方。同じ長さなら先の滞在） */
    fun longer(first: VisitSpan, second: VisitSpan): VisitSpan = if (first.durationMs >= second.durationMs) first else second

    /** 2つの滞在（[first] が古い方）を、間の移動・記録なしも含めて1つにする */
    fun join(first: VisitSpan, second: VisitSpan, placeId: Long?): VisitEdit = VisitEdit(
        TimeRange(first.start, second.end),
        listOf(correction(first.start, second.end, placeId, second.ongoing))
    )

    /**
     * 滞在をやめて、前後の移動の一部にする（[around] は、いっしょに移動とする範囲）
     *
     * 手で直した滞在では、時刻を縮めたときのはみ出した分が前後の移動に入っている。滞在だけを移動にすると、
     * その分が元の滞在として戻ってしまうので、[around] に前後の移動までを渡して、まとめて移動とする。
     */
    fun toTrip(span: VisitSpan, around: TimeRange = TimeRange(span.start, span.end)): VisitEdit {
        val range = TimeRange(min(around.start, span.start), max(around.end, span.end))
        return VisitEdit(range, listOf(VisitCorrectionEntity(startTime = range.start, endTime = range.end, asTrip = true, createdAt = 0)))
    }

    /**
     * [base] の時・分を [hour]:[minute] にした時刻
     *
     * 時・分が元のままなら、元の時刻（秒以下）を保つ。別のタイムゾーンで保存した日は、範囲が今の日付で2日にまたがることがあるので、
     * 前後の日も含めて [allowed] に入るものを選ぶ（どれも入らなければ、いちばん近い日のものを返し、範囲外として扱う）。
     */
    fun withClock(base: Long, hour: Int, minute: Int, zone: ZoneId, allowed: TimeRange): Long {
        val zoned = Instant.ofEpochMilli(base).atZone(zone)
        if (zoned.hour == hour && zoned.minute == minute) return base
        val sameDay = zoned.withHour(hour).withMinute(minute).withSecond(0).withNano(0)
        val times = listOf(sameDay, sameDay.minusDays(1), sameDay.plusDays(1)).map { it.toInstant().toEpochMilli() }
        return times.filter { it in allowed.start..allowed.end }.minByOrNull { abs(it - base) } ?: times.first()
    }

    private fun correction(start: Long, end: Long, placeId: Long?, openEnd: Boolean = false) =
        VisitCorrectionEntity(startTime = start, endTime = end, placeId = placeId, openEnd = openEnd, createdAt = 0)
}

/**
 * 滞在の編集を、保存せずに当ててみる（TimelineRepository.visitPreviewer が作る）
 *
 * 修正を重ねる前の判定 [base] と、今ある修正 [existing] を持っておき、編集のたびに保存と同じ手順
 * （EditHistory.trimOutside → VisitCorrections.apply → 場所の当てはめ）で1日を組み立て直す。DB には何も書かない。
 */
class VisitPreviewer internal constructor(
    private val base: List<TimelineSegment>,
    private val existing: List<VisitCorrectionEntity>,
    private val day: TimeRange,
    private val finish: suspend (List<TimelineSegment>, List<VisitCorrectionEntity>) -> List<TimelineEntry>
) {
    suspend fun preview(edit: VisitEdit): List<TimelineEntry> = withContext(Dispatchers.Default) {
        val (removed, kept) = EditHistory.trimOutside(existing, edit.range)
        val corrections = existing - removed.toSet() + kept + edit.corrections
        finish(VisitCorrections.apply(base, corrections, day.start, day.end), corrections)
    }
}
