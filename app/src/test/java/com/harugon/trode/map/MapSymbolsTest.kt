package com.harugon.trode.map

import com.harugon.trode.map.MapSymbols.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 地理院のスタイル（pale.json・std.json）にある書き方で確かめる */
class MapSymbolsTest {

    @Test
    fun `記号を描かない文字だけのレイヤーはそのまま`() {
        assertEquals(Action.KEEP, MapSymbols.action(hasIcon = false, textField = arrayOf("get", "name")))
        assertEquals(Action.KEEP, MapSymbols.action(hasIcon = false, textField = null))
    }

    @Test
    fun `学校や神社のように記号だけのレイヤーはレイヤーごと隠す`() {
        assertEquals(Action.HIDE_LAYER, MapSymbols.action(hasIcon = true, textField = null))
        assertEquals(Action.HIDE_LAYER, MapSymbols.action(hasIcon = true, textField = ""))
    }

    @Test
    fun `県庁所在地の点と都市名は記号だけを消し、地名は残す`() {
        assertEquals(Action.HIDE_ICON, MapSymbols.action(hasIcon = true, textField = arrayOf("get", "name")))
        // 小縮尺の都市名は knj に入っている
        assertEquals(Action.HIDE_ICON, MapSymbols.action(hasIcon = true, textField = arrayOf("get", "knj")))
        // MapLibre が format で包んでも同じ
        assertEquals(
            Action.HIDE_ICON,
            MapSymbols.action(hasIcon = true, textField = arrayOf("format", arrayOf("get", "name"), emptyMap<String, Any>()))
        )
    }

    @Test
    fun `標高点の高さや国道番号は記号がないと数字だけが浮くので、レイヤーごと隠す`() {
        // 古い書き方 "{alti}" と、MapLibre が式に直したもの
        assertEquals(Action.HIDE_LAYER, MapSymbols.action(hasIcon = true, textField = "{alti}"))
        assertEquals(Action.HIDE_LAYER, MapSymbols.action(hasIcon = true, textField = arrayOf("to-string", arrayOf("get", "alti"))))
        assertEquals(Action.HIDE_LAYER, MapSymbols.action(hasIcon = true, textField = "{nRNo}"))
        // 三角点の高さ（入れ子の式）
        val triangulation = arrayOf(
            "to-string",
            arrayOf("/", arrayOf("round", arrayOf("*", arrayOf("to-number", arrayOf("get", "alti")), 1)), 1)
        )
        assertEquals(Action.HIDE_LAYER, MapSymbols.action(hasIcon = true, textField = triangulation))
    }

    @Test
    fun `式の中で読む属性名を入れ子までたどる`() {
        assertEquals(setOf("alti", "dspPos"), MapSymbols.readFields(arrayOf("case", arrayOf("get", "dspPos"), arrayOf("get", "alti"))))
        assertEquals(setOf("altiDpth"), MapSymbols.readFields("{altiDpth}"))
        assertEquals(setOf("name"), MapSymbols.readFields(listOf("get", "name")))
        assertEquals(emptySet<String>(), MapSymbols.readFields(null))
    }

    @Test
    fun `記号を隠すのは淡色と写真だけで、標準の地図とほかの地図は元のまま`() {
        assertTrue(MapStyle.GSI_PALE.hidesMapSymbols)
        assertTrue(MapStyle.GSI_PHOTO.hidesMapSymbols)
        assertFalse(MapStyle.GSI.hidesMapSymbols)
        MapStyle.entries.filterNot { it.isGsi }.forEach { assertFalse(it.name, it.hidesMapSymbols) }
    }

    @Test
    fun `起伏の陰影は標準と淡色に敷き、写真とほかの地図には敷かない`() {
        assertTrue(MapStyle.GSI.hasHillshade)
        assertTrue(MapStyle.GSI_PALE.hasHillshade)
        assertFalse(MapStyle.GSI_PHOTO.hasHillshade)
        MapStyle.entries.filterNot { it.isGsi }.forEach { assertFalse(it.name, it.hasHillshade) }
        assertTrue(GSI_HILLSHADE_TILES.startsWith("https://cyberjapandata.gsi.go.jp/xyz/hillshademap/"))
    }
}
