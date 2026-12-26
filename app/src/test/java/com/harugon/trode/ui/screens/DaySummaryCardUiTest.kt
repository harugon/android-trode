package com.harugon.trode.ui.screens

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import com.harugon.trode.timeline.DaySummary
import com.harugon.trode.timeline.ModeTotal
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 1日のサマリー: 移動距離などを1枚にまとめ、高さが足りないときは1行にする（記録の途切れは品質の確認に出す）
 */
@RunWith(RobolectricTestRunner::class)
class DaySummaryCardUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val summary = DaySummary(distanceMeters = 4200.0, movingMs = 8 * 60_000L)

    @Test
    fun `高さが足りないときは1行にする`() {
        compose.setContent {
            TrodeTheme(darkTheme = false) { DaySummaryCard(summary = summary, compact = true) }
        }
        // 大きな数字の段の「移動距離」の見出しは出さず、値だけを1行に並べる（読み上げでは名前を添える）
        compose.onAllNodesWithText("移動距離").assertCountEquals(0)
        compose.onNodeWithContentDescription("移動距離 4.2km").assertExists()
    }

    @Test
    fun `縦向きでは移動距離を大きく出す`() {
        compose.setContent {
            TrodeTheme(darkTheme = false) { DaySummaryCard(summary = summary, compact = false) }
        }
        compose.onNodeWithText("移動距離").assertExists()
    }

    @Test
    fun `記録の途切れはサマリーのカードに出さない`() {
        // 途切れは「記録の品質を確認」の件数に含める
        compose.setContent {
            TrodeTheme(darkTheme = false) { DaySummaryCard(summary = summary, compact = false) }
        }
        compose.onAllNodesWithText("記録の途切れ", substring = true).assertCountEquals(0)
    }

    @Test
    fun `縦向きでは移動手段ごとの距離を、色の帯と名前つきの凡例で添える`() {
        val withModes = summary.copy(
            byMode = mapOf(
                MovementMode.WALKING to ModeTotal(durationMs = 20 * 60_000L, distanceMeters = 1_200.0),
                MovementMode.BICYCLE to ModeTotal(durationMs = 10 * 60_000L, distanceMeters = 3_000.0)
            )
        )
        compose.setContent {
            TrodeTheme(darkTheme = false) { DaySummaryCard(summary = withModes, compact = false) }
        }
        compose.onNodeWithText("${MovementMode.WALKING.label} 1.2km").assertExists()
        compose.onNodeWithText("${MovementMode.BICYCLE.label} 3.0km").assertExists()
    }

    @Test
    fun `高さが足りないときは移動手段の内訳を出さない`() {
        val withModes = summary.copy(byMode = mapOf(MovementMode.WALKING to ModeTotal(distanceMeters = 1_200.0)))
        compose.setContent {
            TrodeTheme(darkTheme = false) { DaySummaryCard(summary = withModes, compact = true) }
        }
        compose.onAllNodesWithText("${MovementMode.WALKING.label} 1.2km").assertCountEquals(0)
    }
}
