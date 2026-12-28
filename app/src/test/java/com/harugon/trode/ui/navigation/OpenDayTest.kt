package com.harugon.trode.ui.navigation

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.harugon.trode.ui.MainViewModel
import com.harugon.trode.ui.TimelineFocus
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.TimelineTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

/** ほかの画面から開いた日は、その画面の上に重なり、戻ると元の画面に戻ること */
@RunWith(RobolectricTestRunner::class)
class OpenDayTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `開いた日と区間がルートで届き、戻ると開いた元の画面に戻る`() {
        lateinit var nav: NavHostController
        val target = TimelineTarget(LocalDate.of(2026, 11, 20), TimelineFocus(TimelineItem.Kind.VISIT, 1_000L, 2_000L, placeId = 3))
        compose.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = Screen.Timeline.route) {
                composable(Screen.Timeline.route) { Text("タイムライン") }
                composable(Routes.QUALITY) { Text("記録の品質") }
                composable(Routes.DAY) { Text("開いた日") }
            }
        }
        compose.runOnIdle { nav.navigate(Routes.quality()) }
        compose.runOnIdle { nav.navigate(Routes.day(target)) }
        compose.onNodeWithText("開いた日").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(target, TimelineTarget.decode(nav.currentBackStackEntry!!.arguments!!.getString(MainViewModel.ARG_TARGET)))
            assertFalse("下のバーは出さない", shouldShowNavigation(nav.currentDestination!!.route, replayFullscreen = false))
            assertTrue(nav.popBackStack())
        }
        compose.onNodeWithText("記録の品質").assertIsDisplayed()
    }

    @Test
    fun `開いた日から「ここにいつ来た」へ進んでも、下のバーでタブの中身に戻れる`() {
        lateinit var nav: NavHostController
        val day = Routes.day(TimelineTarget(LocalDate.of(2026, 11, 20)))
        val here = Routes.here(35.0, 139.0)
        compose.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = Screen.Timeline.route) {
                composable(Screen.Timeline.route) { Text("タイムライン") }
                composable(Screen.Places.route) { Text("場所") }
                composable(Routes.QUALITY) { Text("記録の品質") }
                composable(Routes.HERE) { Text("ここにいつ来た") }
                composable(Routes.DAY) { Text("開いた日") }
            }
        }
        fun open(vararg routes: String) = routes.forEach { route -> compose.runOnIdle { nav.navigate(route) } }
        fun tab(screen: Screen) {
            compose.runOnIdle { nav.openTab(screen) }
            compose.onNodeWithText(screen.title).assertIsDisplayed()
        }
        open(here, day, here)
        tab(Screen.Timeline)
        open(Routes.quality(), day, here)
        tab(Screen.Timeline)
        tab(Screen.Places)
        open(here, day, here)
        tab(Screen.Timeline)
        tab(Screen.Places)
    }
}
