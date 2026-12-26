package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 移動の点の高さに、海面からの高さを選ぶ決まりを確かめる
 */
class TrackAltitudesTest {

    private fun point(altitude: Double?, msl: Double? = null) = LocationEntity(
        fixTime = 0,
        receivedAt = 0,
        savedAt = 0,
        latitude = 35.68,
        longitude = 139.76,
        altitude = altitude,
        mslAltitude = msl,
        provider = LocationEntity.PROVIDER_FUSED
    )

    @Test
    fun `海面からの高さがあればそれを使う`() {
        assertEquals(listOf(40.0, 41.0), TrackAltitudes.of(listOf(point(77.0, 40.0), point(78.0, 41.0))))
    }

    @Test
    fun `海面からの高さのない点は、同じ移動の差の中央値を引く`() {
        val points = listOf(
            point(80.0),
            point(77.0, 40.0),
            point(78.0, 41.5),
            point(79.0, 42.0),
            point(null)
        )

        // 差は 37・36.5・37 で、中央値は 37
        assertEquals(listOf(43.0, 40.0, 41.5, 42.0, null), TrackAltitudes.of(points))
    }

    @Test
    fun `両方の分かる点がなければ、楕円体からの高さをそのまま使う`() {
        assertEquals(listOf(80.0, null), TrackAltitudes.of(listOf(point(80.0), point(null))))
    }

    @Test
    fun `高度がなく海面からの高さだけの点も使う`() {
        assertEquals(listOf(12.0), TrackAltitudes.of(listOf(point(null, 12.0))))
    }
}
