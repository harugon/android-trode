package com.harugon.trode.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapStyleTest {

    private val token = "pk.eyJ1IjoidGVzdCJ9.abc-DEF_123"

    @Test
    fun `国土地理院はトークンなしで今までと同じスタイルを読む`() {
        assertEquals(
            "https://gsi-cyberjapan.github.io/gsivectortile-mapbox-gl-js/std.json",
            MapStyle.GSI.styleUri(null)
        )
        assertEquals(17.0, MapStyle.GSI.maxZoom, 0.0)
        assertFalse(MapStyle.GSI.requiresAttribution)
        assertFalse(MapStyle.GSI.requiresMapboxLogo)
        assertEquals(MapStyle.GSI, MapStyle.DEFAULT)
    }

    @Test
    fun `国土地理院の淡色と写真もトークン不要で、見本は同じ地図の画像タイル`() {
        assertEquals("https://gsi-cyberjapan.github.io/gsivectortile-mapbox-gl-js/pale.json", MapStyle.GSI_PALE.styleUri(null))
        // 写真は標準地図を読み、文字だけを残して写真を下に敷く
        assertEquals(MapStyle.GSI.styleUri(null), MapStyle.GSI_PHOTO.styleUri(null))
        val x = MapStyle.tileX(MapStyle.PREVIEW_LONGITUDE, MapStyle.PREVIEW_ZOOM)
        val y = MapStyle.tileY(MapStyle.PREVIEW_LATITUDE, MapStyle.PREVIEW_ZOOM)
        assertEquals("https://cyberjapandata.gsi.go.jp/xyz/pale/15/$x/$y.png", MapStyle.GSI_PALE.previewTileUrl(null))
        assertEquals("https://cyberjapandata.gsi.go.jp/xyz/seamlessphoto/15/$x/$y.jpg", MapStyle.GSI_PHOTO.previewTileUrl(null))
        listOf(MapStyle.GSI, MapStyle.GSI_PALE, MapStyle.GSI_PHOTO).forEach {
            assertTrue(it.isGsi)
            assertFalse(it.requiresToken)
            assertFalse(it.isDark)
            assertEquals("国土地理院", it.credit)
            assertEquals(listOf("NotoSansCJKjp-Regular"), it.labelFonts)
            assertEquals(it, MapStyle.fromKey(it.key))
        }
        assertFalse(MapStyle.OPENFREEMAP_LIBERTY.isGsi)
        assertEquals(MapStyle.entries.size, MapStyle.entries.map { it.key }.toSet().size)
    }

    @Test
    fun `OpenFreeMap Liberty は GPS Debugger と同じ URL でトークン不要`() {
        val style = MapStyle.OPENFREEMAP_LIBERTY
        assertEquals("https://tiles.openfreemap.org/styles/liberty", style.styleUri(null))
        assertEquals(style.styleUri(null), style.styleUri(token))
        assertEquals("openfreemap_liberty", style.key)
        assertEquals(20.0, style.maxZoom, 0.0)
        assertFalse(style.requiresToken)
        assertTrue(style.requiresAttribution)
        assertFalse(style.requiresMapboxLogo)
        assertEquals(listOf("Noto Sans Regular"), style.labelFonts)
        // OpenFreeMap の Liberty はベクタースタイルで、PNG の見本タイルは提供しない。
        assertNull(style.previewTileUrl(null))
        assertEquals(style, MapStyle.effective(style, null))
    }

    @Test
    fun `Mapbox は https の styles API にトークンを付けて読み、mapbox スキームは使わない`() {
        val expected = mapOf(
            MapStyle.MAPBOX_LIGHT to "light-v11",
            MapStyle.MAPBOX_OUTDOORS to "outdoors-v12",
            MapStyle.MAPBOX_DARK to "dark-v11",
            MapStyle.MAPBOX_STREETS to "streets-v12"
        )
        expected.forEach { (style, id) ->
            assertEquals(
                "https://api.mapbox.com/styles/v1/mapbox/$id?access_token=$token",
                style.styleUri(" $token ")
            )
            assertTrue(style.requiresToken)
            assertTrue(style.requiresAttribution)
            assertTrue(style.requiresMapboxLogo)
            assertEquals(20.0, style.maxZoom, 0.0)
        }
        assertTrue(MapStyle.entries.none { it.styleUriBase.startsWith("mapbox://") })
    }

    @Test
    fun `トークンが未設定なら Mapbox は読めず、国土地理院に戻す`() {
        assertNull(MapStyle.MAPBOX_DARK.styleUri(null))
        assertNull(MapStyle.MAPBOX_DARK.styleUri("  "))
        assertEquals(MapStyle.GSI, MapStyle.effective(MapStyle.MAPBOX_DARK, null))
        assertEquals(MapStyle.MAPBOX_DARK, MapStyle.effective(MapStyle.MAPBOX_DARK, token))
        assertEquals(MapStyle.GSI, MapStyle.effective(MapStyle.GSI, token))
    }

    @Test
    fun `見本のタイルは東京駅のあたりの同じタイルで、Mapbox はトークンがなければ取らない`() {
        assertEquals(29105, MapStyle.tileX(MapStyle.PREVIEW_LONGITUDE, MapStyle.PREVIEW_ZOOM))
        assertEquals(12903, MapStyle.tileY(MapStyle.PREVIEW_LATITUDE, MapStyle.PREVIEW_ZOOM))

        assertEquals("https://cyberjapandata.gsi.go.jp/xyz/std/15/29105/12903.png", MapStyle.GSI.previewTileUrl(null))
        assertEquals(
            "https://api.mapbox.com/styles/v1/mapbox/outdoors-v12/tiles/256/15/29105/12903@2x?access_token=$token",
            MapStyle.MAPBOX_OUTDOORS.previewTileUrl(token)
        )
        assertNull(MapStyle.MAPBOX_OUTDOORS.previewTileUrl(null))
    }

    @Test
    fun `保存したスタイルの値を読み、知らない値は国土地理院にする`() {
        MapStyle.entries.forEach { assertEquals(it, MapStyle.fromKey(it.key)) }
        assertEquals(MapStyle.GSI, MapStyle.fromKey(null))
        assertEquals(MapStyle.GSI, MapStyle.fromKey("mapbox_satellite"))
    }

    @Test
    fun `トークンは公開トークンだけを受け付ける`() {
        assertNull(MapboxToken.formatProblem(token))
        assertNull(MapboxToken.formatProblem("  $token\n"))
        assertTrue(MapboxToken.formatProblem("sk.eyJ1Ijoi")!!.contains("シークレット"))
        assertTrue(MapboxToken.formatProblem("abc")!!.contains("pk."))
        assertTrue(MapboxToken.formatProblem("")!!.isNotEmpty())
        assertTrue(MapboxToken.formatProblem("pk.abc def")!!.contains("空白"))
    }

    @Test
    fun `国土地理院の地図は出典を文字で出し、ほかの地図は出さない`() {
        for (style in listOf(MapStyle.GSI, MapStyle.GSI_PALE, MapStyle.GSI_PHOTO)) {
            assertEquals("出典: 地理院タイル", style.sourceCredit)
            assertEquals("https://maps.gsi.go.jp/development/ichiran.html", style.sourceCreditUrl)
        }
        for (style in MapStyle.entries.filterNot { it.isGsi }) {
            assertNull(style.sourceCredit)
            assertNull(style.sourceCreditUrl)
        }
    }
}
