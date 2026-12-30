package com.harugon.trode.ui.movie

import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.MovementPath
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class MovieTrackTest {
    private fun path(time: Long, vararg points: Double) =
        MovementPath(MovementMode.WALKING, points, time)

    @Test fun ignoresEmptyAndStationaryRoutes() {
        assertNull(MovieTrack.build(emptyList(), ZoneOffset.UTC))
        assertNull(MovieTrack.build(listOf(path(0, 0.0, 0.0, 0.0, 0.0)), ZoneOffset.UTC))
    }

    @Test fun sortsAcrossDaysWithoutDrawingOrCountingTheGap() {
        val later = path(86_400_000, 10.0, 0.0, 10.002, 0.0)
        val first = path(0, 0.0, 0.0, 0.001, 0.0)
        val track = MovieTrack.build(listOf(later, first), ZoneOffset.UTC)!!
        assertEquals(listOf("1970-01-01", "1970-01-02"), track.dates)
        assertEquals(333.58, track.ends.last(), 0.1)
        assertEquals(0, track.segment(0.0))
        assertEquals(0, track.segment(track.ends.first()))
        assertEquals(1, track.segment(150.0))
        assertEquals(1, track.segment(track.ends.last()))
        assertTrue(track.lines[2] < track.lines[4])
        assertTrue(track.lines.all { it in 0f..SIZE.toFloat() })
    }

    @Test fun splitDatelinePathsMeetAtTheSamePixelInBothDirections() {
        for (sign in listOf(1.0, -1.0)) {
            val a = path(0, sign * 179.9, 0.0, sign * 180, 0.0)
            val b = path(1, -sign * 180, 0.0, -sign * 179.8, 0.0)
            val track = MovieTrack.build(listOf(a, b), ZoneOffset.UTC)!!
            assertEquals(-sign * 179.95, track.longitude, 0.00001)
            assertEquals(track.lines[2], track.lines[4], 0.001f)
            assertTrue(track.zoom > 9.0)
            assertTrue(track.lines.all { it in 0f..SIZE.toFloat() })
            assertEquals(33358.5, track.ends.last(), 1.0)
        }
    }

    @Test fun localDateAndNorthUpProjection() {
        val route = path(16 * 3600_000L, 139.0, 35.0, 139.0, 35.1)
        val track = MovieTrack.build(listOf(route), ZoneOffset.ofHours(9))!!
        assertEquals("1970-01-02", track.dates.single())
        assertTrue(track.lines[1] > track.lines[3])
        assertEquals(139.0, track.longitude, 0.00001)
        assertEquals(35.05, track.latitude, 0.001)
    }
}
