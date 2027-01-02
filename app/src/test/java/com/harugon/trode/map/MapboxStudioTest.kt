package com.harugon.trode.map

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class MapboxStudioTest {

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val token = "pk.eyJ1IjoidGVzdCJ9.abc"
    private val url = "mapbox://styles/someone/abc123"

    /** Studio のクラシックのテンプレートから作ったスタイルの形（中の参照は mapbox://） */
    private val classic = """{"version":8,"name":"Night walk","glyphs":"mapbox://fonts/someone/{fontstack}/{range}.pbf",
        "sprite":"mapbox://sprites/someone/abc123/xyz","sources":{"composite":{"type":"vector","url":"mapbox://mapbox.mapbox-streets-v8"}},
        "layers":[{"id":"land","type":"background","paint":{"background-color":"hsl(220, 10%, 12%)"}},
        {"id":"label","type":"symbol","source":"composite","layout":{"text-font":["DIN Pro Medium","Arial Unicode MS Regular"]}}]}"""

    @Before
    fun clear() {
        listOf("map_settings", "mapbox_token", "custom_maps").forEach {
            context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    private fun prepare(url: String = this.url, token: String? = this.token, name: String = "", code: Int = 200, body: String = classic) =
        runBlocking { MapboxStudio.prepare(name, url, token) { MapboxStudio.Response(code, body) } }

    private fun reason(action: () -> Unit): String {
        try { action() } catch (e: MapImportException) { return e.reason }
        fail("登録できてしまった")
        return ""
    }

    @Test
    fun `スタイル URL・共有用の URL・編集画面の URL から、ユーザー名とスタイルの ID だけを取り出す`() {
        listOf(
            url,
            " $url\n",
            "https://api.mapbox.com/styles/v1/someone/abc123",
            "https://api.mapbox.com/styles/v1/someone/abc123?access_token=pk.other",
            "https://api.mapbox.com/styles/v1/someone/abc123.html?title=view&access_token=pk.other&zoomwheel=true&fresh=true#2/38/-34",
            "https://api.mapbox.com/styles/v1/someone/abc123/wmts?access_token=pk.other",
            "https://api.mapbox.com/styles/v1/someone/abc123/tiles/256/{z}/{x}/{y}@2x?access_token=pk.other",
            "https://studio.mapbox.com/styles/someone/abc123/edit/#9/35/139"
        ).forEach { assertEquals(it, MapboxStudio.Link("someone/abc123", draft = false), MapboxStudio.parse(it)) }
        listOf("$url/draft", "https://api.mapbox.com/styles/v1/someone/abc123/draft.html?access_token=pk.other").forEach {
            assertEquals(it, MapboxStudio.Link("someone/abc123", draft = true), MapboxStudio.parse(it))
        }
        listOf(
            "", "mapbox://styles/someone", "https://example.com/styles/v1/someone/abc123", "http://api.mapbox.com/styles/v1/someone/abc123",
            "https://api.mapbox.com.example.com/styles/v1/someone/abc123", "mapbox://styles/../abc123", "{\"version\":8}"
        ).forEach { assertNull(it, MapboxStudio.parse(it)) }
    }

    @Test
    fun `登録した地図は、トークンを持たず、ロゴ・出典・文字の書体・明るさがスタイルに合う`() {
        val map = prepare()
        assertEquals("Night walk", map.name)
        assertEquals("自分の名前", prepare(name = " 自分の名前 ").name)
        assertEquals("someone/abc123", map.studio)
        assertEquals(listOf("api.mapbox.com"), map.hosts)
        assertFalse(map.toString().contains("pk."))
        assertFalse("動画には使わない", map.allowMovie)

        val settings = MapSettings(selected = MapStyle.GSI, custom = map, mapboxToken = token)
        assertTrue(settings.effective.requiresMapboxLogo)
        assertTrue(settings.effective.requiresAttribution)
        assertEquals("© Mapbox © OpenStreetMap", settings.credit)
        assertEquals(listOf("DIN Pro Medium", "Arial Unicode MS Regular"), settings.labelFonts)
        assertTrue(settings.isDark)
        assertEquals("https://api.mapbox.com/styles/v1/someone/abc123?access_token=$token", map.styleUri(context, token))
        assertFalse("日本の外でもそのまま使う", settings.copy(outsideJapan = true).worldInstead)
    }

    @Test
    fun `保存しても端末にトークンや写しを残さず、トークンを消すと理由を出して標準の地図に戻し、入れ直すと戻る`() {
        val store = MapSettingsStore(context)
        store.setMapboxToken(token)
        val map = prepare()
        store.addCustom(map)
        store.selectCustom(map, false)
        assertFalse(map.file(context, "json").exists())
        assertFalse(context.getSharedPreferences("custom_maps", Context.MODE_PRIVATE).all.toString().contains(token))
        assertEquals(map, MapSettingsStore(context).settings.value.custom)

        store.setMapboxToken(null)
        val locked = MapSettingsStore(context).settings.value
        assertNull(locked.custom)
        assertEquals(map, locked.locked)
        assertEquals(MapStyle.GSI, locked.effective)
        assertEquals(MapStyleOverride.NO_TOKEN, locked.override)
        assertEquals("Night walk（トークンが未設定のため国土地理院で表示中）", locked.summary)

        store.setMapboxToken(token)
        assertEquals(map, store.settings.value.custom)
        store.setStyle(MapStyle.GSI_PALE)
        assertNull(store.settings.value.custom)
        assertNull(store.settings.value.locked)
        store.removeCustom(map)
        assertTrue(MapSettingsStore(context).settings.value.customMaps.isEmpty())
    }

    @Test
    fun `使えないスタイルは、理由を分けて断る`() {
        assertTrue(reason { prepare(url = "https://example.com/style.json") }.contains("スタイル URL ではありません"))
        assertTrue(reason { prepare(url = "$url/draft") }.contains("下書き"))
        assertTrue(reason { prepare(token = null) }.contains("アクセストークンを設定"))
        assertTrue(reason { prepare(code = 401) }.contains("トークンが無効"))
        assertTrue(reason { prepare(code = 403) }.contains("非公開"))
        assertTrue(reason { prepare(code = 404) }.contains("見つからない"))
        assertTrue(reason { prepare(code = 500) }.contains("つながりません"))
        assertTrue(reason { prepare(body = "<html>") }.contains("表示できない機能"))
        // Standard を読み込むスタイルと、Standard そのもの
        val imports = """{"version":8,"imports":[{"id":"basemap","url":"mapbox://styles/mapbox/standard"}],"sources":{},"layers":[]}"""
        assertTrue(reason { prepare(body = imports) }.contains("Mapbox Standard"))
        val schema = classic.replaceFirst("{", """{"schema":{"lightPreset":{"default":"day"}},""")
        assertTrue(reason { prepare(body = schema) }.contains("Mapbox Standard"))
        // 空の imports は普通のスタイル
        assertEquals("Night walk", prepare(body = classic.replaceFirst("{", """{"imports":[],""")).name)
        // 端末の中のファイルや暗号化しない通信を参照するもの
        assertTrue(reason { prepare(body = classic.replace("mapbox://sprites", "file:///sprites")) }.contains("表示できない機能"))
    }

    @Test
    fun `通信できないときは、トークンの付いた URL を出さずに断る`() {
        val reason = reason {
            runBlocking { MapboxStudio.prepare("", url, token) { throw IOException(it) } }
        }
        assertTrue(reason.contains("つながりません"))
        assertFalse(reason.contains("pk."))
    }
}
