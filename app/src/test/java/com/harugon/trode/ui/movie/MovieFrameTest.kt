package com.harugon.trode.ui.movie

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.harugon.trode.timeline.CountryMap
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.MovementPath
import com.harugon.trode.timeline.MunicipalityMap
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ja-rJP")
class MovieFrameTest {
    private val none = MovieVisits(emptyList(), false)

    private fun plain(color: Int) = TileSource {
        Bitmap.createBitmap(TILE_PIXELS, TILE_PIXELS, Bitmap.Config.RGB_565).apply { eraseColor(color) }
    }

    private fun MovieFrame.render(seconds: Double): Bitmap = runBlocking {
        prepare(seconds)
        Bitmap.createBitmap(format.videoWidth, format.videoHeight, Bitmap.Config.ARGB_8888).also {
            draw(Canvas(it).apply { scale(1.5f, 1.5f) }, seconds)
        }
    }

    private fun ride(): MovieTrack {
        val route = MovementPath(MovementMode.VEHICLE, doubleArrayOf(136.0, 35.0, 137.0, 35.0, 138.0, 35.0), 0, 3_600_000)
        return MovieTrack.build(listOf(route), ZoneOffset.UTC, LocalDate.of(1970, 1, 1), LocalDate.of(1970, 1, 1))!!
    }

    @Test fun `どの順で描いても同じ画になる`() {
        for (format in MovieFormat.entries) {
            val frame = MovieFrame(ride(), format, MovieTiles(plain(Color.DKGRAY)), MovieSample.visits, true, "credit")
            val middle = frame.render(8.0)
            val end = frame.render(frame.track.total)
            assertFalse(middle.sameAs(end))
            frame.render(2.0)
            assertTrue(middle.sameAs(frame.render(8.0)))
        }
    }

    @Test fun `線は通り過ぎた所までしか描かない`() {
        val frame = MovieFrame(ride(), MovieFormat.SQUARE, MovieTiles(plain(Color.BLACK)), none, true, "credit")
        // 冒頭は経路の全体が入る広さなので、線を引く所は分かっている
        fun lit(image: Bitmap) = (170 until 910).count { x -> (480 until 640).any { y -> Color.red(image.getPixel(x, y)) > 180 } }
        assertTrue(lit(frame.render(0.0)) < 30)
        assertTrue(lit(frame.render(frame.track.total)) > 600)
    }

    @Test fun `読めていない地図は、粗い地図で代わりに描く`() = runBlocking {
        val tiles = MovieTiles { id -> if (id.z > 2) throw IOException() else plain(Color.BLUE).load(id) }
        val frame = MovieFrame(ride(), MovieFormat.SQUARE, tiles, none, true, "credit")
        val needed = frame.tilesAt(8.0)
        assertTrue(needed.all { it.z > 2 })
        assertThrows(IOException::class.java) { runBlocking { frame.prepare(8.0) } }
        assertFalse("失敗したものを、読み続けない", tiles.wanted(needed.first()))
        var parent = needed.first()
        while (parent.z > 0) parent = parent.parent
        tiles.load(parent)
        val image = Bitmap.createBitmap(720, 720, Bitmap.Config.ARGB_8888)
        frame.draw(Canvas(image), 8.0)
        assertTrue(Color.blue(image.getPixel(700, 360)) > 240)
    }

    // 架空の1年を、アプリに入っている地図で描く。build/movie-sample を作ってから動かすと、画を書き出す
    @Test fun `1年分を端まで描ける`() {
        val japan = MunicipalityMap.load()
        val source = AtlasTiles(CountryMap.load().paintable { it }, japan)
        val dir = File("build/movie-sample")
        val track = MovieSample.track(japan)
        for (format in MovieFormat.entries) {
            val frame = MovieFrame(track, format, MovieTiles(source), MovieSample.visits, true, "Natural Earth")
            val times = if (dir.isDirectory) listOf(0.0, 12.0, 24.0, 36.0, 50.0, track.total) else listOf(track.total)
            for (time in times) {
                val image = frame.render(time)
                assertEquals(1080, minOf(image.width, image.height))
                val colors = (0 until image.width step 5).mapTo(mutableSetOf()) { image.getPixel(it, image.height * 2 / 5) }
                assertTrue("地図が入っている（${colors.size}色）", colors.size > 3)
                if (dir.isDirectory) File(dir, "$format-${time.toInt()}.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }
}
