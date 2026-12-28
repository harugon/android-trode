package com.harugon.trode.timeline

import com.harugon.trode.timeline.VisitEdits.RetimeProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** 滞在の編集（時刻・分割・結合）が、画面に出したとおりの修正になること */
class VisitEditsTest {
    private val zone = ZoneId.of("Asia/Tokyo")
    private val date = LocalDate.of(2026, 10, 3)
    private val minute = 60_000L

    private fun at(hour: Int, minute: Int = 0, second: Int = 0) =
        LocalDateTime.of(date.year, date.month, date.dayOfMonth, hour, minute, second).atZone(zone).toInstant().toEpochMilli()

    private val day = TimelineDay.of(date, zone).let { TimeRange(it.start, it.end) }

    @Test
    fun `10時20分から11時45分の滞在を10時30分から11時50分にすると、85分が80分になる`() {
        val span = VisitSpan(at(10, 20), at(11, 45), 1)
        assertEquals(85, span.durationMs / minute)
        assertNull(VisitEdits.retimeProblem(span, at(10, 30), at(11, 50), day))
        val edit = VisitEdits.retime(span, at(10, 30), at(11, 50))!!
        val saved = edit.corrections.single()
        assertEquals(80, (saved.endTime - saved.startTime) / minute)
        assertEquals(1L, saved.placeId)
        // 前の時刻から新しい時刻までの、変わる範囲をすべて覆う
        assertEquals(TimeRange(at(10, 20), at(11, 50)), edit.range)
    }

    @Test
    fun `時刻が変わらなければ編集を作らない`() {
        val span = VisitSpan(at(10, 20, 13), at(11, 45, 7), 1)
        assertNull(VisitEdits.retime(span, span.start, span.end))
        // 時・分が同じなら、秒以下も元のまま
        assertEquals(span.start, VisitEdits.withClock(span.start, 10, 20, zone, day))
        assertEquals(at(10, 21), VisitEdits.withClock(span.start, 10, 21, zone, day))
    }

    @Test
    fun `範囲に収まらない時刻は、切り詰めずにわけを返す`() {
        val span = VisitSpan(at(10, 20), at(11, 45), 1)
        val allowed = VisitEdits.retimeRange(day, now = at(12))
        assertEquals(TimeRange(day.start, at(12)), allowed)
        assertEquals(RetimeProblem.AFTER_RANGE, VisitEdits.retimeProblem(span, span.start, at(12, 1), allowed))
        assertEquals(RetimeProblem.BEFORE_RANGE, VisitEdits.retimeProblem(span, day.start - minute, span.end, allowed))
        assertEquals(RetimeProblem.TOO_SHORT, VisitEdits.retimeProblem(span, at(11, 45), span.end, allowed))
        assertNull("ちょうど1分は直せる", VisitEdits.retimeProblem(span, at(11, 44), span.end, allowed))
    }

    @Test
    fun `進行中の滞在は到着だけ直し、出発は開いたままにする`() {
        val span = VisitSpan(at(10, 20), at(11, 45), 1, ongoing = true)
        val saved = VisitEdits.retime(span, at(10, 30), at(11, 0))!!.corrections.single()
        assertEquals(at(11, 45), saved.endTime)
        assertTrue(saved.openEnd)
        assertNull(VisitEdits.retime(span, span.start, at(11, 0)))
        // 分けると、後半が続く
        val (first, second) = VisitEdits.split(span, at(11)).corrections
        assertEquals(listOf(false, true), listOf(first.openEnd, second.openEnd))
    }

    @Test
    fun `10時20分から12時45分の滞在を11時30分で分けると、70分と75分になる`() {
        val span = VisitSpan(at(10, 20), at(12, 45), 1)
        val edit = VisitEdits.split(span, at(11, 30))
        val lengths = edit.corrections.map { (it.endTime - it.startTime) / minute }
        assertEquals(listOf(70L, 75L), lengths)
        assertEquals(145, lengths.sum())
        assertEquals("後半の場所は決めない", listOf(1L, null), edit.corrections.map { it.placeId })
        assertEquals(TimeRange(span.start, span.end), edit.range)
    }

    @Test
    fun `前後のどちらかが1分に満たなければ分けられず、初めの時刻は分の始まりにそろう`() {
        assertNull(VisitEdits.splitRange(VisitSpan(at(10), at(10, 1, 59), 1)))
        assertEquals(TimeRange(at(10, 1), at(10, 1)), VisitEdits.splitRange(VisitSpan(at(10), at(10, 2), 1)))
        assertEquals(at(11, 32), VisitEdits.splitDefault(VisitSpan(at(10, 20, 30), at(12, 45), 1)))
        // 分の始まりにそろえると1分を割るときは、置ける範囲のいちばん近いところにする
        val short = VisitSpan(at(10, 0, 50), at(10, 2, 55), 1)
        assertEquals(at(10, 1, 50), VisitEdits.splitDefault(short))
    }

    @Test
    fun `間に10分の徒歩がある2つの滞在を結合すると、10時から12時30分の150分になる`() {
        val library = VisitSpan(at(10), at(11), 1)
        val cafe = VisitSpan(at(11, 10), at(12, 30), 2)
        assertEquals("初めは長い方を残す", cafe, VisitEdits.longer(library, cafe))
        assertEquals("同じ長さなら先の滞在", library, VisitEdits.longer(library, VisitSpan(at(11, 10), at(12, 10), 2)))
        val saved = VisitEdits.join(library, cafe, library.placeId).corrections.single()
        assertEquals(150, (saved.endTime - saved.startTime) / minute)
        assertEquals("選んだ方の場所が残る", 1L, saved.placeId)
    }

    @Test
    fun `別のタイムゾーンで保存した日は、範囲に入る日付の時刻を選ぶ`() {
        // 今のタイムゾーンでは 10月3日 16:00〜10月4日 16:00 にあたる日
        val allowed = TimeRange(at(16), at(16) + 24 * 60 * minute - 1)
        val base = at(23, 30)
        assertEquals(at(1) + 24 * 60 * minute, VisitEdits.withClock(base, 1, 0, zone, allowed))
        assertEquals(at(17), VisitEdits.withClock(base, 17, 0, zone, allowed))
        assertNotNull(VisitEdits.retimeProblem(VisitSpan(base, base + 60 * minute, 1), at(15), base + 60 * minute, allowed))
    }

    @Test
    fun `移動の一部にする修正は場所を持たず、手で直した滞在では前後の区間までまとめる`() {
        val span = VisitSpan(at(10, 20), at(10, 35), 1)
        val edit = VisitEdits.toTrip(span)
        assertEquals(TimeRange(span.start, span.end), edit.range)
        val saved = edit.corrections.single()
        assertTrue(saved.asTrip && !saved.openEnd)
        assertNull("場所の選び方の学習に使わない", saved.placeId)
        assertEquals(span.start to span.end, saved.startTime to saved.endTime)

        val wide = VisitEdits.toTrip(span, TimeRange(at(10), at(11)))
        assertEquals(TimeRange(at(10), at(11)), wide.range)
        assertEquals(at(10) to at(11), wide.corrections.single().let { it.startTime to it.endTime })
    }
}
