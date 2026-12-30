package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.timeline.PlaceKinds
import com.harugon.trode.timeline.PlaceListing
import com.harugon.trode.timeline.PlacesPeriod
import com.harugon.trode.ui.HeatState
import com.harugon.trode.ui.LocalWindowLayout
import com.harugon.trode.ui.PlacesUiState
import com.harugon.trode.ui.WindowLayout
import com.harugon.trode.ui.components.MapPaneScaffold
import com.harugon.trode.ui.components.ReadableLazyColumn
import com.harugon.trode.ui.screens.settings.SettingsCategory
import com.harugon.trode.ui.screens.settings.SettingsPanes
import com.harugon.trode.ui.screens.settings.SettingsSubScreen
import com.harugon.trode.ui.theme.AppNavTransitions
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 広い画面の並べ方: 右のパネルの幅と地図の保持、場所の詳細のパネル表示、統計の2列、読み物の幅、設定の個別画面
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ja-rJP-w1280dp-h800dp-land-xhdpi")
class WideLayoutUiTest {

    @get:Rule
    val compose = createComposeRule()

    private var window by mutableStateOf(WindowLayout(1280f, 800f))
    private var opened: Long? = null
    private var selected: Long? = null

    private fun listing(id: Long, name: String) = PlaceListing(
        PlaceEntity(placeId = id, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = name, poiType = "amenity=cafe", createdAt = 0, updatedAt = 0),
        visitCount = 3, totalDurationMs = 3_600_000, lastVisitAt = System.currentTimeMillis(), kind = null
    ).let { it.copy(kind = PlaceKinds.of(it.place)) }

