package com.harugon.trode.timeline

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

class PlaceHistoriesTest {

    private val zone = ZoneId.of("Asia/Tokyo")
    private val place = PlaceEntity(placeId = 1, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, createdAt = 0, updatedAt = 0)

    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int = 0) =
        LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

    private fun visit(start: Long, end: Long) = VisitEntity(placeId = 1, startTime = start, endTime = end, latitude = 35.0, longitude = 139.0)

    @Test
    fun `0時で切った訪問は1回と数え、回数・合計・最初と最後を出す`() {
        val visits = listOf(
            visit(at(2026, 9, 1, 20), at(2026, 9, 1, 23, 59) + 59_999), // 0時で切った前半
            visit(at(2026, 9, 2, 0), at(2026, 9, 2, 7)),                // 後半
            visit(at(2026, 10, 5, 12), at(2026, 10, 5, 13))
        )
        val h = PlaceHistories.of(place, visits, now = at(2026, 10, 22, 12), zone = zone)

        assertEquals(2, h.visitCount)
        assertEquals(12 * 60 * 60 * 1000L, h.totalDurationMs)
        assertEquals(at(2026, 9, 1, 20), h.firstVisitAt)
        assertEquals(at(2026, 10, 5, 13), h.lastVisitAt)
        assertEquals("新しい順", at(2026, 10, 5, 12), h.visits.first().startTime)
    }

    @Test
    fun `月ごとの訪問は直近12か月を古い順に出す`() {
        val h = PlaceHistories.of(place, listOf(visit(at(2026, 10, 5, 12), at(2026, 10, 5, 13))), now = at(2026, 10, 22, 12), zone = zone)

        assertEquals(12, h.monthly.size)
        assertEquals(YearMonth.of(2025, 11), h.monthly.first().first)
        assertEquals(YearMonth.of(2026, 10) to 1, h.monthly.last())
    }

    @Test
    fun `曜日と来た時間帯は、つなげた訪問の始まりで数え、平均の滞在は合計を回数で割る`() {
        val visits = listOf(
            // 土曜の夜に来て、0時で切れて日曜の朝まで（つなげて1回。土曜・夜と数える）
            visit(at(2026, 10, 3, 21), at(2026, 10, 3, 23, 59) + 59_999),
            visit(at(2026, 10, 4, 0), at(2026, 10, 4, 7)),
            // 月曜の朝
            visit(at(2026, 10, 5, 8), at(2026, 10, 5, 9)),
            // 土曜の昼
            visit(at(2026, 10, 10, 12), at(2026, 10, 10, 13)),
            // 水曜の深夜
            visit(at(2026, 10, 7, 2), at(2026, 10, 7, 3))
        )
        val h = PlaceHistories.of(place, visits, now = at(2026, 10, 22, 12), zone = zone)

        assertEquals(listOf(1, 0, 1, 0, 0, 2, 0), h.byWeekday)
        assertEquals(
            listOf(ArrivalBand.MORNING to 1, ArrivalBand.DAYTIME to 1, ArrivalBand.EVENING to 0, ArrivalBand.NIGHT to 1, ArrivalBand.LATE_NIGHT to 1),
            h.byArrival
        )
        assertEquals(4, h.visitCount)
        assertEquals(h.totalDurationMs / 4, h.averageDurationMs)
    }

    @Test
    fun `時間帯は0時から23時のどれかに必ず入り、境目の時は後ろの時間帯に入る`() {
        (0..23).forEach { ArrivalBand.of(it) }
        assertEquals(ArrivalBand.LATE_NIGHT, ArrivalBand.of(4))
        assertEquals(ArrivalBand.MORNING, ArrivalBand.of(5))
        assertEquals(ArrivalBand.DAYTIME, ArrivalBand.of(10))
        assertEquals(ArrivalBand.EVENING, ArrivalBand.of(15))
        assertEquals(ArrivalBand.NIGHT, ArrivalBand.of(19))
        assertEquals("5〜10時", ArrivalBand.MORNING.rangeLabel)
        assertEquals("19〜24時", ArrivalBand.NIGHT.rangeLabel)
    }

    @Test
    fun `訪問がなければ平均は0で、曜日・時間帯はすべて0`() {
        val h = PlaceHistories.of(place, emptyList(), now = at(2026, 10, 22, 12), zone = zone)
        assertEquals(0L, h.averageDurationMs)
        assertEquals(List(7) { 0 }, h.byWeekday)
        assertEquals(0, h.byArrival.sumOf { it.second })
    }
}
