package com.harugon.trode.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.time.FakeClock
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.NoteTags
import com.harugon.trode.timeline.TimelineDay
import com.harugon.trode.ui.NoteDraft
import com.harugon.trode.ui.NoteEditor
import com.harugon.trode.ui.TimelineDetail
import com.harugon.trode.ui.TimelineFocus
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** メモとタグの表示と操作 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ja-rJP-w411dp-h891dp")
class NoteUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val zone = ZoneId.of("Asia/Tokyo")
    private val date = LocalDate.of(2026, 12, 23)
    private fun at(h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, 23, h, m).atZone(zone).toInstant().toEpochMilli()
    private fun note(target: String, text: String, vararg tags: String) = NoteEntity(
        noteId = 7, target = target, localDate = date.toEpochDay(), startTime = at(13, 13), endTime = at(14, 26), placeId = 5,
        label = "市立中央図書館", text = text, tags = NoteTags.encode(tags.toList()), createdAt = 0, updatedAt = 0
    )
    private val visit = TimelineItem(
        TimelineItem.Kind.VISIT, at(13, 13), at(14, 26), placeId = 5, placeName = "市立中央図書館", isPlaceNamed = true
    )

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalAppClock provides FakeClock.at(LocalDateTime.of(2026, 12, 24, 9, 0), zone)) {
            TrodeTheme { content() }
        }
    }

    @Test
    fun `一覧の行に訪問のメモを出し、メモを押すとそのメモを、行を押すと詳細を開く`() {
        var opened: NoteEntity? = null
        var detail = 0
        show {
            TimelineList(
                listOf(visit.copy(notes = listOf(note(NoteEntity.VISIT, "予約の本を受け取り。", "読書")))),
                onOpenDetail = { detail++ },
                onNoteClick = { _, note -> opened = note }
            )
        }
        compose.onNodeWithText("#読書", substring = true).assertIsDisplayed()
        compose.onNodeWithText("予約の本を受け取り。").performClick()
        assertEquals(7L, opened?.noteId)
        assertEquals(0, detail)
        // 行の真ん中にはメモがあるので、場所の名前のところを押す
        compose.onNodeWithText("市立中央図書館").performTouchInput { click(Offset(centerX, 16.dp.toPx())) }
        assertEquals(1, detail)
    }

    @Test
    fun `日のメモのカードは、押すと直せて、タグだけも足せる`() {
        var edit = 0
        var tag = 0
        show { NoteCard("この日のメモ", note(NoteEntity.DAY, "仕事納め前の半休。", "休み"), { edit++ }, { tag++ }) }
        compose.onNodeWithText("#休み", substring = true).assertExists()
        compose.onNodeWithText("仕事納め前の半休。", substring = true).performClick()
        compose.onNodeWithContentDescription("タグを追加").performClick()
        assertEquals(1 to 1, edit to tag)
    }

    @Test
    fun `書くシートは、変えるまで保存できず、確定していないタグも保存する`() {
        val editor = NoteEditor(SavedStateHandle())
        editor.open(NoteDraft.item(visit, date, zone, null))
        var saved: NoteDraft? = null
        show { editor.draft?.let { NoteForm(it, listOf("読書"), editor, onSave = { saved = editor.draft }, onDelete = {}) } }
        compose.onNodeWithText("市立中央図書館・13:13 の訪問").assertIsDisplayed()
        compose.onNodeWithText("この訪問だけに付きます").assertIsDisplayed()
        compose.onNodeWithText("保存").assertIsNotEnabled()
        compose.onNodeWithText("削除").assertDoesNotExist()
        compose.onNodeWithContentDescription("メモの本文").performTextInput("窓側の席")
        compose.onNodeWithContentDescription("タグを追加").performClick()
        compose.onNodeWithText("#読書").performClick()
        compose.onNodeWithContentDescription("タグ").performTextInput("休み")
        compose.onNodeWithText("保存").assertIsEnabled().performClick()
        assertEquals("窓側の席", saved?.text)
        assertEquals(listOf("読書", "休み"), saved?.allTags)
    }

    @Test
    fun `書いてあるメモは消せて、付けたタグも外せる`() {
        val editor = NoteEditor(SavedStateHandle())
        editor.open(NoteDraft.day(TimelineDay.of(date, zone), note(NoteEntity.DAY, "半休", "休み", "読書")))
        var deleted = false
        show { editor.draft?.let { NoteForm(it, emptyList(), editor, onSave = {}, onDelete = { deleted = true }) } }
        compose.onNodeWithText("#休み").performClick()
        compose.runOnIdle { assertEquals(listOf("読書"), editor.draft?.tags) }
        compose.onNodeWithText("削除").performClick()
        assertTrue(deleted)
    }

    @Test
    fun `訪問の詳細では、この訪問のメモと場所のメモを分けて出す`() {
        val item = visit.copy(notes = listOf(note(NoteEntity.VISIT, "窓側の席")))
        var place: NoteEntity? = null
        show {
            TimelineItemDetail(
                detail = TimelineDetail.Shown(TimelineFocus.of(item)!!, item), onBack = {}, onEdit = null, onNamePlace = {}, onOpenPlace = {},
                onPhotoClick = {}, onEditNote = { _, _ -> }, placeNote = note(NoteEntity.PLACE, "月曜は休館"), onEditPlaceNote = { place = it }
            )
        }
        compose.onNodeWithText("窓側の席").assertExists()
        compose.onNode(hasText("この場所のメモ（すべての訪問に共通）")).assertTextContains("月曜は休館")
        compose.onNodeWithText("月曜は休館", substring = true).performScrollTo().performClick()
        assertEquals("月曜は休館", place?.text)
        compose.onNodeWithText("この訪問にメモ").assertDoesNotExist()
    }

    @Test
    fun `移動の詳細からもメモを書ける`() {
        val trip = TimelineItem(TimelineItem.Kind.TRIP, at(12), at(12, 15), inferenceLabel = "徒歩")
        var target: TimelineItem? = null
        show {
            TimelineItemDetail(
                detail = TimelineDetail.Shown(TimelineFocus.of(trip)!!, trip), onBack = {}, onEdit = null, onNamePlace = {}, onOpenPlace = {},
                onPhotoClick = {}, onEditNote = { item, note -> if (note == null) target = item }
            )
        }
        compose.onNodeWithText("この移動にメモ").performScrollTo().performClick()
        assertEquals(trip, target)
    }

    @Test
    fun `付け先がなくなったメモは、元の付け先を添えて出す`() {
        val loose = note(NoteEntity.VISIT, "予約の本")
        var opened: NoteEntity? = null
        show { LooseNotesCard(listOf(loose), { opened = it }) }
        compose.onNodeWithText("市立中央図書館・12/23 13:13〜14:26").performClick()
        assertEquals(loose, opened)
    }

    @Test
    fun `付け直すシートから、訪問・この日のメモ・削除を選べる`() {
        val cafe = TimelineItem(TimelineItem.Kind.VISIT, at(15), at(16), placeId = 8, placeName = "駅前のカフェ", isPlaceNamed = true)
        val calls = mutableListOf<String>()
        show {
            LooseNoteSheet(
                note(NoteEntity.VISIT, "予約の本"), listOf(cafe), onDismiss = {}, onAttach = { calls += it.placeName!! },
                onMoveToDay = { calls += "day" }, onEdit = {}, onDelete = { calls += "delete" }
            )
        }
        compose.onNodeWithText("駅前のカフェ").performClick()
        compose.onNodeWithText("この日のメモにする").performClick()
        compose.onNodeWithText("メモを削除").performClick()
        assertEquals(listOf("駅前のカフェ", "day", "delete"), calls)
    }

    @Test
    fun `日付のメニューから、この日のメモを書ける`() {
        var noted = 0
        show {
            ModernDateSelector(
                selectedDate = date, isToday = false, onPreviousDay = {}, onNextDay = {}, onOpenDatePicker = {}, onToday = {},
                showMoreMenu = true, onMoreMenuToggle = {}, onDayNote = { noted++ }
            )
        }
        compose.onNodeWithText("この日のメモ").performClick()
        assertEquals(1, noted)
        compose.onNodeWithText("この日を再生").assertDoesNotExist()
    }
}