    private fun showPlaces() {
        val places = listOf(listing(1, "珈琲店"), listing(2, "図書館"))
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                CompositionLocalProvider(LocalWindowLayout provides window) {
                    PlacesContent(
                        state = PlacesUiState(listings = places, shown = places),
                        onPeriodChange = {}, onSortChange = {}, onFilterChange = {},
                        onOpenPlace = { opened = it },
                        header = { Text("切り替え") },
                        detail = { onBack -> TextButton(onClick = onBack) { Text("詳細を閉じる") } },
                        map = { _, place, onClick, m ->
                            selected = place?.placeId
                            Box(m) { TextButton(onClick = { onClick(2) }) { Text("地図のマーカー2") } }
                        }
                    )
                }
            }
        }
    }

    @Test
    fun `広い画面で場所を選ぶと、地図を残して右のパネルに詳細を出し、戻ると一覧に戻る`() {
        showPlaces()
        compose.onNodeWithText("切り替え").assertIsDisplayed()
        compose.onNodeWithTag(placesRowTag(1)).performClick()
        compose.onNodeWithText("詳細を閉じる").assertIsDisplayed()
        compose.onNodeWithText("地図のマーカー2").assertIsDisplayed()
        compose.onNodeWithTag(placesRowTag(1)).assertDoesNotExist()
        assertEquals(null, opened)
        assertEquals(1L, selected)
        // 詳細を開いたまま別のマーカーを選んでも、戻る操作は1回で一覧に戻る
        compose.onNodeWithText("地図のマーカー2").performClick()
        compose.waitForIdle()
        assertEquals(2L, selected)
        compose.onNodeWithText("詳細を閉じる").performClick()
        compose.onNodeWithTag(placesRowTag(1)).assertIsDisplayed()
        assertEquals(null, selected)
    }

    @Test
    fun `詳細を開いたまま画面が狭くなっても、詳細を閉じない`() {
        showPlaces()
        compose.onNodeWithTag(placesRowTag(1)).performClick()
        compose.waitForIdle()
        window = WindowLayout(411f, 891f)
        compose.onNodeWithText("詳細を閉じる").assertIsDisplayed()
        compose.onNodeWithText("地図のマーカー2").assertDoesNotExist()
        window = WindowLayout(1280f, 800f)
        compose.onNodeWithText("詳細を閉じる").assertIsDisplayed()
        assertEquals(1L, selected)
    }

    @Test
    fun `狭い画面で場所を選ぶと、別の画面で開く`() {
        window = WindowLayout(411f, 891f)
        showPlaces()
        compose.onNodeWithTag(placesRowTag(1)).performClick()
        assertEquals(1L, opened)
        compose.onNodeWithText("詳細を閉じる").assertDoesNotExist()
    }

    @Test
    fun `高さの足りない画面では、期間を絞り込みの行のボタンにまとめる`() {
        window = WindowLayout(891f, 411f)
        showPlaces()
        compose.onNodeWithText("全期間").assertDoesNotExist()
        compose.onNodeWithContentDescription("期間: ${PlacesUiState().period.label}").performClick()
        compose.onNodeWithText("全期間").assertIsDisplayed()
    }

    @Test
    fun `右のパネルはタイムラインでも移動の線でも同じ幅にする`() {
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                CompositionLocalProvider(LocalWindowLayout provides window) {
                    HeatContent(HeatState(PlacesPeriod.ALL, progress = null), {}, {}, {}, false, {}, header = { Box(Modifier.fillMaxWidth().testTag("header")) })
                }
            }
        }
        compose.onNodeWithTag("header").assertWidthIsEqualTo(480.dp).assertLeftPositionInRootIsEqualTo(800.dp)
    }

    @Test
    fun `右のパネルを隠しても地図を作り直さない`() {
        var created = 0
        var pane by mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalWindowLayout provides window) {
                MapPaneScaffold(
                    showMap = true, showPane = pane,
                    map = { m ->
                        remember { created++ }
                        Box(m.testTag("map"))
                    },
                    pane = { Box(it) { Text("一覧") } }
                )
            }
        }
        compose.onNodeWithTag("map").assertWidthIsEqualTo(800.dp)
        pane = false
        compose.onNodeWithText("一覧").assertDoesNotExist()
        compose.onNodeWithTag("map").assertWidthIsEqualTo(1280.dp)
        assertEquals(1, created)
    }

    private fun showStats() = compose.setContent {
        TrodeTheme(darkTheme = false) {
            StatsGrid {
                statsTop(it, selector = { Text("期間") }, recap = null, header = { Text("見出し") })
                item { Box(Modifier.fillMaxWidth().height(200.dp).testTag("a")) }
                item { Box(Modifier.fillMaxWidth().height(200.dp).testTag("b")) }
            }
        }
    }

    @Test
    fun `広い画面の統計はカードを2列に並べ、全体の幅を抑える`() {
        showStats()
        val a = compose.onNodeWithTag("a").getUnclippedBoundsInRoot()
        val b = compose.onNodeWithTag("b").getUnclippedBoundsInRoot()
        assertEquals(a.top, b.top)
        assertTrue(b.left > a.right)
        assertTrue("全体の幅 ${b.right - a.left}", b.right - a.left <= 1120.dp)
    }

    @Test
    @Config(qualifiers = "ja-rJP-w411dp-h891dp-xhdpi")
    fun `スマートフォンの統計は1列のまま`() {
        showStats()
        val a = compose.onNodeWithTag("a").getUnclippedBoundsInRoot()
        val b = compose.onNodeWithTag("b").getUnclippedBoundsInRoot()
        assertEquals(a.left, b.left)
        assertTrue(b.top > a.bottom)
    }

    @Test
    fun `一覧の画面は 840dp までにして中央に置く`() {
        compose.setContent { ReadableLazyColumn { item { Box(Modifier.fillMaxWidth().height(48.dp).testTag("row")) } } }
        compose.onNodeWithTag("row").assertWidthIsEqualTo(840.dp).assertLeftPositionInRootIsEqualTo(220.dp)
    }

    @Test
    fun `設定の個別の画面は、もとのカテゴリを選んだ一覧を残して右に出す`() {
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                SettingsPanes(true, SettingsCategory.DATA, menu = { Text("一覧 ${it?.title}") }) { Text("バックアップと復元") }
            }
        }
        compose.onNodeWithText("一覧 ${SettingsCategory.DATA.title}").assertIsDisplayed()
        compose.onNodeWithText("バックアップと復元").assertIsDisplayed()
    }

    @Test
    fun `広い画面の設定でカテゴリを移ると、画面全体ではなく右の詳細だけを動かす`() {
        lateinit var nav: NavHostController
        compose.setContent {
            nav = rememberNavController()
            val transitions = remember { AppNavTransitions(emptySet()) { _, _ -> true } }
            NavHost(
                nav, startDestination = "a",
                enterTransition = transitions.enter, exitTransition = transitions.exit,
                popEnterTransition = transitions.popEnter, popExitTransition = transitions.popExit
            ) {
                listOf("a", "b").forEach { route ->
                    composable(route) {
                        SettingsPanes(true, SettingsCategory.DATA, menu = { Text("一覧 $route") }) {
                            Box(Modifier.animateEnterExit(AppNavTransitions.paneEnter, AppNavTransitions.paneExit)) { Text("詳細 $route") }
                        }
                    }
                }
            }
        }
        val left = compose.onNodeWithText("一覧 a").getUnclippedBoundsInRoot().left
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { nav.navigate("b") }
        // 入れ替わる途中でも、一覧は横にずれない
        repeat(4) {
            compose.mainClock.advanceTimeBy(32)
            compose.onAllNodesWithText("一覧 b").fetchSemanticsNodes().forEach { assertEquals(left.value * compose.density.density, it.boundsInRoot.left, 0.5f) }
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithText("詳細 b").assertIsDisplayed()
        compose.onNodeWithText("詳細 a").assertDoesNotExist()
    }

    @Test
    fun `タイムラインから開いた記録の確認は、設定の一覧を添えずに出す`() {
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                CompositionLocalProvider(LocalWindowLayout provides window) {
                    SettingsSubScreen(home = null, parent = SettingsCategory.QUALITY, onSelect = {}, detailModifier = Modifier) {
                        Box(Modifier.fillMaxWidth().height(48.dp).testTag("content"))
                    }
                }
            }
        }
        compose.onNodeWithTag("content").assertWidthIsEqualTo(1280.dp)
        compose.onAllNodesWithText("設定").assertCountEquals(0)
    }
}
