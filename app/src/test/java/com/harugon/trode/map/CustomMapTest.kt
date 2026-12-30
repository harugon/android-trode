package com.harugon.trode.map

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayInputStream

@RunWith(RobolectricTestRunner::class)
class CustomMapTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun normalAndMovieSelectionsSurviveIndependently() = runBlocking {
        val store = MapSettingsStore(context)
        val a = MapImporter.prepare(context, MapInput.XYZ, "A", "Provider A", false,
            "https://a.example/{z}/{x}/{y}.png", "", null)
        val b = MapImporter.prepare(context, MapInput.VECTOR, "B", "Provider B", true,
            "https://b.example/{z}/{x}/{y}.pbf", "roads", null)
        store.addCustom(a)
        store.addCustom(b)
        assertEquals(listOf("b.example"), b.hosts)
        assertTrue(runCatching { store.selectCustom(a, true) }.isFailure)
        store.selectCustom(a, false)
        store.selectCustom(b, true)
        val restored = MapSettingsStore(context)
        assertEquals(a, restored.settings.value.custom)
        assertEquals(b, restored.settings.value.movieMap)
        assertEquals("A", restored.settings.value.copy(dark = true, mapboxToken = "key").summary)
        restored.setStyle(MapStyle.GSI)
        assertNull(restored.settings.value.custom)
        assertEquals(b, restored.settings.value.movieMap)
        restored.removeCustom(b)
        assertNull(MapSettingsStore(context).settings.value.movieMap)
        assertFalse(b.file(context, "json").exists())
        restored.removeCustom(a)
    }

    @Test fun parsesStyleSourcesAndRejectsLocalReferences() {
        val style = JSONObject("""{"version":8,"glyphs":"https://fonts.example/{fontstack}/{range}.pbf",
            "sources":{"tiles":{"type":"vector","url":"https://tiles.example/data"}},
            "layers":[{"id":"bg","type":"background"}]}""")
        assertEquals(listOf("fonts.example","tiles.example"), MapImporter.hosts(style))
        for (bad in listOf("file:///private/map", "http://tiles.example", "https://user:pass@tiles.example", "content://test")) {
            style.put("sprite", bad)
            assertTrue(runCatching { MapImporter.hosts(style) }.isFailure)
        }
        assertTrue(runCatching { MapImporter.tiles("https://tiles.example/{x}/{y}", null, false) }.isFailure)
        val tiles = MapImporter.tiles("https://tiles.example/{z}/{x}/{y}", "water", false)
        assertEquals("water", tiles.getJSONArray("layers").getJSONObject(0).getString("source-layer"))
    }

    @Test fun templateImportsWithoutFetchingTiles() = runBlocking {
        val raw = context.assets.open("trode-midnight.json").bufferedReader().use { it.readText() }
        val map = MapImporter.prepare(context, MapInput.STYLE, "Midnight", "Example", true, raw, "", null)
        assertEquals(listOf("tiles.openfreemap.org"), map.hosts)
        assertEquals(10, JSONObject(map.file(context, "json").readText()).getJSONArray("layers").length())
        map.discard(context)
        assertFalse(map.file(context, "json").exists())
    }

    @Test fun localArchiveUsesPrivateCopyAndDeletesIt() = runBlocking {
        val uri = Uri.parse("content://test/maps/sample.pmtiles")
        val bytes = ByteArray(150)
        "PMTiles".toByteArray().copyInto(bytes)
        bytes[7] = 3
        bytes[99] = 2
        shadowOf(context.contentResolver).registerInputStream(uri, ByteArrayInputStream(bytes))
        val map = MapImporter.prepare(context, MapInput.PMTILES, "Local", "Example", true, "", "", uri)
        val source = JSONObject(map.file(context, "json").readText()).getJSONObject("sources").getJSONObject("base")
        assertTrue(source.getString("url").startsWith("pmtiles://file:///"))
        assertTrue(map.hosts.isEmpty())
        assertArrayEquals(bytes, map.file(context, "pmtiles").readBytes())
        map.discard(context)
        assertFalse(map.file(context, "pmtiles").exists())
    }
}
