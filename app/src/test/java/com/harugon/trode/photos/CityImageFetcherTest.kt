package com.harugon.trode.photos

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.time.FakeClock
import com.harugon.trode.timeline.City
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class CityImageFetcherTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val clock = FakeClock(1000)
    private val cities = listOf(City("富山県", "上市町"), City("千葉県", "市川市"))
    private val page = """{"query":{"pages":[{"pageimage":"City.jpg"}]}}"""

    @Test
    fun `Commons 通信失敗は次回再試行し、画像なしは控える`() = runBlocking {
        var attempts = 0
        val fetcher = CityImageFetcher(context, clock) { url ->
            if ("commons.wikimedia.org" in url) {
                if (++attempts == 1) throw IOException("offline")
                """{"query":{"pages":{"-1":{"missing":""}}}}"""
            } else page
        }
        val wanted = cities.take(1)
        fetcher.ensureImages(wanted)
        assertTrue(fetcher.images.value.orEmpty().isEmpty())
        fetcher.ensureImages(wanted)
        fetcher.ensureImages(wanted)
        assertEquals(2, attempts)
        assertEquals(CityImageEntry(null, clock.now), fetcher.images.value?.get(cities.first().key))
    }

    @Test
    fun `消去前の通信結果を書き戻さず次の都市も調べない`() = checkInterrupted(clear = true)

    @Test
    fun `キャンセル後にCommonsや次の都市を問い合わせない`() = checkInterrupted(clear = false)

    private fun checkInterrupted(clear: Boolean) = runBlocking {
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        var requests = 0
        val fetcher = CityImageFetcher(context, clock) {
            requests++
            started.countDown()
            check(resume.await(5, TimeUnit.SECONDS))
            page
        }
        val job = launch(Dispatchers.Default) { fetcher.ensureImages(cities) }
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            if (clear) fetcher.clear() else job.cancel()
        } finally {
            resume.countDown()
        }
        job.join()
        assertEquals(1, requests)
        assertTrue(fetcher.images.value.orEmpty().isEmpty())
        assertFalse(File(context.noBackupFilesDir, "city_images.json").exists())
    }
}
