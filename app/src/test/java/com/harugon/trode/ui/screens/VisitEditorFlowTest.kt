package com.harugon.trode.ui.screens

import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.CommuteFixture
import com.harugon.trode.ui.MainViewModel
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.mainViewModel
import com.harugon.trode.ui.recordTrack
import com.harugon.trode.ui.theme.TrodeTheme
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 編集メニューから画面を開き、保存すると閉じる（分割の続きは後半の滞在先へ進む）までを、本物の ViewModel と DB で通す */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class VisitEditorFlowTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var f: CommuteFixture
    private lateinit var model: MainViewModel
    private var dialog by mutableStateOf<TimelineDialog?>(null)
    private var items = emptyList<TimelineItem>()

    @Before
    fun setUp() {
        f = CommuteFixture()
        runBlocking { f.recordTrack(day = 10) }
        model = f.mainViewModel(day = 10)
        compose.setContent {
            CompositionLocalProvider(LocalAppClock provides f.clock) {
                TrodeTheme(darkTheme = false) {
                    val shown by model.timelineItems.collectAsStateWithLifecycle()
                    items = shown
                    (dialog as? TimelineDialog.EditVisit)?.let {
                        VisitEditor(it, { next -> dialog = next }, model, shown, VisitEditorLinks(history = {}, note = {}, photos = null, restorePhotos = null))
                    }
                }
            }
        }
        until("一覧") { items.size == 3 }
        compose.runOnIdle { dialog = TimelineDialog.EditVisit(VisitScreen.MENU, visits().last()) }
    }

    @After
    fun tearDown() {
        model.viewModelScope.cancel()
        f.close()
    }

    private fun visits() = items.filter { it.isVisit }.sortedBy { it.startTime }
    private fun until(what: String, done: () -> Boolean) = try {
        compose.waitUntil(what, 20_000) {
            // 裏の計算から Main に戻る処理は、テストではループを進めないと動かない
            shadowOf(Looper.getMainLooper()).idle()
            done()
        }
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("${what}まで進まない: ${model.visitSave.value} / $dialog / ${visits().map { it.startTime }}", e)
    }
    private fun press(text: String) { compose.onNodeWithText(text).performClick() }
    private fun menu(label: String) {
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(label))
        press(label)
    }
    private fun edits() = runBlocking { f.db.editHistoryDao().getActiveAfter(0) }

    @Test
    fun `時刻を変えて保存すると、編集画面が閉じて一覧に反映される`() {
        val before = visits().last()
        menu("時刻を変更")
        repeat(3) { compose.onNodeWithContentDescription("到着を1分遅くする").performClick() }
        compose.onNodeWithText("この時刻に変更").assertIsEnabled().performClick()
        until("閉じる") { dialog == null }
        until("反映") { visits().any { it.startTime == before.startTime + 3 * 60_000 } }
        assertEquals(1, edits().size)
    }

    @Test
    fun `変えずに戻ると編集メニューへ戻り、閉じても何も残さない`() {
        menu("時刻を変更")
        compose.onNodeWithContentDescription("編集メニューに戻る").performClick()
        compose.onNodeWithText("変わる範囲ごとに分けています").assertExists()
        compose.onNodeWithContentDescription("閉じる").performClick()
        compose.waitForIdle()
        assertNull(dialog)
        assertTrue(edits().isEmpty())
    }

    @Test
    fun `分割して続けて選ぶと、後半の滞在先を変更する画面へ進む`() {
        menu("滞在を分割")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("続けて後半の滞在先を選ぶ"))
        press("続けて後半の滞在先を選ぶ")
        compose.onNode(hasText("で2件に分割", substring = true)).performClick()
        until("後半の画面") { (dialog as? TimelineDialog.EditVisit)?.screen == VisitScreen.PLACE }
        val second = (dialog as TimelineDialog.EditVisit).item
        assertEquals(visits().last().startTime, second.startTime)
        assertEquals("分割の1件だけを残す", 1, edits().size)
        compose.onNodeWithContentDescription("閉じる").performClick()
        compose.waitForIdle()
        assertNull(dialog)
    }
}
