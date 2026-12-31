package com.harugon.trode.ui.track

import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.components.TRACK_LAYERS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 移動手段ごとの跡の形（地図・タイムライン・帯・ウィジェットで共通） */
class TrackShapeTest {

    @Test
    fun `移動手段と乗り物の種類ごとに、違う形にする`() {
        val shapes = listOf(
            TrackShape.of(MovementMode.WALKING),
            TrackShape.of(MovementMode.RUNNING),
            TrackShape.of(MovementMode.BICYCLE),
            TrackShape.of(MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE),
            TrackShape.of(MovementMode.VEHICLE, VehicleKind.TRAIN),
            TrackShape.of(MovementMode.VEHICLE)
        )
        assertEquals(shapes.size, shapes.distinct().size)
        assertEquals(TrackShape.VEHICLE, TrackShape.of(null))
    }

    @Test
    fun `どの形も縁取りの中に収まる`() {
        TrackShape.entries.forEach { shape ->
            val lines = shape.lines.maxOfOrNull { kotlin.math.abs(it.offset) + it.width / 2 } ?: 0f
            val stamps = shape.stamp?.let { it.offset + it.width / 2 } ?: 0f
            assertTrue("$shape", maxOf(lines, stamps) * 2 <= TrackShape.CASING_WIDTH)
        }
    }

    @Test
    fun `歩きの刻みは、左右交互に等しい間で並べ、余りを両端に分ける`() {
        val stamp = TrackShape.WALK.stamp!!
        val centers = stamp.centers(100f)
        assertEquals(13, centers.size)
        assertEquals(centers.first(), 100f - centers.last(), 0.01f)
        centers.toList().zipWithNext().forEach { (a, b) -> assertEquals(stamp.pitch, b - a, 0.01f) }
        // 偶数番は左（負）、奇数番は右（正）
        assertTrue(stamp.corners(0).filterIndexed { i, _ -> i % 2 == 1 }.all { it < 0f })
        assertTrue(stamp.corners(1).filterIndexed { i, _ -> i % 2 == 1 }.all { it > 0f })
        // とても短い移動でも、1つは描く
        assertEquals(1, stamp.centers(3f).size)
        assertEquals(0, stamp.centers(0f).size)
    }

    @Test
    fun `行ごとに分けて描く刻みは、余りを出さず、移動の行では偶数個にする`() {
        TrackShape.entries.mapNotNull { it.stamp }.forEach { stamp ->
            for (total in listOf(3f, 8f, 20f, 57.6f, 72f, 100f)) for (even in listOf(true, false)) {
                val centers = stamp.fittedCenters(total, even)
                val step = total / centers.size
                assertEquals(step / 2, centers.first(), 0.01f)
                assertEquals(step / 2, total - centers.last(), 0.01f)
                centers.toList().zipWithNext().forEach { (a, b) -> assertEquals(step, b - a, 0.01f) }
                if (even && stamp.offset != 0f) assertEquals(0, centers.size % 2)
            }
            assertEquals(0, stamp.fittedCenters(0f, even = true).size)
        }
    }

    @Test
    fun `地図の破線の1周期は、形の刻みの間と同じ長さにする`() {
        TRACK_LAYERS.filter { it.dash != null }.forEach { layer ->
            val stamp = layer.shape.stamp!!
            val period = if (stamp.offset == 0f) stamp.pitch else stamp.pitch * 2
            assertEquals(layer.suffix, period / layer.width, layer.dash!!.sum(), 0.001f)
            assertEquals("線とすき間の組にする", 0, layer.dash.size % 2)
            assertTrue(layer.dash.all { it >= 0f })
        }
        assertEquals(TRACK_LAYERS.size, TRACK_LAYERS.map { it.suffix }.distinct().size)
    }
}
