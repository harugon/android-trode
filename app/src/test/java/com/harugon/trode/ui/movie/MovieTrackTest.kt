package com.harugon.trode.ui.movie

import com.harugon.trode.data.local.PlaceEntity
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
    @Test fun maskingSplitsCrossingEvenWhenBothEndpointsAreOutside() {
        val home = PlaceEntity(latitude = 0.0, longitude = 0.0, radiusMeters = 20.0, createdAt = 0, updatedAt = 0)
        val line = path(0, -0.03, 0.0, -0.01, 0.0, 0.01, 0.0, 0.03, 0.0)
        val split = visiblePaths(listOf(line), listOf(home), 500)
        assertEquals(2, split.size)
        assertEquals(-0.01, split.first().longitude(1), 0.0)
        assertEquals(0.01, split.last().longitude(0), 0.0)
        assertEquals(4447.8, MovieTrack.build(split, ZoneOffset.UTC)!!.ends.last(), 0.2)
        assertTrue(visiblePaths(listOf(line), listOf(home), 2000).isEmpty())
        assertSame(line, visiblePaths(listOf(line), listOf(home), 0).single())
        val crossing = path(0, -179.99, 0.0, -179.999, 0.0)
        assertTrue(visiblePaths(listOf(crossing), listOf(home.copy(longitude = 179.999)), 500).isEmpty())
    }

    @Test fun regionsCountDistinctVisibleDaysAndFramesFitEveryFormat() {
        val paths = listOf(0L, 60000L, 86400000L).map { path(it, 139.0, 35.0, 139.3, 35.2) }
        for (format in MovieFormat.entries) {
            val track = MovieTrack.build(paths, ZoneOffset.UTC, format) { _, _ -> MovieArea("A", "B") }!!
            assertEquals(2, track.days)
            assertEquals(mapOf("B" to 2), track.regions)
            assertTrue(track.lines.indices.all { i ->
                if (i % 2 == 0) track.lines[i] in 0f..format.width.toFloat()
                else track.lines[i] in 120f..(format.height - 120f)
            })
            assertEquals(1080, minOf(format.videoWidth, format.videoHeight))
        }
    }

    @Test fun countryRangeNamesThePrefectureInsteadOfTheCity() {
        val gifu = MovieArea("岐阜市", "岐阜県")
        assertEquals(listOf("岐阜市", "岐阜県", "岐阜市"), MovieRange.entries.map { it.label(gifu) })
    }

    /** 画面の短い辺に入る距離（km） */
    private fun MovieTrack.spanKm(camera: Double = 1.0) =
        40_075 * Math.cos(Math.toRadians(latitude)) * SIZE / (512 * Math.pow(2.0, zoom) * camera)

    @Test fun shortRoutesNeverZoomInPastTheChosenRange() {
        val walk = listOf(path(0, 136.71, 35.40, 136.72, 35.41))
        for (format in MovieFormat.entries) {
            val prefecture = MovieTrack.build(walk, ZoneOffset.UTC, format, MovieRange.PREFECTURE)!!
            assertEquals(150.0, prefecture.spanKm(), 0.1)
            assertEquals("これ以上は寄らない", 1f, prefecture.maxCamera, 0.001f)
            assertEquals(2000.0, MovieTrack.build(walk, ZoneOffset.UTC, format, MovieRange.COUNTRY)!!.spanKm(), 1.0)
            assertTrue(MovieTrack.build(walk, ZoneOffset.UTC, format)!!.spanKm() < 5)
        }
        // 経路のほうが広ければ全体を入れ、カメラが寄るのは選んだ広さまで
        val long = listOf(path(0, 136.7, 35.4, 139.7, 35.7))
        val track = MovieTrack.build(long, ZoneOffset.UTC, range = MovieRange.PREFECTURE)!!
        assertEquals(MovieTrack.build(long, ZoneOffset.UTC)!!.zoom, track.zoom, 0.0)
        assertTrue(track.maxCamera > 1.5f)
        assertEquals(150.0, track.spanKm(track.maxCamera.toDouble()), 0.1)
    }

    // 東京〜ロンドンを縦長にすると、画面が世界の上端の外まで広がる
    @Test fun snapshotStaysInsideTheWorldAndLinesUpWithTheTrail() {
        val far = listOf(path(0, 139.7, 35.7, 100.0, 50.0, 0.0, 51.5))
        val tall = MovieTrack.build(far, ZoneOffset.UTC, MovieFormat.TALL)!!
        val slice = tall.mapSlice()
        val world = 512 * 1.5 * Math.pow(2.0, tall.zoom)
        fun y(lat: Double) = (1 - kotlin.math.asinh(kotlin.math.tan(Math.toRadians(lat))) / Math.PI) / 2 * world
        assertTrue(slice.top > 0)
        assertTrue(y(slice.latitude) - slice.height / 2.0 >= -0.001)
        assertTrue(y(slice.latitude) + slice.height / 2.0 <= world + 0.001)
        // 切り出した地図の上での東京の位置が、軌跡の始点と重なる
        assertEquals(tall.lines[1] * 1.5, slice.top + slice.height / 2.0 + y(35.7) - y(slice.latitude), 0.01)

        val near = MovieTrack.build(listOf(path(0, 139.0, 35.0, 139.3, 35.2)), ZoneOffset.UTC, MovieFormat.TALL)!!
        assertEquals(near.latitude, near.mapSlice().latitude, 0.0)
        assertEquals(MovieFormat.TALL.videoHeight, near.mapSlice().height)
    }
}
