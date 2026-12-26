package com.harugon.trode.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityColorsTest {

    private val walkingPink = Color(0xFFDB2263)

    @Test
    fun `Trode の配色では移動手段の色を変えず、滞在は primary（土）にする`() {
        val colors = activityColors(LightColorScheme, darkTheme = false, harmonize = false)
        assertEquals(walkingPink, colors.walking.color)
        assertEquals(LightColorScheme.primary, colors.visit.color)
        assertEquals(LightColorScheme.primary, colors.visitOnMap)
        // ダークでは、同じ手段を明るい色にする
        assertEquals(Color(0xFFFF6496), activityColors(DarkColorScheme, darkTheme = true, harmonize = false).walking.color)
    }

    @Test
    fun `地図の滞在の印は、ダークでも濃い土の色のままにする`() {
        val dark = activityColors(DarkColorScheme, darkTheme = true, harmonize = false)
        assertEquals(DarkColorScheme.primary, dark.visit.color)
        assertEquals(LightColorScheme.primary, dark.visitOnMap)
    }

    @Test
    fun `滞在の明るい塗りの上のアイコンは濃い色、濃い塗りの上では白にする`() {
        assertEquals(Color.White, iconOn(LightColorScheme.primary))
        assertNotEquals(Color.White, iconOn(DarkColorScheme.primary))
    }

    @Test
    fun `Material You では移動手段の色を壁紙の色へ寄せるが、色の系統は保つ`() {
        val wallpaper = lightColorScheme(primary = Color(0xFF006D3B))  // 緑の壁紙
        val colors = activityColors(wallpaper, darkTheme = false, harmonize = true)
        val walking = colors.walking.color
        assertNotEquals(walkingPink, walking)
        // 寄せても赤みのある色のまま（赤の成分がいちばん強い）
        assertTrue(walking.red > walking.green && walking.red > walking.blue)
        assertEquals(wallpaper.primary, colors.visit.color)
    }

    @Test
    fun `Material You のダークの地図のマーカーは、淡い primary ではなく濃い色にする`() {
        val dark = darkColorScheme(primary = Color(0xFFB6C4FF), inversePrimary = Color(0xFF004EE8))
        val colors = activityColors(dark, darkTheme = true, harmonize = true)
        assertEquals(Color(0xFF004EE8).toArgb(), colors.visitOnMap.toArgb())
    }

    @Test
    fun `Material You のダークの滞在の色は、淡い primary と濃い inversePrimary の間の明るさにする`() {
        val dark = darkColorScheme(primary = Color(0xFFB6C4FF), inversePrimary = Color(0xFF004EE8))
        val visit = activityColors(dark, darkTheme = true, harmonize = true).visit.color
        assertTrue(visit.luminance() < dark.primary.luminance())
        assertTrue(visit.luminance() > dark.inversePrimary.luminance())
        // 壁紙の色のまま（この例では青の成分がいちばん強い）
        assertTrue(visit.blue > visit.red && visit.blue > visit.green)
    }

    @Test
    fun `記録なしと不明な移動の灰色はテーマから作り、ダークでは暗い背景に合わせる`() {
        val light = activityColors(LightColorScheme, darkTheme = false, harmonize = false)
        assertEquals(LightColorScheme.outline, light.gap.color)
        assertEquals(LightColorScheme.onSurfaceVariant, light.unknown.color)

        val dark = darkColorScheme()
        val darkColors = activityColors(dark, darkTheme = true, harmonize = false)
        assertEquals(dark.outline, darkColors.gap.color)
        // ダークの薄い色は暗い
        assertTrue(darkColors.gap.lightColor.luminance() < 0.5f)
        assertNotEquals(darkColors.gap.color, darkColors.unknown.color)
    }
}
