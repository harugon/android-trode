package com.harugon.trode.timeline

import com.harugon.trode.data.local.PlaceEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class WeekPatternsTest {

    private val zone = ZoneId.of("Asia/Tokyo")
    private val home = PlaceEntity(placeId = 1, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, category = PlaceEntity.CATEGORY_HOME, createdAt = 0, updatedAt = 0)
    private val work = home.copy(placeId = 2, category = PlaceEntity.CATEGORY_WORK)
    private val park = home.copy(placeId = 3, category = PlaceEntity.CATEGORY_NONE, name = "公園")
    private val minute = 60 * 1000L
    private val hour = 60 * minute

    /** [date] の [h] 時（東京） */
    private fun at(date: LocalDate, h: Int, m: Int = 0): Long =
        date.atTime(h, m).atZone(zone).toInstant().toEpochMilli()

    private fun visit(start: Long, end: Long, place: PlaceEntity?) =
        TimelineEntry(VisitSegment(start, end, 35.0, 139.0, 30.0, emptyList()), place)

    private fun trip(start: Long, end: Long) =
        TimelineEntry(TripSegment(start, end, MovementMode.WALKING, emptyList(), 1000.0, 1.0, 1.0))

    private fun gap(start: Long, end: Long) = TimelineEntry(GapSegment(start, end))

    /** 平日: 0〜8時 自宅、8時台 移動、9〜18時 職場、18時台 移動、19〜24時 自宅 */
    private fun weekday(date: LocalDate) = listOf(
        visit(at(date, 0), at(date, 8), home),
        trip(at(date, 8), at(date, 9)),
        visit(at(date, 9), at(date, 18), work),
        trip(at(date, 18), at(date, 19)),
        visit(at(date, 19), at(date.plusDays(1), 0), home)
    )

    /** 土曜: 11〜17時 公園、ほかは自宅 */
    private fun saturday(date: LocalDate) = listOf(
        visit(at(date, 0), at(date, 10), home),
        trip(at(date, 10), at(date, 11)),
        visit(at(date, 11), at(date, 17), park),
        trip(at(date, 17), at(date, 18)),
        visit(at(date, 18), at(date.plusDays(1), 0), home)
    )

    private val monday = LocalDate.of(2026, 11, 2)

    private fun week(): List<TimelineEntry> =
        (0L..4L).flatMap { weekday(monday.plusDays(it)) } + saturday(monday.plusDays(5))

    @Test
    fun `曜日と時刻のマスに、いちばん長かったものを入れる`() {
        val p = WeekPatterns.of(week(), zone)
        assertEquals(WeekActivity.HOME, p.cells[0][3])
        assertEquals(WeekActivity.MOVE, p.cells[0][8])
        assertEquals(WeekActivity.WORK, p.cells[0][9])
        assertEquals(WeekActivity.WORK, p.cells[4][17])
        assertEquals(WeekActivity.OTHER, p.cells[5][13])
        assertNull("記録のない日曜は空", p.cells[6][12])
        assertTrue(p.hasData)
    }

    @Test
    fun `傾向の一言は、平日の職場の時間帯と週末の外出`() {
        assertEquals("平日は 9〜18時 職場、土曜の昼は外出が多い", WeekPatterns.of(week(), zone).summary)
    }

    @Test
    fun `曜日ごとの読み上げの文は、自宅以外の続きを並べる`() {
        val p = WeekPatterns.of(week(), zone)
        assertEquals("月曜: 移動 8時、職場 9〜18時、移動 18時", p.dayDescriptions[0])
        assertEquals("土曜: 移動 10時、ほかの滞在 11〜17時、移動 17時", p.dayDescriptions[5])
        assertEquals("日曜: 記録なし", p.dayDescriptions[6])
    }

    @Test
    fun `1時間の中で長い方を選び、15分に満たないマスと記録なしは数えない`() {
        val d = monday
        val entries = listOf(
            visit(at(d, 9), at(d, 9, 40), work),
            trip(at(d, 9, 40), at(d, 10)),
            gap(at(d, 10), at(d, 12)),
            trip(at(d, 12), at(d, 12, 10))
        )
        val p = WeekPatterns.of(entries, zone)
        assertEquals(WeekActivity.WORK, p.cells[0][9])
        assertNull("記録なしだけのマス", p.cells[0][11])
        assertNull("10分だけのマス", p.cells[0][12])
    }

    @Test
    fun `0時をまたぐ滞在は、それぞれの曜日のマスに入る`() {
        val sunday = monday.minusDays(1)
        val p = WeekPatterns.of(listOf(visit(at(sunday, 22), at(monday, 2), park)), zone)
        assertEquals(WeekActivity.OTHER, p.cells[6][23])
        assertEquals(WeekActivity.OTHER, p.cells[0][1])
    }

    @Test
    fun `はっきりした傾向がなければ一言を出さない`() {
        val p = WeekPatterns.of(listOf(visit(at(monday, 0), at(monday.plusDays(1), 0), home)), zone)
        assertNull(p.summary)
        assertEquals("月曜: 自宅", p.dayDescriptions[0])
        assertFalse(WeekPatterns.of(emptyList(), zone).hasData)
    }

    @Test
    fun `期間の集計でタイムゾーンを渡したときだけ作る`() {
        val days = listOf(monday to weekday(monday))
        assertNull(PeriodStats.summarize(StatsPeriod.MONTH, days).week)
        assertEquals(WeekActivity.WORK, PeriodStats.summarize(StatsPeriod.MONTH, days, zone).week?.cells?.get(0)?.get(10))
    }
}
