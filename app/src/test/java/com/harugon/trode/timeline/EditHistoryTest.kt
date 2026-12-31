package com.harugon.trode.timeline

import com.harugon.trode.data.local.EditHistoryEntity
import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.data.local.ExternalPlaceRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 取り消してよいかの判断（EditHistory.check）を、種類をまたぐ組み合わせで確かめる
 */
class EditHistoryTest {

    private var nextId = 1L

    private fun edit(kind: EditKind, payload: EditPayload) =
        EditHistoryEntity(editId = nextId++, kind = kind.name, summary = kind.label, payload = EditHistory.encode(payload), createdAt = 0)

    private fun rename(id: Long, cleared: Map<Long, String> = emptyMap()) =
        edit(EditKind.EDIT_PLACE, EditPayload.EditPlace(id, null, "NONE", "x", "HOME", cleared))
    private fun visit(start: Long, end: Long, removedPlaceId: Long? = null) = edit(
        EditKind.CORRECT_VISIT,
        EditPayload.CorrectVisit(
            TimeRange(start, end),
            removedPlaceId?.let { listOf(VisitCorrectionData(start, end, it, createdAt = 0, id = 9)) } ?: emptyList(),
            listOf(1)
        )
    )
    private fun mode(start: Long, end: Long) = edit(EditKind.CORRECT_MODE, EditPayload.CorrectMode(TimeRange(start, end), emptyList(), 1))
    private fun delete(start: Long, end: Long, places: List<Long> = emptyList()) =
        edit(EditKind.DELETE_RECORDS, EditPayload.DeleteRecords(listOf(TimeRange(start, end)), places))

    private fun ok(target: EditHistoryEntity, vararg later: EditHistoryEntity) = EditHistory.check(target, later.toList()) is UndoCheck.Ok

    @Test
    fun `場所の編集の記録は、候補から選んだ施設の出どころと自動の施設名の変更を持ち、持たない古い記録も読める`() {
        val picked = ExternalPlaceRef(ExternalPlaceRef.SOURCE_OPEN_STREET_MAP, "node/1")
        val payload = EditPayload.EditPlace(
            1, null, "NONE", "売店", "NONE", afterExternal = picked,
            autoPoi = AutoPoiChange(dismissed = true, removed = AutoPoiData(poiName = "違うカフェ", poiWikidata = "Q1"))
        )
        assertEquals(payload, EditHistory.decode(edit(EditKind.EDIT_PLACE, payload)))

        val old = EditHistoryEntity(
            editId = 99, kind = EditKind.EDIT_PLACE.name, summary = "", createdAt = 0,
            payload = """{"type":"edit_place","placeId":1,"beforeName":null,"beforeCategory":"NONE","afterName":"x","afterCategory":"HOME"}"""
        )
        val decoded = EditHistory.decode(old) as EditPayload.EditPlace
        assertEquals(null, decoded.beforeExternal)
        assertEquals(null, decoded.afterExternal)
        assertEquals(null, decoded.autoPoi)
    }

    @Test
    fun `時間の重ならない編集は、順番に関係なく取り消せる`() {
        assertTrue(ok(visit(0, 100), visit(200, 300), mode(0, 100), delete(500, 600)))
        assertTrue(ok(mode(0, 100), mode(100, 200), visit(0, 100)))
    }

    @Test
    fun `離れた訪問をまとめて直した編集は、間の時間の編集とはぶつからず、それぞれの範囲とだけぶつかる`() {
        val moved = edit(
            EditKind.CORRECT_VISIT, EditPayload.CorrectVisit(TimeRange(0, 1000), emptyList(), listOf(1, 2), ranges = listOf(TimeRange(0, 100), TimeRange(900, 1000)))
        )
        assertTrue(ok(moved, visit(200, 300), delete(400, 500)))
        assertTrue(ok(visit(200, 300), moved))
        assertTrue(!ok(moved, visit(950, 960)))
        assertTrue(!ok(moved, delete(0, 10)))
        assertTrue(!ok(visit(50, 60), moved))
    }

    @Test
    fun `同じ時間を後で直した・消したら取り消せない`() {
        assertTrue(!ok(visit(0, 100), visit(50, 150)))
        assertTrue(!ok(mode(0, 100), mode(99, 120)))
        assertTrue(!ok(visit(0, 100), delete(90, 95)))
        assertTrue(!ok(mode(0, 100), delete(0, 10)))
    }

