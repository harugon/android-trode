package com.harugon.trode.map

import org.junit.Assert.*
import org.junit.Test

class MapLabelSizeTest {
    @Test
    fun 端末で文字を大きくしているときだけ合わせ大きすぎる倍率は止める() {
        assertNull(MapLabelSize.scale(1.0f))
        assertNull(MapLabelSize.scale(0.85f))
        assertNull(MapLabelSize.scale(Float.NaN))
        assertEquals(1.3f, MapLabelSize.scale(1.3f)!!, 0f)
        assertEquals(1.6f, MapLabelSize.scale(2.0f)!!, 0f)
    }

    @Test
    fun ズームの式は外側を保って各段の大きさに掛ける() {
        val interpolate = arrayOf<Any?>("interpolate", arrayOf("linear"), arrayOf("zoom"), 10.0, 12.0, 16.0, arrayOf("get", "size"))
        assertEquals(
            """["interpolate",["linear"],["zoom"],10,18,16,["*",1.5,["get","size"]]]""",
            MapLabelSize.toJson(MapLabelSize.scaledExpression(interpolate, 1.5f))
        )
        val step = arrayOf<Any?>("step", arrayOf("zoom"), 10.0, 14.0, 12.0)
        assertEquals("""["step",["zoom"],15,14,18]""", MapLabelSize.toJson(MapLabelSize.scaledExpression(step, 1.5f)))
    }

    @Test
    fun ズームを使わない式は掛け算で包む() {
        val match = arrayOf<Any?>("match", arrayOf("get", "kind"), "city", 14.0, 11.0)
        assertEquals(
            """["*",1.5,["match",["get","kind"],"city",14,11]]""",
            MapLabelSize.toJson(MapLabelSize.scaledExpression(match, 1.5f))
        )
    }

    @Test
    fun JSONの文字列と小数とオブジェクトを書ける() {
        assertEquals("""["a\"b",1.25,true,null,{"k":2}]""", MapLabelSize.toJson(arrayOf("a\"b", 1.25, true, null, mapOf("k" to 2))))
    }
}
