package com.harugon.trode.timeline

import com.harugon.trode.data.local.NoteEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** メモの付け先の決め方と、本文・タグの整え方 */
class NotesTest {

    private val min = 60_000L

    private fun visit(start: Long, end: Long, place: Long? = null) = Notes.Segment(NoteEntity.VISIT, start * min, end * min, place)
    private fun trip(start: Long, end: Long) = Notes.Segment(NoteEntity.TRIP, start * min, end * min, null)
    private fun note(target: String, start: Long, end: Long, place: Long? = null, id: Long = 1) =
        NoteEntity(noteId = id, target = target, startTime = start * min, endTime = end * min, placeId = place, text = "x", createdAt = id, updatedAt = id)

    @Test
    fun `同じ時間の同じ種類の区間に付く`() {
        val segments = listOf(visit(0, 60, 1), trip(60, 75), visit(75, 150, 2))
        assertEquals(2, Notes.find(note(NoteEntity.VISIT, 75, 150, 2), segments))
        assertEquals(1, Notes.find(note(NoteEntity.TRIP, 60, 75), segments))
    }

    @Test
    fun `進行中の滞在に書いたメモは、滞在が伸びても付いたまま`() {
        assertEquals(0, Notes.find(note(NoteEntity.VISIT, 0, 5, 1), listOf(visit(0, 480, 1))))
        // 始まったばかりで長さのない滞在
        assertEquals(0, Notes.find(note(NoteEntity.VISIT, 0, 0, 1), listOf(visit(0, 30, 1), visit(40, 60, 1))))
    }

    @Test
    fun `滞在を分けたら、同じ場所の側に残る`() {
        val note = note(NoteEntity.VISIT, 0, 100, 1)
        assertEquals("短くても同じ場所", 0, Notes.find(note, listOf(visit(0, 30, 1), visit(30, 100, 2))))
        assertEquals("どちらも同じ場所なら長い側", 1, Notes.find(note, listOf(visit(0, 30, 1), visit(30, 100, 1))))
    }

    @Test
    fun `滞在をつなげたら、両方のメモがつなげた滞在に付く`() {
        val notes = listOf(note(NoteEntity.VISIT, 0, 30, 1, id = 1), note(NoteEntity.VISIT, 40, 100, 2, id = 2))
        val result = Notes.attach(notes, listOf(visit(0, 100, 2)))
        assertEquals(listOf(1L, 2L), result.attached.getValue(0).map { it.noteId })
        assertTrue(result.loose.isEmpty())
    }

    @Test
    fun `場所を直しても、同じ時間の訪問に付いたまま`() {
        assertEquals(0, Notes.find(note(NoteEntity.VISIT, 0, 60, 1), listOf(visit(0, 60, 9))))
    }

    @Test
    fun `元の訪問がなくなったら、隣の訪問や移動へは付けず、付け先なしとして残す`() {
        val note = note(NoteEntity.VISIT, 60, 120, 1)
        // 境目がずれて少しだけ重なる隣の訪問
        val result = Notes.attach(listOf(note), listOf(visit(0, 70, 2), trip(70, 115), visit(115, 300, 3)))
        assertEquals(listOf(note), result.loose)
        assertTrue(result.attached.isEmpty())
        // 端が触れているだけの訪問（同じ場所でも、別の訪問）
        assertNull(Notes.find(note, listOf(visit(0, 60, 1), visit(120, 180, 1))))
    }

    @Test
    fun `移動は、ほとんどが滞在に変わったら、残った短い移動には付けない`() {
        assertNull(Notes.find(note(NoteEntity.TRIP, 0, 60), listOf(visit(0, 50, 1), trip(50, 60))))
        assertEquals(1, Notes.find(note(NoteEntity.TRIP, 0, 60), listOf(visit(0, 10, 1), trip(10, 60))))
    }

