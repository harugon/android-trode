package com.harugon.trode.ui.theme

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.harugon.trode.ui.PlaceLook
import com.harugon.trode.ui.screens.activityContentColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/**
 * 場所の種類の色（一覧のアイコン・左の線・地図のピンで共通）が、読めて見分けられること
 */
class PlaceColorsTest {

    private val light = activityColors(LightColorScheme, darkTheme = false, harmonize = false)
    private val dark = activityColors(DarkColorScheme, darkTheme = true, harmonize = false)
    private val kinds = PlaceLook.entries - PlaceLook.PLACE - PlaceLook.FUEL // ガソリンスタンドは交通と同じ色

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }

    /** 見た目の色の差（Oklab の距離。0.02 で違いが分かり、0.06 あれば並べなくても別の色に見える目安） */
    private fun difference(a: Color, b: Color): Float {
        val x = a.convert(ColorSpaces.Oklab)
        val y = b.convert(ColorSpaces.Oklab)
        return sqrt((x.red - y.red).let { it * it } + (x.green - y.green).let { it * it } + (x.blue - y.blue).let { it * it })
    }

    @Test
    fun `アイコンは、どの種類の塗りの上でも3対1を超える`() {
        listOf(light, dark).forEach { colors ->
            PlaceLook.entries.forEach { look ->
                val solid = colors.place(look).solid
                val ratio = contrast(iconOn(solid), solid)
                assertTrue("$look: $ratio", ratio >= 3f)
            }
        }
    }

    @Test
    fun `種類の色で書く文字は、背景と淡い地の上で4・5対1を超える`() {
        PlaceLook.entries.forEach { look ->
            val onLight = activityContentColor(light.place(look).color, LightColorScheme.onSurface)
            assertTrue("$look（ライト）", contrast(onLight, LightColorScheme.background) >= 4.5f && contrast(onLight, light.place(look).lightColor) >= 4.5f)
            val darkColor = dark.place(look).color
            val onDark = activityContentColor(darkColor, DarkColorScheme.onSurface)
            val container = darkColor.copy(alpha = 0.24f).compositeOver(DarkColorScheme.surface)
            assertTrue("$look（ダーク）", contrast(onDark, DarkColorScheme.background) >= 4.5f && contrast(onDark, container) >= 4.5f)
        }
    }

    @Test
    fun `左の線とアイコンの色は、背景から3対1を超えて見える`() {
        PlaceLook.entries.forEach { look ->
            assertTrue("$look（ライト）", contrast(light.place(look).color, LightColorScheme.background) >= 3f)
            assertTrue("$look（ダーク）", contrast(dark.place(look).color, DarkColorScheme.background) >= 3f)
        }
    }

    @Test
    fun `種類どうしの色と、移動手段の色は見分けられる`() {
        listOf("ライト" to light, "ダーク" to dark).forEach { (name, colors) ->
            kinds.forEachIndexed { i, a ->
                kinds.drop(i + 1).forEach { b ->
                    val d = difference(colors.place(a).color, colors.place(b).color)
                    assertTrue("$name の $a と $b: $d", d >= 0.055f)
                }
                modes(colors).forEach { mode ->
                    val d = difference(colors.place(a).color, mode.color)
                    assertTrue("$name の $a と移動手段 ${mode.color}: $d", d >= 0.055f)
                }
            }
        }
    }

    @Test
    fun `移動手段どうしの色は見分けられ、背景から3対1を超えて見える`() {
        listOf("ライト" to (light to LightColorScheme), "ダーク" to (dark to DarkColorScheme)).forEach { (name, theme) ->
            val modes = modes(theme.first)
            modes.forEachIndexed { i, a ->
                val ratio = contrast(a.color, theme.second.background)
                assertTrue("$name の ${a.color}: $ratio", ratio >= 3f)
                modes.drop(i + 1).forEach { b ->
                    val d = difference(a.color, b.color)
                    assertTrue("$name の ${a.color} と ${b.color}: $d", d >= 0.055f)
                }
            }
        }
    }

    private fun modes(colors: ActivityColors) =
        listOf(colors.walking, colors.running, colors.bicycle, colors.vehicle, colors.train, colors.unknownVehicle)

    @Test
    fun `自宅と種類の分からない場所は滞在の色にし、種類のある場所の塗りはダークでも濃いままにする`() {
        assertEquals(light.visit.color, light.place(PlaceLook.HOME).color)
        assertEquals(light.visitOnMap, light.place(PlaceLook.PLACE).solid)
        assertEquals(light.place(PlaceLook.FOOD).solid, dark.place(PlaceLook.FOOD).solid)
        assertTrue(dark.place(PlaceLook.FOOD).color.luminance() > dark.place(PlaceLook.FOOD).solid.luminance())
    }

    @Test
    fun `Material You では壁紙の色へ寄せても、アイコンが読める`() {
        listOf(Color(0xFFB3261E), Color(0xFF006D3B), Color(0xFF6D5E00), Color(0xFF7D5260)).forEach { primary ->
            val colors = activityColors(lightColorScheme(primary = primary), darkTheme = false, harmonize = true)
            PlaceLook.entries.forEach { look ->
                val solid = colors.place(look).solid
                val ratio = contrast(iconOn(solid), solid)
                assertTrue("壁紙 $primary の $look: $ratio", ratio >= 3f)
            }
        }
    }
}
