package com.harugon.trode.ui.screens

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.harugon.trode.diagnostics.EventLine
import com.harugon.trode.diagnostics.TraceFilter
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 診断の画面の部品: 数字を先に出し、長い説明は開いたときだけ出す */
@RunWith(RobolectricTestRunner::class)
class DiagnosticsPartsUiTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `説明は閉じておき、押すと開く`() {
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                Column {
                    DiagnosticsRow("採用した位置", "120点", "全部で 130点")
                    DiagnosticsHelp("長い説明")
                }
            }
        }
        compose.onNodeWithText("120点", substring = true).assertIsDisplayed()
        compose.onNodeWithText("長い説明").assertDoesNotExist()
        compose.onNodeWithText("見方を開く").performClick()
        compose.onNodeWithText("長い説明").assertIsDisplayed()
    }

    @Test
    fun `まとめた出来事は、回数と始まりの時刻を出す`() {
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                EventLineRow(EventLine(1, 3, 5, "動きの検知（無視）", null, TraceFilter.MOTION, count = 3)) { "${it}時" }
            }
        }
        compose.onNodeWithText("動きの検知（無視） 3回", substring = true).assertIsDisplayed()
        compose.onNodeWithText("3時 から", substring = true).assertIsDisplayed()
    }

    @Test
    fun `Wi-Fi の集計は、同じ場所と別の場所の似かたを並べる`() {
        fun stay(place: Long) = com.harugon.trode.diagnostics.WifiStay(0, 1, place, 35.0, 139.0, false, 1, emptyMap())
        val pairs = listOf(1L to 0.82, 2L to 0.31).map { (place, similarity) -> com.harugon.trode.diagnostics.WifiPair(stay(1), stay(place), similarity) }
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(rememberScrollState())) {
                    WifiTrialCard(com.harugon.trode.diagnostics.WifiTrialReport(12, listOf(stay(1), stay(1), stay(2)), pairs, links = com.harugon.trode.diagnostics.WifiLinkReport(9, connections = 4, drops = 3)), enabled = true)
                }
            }
        }
        for (text in listOf("12回", "0.82（1組）", "0.31（1組）")) compose.onNodeWithText(text, substring = true).assertIsDisplayed()
        for (text in listOf("4回", "3回")) compose.onNodeWithText(text).assertExists()
    }
}
