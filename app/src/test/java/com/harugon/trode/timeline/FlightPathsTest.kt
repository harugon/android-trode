package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 飛行機の途切れた区間をつなぐ弧（[FlightPaths]） */
class FlightPathsTest {
    private val hour = 3_600_000L

    private fun point(lat: Double, lon: Double, time: Long) =
        LocationEntity(fixTime = time, receivedAt = time, savedAt = time, latitude = lat, longitude = lon, accuracy = 10f, provider = "fused")

    private fun length(points: List<LocationEntity>) = points.zipWithNext { a, b -> GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude) }.sum()

    @Test
    fun `太平洋を渡る便は、日付変更線をまたいで北へふくらむ弧になり、長さは最短のまま`() {
        val ends = listOf(point(37.6189, -122.3750, 0), point(35.7720, 140.3929, 11 * hour))
        val arc = FlightPaths.arc(ends)
        assertEquals(length(ends), length(arc), 1_000.0)
        assertTrue(arc.maxOf { it.latitude } in 46.0..50.0)
        assertTrue(arc.all { it.longitude in -180.0..180.0 })
        assertTrue(arc.zipWithNext().all { (a, b) -> a.fixTime < b.fixTime })
        assertEquals(ends.first(), arc.first())
        assertEquals(ends.last(), arc.last())
        // 足した点の間も「途切れた区間」のまま（地図で点線になる）
        assertTrue(arc.zipWithNext().all { (a, b) -> isPositionGap(a, b) })
    }

    @Test
    fun `測れた区間はそのままにする`() {
        val measured = (0..20).map { point(35.0 + it * 0.1, 139.0, it * 60_000L) }
        assertSame(measured, FlightPaths.arc(measured))
        val mixed = FlightPaths.arc(measured + point(43.0, 141.0, 80 * 60_000L))
        assertEquals(measured, mixed.take(measured.size))
        assertTrue(mixed.size > measured.size + 5)
    }

    @Test
    fun `地球の真裏どうしや同じ点でも、値が壊れない`() {
        for ((lat, lon) in listOf(-35.0 to -41.0, 35.0 to 139.0, 90.0 to 0.0)) {
            assertTrue(FlightPaths.arc(listOf(point(35.0, 139.0, 0), point(lat, lon, 20 * hour))).all { it.latitude.isFinite() && it.longitude.isFinite() })
        }
    }
}
