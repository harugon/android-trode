package com.harugon.trode.ui.movie

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.MovementPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MovieFrameTest {
    @Test fun rewindErasesTheTrailAndMatchesDirectSeek() {
        val route = MovementPath(MovementMode.WALKING, doubleArrayOf(139.0, 35.0, 139.01, 35.0, 139.02, 35.0))
        val track = MovieTrack.build(listOf(route), ZoneOffset.UTC)!!
        val map = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val output = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val frame = MovieFrame(track, map, MovieOptions(camera = CameraMode.OVERVIEW, ending = false))
        frame.draw(canvas, 1f)
        assertNotEquals(Color.WHITE, output.getPixel(300, 360))
        assertNotEquals(Color.WHITE, output.getPixel(500, 360))
        frame.draw(canvas, 0.25f)
        assertNotEquals(Color.WHITE, output.getPixel(180, 360))
        assertEquals(Color.WHITE, output.getPixel(300, 360))
        assertEquals(Color.WHITE, output.getPixel(500, 360))
        val direct = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        MovieFrame(track, map, MovieOptions(camera = CameraMode.OVERVIEW, ending = false)).draw(Canvas(direct), 0.25f)
        org.junit.Assert.assertTrue(output.sameAs(direct))
    }

    @Test fun cameraAndRecapAreIndependentOfFrameOrder() {
        val first = MovementPath(MovementMode.WALKING, doubleArrayOf(139.0, 35.0, 139.01, 35.01))
        val last = MovementPath(MovementMode.BICYCLE, doubleArrayOf(139.01, 35.01, 139.025, 35.0))
        for (format in MovieFormat.entries) {
            val track = MovieTrack.build(listOf(first, last), ZoneOffset.UTC, format) { _, _ -> MovieArea("A", "B") }!!
            val map = Bitmap.createBitmap(format.width, format.height, Bitmap.Config.ARGB_8888)
            map.eraseColor(Color.DKGRAY)
            val output = Bitmap.createBitmap(format.width, format.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            val options = MovieOptions(format = format)
            val frame = MovieFrame(track, map, options)
            frame.draw(canvas, 0.6f)
            val check = output.copy(Bitmap.Config.ARGB_8888, false)
            frame.draw(canvas, 1f)
            assertNotEquals(Color.DKGRAY, output.getPixel(format.width / 2, format.height / 2))
            frame.draw(canvas, 0.1f)
            frame.draw(canvas, 0.6f)
            org.junit.Assert.assertTrue(check.sameAs(output))
        }
    }

    @Test fun outsideTheWorldIsFilledFromTheEdgeOfTheMap() {
        val map = Bitmap.createBitmap(10, 20, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.GREEN)
            for (x in 0 until 10) { setPixel(x, 0, Color.BLUE); setPixel(x, 19, Color.WHITE) }
        }
        val filled = fillOutsideWorld(map, MapSlice(5, 20, 0.0), 40)
        assertEquals(40, filled.height)
        assertEquals(listOf(Color.BLUE, Color.BLUE, Color.GREEN, Color.WHITE, Color.WHITE), listOf(0, 5, 15, 24, 39).map { filled.getPixel(5, it) })
        org.junit.Assert.assertSame(map, fillOutsideWorld(map, MapSlice(0, 20, 0.0), 20))
    }
}
