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
    fun `国土地理院を選んでいても、日本の外を含む地図は世界の地図にし、選んだ設定は変えない`() {
        for (style in listOf(MapStyle.GSI, MapStyle.GSI_PALE, MapStyle.GSI_PHOTO)) {
            val settings = MapSettings(selected = style)
            assertFalse(settings.worldInstead)
            val abroad = settings.copy(outsideJapan = true)
            assertEquals(MapStyle.OPENFREEMAP_LIBERTY, abroad.effective)
            assertTrue(abroad.worldInstead)
            assertEquals(style, abroad.selected)
            assertEquals(MapStyleOverride.NONE, abroad.override)
        }
        // Mapbox を選んだがトークンがなく、国土地理院になる人も同じ
        assertEquals(MapStyle.OPENFREEMAP_LIBERTY, MapSettings(selected = MapStyle.MAPBOX_LIGHT, outsideJapan = true).effective)
    }

    @Test
    fun `世界の地図を選んでいれば、日本の外でもそのまま`() {
        listOf(
            MapSettings(selected = MapStyle.OPENFREEMAP_LIBERTY),
            MapSettings(selected = MapStyle.MAPBOX_OUTDOORS, mapboxToken = token),
            MapSettings(selected = MapStyle.GSI, mapboxToken = token, dark = true)
        ).forEach {
            assertFalse(it.japanOnly)
            assertEquals(it.effective, it.copy(outsideJapan = true).effective)
            assertFalse(it.copy(outsideJapan = true).worldInstead)
        }
    }

    @Test
    fun `選択画面は、世界と日本だけに分け、使い始めた国に合うほうを先に出す`() {
        assertEquals(listOf(MapCoverage.JAPAN, MapCoverage.WORLD), MapCoverage.ordered(MapStyle.DEFAULT))
        assertEquals(listOf(MapCoverage.WORLD, MapCoverage.JAPAN), MapCoverage.ordered(MapStyle.DEFAULT_WORLD))
        assertEquals(listOf(MapStyle.GSI, MapStyle.GSI_PALE, MapStyle.GSI_PHOTO), MapCoverage.JAPAN.styles)
        assertEquals(MapStyle.entries.toSet(), MapCoverage.entries.flatMap { it.styles }.toSet())
        MapCoverage.JAPAN.styles.forEach { assertTrue(it.description.startsWith("日本のみ")) }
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
