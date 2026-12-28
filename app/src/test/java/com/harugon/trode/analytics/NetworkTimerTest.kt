package com.harugon.trode.analytics

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkTimerTest {

    @After
    fun clear() {
        NetworkTimer.backend = null
    }

    @Test
    fun `ホスト名までしか渡さない`() {
        assertEquals("https://ja.wikipedia.org", NetworkTimer.originOf("https://ja.wikipedia.org/w/api.php?titles=岐阜市|x&lat=35.6812"))
        assertEquals("https://overpass-api.de", NetworkTimer.originOf("https://overpass-api.de/api/interpreter"))
    }

    @Test
    fun `決めていない送り先は計測しない`() {
        val seen = mutableListOf<String>()
        NetworkTimer.backend = { origin, _ ->
            seen += origin
            error("計測の不具合")
        }
        listOf("https://hook.example.com/timeline?token=x", "https://ja.wikipedia.org.example.com/", "content://photo/1", "").forEach {
            assertNull(it, NetworkTimer.originOf(it))
            NetworkTimer.start(it).stop()
        }
        assertTrue(seen.isEmpty())
        // 計測が落ちても、通信は続けられる
        NetworkTimer.start("https://overpass-api.de/api/interpreter", "POST").run { responseCode(200); stop() }
        assertEquals(listOf("https://overpass-api.de"), seen)
    }
}
