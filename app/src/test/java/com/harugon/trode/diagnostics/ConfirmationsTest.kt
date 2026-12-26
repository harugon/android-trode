package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.ConfirmationEntity
import com.harugon.trode.diagnostics.Confirmations.DayState
import com.harugon.trode.diagnostics.Confirmations.Target
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.TimelineDay
import com.harugon.trode.ui.QualityState
import com.harugon.trode.ui.laterKey
import com.harugon.trode.ui.reviewed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ConfirmationsTest {
    private val minute = 60_000L
    private val date = LocalDate.of(2026, 11, 20)
    private val day = TimelineDay(date, 0, 24 * 60 * minute - 1)

    private fun visit(start: Long, end: Long, placeId: Long? = 1) =
        Target(ConfirmationEntity.VISIT, start * minute, end * minute, placeId = placeId)

    private fun trip(start: Long, end: Long, mode: MovementMode = MovementMode.VEHICLE) =
        Target(ConfirmationEntity.TRIP, start * minute, end * minute, mode = mode.name)

    private fun mark(target: Target, id: Long = 0) = Confirmations.mark(target, date, 0).copy(confirmationId = id)
    private fun dayMarks(vararg targets: Target) =
        (listOf(Target(ConfirmationEntity.DAY, day.start, day.end)) + targets).map { mark(it) }

    @Test
    fun `同じ場所で時間帯が互いに半分以上重なる滞在だけを、確かめた滞在とみなす`() {
        val mark = mark(visit(60, 120))
        assertTrue(Confirmations.matches(mark, visit(60, 120)))
        assertTrue("端が少し動いただけ", Confirmations.matches(mark, visit(55, 130)))
        assertFalse("場所が変わった", Confirmations.matches(mark, visit(60, 120, placeId = 2)))
        assertFalse("場所がなくなった", Confirmations.matches(mark, visit(60, 120, placeId = null)))
        assertFalse("始まりが同じでも、長い別の滞在になった", Confirmations.matches(mark, visit(60, 240)))
        assertFalse("始まりが同じでも、短く分かれた", Confirmations.matches(mark, visit(60, 80)))
        assertFalse("隣の滞在", Confirmations.matches(mark, visit(120, 180)))
        assertFalse("同じ時間の移動", Confirmations.matches(mark, trip(60, 120)))
        assertTrue("場所が決まる前に確かめた", Confirmations.matches(mark(visit(60, 120, placeId = null)), visit(60, 120)))
    }

    @Test
    fun `移動は手段が変わると候補に戻り、途切れなどの候補は種類ごとに見分ける`() {
        val issue = QualityIssue(QualityKind.MODE, 0, 10 * minute, "", mode = MovementMode.VEHICLE.name)
        val marks = listOf(mark(Confirmations.of(issue)))
        assertTrue(Confirmations.isConfirmed(issue, marks))
        assertFalse(Confirmations.isConfirmed(issue.copy(mode = MovementMode.BICYCLE.name), marks))
        val gap = QualityIssue(QualityKind.GAP, 0, 60 * minute, "")
        val gaps = listOf(mark(Confirmations.of(gap)))
        assertTrue(Confirmations.isConfirmed(gap, gaps))
        assertFalse(Confirmations.isConfirmed(gap.copy(kind = QualityKind.ACCURACY), gaps))
        // 長さのない候補（1点だけの急変）も、同じ時刻なら同じもの
        val jump = QualityIssue(QualityKind.JUMP, minute, minute, "")
        assertTrue(Confirmations.isConfirmed(jump, listOf(mark(Confirmations.of(jump)))))
        assertFalse(Confirmations.isConfirmed(jump.copy(start = 2 * minute, end = 2 * minute), listOf(mark(Confirmations.of(jump)))))
    }

    @Test
    fun `1日の確認は、区間が増えた・なくなった・変わったときに変わったと分かる`() {
        val segments = listOf(visit(0, 60), trip(60, 80), visit(80, 200, placeId = 2))
        assertEquals("日をまとめて確かめていない", DayState.NONE, Confirmations.dayState(date, segments, segments.map { mark(it) }))
        val marks = dayMarks(*segments.toTypedArray())
        assertEquals(DayState.CONFIRMED, Confirmations.dayState(date, segments, marks))
        assertEquals("別の日の印は見ない", DayState.NONE, Confirmations.dayState(date.plusDays(1), segments, marks))
        assertEquals("滞在が分かれた", DayState.CHANGED,
            Confirmations.dayState(date, segments.dropLast(1) + listOf(visit(80, 145, 2), trip(145, 150), visit(150, 200, 2)), marks))
        assertEquals("移動が滞在に吸収された", DayState.CHANGED,
            Confirmations.dayState(date, listOf(visit(0, 80), visit(80, 200, 2)), marks))
        assertEquals("手段が変わった", DayState.CHANGED,
            Confirmations.dayState(date, listOf(segments[0], trip(60, 80, MovementMode.BICYCLE), segments[2]), marks))
    }

    @Test
    fun `変わった区間を確かめ直すと古い判定の印を入れ替え、その日は確認済みに戻る`() {
        val before = listOf(visit(0, 60), trip(60, 80), visit(80, 200, placeId = 2))
        val marks = dayMarks(*before.toTypedArray()).mapIndexed { i, m -> m.copy(confirmationId = i + 1L) }
        val changed = trip(60, 80, MovementMode.WALKING)
        val replaced = Confirmations.replacedBy(changed, marks)
        assertEquals("同じ時間帯の移動だけ", listOf(3L), replaced.map { it.confirmationId })
        val after = marks - replaced.toSet() + mark(changed)
        assertEquals(DayState.CONFIRMED, Confirmations.dayState(date, listOf(before[0], changed, before[2]), after))
        assertTrue("途切れは区間の印を入れ替えない",
            Confirmations.replacedBy(Target(QualityKind.GAP.name, 0, 200 * minute), marks).isEmpty())
    }

    @Test
    fun `確かめた候補とあとでにした候補を分け、終わった日だけまとめて確かめられる`() {
        val mode = QualityIssue(QualityKind.MODE, 60 * minute, 80 * minute, "", mode = MovementMode.VEHICLE.name)
        val gap = QualityIssue(QualityKind.GAP, 300 * minute, 400 * minute, "")
        val jump = QualityIssue(QualityKind.JUMP, 500 * minute, 501 * minute, "")
        val found = listOf(QualityDay(day, listOf(jump, gap, mode), listOf(visit(0, 60), trip(60, 80))))
        val marks = listOf(mark(Confirmations.of(mode)))
        fun state(today: LocalDate, later: Set<String> = setOf(gap.laterKey)) =
            QualityState(1, date).reviewed(found, marks, later, showConfirmed = false, today = today)

        val state = state(date.plusDays(1))
        assertEquals(mapOf(date to listOf(jump)), state.issues)
        assertEquals(mapOf(date to listOf(mode)), state.confirmed)
        assertEquals(1, state.later)
        val review = state.reviews.getValue(date)
        assertEquals(listOf(1, 1, 2), listOf(review.visits, review.trips, review.candidates))
        assertEquals(DayState.NONE, review.state)
        assertTrue("今日はまだ続くので、まとめて確かめない", state(date).reviews.isEmpty())
        assertEquals("「あとで」は印にならない", listOf(jump, gap), state(date, later = emptySet()).issues?.get(date))

        // まとめて確かめると、滞在・移動のほかの候補も確かめたことになる
        val all = dayMarks(*Confirmations.ofDay(found.single()).toTypedArray())
        val confirmed = QualityState(1, date).reviewed(found, all, emptySet(), showConfirmed = false, today = date.plusDays(1))
        assertTrue(confirmed.issues!!.isEmpty())
        assertEquals(DayState.CONFIRMED, confirmed.reviews.getValue(date).state)
    }
}
