package com.harugon.trode.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

class DayRecordsTest {

    private val hour = 60 * 60 * 1000L

    private fun visit(start: Long, end: Long) =
        TimelineEntry(VisitSegment(start, end, 35.0, 139.0, 30.0, emptyList()))

    private fun trip(start: Long, end: Long, meters: Double) =
        TimelineEntry(TripSegment(start, end, MovementMode.WALKING, emptyList(), meters, 1.0, 1.0))

    private fun gap(start: Long, end: Long) = TimelineEntry(GapSegment(start, end))

    private fun record(meters: Double, recorded: Boolean = true) =
        DayRecord(LocalDate.of(2026, 12, 1), meters, recorded)

    @Test
    fun `日ごとに移動した距離を足し、記録なしの区間だけの日は記録なしにする`() {
        val d1 = LocalDate.of(2026, 12, 1)
        val d2 = d1.plusDays(1)
        val d3 = d1.plusDays(2)
        val records = DayRecords.of(
            listOf(
                d1 to listOf(visit(0, hour), trip(hour, 2 * hour, 1200.0), trip(3 * hour, 4 * hour, 800.0)),
                d2 to listOf(gap(0, 24 * hour)),
                d3 to emptyList()
            )
        )
        assertEquals(2000.0, records.getValue(d1).distanceMeters, 0.01)
        assertTrue(records.getValue(d1).recorded)
        assertFalse(records.getValue(d2).recorded)
        assertFalse(records.getValue(d3).recorded)
    }

    @Test
    fun `濃淡は2km・6km・10kmで分けた4段階。記録がなければ0`() {
        assertEquals(0, DayRecords.levelOf(null))
        assertEquals(0, DayRecords.levelOf(record(5000.0, recorded = false)))
        // 滞在だけ（移動0km）の日も、記録はあるので1段階目
        assertEquals(1, record(0.0).level)
        assertEquals(1, record(1999.0).level)
        assertEquals(2, record(2000.0).level)
        assertEquals(3, record(6000.0).level)
        assertEquals(3, record(9999.0).level)
        assertEquals(4, record(10_000.0).level)
        assertEquals(4, record(80_000.0).level)
    }

    @Test
    fun `月のマスは月曜はじまりで、前後を空けて7の倍数にそろえる`() {
        // 2026年12月1日は火曜
        val cells = DayRecords.monthCells(YearMonth.of(2026, 12))
        assertNull(cells[0])
        assertEquals(LocalDate.of(2026, 12, 1), cells[1])
        assertEquals(0, cells.size % 7)
        assertEquals(31, cells.count { it != null })
        assertEquals(LocalDate.of(2026, 12, 31), cells.last { it != null })
        // 2026年6月1日は月曜（前を空けない）
        assertEquals(LocalDate.of(2026, 6, 1), DayRecords.monthCells(YearMonth.of(2026, 6)).first())
        // 2027年2月は月曜はじまりの28日（ちょうど4週）
        assertEquals(28, DayRecords.monthCells(YearMonth.of(2027, 2)).size)
    }

    @Test
    fun `週は月曜から日曜まで`() {
        val week = DayRecords.weekOf(LocalDate.of(2026, 12, 10)) // 木曜
        assertEquals(LocalDate.of(2026, 12, 7), week.first())
        assertEquals(DayOfWeek.MONDAY, week.first().dayOfWeek)
        assertEquals(LocalDate.of(2026, 12, 13), week.last())
        assertEquals(week, DayRecords.weekOf(LocalDate.of(2026, 12, 7)))
        assertEquals(week, DayRecords.weekOf(LocalDate.of(2026, 12, 13)))
    }

    @Test
    fun `いちばん移動した日。移動のない期間は null、同じ距離なら早い日`() {
        val a = DayRecord(LocalDate.of(2026, 12, 1), 3000.0, true)
        val b = DayRecord(LocalDate.of(2026, 12, 2), 9000.0, true)
        val c = DayRecord(LocalDate.of(2026, 12, 3), 9000.0, true)
        val none = DayRecord(LocalDate.of(2026, 12, 4), 0.0, true)
        assertEquals(b, DayRecords.busiest(listOf(c, a, b, none)))
        assertNull(DayRecords.busiest(listOf(none)))
        assertNull(DayRecords.busiest(emptyList()))
    }

    @Test
    fun `マスに書く距離は10km未満は小数1けた、それ以上は整数、100m未満は書かない`() {
        assertNull(DayRecords.shortDistance(0.0))
        assertNull(DayRecords.shortDistance(99.0))
        assertEquals("0.1", DayRecords.shortDistance(100.0))
        assertEquals("2.4", DayRecords.shortDistance(2440.0))
        assertEquals("12", DayRecords.shortDistance(12_400.0))
        assertEquals("13", DayRecords.shortDistance(12_600.0))
    }
}
