package com.harugon.trode.timeline

import com.harugon.trode.data.local.PlaceEntity
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class PeriodStatsTest {

    private val home = PlaceEntity(placeId = 1, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = "家", createdAt = 0, updatedAt = 0)
    private val cafe = home.copy(placeId = 2, name = "カフェ")
    private val hour = 60 * 60 * 1000L
    private val day = 24 * hour

    private fun visit(start: Long, end: Long, place: PlaceEntity) =
        TimelineEntry(VisitSegment(start, end, 35.0, 139.0, 30.0, emptyList()), place)

    private fun trip(start: Long, end: Long, meters: Double) =
        TimelineEntry(TripSegment(start, end, MovementMode.WALKING, emptyList(), meters, 1.0, 1.0))

    @Test
    fun `週は月曜はじまり、月は1日から末日、年は1月1日から`() {
        val wed = LocalDate.of(2026, 10, 21)
        assertEquals(LocalDate.of(2026, 10, 19) to LocalDate.of(2026, 10, 25), StatsPeriod.WEEK.range(wed))
        assertEquals(LocalDate.of(2026, 10, 1) to LocalDate.of(2026, 10, 31), StatsPeriod.MONTH.range(wed))
        assertEquals(LocalDate.of(2026, 1, 1) to LocalDate.of(2026, 12, 31), StatsPeriod.YEAR.range(wed))
    }

    @Test
    fun `0時をまたぐ同じ場所の滞在は1回と数え、日ごとの距離と合計を出す`() {
        val d1 = LocalDate.of(2026, 10, 19)
        val days = listOf(
            d1 to listOf(visit(0, 9 * hour, home), trip(9 * hour, 10 * hour, 3000.0), visit(10 * hour, 20 * hour, cafe),
                trip(20 * hour, 21 * hour, 3000.0), visit(21 * hour, day - 1, home)),
            d1.plusDays(1) to listOf(visit(day, day + 8 * hour, home), trip(day + 8 * hour, day + 9 * hour, 1000.0))
        )

        val summary = PeriodStats.summarize(StatsPeriod.WEEK, days)

        assertEquals("家の夜は1回にまとまる", 3, summary.total.visitCount)
        assertEquals(7000.0, summary.total.distanceMeters, 0.1)
        assertEquals(listOf(6000.0, 1000.0), summary.buckets.map { it.summary.distanceMeters })
        assertEquals(listOf("月", "火"), summary.buckets.map { it.label })
        assertEquals("家", summary.places.first().place?.name)
        assertEquals(2, summary.places.first().visits)
        assertEquals(2, summary.recordedDays)
    }

    @Test
    fun `0時をはさんで乗り物が違えば、1回にまとめない`() {
        val d1 = LocalDate.of(2026, 10, 19)
        fun ride(start: Long, end: Long, meters: Double, inference: TripInference? = null, kind: VehicleKind? = null) = TimelineEntry(
            TripSegment(start, end, MovementMode.VEHICLE, emptyList(), meters, 1.0, 1.0, inference = inference, correctedKind = kind)
        )
        fun total(a: TimelineEntry, b: TimelineEntry) = PeriodStats.summarize(StatsPeriod.WEEK, listOf(d1 to listOf(a), d1.plusDays(1) to listOf(b))).total

        val ship = ride(20 * hour, day - 1, 100_000.0, TripInference.SHIP)
        val shipThenCar = total(ship, ride(day, day + hour, 40_000.0))
        assertEquals(2, shipThenCar.tripCount)
        assertEquals(100_000.0, shipThenCar.voyage.distanceMeters, 0.1)
        assertEquals(40_000.0, shipThenCar.byGroundMode.getValue(MovementMode.VEHICLE).distanceMeters, 0.1)
        assertEquals(2, total(ship, ride(day, day + hour, 700_000.0, TripInference.FLIGHT)).tripCount)
        assertEquals(2, total(ride(23 * hour, day - 1, 9_000.0, kind = VehicleKind.TRAIN), ride(day, day + hour, 9_000.0, kind = VehicleKind.ROAD_VEHICLE)).tripCount)

        // 同じ乗り物の続きなら1回（片方だけ手で直した・片方の乗り物が分からないときも）
        val overnight = total(ship, ride(day, day + 8 * hour, 200_000.0, kind = VehicleKind.SHIP))
        assertEquals(1, overnight.tripCount)
        assertEquals(300_000.0, overnight.voyage.distanceMeters, 0.1)
        assertEquals(1, total(ride(23 * hour, day - 1, 9_000.0, kind = VehicleKind.TRAIN), ride(day, day + hour, 9_000.0)).tripCount)
    }

    @Test
    fun `年は月ごとにまとめる`() {
        val days = listOf(
            LocalDate.of(2026, 1, 5) to listOf(trip(0, hour, 100.0)),
            LocalDate.of(2026, 1, 6) to listOf(trip(day, day + hour, 200.0)),
            LocalDate.of(2026, 2, 1) to listOf(trip(40 * day, 40 * day + hour, 50.0))
        )
        val summary = PeriodStats.summarize(StatsPeriod.YEAR, days)
        assertEquals(listOf("1月" to 300.0, "2月" to 50.0), summary.buckets.map { it.label to it.summary.distanceMeters })
    }
}
