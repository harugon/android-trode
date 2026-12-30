package com.harugon.trode.ui.screens

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.harugon.trode.timeline.DayRecord
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth

/**
 * 日を選ぶカレンダー
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ja-rJP-w411dp-h891dp-xxhdpi")
class DayCalendarUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 10)
    private val first = LocalDate.of(2026, 11, 20)

    private val records = mapOf(
        LocalDate.of(2026, 12, 3) to DayRecord(LocalDate.of(2026, 12, 3), 12_400.0, true),
        LocalDate.of(2026, 12, 4) to DayRecord(LocalDate.of(2026, 12, 4), 0.0, false),
        LocalDate.of(2026, 12, 8) to DayRecord(LocalDate.of(2026, 12, 8), 2_500.0, true),
        LocalDate.of(2026, 12, 9) to DayRecord(LocalDate.of(2026, 12, 9), 800.0, true)
    )

    private fun descriptionContains(text: String) =
        SemanticsMatcher("説明に「$text」を含む") { node ->
            node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.any { it.contains(text) }
        }

    private val selected = mutableListOf<LocalDate>()

    private fun showCalendar(start: YearMonth = YearMonth.of(2026, 12), height: Int? = null) {
        compose.setContent {
            var month by remember { mutableStateOf(start) }
            TrodeTheme(darkTheme = false) {
                Box(if (height != null) Modifier.height(height.dp) else Modifier) {
                DayCalendar(
                    month = month,
                    onMonthChange = { month = it },
                    records = records,
                    selectedDate = LocalDate.of(2026, 12, 8),
                    today = today,
                    firstRecordedDate = first,
                    onSelect = { selected += it },
                    onToday = { selected += today },
                    onDismiss = {}
                )
                }
            }
        }
    }

    @Test
    fun `高さが足りない窓では月のマスがスクロールし、月の切り替えと閉じるボタンは見えたまま`() {
        // 横向きのスマホや画面分割で、ダイアログに使える高さが320dpしかないとき
        // 2026年11月は6段になる（30日の月曜が最後の段）
        showCalendar(start = YearMonth.of(2026, 11), height = 320)
        compose.onNodeWithText("閉じる").assertIsDisplayed()
        compose.onNodeWithContentDescription("前の月").assertIsDisplayed()
        compose.onNodeWithTag(dayCalendarTag(LocalDate.of(2026, 11, 30)))
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertEquals(listOf(LocalDate.of(2026, 11, 30)), selected)
        compose.onNodeWithText("閉じる").assertIsDisplayed()
    }

    @Test
    fun `日をタップするとその日を選ぶ。マスの説明に移動した距離を読む`() {
        showCalendar()
        compose.onNodeWithTag(dayCalendarTag(LocalDate.of(2026, 12, 3)))
            .assert(descriptionContains("12月3日(木)"))
            .assert(descriptionContains("移動 12.4km"))
            .performClick()
        assertEquals(listOf(LocalDate.of(2026, 12, 3)), selected)
        // 濃さだけに頼らず、距離もマスに書く（12日の日付と、3日の「12」km）
        compose.onAllNodesWithText("12", useUnmergedTree = true).assertCountEquals(2)
    }

    @Test
    fun `表示中の日と今日・記録なしの日を、説明でも区別する`() {
        showCalendar()
        compose.onNodeWithTag(dayCalendarTag(LocalDate.of(2026, 12, 8)))
            .assertIsSelected()
            .assert(descriptionContains("表示中"))
        compose.onNodeWithTag(dayCalendarTag(today)).assert(descriptionContains("今日"))
        compose.onNodeWithTag(dayCalendarTag(LocalDate.of(2026, 12, 4))).assert(descriptionContains("記録なし"))
    }

    @Test
    fun `今日より先の日と、記録を始める前の日は選べない`() {
        showCalendar()
        compose.onNodeWithTag(dayCalendarTag(LocalDate.of(2026, 12, 11)))
            .assertIsNotEnabled()
            .assert(descriptionContains("これから先の日"))
        compose.onNodeWithContentDescription("次の月").assertIsNotEnabled()

        compose.onNodeWithContentDescription("前の月").performClick()
        compose.onNodeWithText("2026年11月").assertExists()
        compose.onNodeWithTag(dayCalendarTag(LocalDate.of(2026, 11, 19)))
            .assertIsNotEnabled()
            .assert(descriptionContains("記録を始める前"))
        compose.onNodeWithTag(dayCalendarTag(first)).assertIsEnabled()
        // 記録を始めた月より前へは戻れない
        compose.onNodeWithContentDescription("前の月").assertIsNotEnabled()
    }

    @Test
    fun `月の名前をタップすると年を選べる`() {
        showCalendar()
        compose.onNodeWithText("2026年12月").performClick()
        compose.onNodeWithText("2026年").assertIsSelected()
        compose.onNodeWithText("2026年").performClick()
        compose.onNodeWithText("2026年12月").assertExists()
    }

    @Test
    fun `いちばん移動した日と、濃淡の見本を出す`() {
        showCalendar()
        compose.onNodeWithText("この月でいちばん移動した日: 12月3日(木)　12.4km").assertExists()
        compose.onNodeWithText("10km 以上").assertExists()
    }
}
