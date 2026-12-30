package com.harugon.trode.ui.movie

import android.graphics.Bitmap
import android.graphics.Canvas
import com.harugon.trode.timeline.CountryMap
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.MovementPath
import com.harugon.trode.timeline.MunicipalityMap
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ja-rJP")
class MovieAtlasTest {
    @Test fun shortWalkIsShownWithinThePrefecture() {
        val japan = MunicipalityMap.load()
        val world = CountryMap.load().paintable { it }
        val walk = listOf(MovementPath(MovementMode.WALKING, doubleArrayOf(136.71, 35.40, 136.73, 35.41, 136.75, 35.42), 0))
        for (range in MovieRange.entries) {
            val options = MovieOptions(style = MovieMap.ATLAS, range = range)
            val track = MovieTrack.build(walk, ZoneOffset.UTC, options.format, range) { lat, lon ->
                japan.at(lat, lon)?.let { MovieArea(it.name, japan.prefectureName(it.prefecture)) }
            }!!
            assertEquals(listOf("岐阜県"), track.regions.keys.toList())
            val output = Bitmap.createBitmap(1080, 1080, Bitmap.Config.ARGB_8888)
            MovieFrame(track, movieAtlas(track, world, japan), options).draw(Canvas(output).apply { scale(1.5f, 1.5f) }, 0.5f)
            // Create this directory before running the test to look at the frames.
            val dir = File("build/movie-range")
            if (dir.isDirectory) File(dir, "$range.png").outputStream().use { check(output.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }

    @Test fun twoDayTripAcrossTokyoAndKanagawa() {
        val japan = MunicipalityMap.load()
        val world = CountryMap.load().paintable { it }
        val day = 1743465600000L
        val paths = listOf(
            MovementPath(MovementMode.WALKING, doubleArrayOf(
                139.699,35.69, 139.703,35.678, 139.697,35.668, 139.702,35.659,
                139.718,35.650, 139.73,35.635, 139.738,35.628
            ), day),
            MovementPath(MovementMode.VEHICLE, doubleArrayOf(
                139.738,35.628, 139.732,35.609, 139.728,35.592, 139.717,35.56,
                139.698,35.533, 139.676,35.508, 139.65,35.49, 139.622,35.466,
                139.598,35.449, 139.568,35.447, 139.536,35.403, 139.531,35.355,
                139.547,35.337, 139.55,35.319
            ), day),
            MovementPath(MovementMode.BICYCLE, doubleArrayOf(
                139.55,35.319, 139.55,35.309, 139.536,35.307, 139.527,35.303,
                139.502,35.307, 139.484,35.306, 139.468,35.313, 139.434,35.317,
                139.4,35.315,139.37,35.316,139.337,35.316,139.31,35.31,139.276,35.302
            ), day + 86400000L)
        )
        val options = MovieOptions(style = MovieMap.ATLAS)
        val track = MovieTrack.build(paths, ZoneOffset.UTC, options.format) { lat, lon ->
            japan.at(lat, lon)?.let { MovieArea(it.name, japan.prefectureName(it.prefecture)) }
        }!!
        assertEquals(2, track.regions.size)
        val map = movieAtlas(track, world, japan)
        assertEquals(1080, map.width)
        val renderer = MovieFrame(track, map, options)
        val output = Bitmap.createBitmap(map.width, map.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output).apply { scale(1.5f, 1.5f) }
        // Create this directory before running the test to export the sample as a sequence of frames.
        val dir = File("build/movie-sample")
        val count = if (dir.isDirectory) 192 else 3
        repeat(count) { i ->
            renderer.draw(canvas, i.toFloat() / (count - 1))
            if (dir.isDirectory) File(dir, "$i.png").outputStream().use {
                check(output.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
    }
}
