package com.harugon.trode.ui.screens

import com.harugon.trode.timeline.DayRecords
import com.harugon.trode.ui.theme.DarkColorScheme
import com.harugon.trode.ui.theme.LightColorScheme
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * カレンダーの濃淡: どの段階の丸の上でも日付と距離の文字が読め、段階が上がるほど地の色との差が大きいこと
 */
class DayCalendarColorTest {

    @Test
    fun `ライトとダークのどちらでも、どの段階の丸の上でも文字が4・5対1を超える`() {
        listOf(LightColorScheme, DarkColorScheme).forEach { scheme ->
            // ダイアログの地の色（AlertDialogDefaults.containerColor）
            val base = scheme.surfaceContainerHigh
            (1..DayRecords.LEVELS).forEach { level ->
                val fill = recordLevelFill(level, base, scheme.primary)
                val text = readableOn(fill, scheme.onSurface, scheme.onPrimary)
                val ratio = contrastRatio(text, fill)
                assertTrue("段階 $level（${scheme.primary}）: $ratio", ratio >= 4.5f)
            }
        }
    }

    @Test
    fun `段階が上がるほど、地の色との差が大きくなる`() {
        listOf(LightColorScheme, DarkColorScheme).forEach { scheme ->
            val base = scheme.surfaceContainerHigh
            val ratios = (1..DayRecords.LEVELS).map { contrastRatio(recordLevelFill(it, base, scheme.primary), base) }
            assertTrue("$ratios", ratios.zipWithNext().all { (a, b) -> b > a })
            // 記録なし（0）は地の色のまま
            assertTrue(recordLevelFill(0, base, scheme.primary) == base)
        }
    }
}
