package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.ModeCorrectionEntity
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModeCorrectionsTest {

    private val minute = 60_000L

    private fun point(t: Long) = LocationEntity(
        fixTime = t, receivedAt = t, savedAt = t, latitude = 35.0 + t / 1e10, longitude = 139.0, provider = "GPS"
    )

    private fun trip(startMin: Long, endMin: Long, mode: MovementMode, distance: Double = 1000.0, inference: TripInference? = null) =
        TimelineEntry(
            TripSegment(
                startTime = startMin * minute,
                endTime = endMin * minute,
                mode = mode,
                points = listOf(point(startMin * minute), point(endMin * minute)),
                distanceMeters = distance,
                medianSpeedMps = 1.0,
                maxSpeedMps = 2.0,
                inference = inference
            )
        )

    private fun visit(startMin: Long, endMin: Long) =
        TimelineEntry(VisitSegment(startMin * minute, endMin * minute, 35.0, 139.0, 50.0, emptyList()))

    private fun correction(id: Long, startMin: Long, endMin: Long, mode: MovementMode) =
        ModeCorrectionEntity(id, startMin * minute, endMin * minute, mode.name, 0)

    private val TimelineEntry.trip get() = segment as TripSegment

    @Test
    fun `修正がなければそのまま`() {
        val entries = listOf(visit(0, 10), trip(10, 40, MovementMode.VEHICLE))
        assertEquals(entries, ModeCorrections.apply(entries, emptyList()))
    }

    @Test
    fun `修正した範囲の移動の手段が変わり、修正済みの印が付く`() {
        val result = ModeCorrections.apply(
            listOf(visit(0, 10), trip(10, 40, MovementMode.VEHICLE), visit(40, 60)),
            listOf(correction(1, 10, 40, MovementMode.BICYCLE))
        )
        assertEquals(MovementMode.BICYCLE, result[1].trip.mode)
        assertTrue(result[1].trip.isCorrected)
        assertEquals(3, result.size)
    }

    @Test
    fun `境目が少しずれても当てはまり、重なりの少ない移動には当てはまらない`() {
        val result = ModeCorrections.apply(
            listOf(trip(9, 41, MovementMode.VEHICLE), visit(41, 50), trip(50, 80, MovementMode.WALKING)),
            listOf(correction(1, 10, 40, MovementMode.BICYCLE))
        )
        assertEquals(MovementMode.BICYCLE, result[0].trip.mode)
        assertEquals(MovementMode.WALKING, result[2].trip.mode)
        assertFalse(result[2].trip.isCorrected)
    }

    @Test
    fun `修正した後に移動が伸びても当てはまる（今日の移動中に直したとき）`() {
        val result = ModeCorrections.apply(
            listOf(trip(10, 70, MovementMode.WALKING)),
            listOf(correction(1, 10, 15, MovementMode.BICYCLE))
        )
        assertEquals(MovementMode.BICYCLE, result.single().trip.mode)
    }

    @Test
    fun `組み直しで2つに分かれた移動は、同じ修正なら1つにまとめる`() {
        val result = ModeCorrections.apply(
            listOf(visit(0, 10), trip(10, 15, MovementMode.WALKING, 300.0), trip(15, 40, MovementMode.VEHICLE, 9000.0), visit(40, 60)),
            listOf(correction(1, 10, 40, MovementMode.VEHICLE))
        )
        assertEquals(3, result.size)
        val merged = result[1].trip
        assertEquals(10 * minute, merged.startTime)
        assertEquals(40 * minute, merged.endTime)
        assertEquals(9300.0, merged.distanceMeters, 0.01)
        assertEquals(MovementMode.VEHICLE, merged.mode)
    }

    @Test
    fun `推定した移動を直すと、推定の表示を外す`() {
        val result = ModeCorrections.apply(
            listOf(trip(10, 40, MovementMode.VEHICLE, inference = TripInference.UNDERGROUND)),
            listOf(correction(1, 10, 40, MovementMode.WALKING))
        )
        assertNull(result.single().trip.inference)
        assertEquals(MovementMode.WALKING.label, result.single().trip.displayLabel)
    }

    // ============================================================
    // 別々に直した、隣り合う移動をまとめる
    // ============================================================

    private fun gap(startMin: Long, endMin: Long) = TimelineEntry(GapSegment(startMin * minute, endMin * minute))

    @Test
    fun `別々の修正で同じ手段に直した隣り合う移動は、1つの移動にまとめる`() {
        val result = ModeCorrections.apply(
            listOf(visit(0, 10), trip(10, 15, MovementMode.WALKING, 300.0), trip(15, 40, MovementMode.BICYCLE, 6000.0), visit(40, 60)),
            listOf(correction(1, 10, 15, MovementMode.VEHICLE), correction(2, 15, 40, MovementMode.VEHICLE))
        )
        assertEquals(3, result.size)
        val merged = result[1].trip
        assertEquals(10 * minute, merged.startTime)
        assertEquals(40 * minute, merged.endTime)
        assertEquals(MovementMode.VEHICLE, merged.mode)
        assertTrue(merged.isCorrected)
        assertEquals(6300.0, merged.distanceMeters, 0.01)
        // 速さは全体の長さで求め直す（6300m / 30分）
        assertEquals(6300.0 / (30 * 60), merged.medianSpeedMps, 1e-6)
        // 境目の重なる点は1つにする
        assertEquals(listOf(10 * minute, 15 * minute, 40 * minute), merged.points.map { it.fixTime })
    }

    @Test
    fun `3つ以上続いても、つながっていれば1つにまとめる`() {
        val result = ModeCorrections.apply(
            listOf(trip(10, 15, MovementMode.WALKING), trip(15, 20, MovementMode.BICYCLE), trip(20, 30, MovementMode.RUNNING)),
            listOf(
                correction(1, 10, 15, MovementMode.VEHICLE),
                correction(2, 15, 20, MovementMode.VEHICLE),
                correction(3, 20, 30, MovementMode.VEHICLE)
            )
        )
        val merged = result.single().trip
        assertEquals(10 * minute, merged.startTime)
        assertEquals(30 * minute, merged.endTime)
        assertEquals(3000.0, merged.distanceMeters, 0.01)
    }

    @Test
    fun `間に滞在・記録なしがある移動や、時刻が空いた移動はまとめない`() {
        val corrections = listOf(correction(1, 10, 20, MovementMode.VEHICLE), correction(2, 25, 40, MovementMode.VEHICLE))
        val withVisit = ModeCorrections.apply(
            listOf(trip(10, 20, MovementMode.WALKING), visit(20, 25), trip(25, 40, MovementMode.BICYCLE)), corrections
        )
        assertEquals(3, withVisit.size)

        val withGap = ModeCorrections.apply(
            listOf(trip(10, 20, MovementMode.WALKING), gap(20, 25), trip(25, 40, MovementMode.BICYCLE)), corrections
        )
        assertEquals(3, withGap.size)

        // 隣り合っていても時刻が空いていれば、位置のない時間をつながった移動に見せない
        val apart = ModeCorrections.apply(
            listOf(trip(10, 20, MovementMode.WALKING), trip(25, 40, MovementMode.BICYCLE)), corrections
        )
        assertEquals(2, apart.size)
    }

    private fun kind(startMin: Long, endMin: Long, kind: VehicleKind) =
        VehicleKindCorrectionEntity(startTime = startMin * minute, endTime = endMin * minute, kind = kind.name, createdAt = 0)

    @Test
    fun `記録なしを船に直すと、前後の位置を結んだ船になり、戻すと記録なしに戻る`() {
        val entries = listOf(trip(10, 20, MovementMode.WALKING), gap(20, 80), trip(80, 90, MovementMode.WALKING))
        val result = ModeCorrections.apply(entries, listOf(correction(1, 20, 80, MovementMode.VEHICLE)), listOf(kind(20, 80, VehicleKind.SHIP)))
        assertEquals(3, result.size)
        val ship = result[1].trip
        assertTrue(ship.isCorrected)
        assertEquals(VehicleKind.SHIP, ship.carrier)
        assertEquals(20 * minute to 80 * minute, ship.startTime to ship.endTime)
        assertEquals(2, ship.points.size)
        assertFalse("測った点がないので、地図に問い合わせない", TripRouteNamer.isEligible(ship.copy(correctedKind = VehicleKind.TRAIN, distanceMeters = 9e4)))
        assertEquals(entries, ModeCorrections.apply(entries, emptyList()))
        // 前後の長い移動を直した修正が重なっただけなら、記録なしのまま
        val wide = ModeCorrections.apply(
            listOf(trip(10, 100, MovementMode.WALKING), gap(100, 125), trip(125, 200, MovementMode.WALKING)), listOf(correction(1, 10, 200, MovementMode.VEHICLE))
        )
        assertTrue(wide[1].segment is GapSegment)
    }

    @Test
    fun `船に直した移動は、続けて乗った電車に直した移動とまとめない`() {
        val result = ModeCorrections.apply(
            listOf(trip(10, 30, MovementMode.BICYCLE), trip(30, 60, MovementMode.WALKING)),
            listOf(correction(1, 10, 30, MovementMode.VEHICLE), correction(2, 30, 60, MovementMode.VEHICLE)),
            listOf(kind(10, 30, VehicleKind.SHIP), kind(30, 60, VehicleKind.TRAIN))
        )
        assertEquals(listOf(VehicleKind.SHIP, VehicleKind.TRAIN), result.map { it.trip.correctedKind })
        val summary = DaySummaries.of(result)
        assertEquals(20 * minute, summary.voyage.durationMs)
        assertEquals(30 * minute, summary.byGroundMode[MovementMode.VEHICLE]?.durationMs)
    }

    private fun chosen(startMin: Long, endMin: Long, vehicle: ChosenVehicle) =
        VehicleKindCorrectionEntity(startTime = startMin * minute, endTime = endMin * minute, kind = vehicle.storedName, createdAt = 0)

    private val car = ChosenVehicle(VehicleKind.ROAD_VEHICLE)
    private val train = ChosenVehicle(VehicleKind.TRAIN)

    /** 10〜20分を [first]、20〜30分を [second] に直した、隣り合う移動の名前（乗り物が分からなければ null） */
    private fun names(first: ChosenVehicle?, second: ChosenVehicle?): List<String?> {
        val kinds = listOfNotNull(first?.let { chosen(10, 20, it) }, second?.let { chosen(20, 30, it) })
        return ModeCorrections.apply(
            listOf(trip(10, 20, MovementMode.WALKING), trip(20, 30, MovementMode.BICYCLE)),
            listOf(correction(1, 10, 20, MovementMode.VEHICLE), correction(2, 20, 30, MovementMode.VEHICLE)),
            kinds
        ).map { TripTitles.known(it.trip, TripTitles.Evidence(corrections = kinds)) }
    }

    @Test
    fun `違う乗り物に直した隣り合う移動はまとめず、選んだ名前を残す`() {
        assertEquals(listOf("車", "バス"), names(car, ChosenVehicle.BUS))
        assertEquals(listOf("バス", "車"), names(ChosenVehicle.BUS, car))
        assertEquals(listOf("車", "電車"), names(car, train))
        assertEquals("乗り物を選んでいない移動（前の版の「車/電車」）とまとめて、選んだ名前を消さない", listOf(null, "バス"), names(null, ChosenVehicle.BUS))
    }

    @Test
    fun `同じ乗り物に直した隣り合う移動は、1つにまとめても選んだ名前が残る`() {
        assertEquals(listOf("バス"), names(ChosenVehicle.BUS, ChosenVehicle.BUS))
        assertEquals(listOf("電車"), names(train, train))
    }

    @Test
    fun `直した後に細かく分かれた移動も、乗り物ごとにまとめ直す`() {
        fun rides(second: ChosenVehicle): List<TimelineEntry> = ModeCorrections.apply(
            listOf(trip(10, 18, MovementMode.VEHICLE), trip(18, 20, MovementMode.WALKING), trip(20, 22, MovementMode.WALKING), trip(22, 30, MovementMode.VEHICLE)),
            listOf(correction(1, 10, 20, MovementMode.VEHICLE), correction(2, 20, 30, MovementMode.VEHICLE)),
            listOf(chosen(10, 20, car), chosen(20, 30, second))
        )
        assertEquals(listOf(10 * minute to 20 * minute, 20 * minute to 30 * minute), rides(ChosenVehicle.BUS).map { it.trip.startTime to it.trip.endTime })
        assertEquals(listOf(10 * minute to 30 * minute), rides(car).map { it.trip.startTime to it.trip.endTime })
    }

    @Test
    fun `違う手段に直した移動はまとめない`() {
        val result = ModeCorrections.apply(
            listOf(trip(10, 15, MovementMode.WALKING), trip(15, 40, MovementMode.WALKING)),
            listOf(correction(1, 10, 15, MovementMode.BICYCLE), correction(2, 15, 40, MovementMode.VEHICLE))
        )
        assertEquals(listOf(MovementMode.BICYCLE, MovementMode.VEHICLE), result.map { it.trip.mode })
    }

    @Test
    fun `手で直していない移動とは、同じ手段でもまとめない（推定の表示も残す）`() {
        val result = ModeCorrections.apply(
            listOf(
                trip(10, 15, MovementMode.WALKING),
                trip(15, 40, MovementMode.VEHICLE, inference = TripInference.UNDERGROUND)
            ),
            listOf(correction(1, 10, 15, MovementMode.VEHICLE))
        )
        assertEquals(2, result.size)
        assertTrue(result[0].trip.isCorrected)
        assertFalse(result[1].trip.isCorrected)
        assertEquals(TripInference.UNDERGROUND, result[1].trip.inference)
    }
}
