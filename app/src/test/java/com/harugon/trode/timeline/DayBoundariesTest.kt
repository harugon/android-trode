package com.harugon.trode.timeline

import com.harugon.trode.data.local.TimelineDayEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * 日の区切りを保存した日に合わせる（DayBoundaries）
 *
 * タイムゾーンが変わっても、確定した日を作り直さず、確定した日どうしが重ならず、すき間もできないことを確かめる。
 */
class DayBoundariesTest {

    private val tokyo = ZoneId.of("Asia/Tokyo")
    private val london = ZoneOffset.UTC
    private val date = LocalDate.of(2026, 10, 1)
    private val hour = 60 * 60 * 1000L

    /** [day] の区切りで、[zone] で保存した日 */
    private fun saved(day: TimelineDay, zone: ZoneId, stale: Boolean = false, keepParams: Boolean = false) = TimelineDayEntity(
        dayStart = day.start,
        dayEnd = day.end,
        localDate = day.date.toEpochDay(),
        zoneId = zone.id,
        builtAt = 0,
        stayMinDurationMs = 10 * 60 * 1000L,
        maxAccuracyM = 30f,
        smoothing = false,
        stale = stale,
        keepParams = keepParams,
        engineVersion = TimelineEngine.VERSION
    )

    @Test
    fun `タイムゾーンが変わらなければ、今の区切りのまま`() {
        val base = TimelineDay.of(date, tokyo)
        val neighbors = listOf(saved(TimelineDay.of(date.minusDays(1), tokyo), tokyo), saved(TimelineDay.of(date.plusDays(1), tokyo), tokyo))

        val resolved = DayBoundaries.resolve(base, neighbors)

        assertEquals(base, resolved.day)
        assertNull(resolved.saved)
        assertFalse(resolved.usable)
    }

    @Test
    fun `まとめて日付に直すときも、保存した日の区切りで決める`() {
        val index = DayIndex(listOf(saved(TimelineDay.of(date, tokyo), tokyo)), london)
        val own = TimelineDay.of(date, tokyo)
        assertEquals("保存した日の始まり（ロンドンでは前の日の15時）", date, index.dateOf(own.start))
        assertEquals(date, index.dateOf(own.end))
        assertEquals("保存した日の直前は前の日", date.minusDays(1), index.dateOf(own.start - 1))
        assertEquals("すき間は、次の日に入れる", date.plusDays(1), index.dateOf(own.end + 1))
        assertEquals("離れた日は、今のタイムゾーンのまま", date.minusDays(10), index.dateOf(TimelineDay.of(date.minusDays(10), london).start))
        assertEquals(own, index.resolve(date).day)
        assertEquals(own.end + 1, index.resolve(date.plusDays(1)).day.start)
    }

    @Test
    fun `保存した日は、別のタイムゾーンから見ても保存したときの区切りで使う`() {
        val own = saved(TimelineDay.of(date, tokyo), tokyo)

        val resolved = DayBoundaries.resolve(TimelineDay.of(date, london), listOf(own))

        assertEquals(own.dayStart, resolved.day.start)
        assertEquals(own.dayEnd, resolved.day.end)
        assertSame(own, resolved.saved)
        assertTrue(resolved.usable)
        assertEquals("保存した日を作ったときの設定", TimelineSnapshot.paramsOf(own), resolved.fixedParams)
    }

    @Test
    fun `東へ移ったら、保存した前の日の終わりから始める（重ならない）`() {
        // ロンドンで保存した前の日は、東京の0時より9時間遅く終わる
        val previous = saved(TimelineDay.of(date.minusDays(1), london), london)
        val base = TimelineDay.of(date, tokyo)
        assertTrue(base.start < previous.dayEnd)

        val resolved = DayBoundaries.resolve(base, listOf(previous))

        assertEquals(previous.dayEnd + 1, resolved.day.start)
        assertEquals(base.end, resolved.day.end)
        assertEquals("その日は短くなる", 15 * hour, resolved.day.end - resolved.day.start + 1)
    }

