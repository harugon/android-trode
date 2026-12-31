package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import org.junit.Assert.*
import org.junit.Test

class MovementLinesTest {
    private fun point(time: Long, lon: Double, lat: Double = 35.0) = LocationEntity(
        fixTime = time, receivedAt = time, savedAt = time, provider = "GPS", latitude = lat, longitude = lon
    )
    private val a = point(0, 139.0)
    private val b = point(60_000, 139.003)
    private val trip = TripSegment(0, 60_000, MovementMode.WALKING, listOf(a, b), 270.0, 4.5, 5.0)

    private fun day(vararg trips: TripSegment) = MovementLines.day(trips.map { TimelineEntry(it) })
    private fun MovementLineSet.longitudes() = paths.flatMap { p -> List(p.size) { p.longitude(it) } }

    @Test
    fun 手段で選び線があった日だけを数える() {
        val bike = trip.copy(mode = MovementMode.BICYCLE, points = listOf(b.copy(fixTime = 0), a.copy(fixTime = 60_000)))
        val days = listOf(day(trip, bike, trip), day(trip.copy(mode = MovementMode.RUNNING)))
        val all = MovementLines.lines(days, HeatFilter.ALL)
        assertEquals(4, all.paths.size)
        assertEquals(2, all.days)
        assertEquals(3, MovementLines.lines(days, HeatFilter.FOOT).paths.size)
        MovementLines.lines(days, HeatFilter.BIKE).let {
            assertEquals(1, it.paths.size)
            assertEquals(1, it.days)
            assertEquals(MovementMode.BICYCLE, it.paths.single().mode)
        }
        assertTrue(MovementLines.lines(days, HeatFilter.VEHICLE).isEmpty)
    }

    @Test
    fun 推定の移動と測位の空白は線でつながない() {
        val distant = point(b.fixTime + TimelineConfig.INFER_MIN_GAP_MS, 140.0)
        val isolated = day(trip.copy(points = listOf(b, distant)), trip.copy(inference = TripInference.UNDERGROUND))
        assertEquals(0, isolated.size)
        val split = day(trip.copy(endTime = distant.fixTime + 5_000, inference = TripInference.UNDERGROUND,
            points = listOf(a, b, distant, point(distant.fixTime + 5_000, 140.001))))
        val lines = MovementLines.lines(listOf(split), HeatFilter.ALL)
        assertEquals(2, lines.paths.size)
        // 1本の線が空白をまたがない（どの線も片側だけにある）
        assertTrue(lines.paths.all { p -> List(p.size) { p.longitude(it) }.let { it.all { x -> x < 139.01 } || it.all { x -> x > 139.99 } } })
    }

    @Test
    fun 日付で切った移動は日をまたいだ部分を含めない() {
        val lines = MovementLines.lines(listOf(day(trip.copy(startTime = 30_000))), HeatFilter.ALL)
        assertFalse(lines.isEmpty)
        assertTrue(lines.longitudes().all { it >= 139.0015 - 1e-9 })
    }

    @Test
    fun 真っすぐな経路は端だけ残し曲がり角は残す() {
        val straight = (0..20).map { point(it * 10_000L, 139.0 + it * 0.0001) }
        val corner = (0..10).map { point(it * 10_000L, 139.0 + it * 0.0001) } +
            (1..10).map { point((10 + it) * 10_000L, 139.001, 35.0 + it * 0.0001) }
        val lines = MovementLines.lines(listOf(
            day(trip.copy(endTime = 200_000, points = straight)),
            day(trip.copy(endTime = 200_000, points = corner))
        ), HeatFilter.ALL)
        assertEquals(listOf(2, 3), lines.paths.map { it.size })
    }

    @Test
    fun 点が多すぎるときは間引き直して上限に収める() {
        val zigzag = (0..400).map { point(it * 1_000L, 139.0 + it * 0.0005, 35.0 + if (it % 2 == 0) 0.0 else 0.0002) }
        val days = List(5) { day(trip.copy(endTime = 400_000, points = zigzag)) }
        val full = MovementLines.lines(days, HeatFilter.ALL)
        assertTrue(full.paths.sumOf { it.size } > 1_000)
        val limited = MovementLines.lines(days, HeatFilter.ALL, limit = 1_000)
        assertTrue(limited.paths.sumOf { it.size } <= 1_000)
        assertEquals(5, limited.paths.size)
        assertEquals(5, limited.days)
    }

    @Test
    fun 手段を手で直した印は_間引いても鉄道へ渡しても残る() {
        val day = day(trip.copy(mode = MovementMode.VEHICLE, isCorrected = true, correctedKind = VehicleKind.SHIP), trip.copy(startTime = 1, mode = MovementMode.VEHICLE, isCorrected = true))
        assertTrue(day.paths.all { it.isModeCorrected })
        assertTrue(RailTrip.of(day).single().isModeCorrected)
        val thinned = MovementLines.lines(listOf(day), HeatFilter.ALL, limit = 2).paths.single()
        assertEquals(VehicleKind.SHIP to true, thinned.craft to thinned.isModeCorrected)
    }

    @Test
    fun リニアの速さの移動は通過と鉄道に数え_飛行機と位置の跳びは数えない() {
        // 1分ごとに同じ速さで西へ進む移動（平均 [kmh] km/h）
        fun ride(kmh: Double, minutes: Int, inference: TripInference? = null, kind: VehicleKind? = null): MovementLines.Day {
            val points = (0..minutes).map { point(it * 60_000L, 139.7 - it * kmh / 60 / 91.2) }
            val mps = kmh / 3.6
            return day(TripSegment(0, minutes * 60_000L, MovementMode.VEHICLE, points, kmh * 1_000 * minutes / 60, mps, mps, inference = inference, correctedKind = kind))
        }
        fun airborne(day: MovementLines.Day) = (day.paths.map { it.airborne } + RailTrip.of(day).map { it.airborne }).also { assertEquals(2, it.size) }.distinct()

        assertEquals(listOf(false), airborne(ride(430.0, 40)))
        assertEquals("手で電車に直した", listOf(false), airborne(ride(600.0, 60, kind = VehicleKind.TRAIN)))
        assertEquals(listOf(true), airborne(ride(430.0, 40, TripInference.FLIGHT)))
        assertEquals("遅くても飛行機", listOf(true), airborne(ride(300.0, 40, TripInference.FLIGHT)))
        assertEquals("前の版で保存した飛行機", listOf(true), airborne(ride(800.0, 60)))
        // 戻ってこない位置の跳びは、列車ではありえない速さの短い移動になる。行っていない街を「通過した」にしない
        assertEquals("短い位置の跳び", listOf(true), airborne(ride(600.0, 2)))
    }

    @Test
    fun 日付変更線の近くの経路を地球一周にしない() {
        val lines = MovementLines.lines(listOf(day(trip.copy(
            points = listOf(point(0, 179.999), point(30_000, -179.999))
        ))), HeatFilter.ALL)
        assertEquals(2, lines.paths.size)
        assertEquals(1, lines.days)
        assertEquals(180.0, lines.paths[0].longitude(lines.paths[0].size - 1), 0.0)
        assertEquals(-180.0, lines.paths[1].longitude(0), 0.0)
    }
}
