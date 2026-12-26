package com.harugon.trode.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapSettingsTest {

    private val token = "pk.eyJ1IjoidGVzdCJ9.abc"

    @Test
    fun `選んだとおりに表示しているときは、スタイルの説明を出す`() {
        val settings = MapSettings(selected = MapStyle.MAPBOX_LIGHT, mapboxToken = token)
        assertEquals(MapStyleOverride.NONE, settings.override)
        assertEquals("Mapbox Light（${MapStyle.MAPBOX_LIGHT.description}）", settings.summary)
    }

    @Test
    fun `トークンがなくて国土地理院で表示しているときは、その理由を出す`() {
        val settings = MapSettings(selected = MapStyle.MAPBOX_OUTDOORS, mapboxToken = null)
        assertEquals(MapStyle.GSI, settings.effective)
        assertEquals(MapStyleOverride.NO_TOKEN, settings.override)
        assertEquals("Mapbox Outdoors（トークンが未設定のため国土地理院で表示中）", settings.summary)
    }

    @Test
    fun `ダークで Mapbox Dark にしているときは、選んだスタイルとダークの理由を出す`() {
        val settings = MapSettings(selected = MapStyle.MAPBOX_LIGHT, mapboxToken = token, dark = true)
        assertEquals(MapStyle.MAPBOX_DARK, settings.effective)
        assertEquals(MapStyleOverride.DARK_THEME, settings.override)
        assertEquals("Mapbox Light（ダークのためMapbox Darkで表示中）", settings.summary)
    }

    @Test
    fun `国土地理院を選んでダークでもトークンがなければそのまま`() {
        val settings = MapSettings(selected = MapStyle.GSI, mapboxToken = null, dark = true)
        assertEquals(MapStyleOverride.NONE, settings.override)
    }

    @Test
    fun `Mapbox Dark を選んでいればダークでも違いはない`() {
        val settings = MapSettings(selected = MapStyle.MAPBOX_DARK, mapboxToken = token, dark = true)
        assertEquals(MapStyleOverride.NONE, settings.override)
    }

    @Test
    fun `選択画面の見本は隣のタイルを並べられ、キーの要否と出典を持つ`() {
        assertEquals(
            "https://cyberjapandata.gsi.go.jp/xyz/std/15/29106/12903.png",
            MapStyle.GSI.previewTileUrl(null, offsetX = 1)
        )
        assertNull(MapStyle.MAPBOX_LIGHT.previewTileUrl(null, offsetX = 1))
        MapStyle.entries.filter { it != MapStyle.OPENFREEMAP_LIBERTY }.forEach { assertTrue(it.hasPreview) }
        // ベクターだけのスタイルは見本の画像がなく、選択画面では見本の代わりに説明を出す
        assertFalse(MapStyle.OPENFREEMAP_LIBERTY.hasPreview)
        assertNull(MapStyle.OPENFREEMAP_LIBERTY.previewTileUrl(null, offsetX = 1))

        assertEquals("国土地理院", MapStyle.GSI.credit)
        assertEquals("© OpenFreeMap © OpenMapTiles © OpenStreetMap", MapStyle.OPENFREEMAP_LIBERTY.credit)
        assertFalse(MapStyle.OPENFREEMAP_LIBERTY.usageNote.contains("トークン"))
        assertFalse(MapStyle.GSI.usageNote.contains("トークン"))
        MapStyle.entries.filter { it.requiresToken }.forEach {
            assertEquals("© Mapbox © OpenStreetMap", it.credit)
            assertTrue(it.usageNote.contains("課金"))
        }
    }
}
