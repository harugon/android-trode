package com.harugon.trode.ui.screens

import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.CommuteFixture
import com.harugon.trode.timeline.VisitEdits
import com.harugon.trode.ui.MainViewModel
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.VisitSave
import com.harugon.trode.ui.mainViewModel
import com.harugon.trode.ui.recordTrack
import com.harugon.trode.ui.span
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
@Config(qualifiers = "ja-rJP-w411dp-h891dp-xxhdpi")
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
                        VisitEditor(it, { next -> dialog = next }, model, shown, VisitEditorLinks(history = {}, note = {}, photos = null, restorePhotos = null), placeMap = null)
                    }
                }
            }
        }
        until("一覧") { items.size == 3 }
        show(VisitScreen.MENU, visits().last())
    }

    @After
    fun tearDown() {
        model.viewModelScope.cancel()
        f.close()
    }

    /**
     * 編集画面 [screen] を出す
     *
     * 出るまで待つ。[until] は書いた値の反映を待たないので、ほかの画面のテストの後では、画面が変わらないまま待ち続けることがある。
     */
    private fun show(screen: VisitScreen, item: TimelineItem) {
        compose.runOnIdle { dialog = TimelineDialog.EditVisit(screen, item) }
        compose.waitForIdle()
    }

    /** 滞在の確認を開き、確かめることを調べ終えて選べるようになるまで待つ */
    private fun review(item: TimelineItem) {
        show(VisitScreen.REVIEW, item)
        until("選べる") { compose.onAllNodes(hasText("別の場所にいた")).fetchSemanticsNodes().isNotEmpty() }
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

    /** 押して、次の画面が出るまで待つ（待たないと、続けて起きる裏の変更のほうが、画面が開くより先になることがある） */
    private fun press(text: String) {
        compose.onNodeWithText(text).performClick()
        compose.waitForIdle()
    }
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
        compose.onNodeWithContentDescription("前の画面に戻る").performClick()
        compose.onNodeWithText("滞在を編集").assertExists()
        compose.onNodeWithContentDescription("閉じる").performClick()
        compose.waitForIdle()
        assertNull(dialog)
        assertTrue(edits().isEmpty())
    }

    @Test
    fun `滞在の確認から時刻を直す画面へ進み、戻ると確認に、保存すると終わる`() {
        val before = visits().last()
        review(before)
        for ((answer, title) in listOf("別の場所にいた" to "ここはどこ？", "途中で別の場所へ移った" to "滞在を分割", "前後の滞在の続きだった" to "滞在を結合", "移動の途中だった" to "移動の一部にする", "滞在時間が違う" to "時刻を変更")) {
            menu(answer)
            compose.onNodeWithText(title).assertExists()
            compose.onNodeWithContentDescription("前の画面に戻る").performClick()
            compose.onNodeWithText("滞在の確認").assertExists()
        }
        menu("滞在時間が違う")
        compose.onNodeWithContentDescription("到着を1分遅くする").performClick()
        press("この時刻に変更")
        until("閉じる") { dialog == null }
        assertEquals(1, edits().size)

        until("反映") { visits().last().startTime == before.startTime + 60_000 }

        // 途中で別の場所へ移った、と答えたら、分けた後にそのまま後半の滞在先を選ぶ
        val split = visits().last()
        review(split)
        menu("途中で別の場所へ移った")
        compose.onNode(hasText("で2件に分割", substring = true)).performClick()
        until("後半の画面") { (dialog as? TimelineDialog.EditVisit)?.screen == VisitScreen.PLACE }
        assertTrue((dialog as TimelineDialog.EditVisit).item.startTime > split.startTime)
    }

    @Test
    fun `開いている間に隣が変わったら、入力を残したまま読み直して保存できる`() {
        val before = visits()
        menu("時刻を変更")
        repeat(3) { compose.onNodeWithContentDescription("到着を1分早くする").performClick() }
        // 直前の移動が、別の画面で朝の滞在に含められた（直す滞在は変わらない）
        val trip = items.single { !it.isVisit }
        runBlocking {
            f.timeline.correctVisits(
                VisitEdits.retime(before.first().span, before.first().startTime, trip.endTime - 60_000)!!, "別の画面"
            )
        }
        until("隣の変化") { visits().first().endTime == trip.endTime - 60_000 }
        press("この時刻に変更")
        until("競合") { model.visitSave.value == VisitSave.Stale }
        assertEquals(1, edits().size)
        press("最新の内容を読み直す")
        compose.onNodeWithText("この時刻に変更").assertIsEnabled().performClick()
        until("閉じる") { dialog == null }
        until("反映") { visits().any { it.startTime == before.last().startTime - 3 * 60_000 } }
        assertEquals(2, edits().size)
    }

    @Test
    fun `結合の画面でも、隣だけが変わったら読み直した相手と結合できる`() {
        val before = visits()
        menu("前後の滞在と結合")
        // 直前の移動が、別の画面で朝の滞在に含められた（直す滞在は変わらない）
        val trip = items.single { !it.isVisit }
        runBlocking {
            f.timeline.correctVisits(VisitEdits.retime(before.first().span, before.first().startTime, trip.endTime - 60_000)!!, "別の画面")
        }
        until("隣の変化") { visits().first().endTime == trip.endTime - 60_000 }
        val join = hasText("の1件に結合", substring = true)
        compose.onNode(join).performClick()
        until("競合") { model.visitSave.value == VisitSave.Stale }
        assertEquals(1, edits().size)
        press("最新の内容を読み直す")
        compose.onNode(join).performClick()
        until("閉じる") { dialog == null }
        until("反映") { visits().size == 1 }
        assertEquals(2, edits().size)
    }

    @Test
    fun `確認の候補を調べ終える前に滞在の確認を開いても、終われば答えられる`() {
        // 着いた場所（2）のすぐ隣にもう1つの場所がある。候補は、確認の画面が見るまで調べない
        runBlocking {
            f.db.placeDao().insertPlace(PlaceEntity(placeId = 3, latitude = 35.2001, longitude = 139.0, radiusMeters = 50.0, name = "隣の店", createdAt = 0, updatedAt = 0))
        }
        assertNull(model.openIssues.value)
        val visit = visits().last()
        review(visit)
        menu("合っている")
        until("閉じる") { dialog == null }
        assertEquals(listOf(visit.placeId), runBlocking { f.db.confirmationDao().getBetween(visit.startTime, visit.endTime).map { it.placeId } })
        assertTrue("記録は変えない", edits().isEmpty())
    }

    @Test
    fun `分割して続けて選ぶと、後半の滞在先を変更する画面へ進む`() {
        menu("滞在を分割")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("続けて後半の場所を選ぶ"))
        press("続けて後半の場所を選ぶ")
        compose.onNode(hasText("で2件に分割", substring = true)).performClick()
        until("後半の画面") { (dialog as? TimelineDialog.EditVisit)?.screen == VisitScreen.PLACE }
        val second = (dialog as TimelineDialog.EditVisit).item
        assertEquals(visits().last().startTime, second.startTime)
        assertEquals("分割の1件だけを残す", 1, edits().size)
        compose.onNodeWithContentDescription("閉じる").performClick()
        compose.waitForIdle()
        assertNull(dialog)
    }

    /** 着いた場所（2）に、ほかの日にも2回来たことにする */
    private fun visitBefore() = runBlocking {
        val visit = visits().last()
        val rows = listOf(visit.startTime to visit.endTime) + (7..8).map { f.at(f.date(it), 9) to f.at(f.date(it), 18) }
        f.db.placeDao().insertVisits(rows.map { (start, end) -> VisitEntity(placeId = 2, startTime = start, endTime = end, latitude = 35.2, longitude = 139.0) })
    }

    @Test
    fun `ここはどこ？から呼び方の画面へ進み、1つずつ戻れる`() {
        menu("ここはどこ？")
        press("呼び方・種別を変える")
        compose.onNodeWithText("変更はありません").assertExists()
        compose.onNodeWithText("別の場所だったとき").assertDoesNotExist()
        for (title in listOf("ここはどこ？", "滞在を編集")) {
            compose.onNodeWithContentDescription("前の画面に戻る").performClick()
            compose.waitForIdle()
            compose.onAllNodes(hasText(title)).let { assertTrue(title, it.fetchSemanticsNodes().isNotEmpty()) }
        }
        compose.onNodeWithContentDescription("閉じる").performClick()
        compose.waitForIdle()
        assertNull(dialog)
        assertTrue(edits().isEmpty())
    }

    @Test
    fun `前にも来た場所で、今回だけ新しい場所にすると、ほかの訪問の場所は変わらない`() {
        visitBefore()
        menu("ここはどこ？")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("新しい場所"))
        press("新しい場所")
        compose.onNode(hasSetTextAction()).performTextInput("見本さんの家")
        until("数え終える") { runCatching { compose.onNodeWithText("「見本さんの家」に変更").assertIsEnabled() }.isSuccess }
        press("「見本さんの家」に変更")
        compose.onNodeWithText("ほかの2回も「見本さんの家」ですか？").assertExists()
        press("いいえ、今回だけ変える")
        until("閉じる") { dialog == null }
        until("反映") { visits().last().placeName == "見本さんの家" }
        assertTrue(visits().last().placeId != 2L)
        assertNull(runBlocking { f.db.placeDao().getPlace(2) }!!.name)
    }

    @Test
    fun `移動の一部にすると、編集画面が閉じて滞在が移動に含まれる`() {
        menu("移動の一部にする")
        compose.onNodeWithText("いまの区間").assertExists()
        until("見通し") {
            compose.mainClock.advanceTimeBy(100)
            runCatching { compose.onNodeWithText("この滞在を移動に含める").assertIsEnabled() }.isSuccess
        }
        press("この滞在を移動に含める")
        until("閉じる") { dialog == null }
        until("反映") { visits().size == 1 }
        assertTrue(items.single { it.kind == TimelineItem.Kind.TRIP }.hasFormerStay)
        assertEquals(1, edits().size)
    }
}
