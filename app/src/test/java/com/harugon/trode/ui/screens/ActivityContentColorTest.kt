package com.harugon.trode.ui.screens

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.harugon.trode.ui.theme.DarkColorScheme
import com.harugon.trode.ui.theme.LightColorScheme
import com.harugon.trode.ui.theme.activityColors
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 移動手段の色で書く文字（場所のラベル・距離）が、薄い背景の上でも読めること
 *
 * 移動手段の色そのままで書くと、黄（走行）の札などが読みにくい。
 */
class ActivityContentColorTest {

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }

    @Test
    fun `ライトでは、どの移動手段の札の文字も薄い背景の上で4・5対1を超える`() {
        val colors = activityColors(LightColorScheme, darkTheme = false, harmonize = false)
        listOf(colors.walking, colors.running, colors.bicycle, colors.vehicle, colors.train, colors.unknownVehicle).forEach { c ->
            val text = activityContentColor(c.color, LightColorScheme.onSurface)
            val ratio = contrast(text, c.lightColor)
            assertTrue("${c.color} の札の文字: $ratio", ratio >= 4.5f)
            // 画面の背景の上（距離の文字）でも読める
            assertTrue(contrast(text, LightColorScheme.background) >= 4.5f)
        }
    }

    @Test
    fun `ダークでは、色を透かした暗い札の上で4・5対1を超える`() {
        val colors = activityColors(DarkColorScheme, darkTheme = true, harmonize = false)
        listOf(colors.walking, colors.running, colors.bicycle, colors.vehicle, colors.train, colors.unknownVehicle).forEach { c ->
            val text = activityContentColor(c.color, DarkColorScheme.onSurface)
            val container = c.color.copy(alpha = 0.24f).compositeOver(DarkColorScheme.surface)
            val ratio = contrast(text, container)
            assertTrue("${c.color} の札の文字: $ratio", ratio >= 4.5f)
        }
    }

    @Test
    fun `文字の色は移動手段の色合いを残す（ピンクはピンクのまま）`() {
        val colors = activityColors(LightColorScheme, darkTheme = false, harmonize = false)
        val walking = activityContentColor(colors.walking.color, LightColorScheme.onSurface)
        assertTrue(walking.red > walking.green && walking.red > walking.blue)
    }
}
