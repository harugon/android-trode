package com.harugon.trode.ui.movie

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.harugon.trode.map.MapStyle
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
        val frame = MovieFrame(track, map, MapStyle.GSI_PALE)
        frame.draw(canvas, 1f)
        assertNotEquals(Color.WHITE, output.getPixel(300, 360))
        assertNotEquals(Color.WHITE, output.getPixel(500, 360))
        frame.draw(canvas, 0.25f)
        assertNotEquals(Color.WHITE, output.getPixel(180, 360))
        assertEquals(Color.WHITE, output.getPixel(300, 360))
        assertEquals(Color.WHITE, output.getPixel(500, 360))
        val direct = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        MovieFrame(track, map, MapStyle.GSI_PALE).draw(Canvas(direct), 0.25f)
        org.junit.Assert.assertTrue(output.sameAs(direct))
    }
}
