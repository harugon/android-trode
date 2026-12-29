package com.harugon.trode.ui.screens

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.theme.TrodeTheme
import com.harugon.trode.ui.findVisit
import com.harugon.trode.ui.screens.settings.ClearDeletionResultOnLeave
import com.harugon.trode.ui.visitKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class TimelineReviewUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    @Config(qualifiers = "ja-rJP-w412dp-h800dp-xhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun 狭い幅でも日付と操作を一列に収めて月日を省略しない() {
        val scale = mutableStateOf(1f)
        val width = mutableStateOf(320)
        val today = mutableStateOf(false)
        val replay = mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale.value)) {
                TrodeTheme(false) {
                    Box(Modifier.width(width.value.dp).testTag("dateBar")) {
                        ModernDateSelector(
                            LocalDate.of(2026, 12, 23), today.value, {}, {}, {}, {}, false, {},
                            onReplay = if (replay.value) ({}) else null
                        )
                    }
                }
            }
        }
        for (w in listOf(320, 360, 412)) for (fontScale in listOf(1f, 1.6f, 2f)) {
            for (isToday in listOf(false, true)) for (canReplay in listOf(true, false)) {
                compose.runOnIdle {
                    width.value = w
                    scale.value = fontScale
                    today.value = isToday
                    replay.value = canReplay
                }
                val height = compose.onNodeWithTag("dateBar").fetchSemanticsNode().boundsInRoot.height
                val limit = if (fontScale == 1f) 68.dp else 110.dp
                assertTrue("幅 ${w}dp・文字 ${fontScale}倍", height <= with(compose.density) { limit.toPx() })
                val date = compose.onNodeWithContentDescription("2026年12月23日(水)")
                date.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                val lines = date.fetchSemanticsNode().config[SemanticsProperties.Text]
                val text = lines.last().text
                val labelNode = compose.onNodeWithText(lines.first().text, useUnmergedTree = true)
                val dateNode = compose.onNodeWithText(text, useUnmergedTree = true)
                assertEquals(
                    labelNode.fetchSemanticsNode().boundsInRoot.left,
                    dateNode.fetchSemanticsNode().boundsInRoot.left,
                    1f
                )
                // 標準の文字の大きさでは曜日を残す。ボタンが多くて狭いときだけ、文字を小さくせずに短い書き方にする
                val buttons = 3 + (if (isToday) 0 else 1) + (if (canReplay) 1 else 0)
                val crowded = (w == 320 && buttons >= 4) || (w == 360 && buttons == 5)
                if (fontScale == 1f) assertEquals(if (crowded) "12/23(水)" else "12月23日(水)", text)
                else assertTrue(text in listOf("12月23日(水)", "12/23(水)", "12/23"))
                val layout = mutableListOf<TextLayoutResult>()
                dateNode.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
                assertFalse(layout.single().hasVisualOverflow)
                labelNode.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
                assertFalse(layout.last().hasVisualOverflow)
                val actions = buildList {
                    add("前日")
                    add("翌日")
                    if (!isToday) add("今日に戻る")
                    if (canReplay) add("その他")
                    if (!canReplay || (w >= 360 && fontScale == 1f)) add("場所を検索")
                }
                for (name in actions) {
                    compose.onNodeWithContentDescription(name)
                        .assertTouchHeightIsEqualTo(48.dp)
                        .assertTouchWidthIsEqualTo(48.dp)
                }
            }
        }
    }

    @Test
    fun 幅が狭いときはその他から検索と再生の両方を開ける() {
        val menu = mutableStateOf(false)
        var searches = 0
        var replays = 0
        compose.setContent {
            TrodeTheme(false) {
                Box(Modifier.width(320.dp)) {
                    ModernDateSelector(
                        LocalDate.of(2026, 12, 23), false, {}, {}, {}, {},
                        showMoreMenu = menu.value,
                        onMoreMenuToggle = { menu.value = !menu.value },
                        onSearch = { searches++ },
                        onReplay = { replays++ }
                    )
                }
            }
        }
        compose.onNodeWithContentDescription("その他").performClick()
        compose.onNodeWithText("場所を検索").performClick()
        assertEquals(1, searches)
        assertFalse(menu.value)
        compose.onNodeWithContentDescription("その他").performClick()
        compose.onNodeWithText("この日を再生").performClick()
        assertEquals(1, replays)
    }

    @Test
    fun 編集画面の復元には画面の種類と滞在の開始と場所を使い終了時刻の更新を許す() {
        val visit = TimelineItem(TimelineItem.Kind.VISIT, 100L, 200L, placeId = 42)
        val restoration = StateRestorationTester(compose)
        var restored: TimelineDialog? = null
        restoration.setContent {
            val dialog = rememberSaveable(stateSaver = TimelineDialog.visitSaver) {
                mutableStateOf<TimelineDialog?>(TimelineDialog.EditVisit(VisitScreen.TIME, visit, from = VisitScreen.REVIEW))
            }
            restored = dialog.value
        }
        restoration.emulateSavedInstanceStateRestore()
        val (screen, from, key) = restored as TimelineDialog.RestoreVisit
        assertEquals(VisitScreen.TIME to VisitScreen.REVIEW, screen to from)
        assertEquals(visit.copy(endTime = 300L).visitKey, key)
        assertNotEquals(visit.copy(placeId = 99).visitKey, key)
        assertNotEquals(visit.copy(startTime = 10L).visitKey, key)
    }

    @Test
    fun 滞在を探すとき後から付いた場所は許し別の場所や削除とは取り違えない() {
        val pending = TimelineItem(TimelineItem.Kind.VISIT, 100L, 200L)
        val named = pending.copy(endTime = 300L, placeId = 42)
        val trip = TimelineItem(TimelineItem.Kind.TRIP, 100L, 300L)
        // 初めての場所: 写真を選んでいる間に場所が付いた
        assertEquals(named, listOf(trip, named).findVisit(pending.visitKey))
        assertEquals(pending, listOf(trip, pending).findVisit(pending.visitKey))
        // 場所を変えた・削除した・始まりが変わった
        assertNull(listOf(named.copy(placeId = 99)).findVisit(named.visitKey))
        assertNull(listOf(pending).findVisit(named.visitKey))
        assertNull(listOf(named.copy(startTime = 101L)).findVisit(pending.visitKey))
        // 同じ時刻に始まる滞在が複数あれば、場所まで一致するものだけを選ぶ
        val other = named.copy(placeId = 7)
        assertEquals(other, listOf(named, other).findVisit(other.visitKey))
        assertNull(listOf(named, other).findVisit(pending.visitKey))
    }

    @Test
    fun 削除の結果は画面を離れたときにだけ片付ける() {
        val shown = mutableStateOf(true)
        var cleared = 0
        compose.setContent { if (shown.value) ClearDeletionResultOnLeave { cleared++ } }
        compose.waitForIdle()
        assertEquals(0, cleared)
        shown.value = false
        compose.waitForIdle()
        assertEquals(1, cleared)
    }

    @Test
    fun 削除の結果は画面を作り直しても残す() {
        var cleared = 0
        val scenario = androidx.test.core.app.ActivityScenario.launch(androidx.activity.ComponentActivity::class.java)
        scenario.onActivity { it.setContent { ClearDeletionResultOnLeave { cleared++ } } }
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        scenario.recreate()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(0, cleared)
        scenario.close()
    }
}
