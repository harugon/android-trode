package com.harugon.trode.ui.screens.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Map
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 設定の共通部品の操作と読み上げ（TalkBack に渡る情報）のテスト
 */
@RunWith(RobolectricTestRunner::class)
class SettingsComponentsUiTest {

    @get:Rule
    val compose = createComposeRule()

    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    @Test
    fun `スイッチの行は行全体が1つのスイッチで、タップすると1回だけ切り替わる`() {
        var changes = 0
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                var checked by remember { mutableStateOf(false) }
                SettingsToggleItem(
                    icon = Icons.Default.Map,
                    title = "地図も暗くする",
                    subtitle = "説明",
                    checked = checked,
                    onCheckedChange = {
                        changes++
                        checked = it
                    }
                )
            }
        }

        // 題名と説明を含む1つの項目として読み、役割はスイッチ
        val row = compose.onNodeWithText("地図も暗くする")
        row.assert(hasRole(Role.Switch)).assertIsOff()
        compose.onAllNodesWithText("説明").assertCountEquals(1)

        row.performClick()
        row.assertIsOn()
        assertEquals(1, changes)

        // 説明の文字をタップしても同じ行として切り替わる
        compose.onNodeWithText("説明").performClick()
        row.assertIsOff()
        assertEquals(2, changes)
    }

    @Test
    fun `行のタップ領域は 48dp 以上ある`() {
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                SettingsClickableItem(icon = Icons.Default.Map, title = "地図のスタイル", onClick = {})
            }
        }
        compose.onNodeWithText("地図のスタイル").assertHeightIsAtLeast(48.dp).assert(hasRole(Role.Button))
    }

    @Test
    fun `選択肢のダイアログは行全体がラジオボタン`() {
        var selected by mutableIntStateOf(100)
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                OptionPickerDialog(
                    title = "精度フィルター",
                    description = "説明",
                    options = listOf(50 to "50m以内", 100 to "100m以内"),
                    selected = selected,
                    onSelect = { selected = it },
                    onDismiss = {}
                )
            }
        }
        compose.onNodeWithText("100m以内").assert(hasRole(Role.RadioButton)).assertIsSelected()
        compose.onNodeWithText("50m以内").performClick()
        assertEquals(50, selected)
        compose.onNodeWithText("50m以内").assertIsSelected()
    }

    @Test
    fun `操作できないスイッチの行は押しても切り替わらず、理由の説明は読める`() {
        var changes = 0
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                SettingsToggleItem(
                    icon = Icons.Default.Map,
                    title = "歩数センサーを記録",
                    subtitle = "この端末には歩数センサーがありません。そのためオンにできません",
                    checked = false,
                    onCheckedChange = { changes++ },
                    enabled = false
                )
            }
        }
        val row = compose.onNodeWithText("歩数センサーを記録")
        row.assertIsNotEnabled().assertIsOff()
        row.performClick()
        assertEquals(0, changes)
        compose.onNodeWithText("そのためオンにできません", substring = true).assertExists()
    }
}
