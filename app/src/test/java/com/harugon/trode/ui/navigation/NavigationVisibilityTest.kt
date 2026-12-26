package com.harugon.trode.ui.navigation

import org.junit.Assert.assertEquals
import com.harugon.trode.ui.screens.settings.SettingsCategory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * 下のバー（レール）を出す画面と、リプレイの再生専用画面で隠すこと
 */
class NavigationVisibilityTest {

    @Test
    fun `下のバーの行き先だけで出す`() {
        bottomNavItems.forEach { assertTrue(shouldShowNavigation(it.route, replayFullscreen = false)) }
        // 「ここにいつ来た」は「場所」の続きとして、バーを残したまま開く
        assertTrue(shouldShowNavigation(Routes.HERE, replayFullscreen = false))
        assertFalse(shouldShowNavigation(Routes.SEARCH, replayFullscreen = false))
        assertFalse(shouldShowNavigation(null, replayFullscreen = false))
    }

    @Test
    fun `タイムラインでリプレイの再生専用画面を出している間は隠す`() {
        assertFalse(shouldShowNavigation(Screen.Timeline.route, replayFullscreen = true))
        // ほかの行き先には関係しない（再生専用画面の印が残っていても、バーは出す）
        bottomNavItems.filter { it != Screen.Timeline }.forEach {
            assertTrue(shouldShowNavigation(it.route, replayFullscreen = true))
        }
    }

    @Test
    fun `長押しした座標は、端末の言語によらず小数点を点で書く`() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("here/35.31921/-139.55050", Routes.here(35.319212, -139.5505))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun `設定から開く個別の画面は、もとのカテゴリを選んだままにする`() {
        assertEquals(SettingsCategory.DATA, settingsSubScreens[Routes.BACKUP])
        assertEquals(SettingsCategory.DISPLAY, settingsSubScreens[SettingsCategory.MAP_STYLE_ROUTE])
        (settingsSubScreens.keys + SettingsCategory.entries.map { it.route } + Screen.Settings.route)
            .forEach { assertTrue(it, isSettingsRoute(it)) }
        listOf(Screen.Timeline.route, Routes.PLACE, Routes.SEARCH, null).forEach { assertFalse(isSettingsRoute(it)) }
    }
}
