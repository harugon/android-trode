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

    @Test fun overlayTextAndColorsFollowTheImportedStyle() = runBlocking {
        val raw = context.assets.open("trode-midnight.json").bufferedReader().use { it.readText() }
        val dark = MapImporter.prepare(context, MapInput.STYLE, "Midnight", "Example", true, raw, "", null)
        val shown = MapSettings(selected = MapStyle.GSI, custom = dark)
        assertTrue(shown.isDark)
        assertEquals(listOf("Noto Sans Regular"), shown.labelFonts)
        assertEquals("Midnight" to "Example", shown.label to shown.credit)
        dark.discard(context)

        // 文字の配信元がない地図では、場所の名前を重ねない（印まで消えるため）
        val raster = MapImporter.prepare(context, MapInput.XYZ, "A", "B", false, "https://a.example/{z}/{x}/{y}.png", "", null)
        assertTrue(MapSettings(custom = raster).labelFonts.isEmpty())
        assertFalse(MapSettings(custom = raster).isDark)
        raster.discard(context)
        assertEquals(MapStyle.GSI.labelFonts, MapSettings(selected = MapStyle.GSI).labelFonts)
    }

    @Test fun readsOnlyFontsAndColorsThatAreCertain() {
        fun style(font: String, color: String = "#fff", glyphs: String = "https://f.example/{fontstack}/{range}.pbf") = JSONObject(
            """{"glyphs":"$glyphs","layers":[{"type":"background","paint":{"background-color":"$color"}},
                {"type":"symbol","layout":{"text-font":$font}}]}"""
        )
        assertEquals(listOf("A", "B"), MapImporter.labelFonts(style("""["A","B"]""")))
        assertEquals(listOf("A"), MapImporter.labelFonts(style("""["literal",["A"]]""")))
        assertTrue(MapImporter.labelFonts(style("""["get","font"]""")).isEmpty())
        assertTrue(MapImporter.labelFonts(style("""["step",["zoom"],["literal",["A"]],8,["literal",["B"]]]""")).isEmpty())
        assertTrue(MapImporter.labelFonts(style("""["A"]""", glyphs = "")).isEmpty())
        assertEquals(listOf(true, true, false, false), listOf("#123", "#162135", "#F8F4F0", "black").map { MapImporter.isDark(style("[]", it)) })
    }

    @Test fun readsTheColorsThatMapboxStudioWrites() {
        fun dark(color: Any) = MapImporter.isDark(JSONObject().put("layers", org.json.JSONArray().put(
            JSONObject().put("type", "background").put("paint", JSONObject().put("background-color", color)))))
        assertTrue(dark("hsl(220, 1%, 11%)"))
        assertTrue(dark("hsla(230, 60%, 20%, 1)"))
        assertTrue(dark("rgb(12, 20, 30)"))
        assertFalse(dark("hsl(60, 20%, 85%)"))
        assertFalse(dark("hsl(55, 100%, 50%)"))
        assertFalse(dark("rgba(240, 240, 230, 1)"))
        // 縮尺で変わる色は、引いたときの色で決める
        assertTrue(dark(org.json.JSONArray("""["interpolate",["linear"],["zoom"],9,"hsl(0,0%,8%)",13,"hsl(0,0%,90%)"]""")))
        assertFalse(dark("hsl(a, b, c)"))
    }
}
