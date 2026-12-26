package com.harugon.trode.timeline

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceRefinerTest {

    private val hour = 60 * 60 * 1000L

    /** 緯度 0.0001 度 ≒ 11m */
    private val place = PlaceEntity(
        placeId = 1, latitude = 35.0, longitude = 139.0, radiusMeters = 60.0, createdAt = 0, updatedAt = 0
    )

    private fun visit(lat: Double, hours: Long, placeId: Long = 1, start: Long = 0) =
        VisitEntity(placeId = placeId, startTime = start, endTime = start + hours * hour, latitude = lat, longitude = 139.0)

    @Test
    fun `最初の滞在がずれていても、訪問が増えれば実際の位置に寄る`() {
        // 作ったときの中心は 35.0 だが、実際の訪問はいつも 35.0004（約45m北）
        val center = PlaceRefiner.refinedCenter(place, listOf(visit(35.0004, 2), visit(35.0004, 3, start = 10 * hour)))
        assertNotNull(center)
        assertEquals(35.0004, center!!.first, 1e-6)
    }

    @Test
    fun `訪問が1回だけ・短いだけでは動かさない`() {
        assertNull(PlaceRefiner.refinedCenter(place, listOf(visit(35.0004, 5))))
        assertNull(PlaceRefiner.refinedCenter(place, listOf(visit(35.0004, 0, start = 0).copy(endTime = 10 * 60_000L), visit(35.0004, 0).copy(endTime = 10 * 60_000L))))
    }

    @Test
    fun `わずかな動きでは書き換えない`() {
        assertNull(PlaceRefiner.refinedCenter(place, listOf(visit(35.00005, 2), visit(35.00005, 2))))
    }

    @Test
    fun `長い1回の滞在に引っ張られすぎない`() {
        // 24時間の滞在も4時間ぶんの重みにとどめる
        val center = PlaceRefiner.refinedCenter(place, listOf(visit(35.0010, 24), visit(35.0000, 4)))!!
        assertEquals(35.0005, center.first, 1e-6)
    }

    @Test
    fun `ほかの場所の訪問は使わない`() {
        assertNull(PlaceRefiner.refinedCenter(place, listOf(visit(35.0004, 2, placeId = 2), visit(35.0004, 2, placeId = 2))))
    }

}
