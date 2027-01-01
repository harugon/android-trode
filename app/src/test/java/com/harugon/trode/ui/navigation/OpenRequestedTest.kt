package com.harugon.trode.ui.navigation

import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 通知・ウィジェットから開いた画面からも、下のバーでほかのタブへ移れること */
@RunWith(RobolectricTestRunner::class)
class OpenRequestedTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var nav: NavHostController

    private fun start() = compose.setContent {
        nav = rememberNavController()
        NavHost(nav, startDestination = Screen.Timeline.route) {
            bottomNavItems.forEach { screen -> composable(screen.route) { Text(screen.route) } }
            composable(Routes.BACKUP) { Text("バックアップ") }
        }
    }

    private fun request(destination: AppDestination, opened: String) {
        compose.runOnIdle { nav.openRequested(destination) }
        assertShown(opened)
    }

    private fun assertShown(route: String) = compose.runOnIdle { assertEquals(route, nav.currentDestination?.route) }

    /** 下のバーで順に移り、そのつど押したタブが出ること */
    private fun assertTabsOpen(vararg screens: Screen) = screens.forEach { screen ->
        compose.runOnIdle { nav.openTab(screen) }
        assertShown(screen.route)
    }

    @Test
    fun `通知から設定を開いても、タイムラインのタブで戻れる`() {
        start()
        request(AppDestination.RECORDING_SETTINGS, Screen.Settings.route)
        assertTabsOpen(Screen.Timeline, Screen.Settings, Screen.Timeline)
    }

    @Test
    fun `通知から設定を開いてほかのタブへ移っても、タイムラインのタブで戻れる`() {
        start()
        request(AppDestination.RECORDING_SETTINGS, Screen.Settings.route)
        assertTabsOpen(Screen.Places, Screen.Timeline, Screen.Stats, Screen.Timeline)
    }

    @Test
    fun `タブを使ったあとに通知から設定を開いても、タイムラインのタブで戻れる`() {
        start()
        assertTabsOpen(Screen.Places, Screen.Timeline)
        request(AppDestination.RECORDING_SETTINGS, Screen.Settings.route)
        assertTabsOpen(Screen.Timeline, Screen.Places, Screen.Timeline)
        assertTabsOpen(Screen.Places)
        request(AppDestination.RECORDING_SETTINGS, Screen.Settings.route)
        assertTabsOpen(Screen.Timeline)
    }

    @Test
    fun `通知から開いたバックアップは設定トップに戻り、そこからタイムラインのタブで戻れる`() {
        start()
        request(AppDestination.BACKUP, Routes.BACKUP)
        compose.runOnIdle { assertTrue(nav.popBackStack()) }
        assertShown(Screen.Settings.route)
        assertTabsOpen(Screen.Timeline, Screen.Places, Screen.Timeline)
    }

    @Test
    fun `タイムラインを頼まれたら、上に重ねた画面を閉じる`() {
        start()
        request(AppDestination.BACKUP, Routes.BACKUP)
        request(AppDestination.TIMELINE, Screen.Timeline.route)
        assertTabsOpen(Screen.Settings, Screen.Timeline)
    }
}