    @Test
    fun `西へ移ったら、保存した前の日の終わりから始める（すき間を作らない）`() {
        val previous = saved(TimelineDay.of(date.minusDays(1), tokyo), tokyo)
        val base = TimelineDay.of(date, london)
        assertTrue(base.start > previous.dayEnd + 1)

        val resolved = DayBoundaries.resolve(base, listOf(previous))

        assertEquals(previous.dayEnd + 1, resolved.day.start)
        assertEquals("その日は長くなる", 33 * hour, resolved.day.end - resolved.day.start + 1)
    }

    @Test
    fun `次の日が保存してあれば、その始まりの前で終える`() {
        val next = saved(TimelineDay.of(date.plusDays(1), tokyo), tokyo)

        val resolved = DayBoundaries.resolve(TimelineDay.of(date, london), listOf(next))

        assertEquals(next.dayStart - 1, resolved.day.end)
    }

    @Test
    fun `保存した日は、西へ移っても伸ばさない（続きの時間は次の日に入る）`() {
        val own = saved(TimelineDay.of(date, tokyo), tokyo)
        val base = TimelineDay.of(date, london)
        assertTrue(base.end > own.dayEnd)

        val resolved = DayBoundaries.resolve(base, listOf(own))
        assertEquals(own.dayEnd, resolved.day.end)
        assertTrue(resolved.usable)

        // 次の日は、保存した日の終わりから始まる（すき間も重なりもない）
        val next = DayBoundaries.resolve(TimelineDay.of(date.plusDays(1), london), listOf(own))
        assertEquals(own.dayEnd + 1, next.day.start)
        assertEquals(TimelineDay.of(date.plusDays(1), london).end, next.day.end)
    }

    @Test
    fun `どの日から先に決めても、区切りは同じ`() {
        // 東京で保存した日と、ロンドンでまだ保存していない次の日・その次の日
        val own = saved(TimelineDay.of(date, tokyo), tokyo)
        val next = DayBoundaries.resolve(TimelineDay.of(date.plusDays(1), london), listOf(own)).day
        // 次の日を保存したあとでも、保存した日の区切りは変わらない
        val savedNext = saved(next, london)
        assertEquals(own.dayEnd, DayBoundaries.resolve(TimelineDay.of(date, london), listOf(own, savedNext)).day.end)
        val afterNext = DayBoundaries.resolve(TimelineDay.of(date.plusDays(2), london), listOf(savedNext)).day
        assertEquals(savedNext.dayEnd + 1, afterNext.start)
    }

    @Test
    fun `作り直し待ちの日は、保存したときの区切りで、keepParams に従った設定で計算する`() {
        val day = TimelineDay.of(date, tokyo)

        val keep = DayBoundaries.resolve(TimelineDay.of(date, london), listOf(saved(day, tokyo, stale = true, keepParams = true)))
        assertEquals(day.start, keep.day.start)
        assertFalse(keep.usable)
        assertEquals(10 * 60 * 1000L, keep.fixedParams!!.stayMinDurationMs)

        val current = DayBoundaries.resolve(TimelineDay.of(date, london), listOf(saved(day, tokyo, stale = true)))
        assertNull("「過去の日にも適用」は今の設定で作り直す", current.fixedParams)
    }

    @Test
    fun `隣の日の境目が離れすぎているときは、合わせずに今の区切りを使う`() {
        // 何日も前の区切りで保存した「前の日」（壊れたデータなど）
        val far = saved(TimelineDay.of(date.minusDays(5), tokyo), tokyo).copy(localDate = date.minusDays(1).toEpochDay())
        val base = TimelineDay.of(date, tokyo)

        assertEquals(base, DayBoundaries.resolve(base, listOf(far)).day)
    }

    @Test
    fun `合わせると短くなりすぎるときは、今の区切りを使う`() {
        val base = TimelineDay.of(date, tokyo)
        val previous = saved(TimelineDay(date.minusDays(1), base.start - 24 * hour, base.start + 23 * hour), tokyo)
        val next = saved(TimelineDay(date.plusDays(1), base.start + 23 * hour + 30 * 60 * 1000L, base.end + 24 * hour), tokyo)

        assertEquals(base, DayBoundaries.resolve(base, listOf(previous, next)).day)
    }
}
