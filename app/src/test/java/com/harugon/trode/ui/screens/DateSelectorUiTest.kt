package com.harugon.trode.ui.screens

import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.harugon.trode.time.SystemAppClock
import com.harugon.trode.time.today
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * タイムラインの日付の切り替え: 「今日に戻る」ボタン、日付のスワイプ、日付の上の言葉、記録のない日の文
 *
 * 幅はよくあるスマートフォンの縦向き（411dp）で確かめる
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class DateSelectorUiTest {

    @get:Rule
    val compose = createComposeRule()

    // 日付の部分から 100dp ぶん払う（Robolectric には日本語のフォントがなく、日付の部分が実機より狭く測られるため、部分の幅に頼らない）
    private val swipeDistance get() = 100f * compose.density.density

    private var previous = 0
    private var next = 0
    private var toToday = 0
    private var openCalendar = 0

    private fun show(date: LocalDate, isToday: Boolean) {
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                ModernDateSelector(
                    selectedDate = date,
                    isToday = isToday,
                    onPreviousDay = { previous++ },
                    onNextDay = { next++ },
                    onOpenDatePicker = { openCalendar++ },
                    onToday = { toToday++ },
                    showMoreMenu = false,
                    onMoreMenuToggle = {}
                )
            }
        }
    }

    @Test
    fun `日付をタップするとカレンダーを開く`() {
        show(SystemAppClock.today(), isToday = true)
        compose.onNodeWithText("今日").performClick()
        assertEquals(1, openCalendar)
        assertEquals(0, previous)
        assertEquals(0, next)
    }

    @Test
    fun `今日以外を表示しているときは「今日に戻る」ボタンで1回で戻れる`() {
        show(SystemAppClock.today().minusDays(10), isToday = false)
        compose.onNodeWithContentDescription("今日に戻る").performClick()
        assertEquals(1, toToday)
    }

    @Test
    fun `今日を表示しているときは「今日に戻る」を出さず、翌日へも進めない`() {
        show(SystemAppClock.today(), isToday = true)
        compose.onNodeWithContentDescription("今日に戻る").assertDoesNotExist()
        compose.onNodeWithContentDescription("翌日").assertIsNotEnabled()
        compose.onNodeWithText("今日").assertExists()
    }

    @Test
    fun `日付を右へ払うと前日、左へ払うと翌日。今日より先へは進まない`() {
        show(SystemAppClock.today().minusDays(2), isToday = false)
        compose.onNodeWithText("2日前").performTouchInput { swipe(center, center + Offset(swipeDistance, 0f)) }
        assertEquals(1, previous)
        compose.onNodeWithText("2日前").performTouchInput { swipe(center, center - Offset(swipeDistance, 0f)) }
        assertEquals(1, next)
    }

    @Test
    fun `今日を表示しているときは、左へ払っても翌日へ進まない`() {
        show(SystemAppClock.today(), isToday = true)
        compose.onNodeWithText("今日").performTouchInput { swipe(center, center - Offset(swipeDistance, 0f)) }
        assertEquals(0, next)
    }

    @Test
    fun `日付の上の言葉は今日・昨日・N日前、1週間より前は年`() {
        val today = LocalDate.of(2026, 12, 8)
        assertEquals("今日", dateBarLabel(today, isToday = true, today = today))
        assertEquals("昨日", dateBarLabel(today.minusDays(1), isToday = false, today = today))
        assertEquals("6日前", dateBarLabel(today.minusDays(6), isToday = false, today = today))
        assertEquals("2026年", dateBarLabel(today.minusDays(7), isToday = false, today = today))
        assertEquals("2025年", dateBarLabel(LocalDate.of(2025, 12, 31), isToday = false, today = today))
        // タイムゾーンが変わった直後などで、時計の今日より先の日になったときも年を出す
        assertEquals("2026年", dateBarLabel(today.plusDays(1), isToday = false, today = today))
    }

    @Test
    fun `記録のない日の文は、今日と過去の日で変える`() {
        assertEquals("今日の記録はまだありません", emptyTimelineText(isToday = true, isRecording = true).first)
        assertEquals("今日の記録はありません", emptyTimelineText(isToday = true, isRecording = false).first)
        assertEquals("この日の記録はありません", emptyTimelineText(isToday = false, isRecording = true).first)
    }

    @Test
    fun `日付は幅が足りないと、曜日を残したまま短い書き方にする`() {
        val date = LocalDate.of(2026, 12, 22)
        // 1文字を、読みやすい大きさで 10、いちばん小さくして 8 とみなす（12月22日(火) = 9文字、12/22(火) = 8文字）
        fun text(room: Float) = dateBarText(date, room, { it.length * 10f }, { it.length * 8f })
        assertEquals("12月22日(火)", text(90f))
        // 長い書き方のために文字を小さくしすぎない
        assertEquals("12/22(火)", text(89f))
        assertEquals("12/22(火)", text(64f))
        assertEquals("12/22", text(63f))
    }

    @Test
    fun `日付の帯のボタンは隣と重ならずに 48dp 四方で触れる`() {
        show(SystemAppClock.today().minusDays(10), isToday = false)
        // 見た目の丸は 40dp のまま、中心どうしを 48dp 以上離して触れる範囲が重ならないようにする
        val centers = listOf("今日に戻る", "前日", "翌日", "場所を検索").map {
            compose.onNodeWithContentDescription(it).getUnclippedBoundsInRoot().run { (left + right) / 2 }
        }
        centers.zipWithNext { left, right -> assertTrue("間隔 ${right - left}", right - left >= 48.dp) }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `右のボタンは、「昨日」などの言葉と日付を合わせた2行と上下の中心がそろう`() {
        show(SystemAppClock.today().minusDays(1), isToday = false)
        val label = compose.onNodeWithText("昨日", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val date = compose.onNodeWithText("(", substring = true, useUnmergedTree = true).getUnclippedBoundsInRoot()
        for (name in listOf("今日に戻る", "前日", "翌日", "場所を検索")) {
            val button = compose.onNodeWithContentDescription(name).getUnclippedBoundsInRoot()
            val offset = (button.top + button.bottom) / 2 - (label.top + date.bottom) / 2
            assertTrue("$name のずれ $offset", offset.value in -1f..1f)
        }
    }

    @Test
    @Config(qualifiers = "ja-rJP-w360dp-h780dp-xxhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `幅の狭いスマートフォンでも、日付を省かず大きな文字で左に出す`() {
        show(LocalDate.of(2026, 12, 22), isToday = false)
        val node = compose.onNodeWithText("12月22日(火)", useUnmergedTree = true)
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val size = layouts.single().layoutInput.style.fontSize
        assertTrue("文字の大きさ $size", size.value >= 18f)
        assertTrue(node.getUnclippedBoundsInRoot().right <= compose.onNodeWithContentDescription("今日に戻る").getUnclippedBoundsInRoot().left)
    }

    @Test
    fun `地図とタイムラインの境界は、余白を詰めても横幅いっぱいで触れる`() {
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                MapSplitHandle(rememberMapSplitState(MapSplit.STANDARD, 760f) {}, MapSplit.STANDARD, MapSplit.MAP_FIRST)
            }
        }
        compose.onNodeWithContentDescription("地図とタイムラインの境界").assertHeightIsEqualTo(28.dp).assertWidthIsEqualTo(411.dp)
    }
}
