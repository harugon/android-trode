package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class RailPathsTest {

    private fun point(time: Long, lon: Double, rawId: Long = time) = LocationEntity(
        rawId = rawId, fixTime = time, receivedAt = time, savedAt = time, latitude = 35.001, longitude = lon,
        accuracy = 12f, speed = 20f, altitude = 30.0, provider = "fused"
    )

    private val runs = listOf(
        listOf(
            RailPathPoint(2000, 35.0, 139.002, isRecorded = true),
            RailPathPoint(2500, 35.0, 139.0025, isRecorded = false),
            RailPathPoint(3000, 35.0, 139.003, isRecorded = true)
        )
    )

    @Test
    fun `保存した形から読み戻せ、壊れた形は読まない`() {
        val text = RailPaths.encode(runs + listOf(listOf(RailPathPoint(9000, 35.5, 139.5, isRecorded = true))))

        val decoded = RailPaths.decode(text)!!

        assertEquals(2, decoded.size)
        assertEquals(runs.single(), decoded.first())
        assertEquals(9000L, decoded[1].single().time)
        assertNull(RailPaths.decode("1000,35.0"))
        assertNull(RailPaths.decode(""))
    }

    @Test
    fun `ひと続きの範囲の点だけを線路の上の点に置き換え、曲がり目の点を足す`() {
        val points = (1..4).map { point(it * 1000L, 139.0 + it * 0.001) }

        val result = RailPaths.apply(points, runs)

        assertEquals(listOf(1000L, 2000L, 2500L, 3000L, 4000L), result.map { it.fixTime })
        // 範囲の外はそのまま
        assertSame(points.first(), result.first())
        assertSame(points.last(), result.last())
        // 測った点は位置だけ移し、ほかの値は残す
        assertEquals(35.0, result[1].latitude, 1e-9)
        assertEquals(2000L, result[1].rawId)
        assertEquals(12f, result[1].accuracy)
        // 曲がり目に足した点は、直前の点の値を引き継ぎ、記録の番号は持たない
        assertEquals(139.0025, result[2].longitude, 1e-9)
        assertEquals(0L, result[2].rawId)
        assertEquals(20f, result[2].speed)
    }

    @Test
    fun `移動の範囲の外のひと続きは使わない`() {
        val points = (5..8).map { point(it * 1000L, 139.0 + it * 0.001) }

        assertSame(points, RailPaths.apply(points, runs))
    }
}
