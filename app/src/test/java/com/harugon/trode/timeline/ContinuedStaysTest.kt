package com.harugon.trode.timeline

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** 日付の変わり目で切った滞在を、前後の日の訪問とつなげる */
class ContinuedStaysTest {

    private val zone = ZoneId.of("Asia/Tokyo")
    private val day = TimelineDay.of(LocalDate.of(2026, 12, 22), zone)

    private fun at(d: Int, h: Int, min: Int = 0) =
        LocalDateTime.of(2026, 12, d, h, min).atZone(zone).toInstant().toEpochMilli()

    private fun visit(start: Long, end: Long, placeId: Long = 1) =
        VisitEntity(placeId = placeId, startTime = start, endTime = end, latitude = 35.0, longitude = 139.0)

    private fun entry(start: Long, end: Long, placeId: Long? = 1) = TimelineEntry(
        VisitSegment(start, end, 35.0, 139.0, 30.0, emptyList()),
        placeId?.let { PlaceEntity(placeId = it, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, createdAt = 0, updatedAt = 0) }
    )

    private fun continued(entry: TimelineEntry, visits: List<VisitEntity>, known: Boolean = true) = runBlocking {
        ContinuedStays.of(ContinuedStays.edges(day, listOf(entry)).single(), day, visits) { known }
    }

    @Test
    fun `日の端に接した、場所の決まった滞在だけを調べる`() {
        val edges = ContinuedStays.edges(
            day,
            listOf(
                entry(day.start, at(22, 7)),
                entry(at(22, 9), at(22, 18)),
                entry(at(22, 19, 55), day.end),
                entry(at(22, 19, 55), day.end, placeId = null)
            )
        )
        assertEquals(
            listOf(ContinuedStays.Edge(1, day.start, true, null), ContinuedStays.Edge(1, at(22, 19, 55), false, day.end)),
            edges
        )
    }

    @Test
    fun `夜の滞在は翌日の朝まで、朝の滞在は前日の夜からつながる`() {
        val visits = listOf(
            visit(at(21, 20), day.start - 1), visit(day.start, at(22, 7)),
            visit(at(22, 19, 55), day.end), visit(day.end + 1, at(23, 7, 30))
        )
        assertEquals(ContinuedStay(to = at(23, 7, 30)), continued(entry(at(22, 19, 55), day.end), visits))
        assertEquals(ContinuedStay(from = at(21, 20)), continued(entry(day.start, at(22, 7)), visits))
    }

    @Test
    fun `一日中いた日は、何日も前後につながる`() {
        val visits = listOf(
            visit(at(20, 18), at(21, 0) - 1), visit(at(21, 0), day.start - 1), visit(day.start, day.end), visit(day.end + 1, at(23, 9))
        )
        assertEquals(ContinuedStay(from = at(20, 18), to = at(23, 9)), continued(entry(day.start, day.end), visits))
    }

    @Test
    fun `隣の日に同じ場所の訪問が続いていなければ、続きとはしない`() {
        val night = entry(at(22, 19, 55), day.end)
        assertNull(continued(night, emptyList()))
        assertNull("別の場所", continued(night, listOf(visit(day.end + 1, at(23, 7), placeId = 2))))
        assertNull("0時に出て、朝に戻った", continued(night, listOf(visit(at(23, 5), at(23, 7)))))
    }

    @Test
    fun `続きの終わりが決まっていなければ、そう伝える`() {
        val stay = continued(entry(at(22, 19, 55), day.end), listOf(visit(day.end + 1, at(23, 9, 32))), known = false)
        assertEquals(false, stay!!.isEndKnown)
        // 前の日からの続きだけなら、終わりはこの日の中にある
        assertTrue(continued(entry(day.start, at(22, 7)), listOf(visit(at(21, 20), day.start - 1)), known = false)!!.isEndKnown)
    }
}
