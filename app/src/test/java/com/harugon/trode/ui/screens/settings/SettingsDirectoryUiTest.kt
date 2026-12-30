package com.harugon.trode.ui.screens.settings

import androidx.compose.material3.Text
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.harugon.trode.ui.navigation.Screen
import com.harugon.trode.ui.navigation.selectSetting
import com.harugon.trode.ui.navigation.settingsDestinations
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.harugon.trode.map.MapSettings
import com.harugon.trode.integration.WebhookConfig
import com.harugon.trode.ui.navigation.Routes
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ja-rJP-w411dp-h891dp-xxhdpi")
class SettingsDirectoryUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun 検索結果で地図の設定を開きクリアすると通常の一覧に戻る() {
        var route: String? = null
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                var query by remember { mutableStateOf("") }
                SettingsDirectory(query, { query = it }, null, emptyMap(), null, {}, false, { route = it }) {
                    Text("記録の状態")
                }
            }
        }
        compose.onNodeWithText("基本設定").assertIsDisplayed()
        compose.onNodeWithText("記録の状態").assertIsDisplayed()
        compose.onNodeWithText("自動バックアップに失敗しました").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextInput("Mapbox")
        compose.onNodeWithText("地図のスタイル").performClick()
        assertEquals(SettingsCategory.MAP_STYLE_ROUTE, route)
        compose.onNodeWithText("基本設定").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextReplacement("該当なし")
        compose.onNodeWithText("一致する設定がありません", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("検索をクリア").performClick()
        compose.onNodeWithText("基本設定").assertIsDisplayed()
    }

    @Test
    fun 問題があるときだけ権限とバックアップの対処を開ける() {
        var opened = false
        var route: String? = null
        compose.setContent {
            TrodeTheme(darkTheme = true) {
                SettingsDirectory("", {}, null, emptyMap(), "権限がありません", { opened = true }, true, { route = it }) {}
            }
        }
        compose.onNodeWithText("権限がありません").performClick()
        assertTrue(opened)
        compose.onNodeWithText("自動バックアップに失敗しました").performClick()
        assertEquals(Routes.BACKUP, route)
    }

    @Test
    @Config(qualifiers = "ja-rJP-w1000dp-h840dp-land-xhdpi")
    fun 横画面でカテゴリを切り替えて幅を狭くすると詳細だけが残る() {
        var wide by mutableStateOf(true)
        compose.setContent {
            TrodeTheme(darkTheme = true) {
                var category by remember { mutableStateOf<SettingsCategory?>(null) }
                SettingsPanes(wide, category, menu = { selected ->
                    SettingsCategoryCard(SettingsGroup.BASIC, selected, emptyMap()) { category = it }
                }) { Text("詳細 ${it.title}") }
            }
        }
        compose.onNodeWithText("記録とセンサー").assertIsSelected()
        compose.onNodeWithText("地図と表示").performClick()
        compose.onNodeWithText("地図と表示").assertIsSelected()
        compose.onNodeWithText("詳細 地図と表示").assertIsDisplayed()
        compose.runOnIdle { wide = false }
        compose.onNodeWithText("記録とセンサー").assertDoesNotExist()
        compose.onNodeWithText("詳細 地図と表示").assertIsDisplayed()
    }

    @Test
    fun トークン設定済みでも地図画面から編集できる() {
        var edit = false
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                AppliedStyleCard(MapSettings(mapboxToken = "pk.example.test"), false, {}, { edit = true })
            }
        }
        compose.onNodeWithText("Mapbox アクセストークン").performClick()
        assertTrue(edit)
        compose.onNodeWithText("ダークのときは地図も暗くする").assertIsOff()
    }

    @Test
    fun データ管理の削除は確認のある別の画面を開く() {
        var route: String? = null
        compose.setContent {
            TrodeTheme(darkTheme = false) { DataSettingsScreen({}, { route = it }) }
        }
        compose.onNodeWithText("すべてのデータを削除").assertDoesNotExist()
        compose.onNodeWithText("データの削除").performScrollTo().performClick()
        assertEquals(SettingsCategory.DELETE_ROUTE, route)
    }

    @Test
    fun 一覧でカテゴリを切り替えてから戻ると検索語を保持した設定トップになる() {
        lateinit var nav: NavHostController
        compose.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = Screen.Settings.route) {
                settingsDestinations(nav) { home, category, section ->
                    Text("${category?.title} / ${section?.name} / ${home?.savedStateHandle?.get<String>("settingsQuery")}")
                }
            }
        }
        compose.runOnIdle {
            nav.currentBackStackEntry!!.savedStateHandle["settingsQuery"] = "写真"
            nav.selectSetting(SettingsCategory.ABOUT.route)
        }
        compose.onNodeWithText("アプリについて / null / 写真").assertExists()
        compose.runOnIdle { nav.selectSetting(searchSettings("写真 タイムライン").single().destination) }
        compose.onNodeWithText("地図と表示 / PHOTOS / 写真").assertExists()
        compose.runOnIdle { assertTrue(nav.popBackStack()) }
        compose.onNodeWithText("null / null / 写真").assertExists()
    }

    @Test
    fun 設定のトップを通らずに開いたカテゴリも表示でき戻ると元の画面になる() {
        lateinit var nav: NavHostController
        compose.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = Screen.Timeline.route) {
                composable(Screen.Timeline.route) { Text("タイムライン") }
                settingsDestinations(nav) { home, category, _ -> Text("${category?.title} / ${home != null}") }
            }
        }
        // タイムラインから開いた「記録の問題」は、設定のトップを通らずにここを開く
        SettingsCategory.entries.forEach { category ->
            compose.runOnIdle { nav.navigate(category.route) }
            compose.onNodeWithText("${category.title} / false").assertExists()
            compose.runOnIdle { assertTrue(nav.popBackStack()) }
            compose.onNodeWithText("タイムライン").assertExists()
        }
    }

    @Test
    fun 外部連携はオフでも送信先を編集でき送信前に同意が必要() {
        var config by mutableStateOf(WebhookConfig())
        var askedForUrl = false
        var askedForConsent = false
        var disabled = false
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                var expanded by remember { mutableStateOf(false) }
                WebhookPanel(
                    config, false, expanded, { expanded = it }, { disabled = true },
                    { askedForUrl = true }, { askedForConsent = true }
                ) { Text("送信先URL") }
            }
        }
        compose.onNodeWithText("送信先URL").assertDoesNotExist()
        compose.onNodeWithText("Webhook で送信").assertIsOff().performClick()
        assertTrue(askedForUrl)
        assertFalse(askedForConsent)
        compose.onNodeWithText("送信設定と履歴を表示").performClick()
        compose.onNodeWithText("送信先URL").assertIsDisplayed()
        compose.runOnIdle { config = WebhookConfig(url = "https://example.org/hook/private?key=secret") }
        assertEquals("example.org", destinationHost(config.url))
        compose.onNodeWithText("Webhook で送信").performClick().assertIsOff()
        assertTrue(askedForConsent)
        compose.runOnIdle { config = config.copy(enabled = true) }
        compose.onNodeWithText("Webhook で送信").assertIsOn().performClick()
        assertTrue(disabled)
    }
}
