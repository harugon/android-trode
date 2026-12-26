package com.harugon.trode.ui

import androidx.lifecycle.SavedStateHandle
import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.timeline.NoteTags
import com.harugon.trode.timeline.TimelineDay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** 書いている途中のメモの状態 */
@RunWith(RobolectricTestRunner::class)
class NoteEditorTest {

    private val zone = ZoneId.of("Asia/Tokyo")
    private val date = LocalDate.of(2026, 12, 23)
    private fun at(h: Int, m: Int) = LocalDateTime.of(date, java.time.LocalTime.of(h, m)).atZone(zone).toInstant().toEpochMilli()
    private val visit = TimelineItem(TimelineItem.Kind.VISIT, at(13, 13), at(14, 26), placeId = 5, placeName = "市立中央図書館")

    @Test
    fun `書きかけの本文とタグは、プロセスを作り直しても残る`() {
        val saved = SavedStateHandle()
        NoteEditor(saved).apply {
            open(NoteDraft.item(visit, date, zone, null))
            write("予約の本を\n受け取り")
            typeTag("読書 とし")
        }
        // 保存された値だけから作り直す
        val restored = NoteEditor(SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) })).draft!!
        assertEquals("市立中央図書館・13:13 の訪問", restored.title)
        assertEquals("予約の本を\n受け取り", restored.text)
        assertEquals(listOf("読書"), restored.tags)
        assertEquals("とし", restored.tagInput)
        assertEquals("確定していないタグも保存する", listOf("読書", "とし"), restored.allTags)
    }

    @Test
    fun `閉じたら、作り直しても開かない`() {
        val saved = SavedStateHandle()
        NoteEditor(saved).apply {
            open(NoteDraft.day(TimelineDay.of(date, zone), null))
            close()
        }
        assertNull(NoteEditor(saved).draft)
    }

    @Test
    fun `変えていなければ変更なしとし、すべて空にしたら消すことになる`() {
        val note = NoteEntity(3, NoteEntity.DAY, date.toEpochDay(), text = "半休", tags = NoteTags.encode(listOf("休み")), createdAt = 1, updatedAt = 1)
        val editor = NoteEditor(SavedStateHandle())
        editor.open(NoteDraft.day(TimelineDay.of(date, zone), note))
        assertEquals("12月23日(水)のメモ", editor.draft!!.title)
        assertFalse(editor.draft!!.changed)
        editor.write("半休 ")
        assertFalse("前後の空白だけの違い", editor.draft!!.changed)
        editor.write("")
        assertTrue(editor.draft!!.changed)
        assertFalse("タグが残っている", editor.draft!!.clears)
        editor.removeTag("休み")
        assertTrue(editor.draft!!.clears)
    }

    @Test
    fun `移動には移動の、場所には場所の付け先が入る`() {
        val trip = NoteDraft.item(TimelineItem(TimelineItem.Kind.TRIP, at(12, 0), at(12, 15), inferenceLabel = "電車"), date, zone, null).toEntity()
        assertEquals(NoteEntity.TRIP, trip.target)
        assertEquals(at(12, 0), trip.startTime)
        assertEquals("電車", trip.label)
        val entity = NoteDraft.item(visit, date, zone, null).toEntity()
        assertEquals(5L, entity.placeId)
        assertEquals(date.toEpochDay(), entity.localDate)
    }
}
