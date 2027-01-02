package com.harugon.trode.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.harugon.trode.map.MapSettings
import com.harugon.trode.map.MapStyle
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 地図のスタイルの選択画面: 選んだスタイルと表示しているスタイルの違いの見せ方
 */
@RunWith(RobolectricTestRunner::class)
class MapStyleScreenUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val token = "pk.eyJ1IjoidGVzdCJ9.abc"

    @Test
    fun `トークンがないときは Mapbox を選べず、表示中は国土地理院で、その理由を出す`() {
        val settings = MapSettings(selected = MapStyle.MAPBOX_LIGHT, mapboxToken = null)
        var picked: MapStyle? = null
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                Column {
                    AppliedStyleCard(settings = settings, darkMapEnabled = true, onDarkMapChange = {}, onSetToken = {})
                    listOf(MapStyle.GSI, MapStyle.MAPBOX_LIGHT).forEach { style ->
                        MapStyleOption(style = style, settings = settings, onSelect = { picked = style }, onSetToken = {})
                    }
                }
            }
        }

        compose.onNodeWithText("トークンが未設定のため", substring = true).assertExists()
        // 選んだのは Mapbox Light（ラジオ）、表示しているのは国土地理院（「表示中」）
        val light = compose.onNodeWithText("Mapbox Light")
        light.assertIsSelected().assertIsNotEnabled()
        val gsi = compose.onNodeWithText("国土地理院（標準）")
        gsi.assertIsNotSelected().assertIsEnabled()
        compose.onAllNodesWithText("表示中").assertCountEquals(1)

        light.performClick()
        assertNull(picked)
        gsi.performClick()
        assertEquals(MapStyle.GSI, picked)
    }

    private fun top(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().positionInRoot.y

    @Test
    fun `日本で使い始めた人には日本のみの地図を、外で使い始めた人には世界の地図を先に出す`() {
        var settings by mutableStateOf(MapSettings())
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                LazyColumn(Modifier.requiredHeight(8000.dp)) { mapStyleOptions(settings, onSelect = {}, onSetToken = {}) }
            }
        }
        assertTrue(top("日本のみの地図") < top("国土地理院（標準）"))
        assertTrue(top("国土地理院 写真") < top("世界で使える地図"))
        assertTrue(top("世界で使える地図") < top("OpenFreeMap Liberty"))
        compose.onNodeWithText("自動で OpenFreeMap Liberty で表示", substring = true).assertExists()

        settings = MapSettings(selected = MapStyle.DEFAULT_WORLD, default = MapStyle.DEFAULT_WORLD)
        compose.waitForIdle()
        assertTrue(top("世界で使える地図") < top("OpenFreeMap Liberty（標準）"))
        assertTrue(top("Mapbox Streets") < top("日本のみの地図"))
        assertTrue(top("日本のみの地図") < top("国土地理院"))
    }

    @Test
    fun `「Style JSON」に Mapbox Studio の URL を貼ると、Studio の入力に替わり、トークンの設定へ案内する`() {
        var openedToken = false
        compose.setContent {
            TrodeTheme(darkTheme = false) { AddMap(mapboxToken = null, onAdd = {}, onSetToken = { openedToken = true }, close = {}) }
        }
        compose.onNodeWithText("HTTPSのURLまたはStyle JSON v8").performTextInput("mapbox://styles/someone/abc123")
        compose.onNodeWithText("旅のムービーには使えません", substring = true).assertExists()
        compose.onNodeWithText("出典（必須・80文字まで）").assertDoesNotExist()
        compose.onNodeWithText("保存").assertIsNotEnabled()
        compose.onNodeWithText("トークンを設定", substring = true).performClick()
        assertTrue(openedToken)
    }

    @Test
    fun `ダークで Mapbox Dark にしているときは、その理由と切り替えを出す`() {
        val settings = MapSettings(selected = MapStyle.MAPBOX_STREETS, mapboxToken = token, dark = true)
        compose.setContent {
            TrodeTheme(darkTheme = true) {
                AppliedStyleCard(settings = settings, darkMapEnabled = true, onDarkMapChange = {}, onSetToken = {})
            }
        }
        compose.onNodeWithText("ダークで表示中のため", substring = true).assertExists()
        compose.onNodeWithText("ダークのときは地図も暗くする").assertExists()
    }
}
