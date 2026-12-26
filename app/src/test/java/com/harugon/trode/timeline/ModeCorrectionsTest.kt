package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.ModeCorrectionEntity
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
