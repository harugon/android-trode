package com.harugon.trode.ui.screens

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.harugon.trode.time.SystemAppClock
import com.harugon.trode.time.today
import com.harugon.trode.timeline.DaySummary
import com.harugon.trode.timeline.ModeTotal
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.StatsPeriod
import com.harugon.trode.ui.PlaceTime
import com.harugon.trode.ui.theme.TrodeTheme
import com.harugon.trode.ui.theme.LightColorScheme
import com.harugon.trode.ui.theme.activityColors
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 統計画面の部品: 前後の期間への移動と「今日」に戻るボタン、場所の行から詳細を開く、内訳の割合の読み上げ
 */
@RunWith(RobolectricTestRunner::class)
class StatsScreenUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val hour = 60 * 60_000L

    private fun hasClickLabel(label: String) = SemanticsMatcher("onClickLabel = $label") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == label
    }

    @Test
    fun `今日の統計では翌日へ進めず、「今日」のボタンも出さない`() {
        val today = SystemAppClock.today()
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                StatsPeriodHeader(StatsPeriod.DAY, today, today, onShift = {}, onCurrent = {})
            }
        }
        compose.onNodeWithContentDescription("次の日").assertIsNotEnabled()
        compose.onNodeWithContentDescription("前の日").assertIsEnabled()
        // 見出しの上の「今日」は文字だけで、ボタンではない
        compose.onNode(hasClickAction() and androidx.compose.ui.test.hasText("今日")).assertDoesNotExist()
    }

    @Test
    fun `前の日の統計では、翌日へ進めて「今日」のボタンで戻れる`() {
        val day = SystemAppClock.today().minusDays(3)
        var shifted = 0L
        var backToToday = false
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                StatsPeriodHeader(StatsPeriod.DAY, day, day, onShift = { shifted += it }, onCurrent = { backToToday = true })
            }
        }
        compose.onNodeWithContentDescription("次の日").assertIsEnabled().performClick()
        assertEquals(1L, shifted)
        compose.onNodeWithText("今日").performClick()
        assertEquals(true, backToToday)
    }

    @Test
    fun `訪問した場所の行は順位を添えて読み、タップで場所の詳細を開く。場所のない行は開けない`() {
        var opened: Long? = null
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                PlacesCard(
                    places = listOf(
                        PlaceTime(name = "自宅", durationMs = 10 * hour, placeId = 7),
                        PlaceTime(name = "名称未設定の場所", durationMs = hour, placeId = null)
                    ),
                    onOpenPlace = { opened = it }
                )
            }
        }
        compose.onNode(hasContentDescription("1位、自宅、10時間") and hasClickAction())
            .assert(hasClickLabel("場所の詳細を開く"))
            .performClick()
        assertEquals(7L, opened)
        compose.onNode(hasContentDescription("2位、名称未設定の場所、1時間") and hasClickAction()).assertDoesNotExist()
    }

    @Test
    fun `滞在の記録がない日は、空であることを文で伝える`() {
        compose.setContent {
            TrodeTheme(darkTheme = false) { PlacesCard(places = emptyList()) }
        }
        compose.onNodeWithText("この日の滞在の記録はありません").assertExists()
    }

    @Test
    fun `アクティビティ別は時間と割合を1つの項目で読み、滞在はタイムラインと同じ言葉にする`() {
        val summary = DaySummary(
            visitMs = 3 * hour,
            byMode = mapOf(MovementMode.WALKING to ModeTotal(durationMs = hour, distanceMeters = 3_000.0))
        )
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                ActivityBreakdownCard(rows = breakdownRows(summary, activityColors(LightColorScheme, false, false)))
            }
        }
        compose.onNodeWithContentDescription("滞在 3時間 75%").assertExists()
        compose.onNodeWithContentDescription("歩行 1時間 25%").assertExists()
        compose.onAllNodesWithText("静止").assertCountEquals(0)
    }

    @Test
    fun `合計のカードは移動距離・移動時間・訪問場所を、名前を添えて読む`() {
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                SummaryCard(DaySummary(distanceMeters = 12_300.0, movingMs = 65 * 60_000L, placeCount = 4), footnote = "記録した日 4日")
            }
        }
        compose.onNodeWithContentDescription("移動距離 12.3km").assertExists()
        compose.onNodeWithContentDescription("移動時間 1時間5分").assertExists()
        compose.onNodeWithContentDescription("訪問場所 4か所").assertExists()
        compose.onNodeWithText("記録した日 4日").assertExists()
    }

    @Test
    fun resolvedDayControlsForwardButton() {
        val wallDate = SystemAppClock.today()
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                StatsPeriodHeader(StatsPeriod.DAY, wallDate, wallDate, onShift = {}, today = wallDate.plusDays(1))
            }
        }
        compose.onNodeWithContentDescription("次の日").assertIsEnabled()
    }

    @Test
    fun dailyDistanceOpensTrips() {
        var opened = false
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                SummaryCard(DaySummary(distanceMeters = 3000.0), onDistance = { opened = true })
            }
        }
        compose.onNode(hasClickLabel("内訳を開く")).performClick()
        assertEquals(true, opened)
    }
}
