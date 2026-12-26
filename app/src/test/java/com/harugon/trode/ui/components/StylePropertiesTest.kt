package com.harugon.trode.ui.components

import com.google.gson.JsonArray
import com.google.gson.JsonParser
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.PropertyValue

/** ナビで上書きする前に退避した地図のプロパティを、元へ戻せる形にする */
class StylePropertiesTest {

    @Test
    fun `指定のなかったプロパティは null のまま渡し、上書きを消す`() {
        val restored = PropertyValue<Float>("fill-extrusion-opacity", null).toRestorable()
        assertEquals("fill-extrusion-opacity", restored.name)
        assertNull(restored.value)
    }

    @Test
    fun `JSON の配列で読めた式は、地図に渡せる式に直す`() {
        val json = """["interpolate",["linear"],["zoom"],5,["rgba",240,140,70,1],6,["rgba",255,204,136,1]]"""
        val read = PropertyValue<Any>("line-color", JsonParser.parseString(json) as JsonArray)
        val restored = read.toRestorable()
        assertEquals("line-color", restored.name)
        assertTrue(restored.value is Expression)
        assertArrayEquals(
            Expression.Converter.convert(json).toArray(),
            (restored.value as Expression).toArray()
        )
    }

    @Test
    fun `決まった値はそのまま返す`() {
        val read = PropertyValue("line-color", "rgba(255, 255, 255, 1)")
        assertEquals(read, read.toRestorable())
    }
}
