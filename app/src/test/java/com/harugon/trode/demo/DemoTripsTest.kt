package com.harugon.trode.demo

import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.PlaceFeedback
import com.harugon.trode.timeline.TimelineEngine
import com.harugon.trode.timeline.TimelineSegment
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VisitSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/** ストアのスクリーンショットの見本が、判定を変えても、写したい形のタイムラインになることを確かめる */
class DemoTripsTest {

    private val records = DemoTrips.build()

    private fun day(date: LocalDate): List<TimelineSegment> {
        val start = DemoTrips.millis(date, LocalTime.MIDNIGHT)
        val end = DemoTrips.millis(date.plusDays(1), LocalTime.MIDNIGHT)
        return TimelineEngine.build(
            records.locations.filter { it.fixTime in start until end },
            records.activities.filter { it.detectedAt in start until end },
            start, end, Long.MAX_VALUE / 2
        )
    }

    private fun shape(date: LocalDate) = day(date).mapNotNull {
        when (it) {
            is VisitSegment -> "滞在"
            is TripSegment -> if (it.mode == MovementMode.VEHICLE) "車" else if (it.mode == MovementMode.WALKING) "徒歩" else it.mode.name
            else -> null
        }
    }

    @Test
    fun 名古屋の日は_車で着いて3か所を歩いて回り_車で帰る() {
        assertEquals(listOf("車", "徒歩", "滞在", "徒歩", "滞在", "徒歩", "滞在", "徒歩", "車"), shape(DemoTrips.CITY_DAY))
    }

    @Test
    fun 高速道路の日は_1つの車の移動になる() {
        assertEquals(listOf("車"), shape(DemoTrips.HIGHWAY_DAY))
    }

    @Test
    fun 三河の日は_2か所に立ち寄る() {
        assertEquals(listOf("車", "滞在", "車", "滞在"), shape(DemoTrips.MIKAWA_DAY))
    }

    @Test
    fun 滞在には_付けた名前の場所が当てはまる() {
        val feedback = PlaceFeedback(records.stays, emptyList(), emptyList())
        val names = day(DemoTrips.CITY_DAY).filterIsInstance<VisitSegment>().map { visit ->
            records.places.single { it.placeId == feedback.confirmedPlace(visit.startTime, visit.endTime) }.name
        }
        assertEquals(listOf("名駅でランチ", "名古屋駅", "名古屋駅前"), names)
    }

    @Test
    fun 速度は制限を大きく超えない() {
        assertTrue(records.locations.maxOf { it.speed!! } * 3.6 < 100)
    }

    @Test
    fun 何度作っても同じ() {
        assertEquals(records.locations, DemoTrips.build().locations)
    }

    @Test
    fun 英語の見本は_名前だけが違い_日本語が残らない() {
        val english = DemoTrips.build(inEnglish = true)
        assertEquals(records.locations, english.locations)
        val names = english.places.flatMap { listOf(it.name, it.address, it.addressShort) } + english.routes.map { it.names }
        assertEquals(emptyList<String?>(), names.filter { it == null || it.any { c -> c.code > 0x7f } })
    }
}
