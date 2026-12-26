package com.harugon.trode.ui.screens.settings

import androidx.compose.foundation.layout.Column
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
import com.harugon.trode.map.MapSettings
import com.harugon.trode.map.MapStyle
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