    @Test
    fun `場所の編集は、同じ場所・自宅の指定を外した場所に関わるなら新しい方から`() {
        assertTrue("同じ場所の名前を後で変えた", !ok(rename(1), rename(1)))
        assertTrue("後の編集で自宅の指定を外された", !ok(rename(1), rename(2, cleared = mapOf(1L to "HOME"))))
        assertTrue("自宅の指定を外した場所を後で変えた", !ok(rename(1, cleared = mapOf(3L to "HOME")), rename(3)))
        assertTrue("関係のない場所", ok(rename(1), rename(4)))
        assertTrue("場所ごと削除した", !ok(rename(1), delete(0, 10, places = listOf(1))))
    }

    @Test
    fun `記録の削除そのものと、取り消し済みの編集は取り消せない`() {
        assertTrue(!ok(delete(0, 10)))
        assertTrue(EditHistory.check(visit(0, 10).copy(undoneAt = 1), emptyList()) is UndoCheck.Blocked)
    }

    @Test
    fun `滞在の修正の控えは元の ID を保ち、ID のない古い記録も読める`() {
        val e = visit(0, 100, removedPlaceId = 7)
        val decoded = EditHistory.decode(e) as EditPayload.CorrectVisit
        assertEquals(9L, decoded.removed.single().id)
        assertEquals(9L, decoded.removed.single().toEntity().correctionId)

        val old = e.copy(
            payload = """{"type":"correct_visit","range":{"start":0,"end":100},""" +
                    """"removed":[{"startTime":0,"endTime":100,"placeId":7,"createdAt":0}],"addedIds":[1]}"""
        )
        assertEquals(0L, (EditHistory.decode(old) as EditPayload.CorrectVisit).removed.single().id)
    }

    private fun noteData(id: Long, target: String = NoteEntity.VISIT, start: Long? = 100, end: Long? = 200, place: Long? = 5, day: Long? = 1) =
        NoteData(id, target, day, start, end, place, "図書館", "本文", "", 1, 1)
    private fun note(id: Long, before: NoteData?, after: NoteData?) = edit(EditKind.EDIT_NOTE, EditPayload.EditNote(id, before, after))

    @Test
    fun `メモの編集は、同じメモの後の編集と、同じ日のメモの書き直しがあれば取り消せない`() {
        val written = note(1, null, noteData(1))
        assertEquals(UndoCheck.Ok, EditHistory.check(written, listOf(note(2, null, noteData(2)))))
        assertTrue(EditHistory.check(written, listOf(note(1, noteData(1), noteData(1).copy(text = "直した")))) is UndoCheck.Blocked)

        // 日のメモを消した後に、同じ日のメモを書き直した
        val removed = note(3, noteData(3, NoteEntity.DAY), null)
        assertTrue(EditHistory.check(removed, listOf(note(4, null, noteData(4, NoteEntity.DAY)))) is UndoCheck.Blocked)
        assertEquals(UndoCheck.Ok, EditHistory.check(removed, listOf(note(4, null, noteData(4, NoteEntity.DAY, day = 2)))))
    }

    @Test
    fun `メモの編集は、その時間や場所の記録を後から削除していたら取り消せない`() {
        val written = note(1, null, noteData(1))
        assertTrue(EditHistory.check(written, listOf(delete(100, 200))) is UndoCheck.Blocked)
        assertEquals(UndoCheck.Ok, EditHistory.check(written, listOf(delete(200, 300))))
        assertTrue(EditHistory.check(note(2, null, noteData(2, NoteEntity.PLACE, null, null)), listOf(delete(900, 901, listOf(5)))) is UndoCheck.Blocked)
    }

    @Test
    fun `メモの控えは、書いた通りに戻る`() {
        val payload = EditPayload.EditNote(1, noteData(1), null)
        assertEquals(payload, EditHistory.decode(edit(EditKind.EDIT_NOTE, payload)))
        val entity = NoteEntity(9, NoteEntity.TRIP, 3, 4, 5, null, "電車", "本文\n2行目", "\n通勤\n", 6, 7)
        assertEquals(entity, NoteData.of(entity).toEntity())
    }
}