    @Test
    fun `日のメモは区間には付かない`() {
        val day = note(NoteEntity.DAY, 0, 1439)
        val result = Notes.attach(listOf(day), listOf(visit(0, 1439, 1)))
        assertEquals(day, result.day)
        assertTrue(result.attached.isEmpty() && result.loose.isEmpty())
    }

    @Test
    fun `記録を消した範囲に、時間帯の半分以上が入る訪問のメモと、まるごと入る日のメモだけを消す`() {
        fun covered(target: String, start: Long, end: Long) = Notes.coveredBy(target, start * min, end * min, TimeRange(100 * min, 200 * min))
        assertTrue(covered(NoteEntity.VISIT, 100, 200))
        assertTrue(covered(NoteEntity.VISIT, 60, 140))
        assertFalse("隣の区間", covered(NoteEntity.TRIP, 40, 102))
        assertTrue(covered(NoteEntity.DAY, 100, 200))
        assertFalse(covered(NoteEntity.DAY, 0, 1439))
        assertFalse(Notes.coveredBy(NoteEntity.PLACE, null, null, TimeRange(0, 1)))
    }

    @Test
    fun `本文は改行をそろえて前後の空白を落とし、絵文字を途中で切らない`() {
        assertEquals("1行目\n\n  3行目", Notes.normalizeText("  1行目\r\n\r\n  3行目 \n"))
        val long = "😀".repeat(Notes.MAX_TEXT + 5)
        val limited = Notes.limit(long)
        assertEquals(Notes.MAX_TEXT, Notes.length(limited))
        assertEquals("😀".repeat(Notes.MAX_TEXT), limited)
    }

    @Test
    fun `タグは頭の記号と空白を外し、全角と半角をそろえ、大文字と小文字だけの違いは重ねない`() {
        assertEquals(listOf("休み", "読書"), NoteTags.parse("#休み　＃読書"))
        assertEquals(listOf("休み", "読書"), NoteTags.parse("休み、読書,休み "))
        assertEquals(listOf("Cafe", "カフェ"), NoteTags.parse("Ｃａｆｅ ｶﾌｪ CAFE"))
        assertEquals(listOf("☕️"), NoteTags.parse("☕️"))
        assertTrue(NoteTags.parse(" # 　").isEmpty())
        assertEquals(NoteTags.MAX_LENGTH, Notes.length(NoteTags.parse("あ".repeat(50)).single()))
        assertEquals(NoteTags.MAX_TAGS, NoteTags.plus(emptyList(), List(20) { "t$it" }).size)
    }

    @Test
    fun `タグの保存の形は、別のタグの一部に当たらない`() {
        val saved = NoteTags.encode(listOf("夏休み", "読書"))
        assertEquals(listOf("夏休み", "読書"), NoteTags.decode(saved))
        assertFalse(saved.contains("\n休み\n"))
        assertTrue(saved.contains("\n夏休み\n"))
        assertEquals("", NoteTags.encode(emptyList()))
        assertTrue(NoteTags.decode("").isEmpty())
    }

    @Test
    fun `タグの候補は、よく使う順で、付けているタグを除く`() {
        fun tagged(vararg tags: String) = NoteEntity(target = NoteEntity.DAY, text = "", tags = NoteTags.encode(tags.toList()), createdAt = 0, updatedAt = 0)
        val notes = listOf(tagged("旅行"), tagged("読書", "Work"), tagged("読書", "work"), tagged("休み", "読書"))
        assertEquals(listOf("Work", "旅行", "休み"), NoteTags.suggest(notes, listOf("読書")))
        assertEquals("読書", NoteTags.suggest(notes, emptyList()).first())
    }

    @Test
    fun `履歴に出す本文は1行にして短くする`() {
        val note = note(NoteEntity.VISIT, 0, 1)
        assertEquals("a b", Notes.excerpt(note.copy(text = "a\n\nb")))
        assertEquals("#休み", Notes.excerpt(note.copy(text = "", tags = NoteTags.encode(listOf("休み")))))
        assertTrue(Notes.excerpt(note.copy(text = "あ".repeat(100))).endsWith("…"))
    }
}
