package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.ConfirmationEntity
import com.harugon.trode.diagnostics.Confirmations.DayState
import com.harugon.trode.diagnostics.Confirmations.Target
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.TimelineDay
import com.harugon.trode.ui.Picked
import com.harugon.trode.ui.QualityFilter
import com.harugon.trode.ui.QualityState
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
        (listOf(Target(ConfirmationEntity.DAY, day.start, day.end)) + targets.map(Confirmations::ofDayMark)).map { mark(it) }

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
    fun `移動は手段が変わると候補に戻り、途切れなどは印があっても隠さない`() {
        val issue = QualityIssue(QualityKind.MODE, 0, 10 * minute, "", mode = MovementMode.VEHICLE.name)
        val marks = listOf(mark(Confirmations.of(issue)))
        assertTrue(Confirmations.isConfirmed(issue, marks))
        assertFalse(Confirmations.isConfirmed(issue.copy(mode = MovementMode.BICYCLE.name), marks))
        val gap = QualityIssue(QualityKind.GAP, 0, 60 * minute, "")
        assertFalse("前の版で付けた印", Confirmations.isConfirmed(gap, listOf(mark(Confirmations.of(gap)))))
    }

    @Test
    fun `電車か車かは、移動手段が正しいと分かってから聞き、移動への「合っている」では済まない`() {
        val mode = QualityIssue(QualityKind.MODE, 0, 10 * minute, "", mode = MovementMode.VEHICLE.name)
        val vehicle = mode.copy(kind = QualityKind.VEHICLE)
        val both = Judgements.merge(listOf(mode), listOf(vehicle))
        fun asked(vararg marks: ConfirmationEntity) =
            Confirmations.inOrder(both, marks.toList()).filter { Confirmations.isOpen(it, marks.toList()) }.map { it.kind }
        assertEquals(listOf(QualityKind.MODE), asked())
        assertEquals(listOf(QualityKind.VEHICLE), asked(mark(Confirmations.of(mode))))
        assertEquals("1日まとめて", listOf(QualityKind.VEHICLE), asked(*dayMarks(trip(0, 10)).toTypedArray()))
        assertTrue("移動手段を「今回は保留する」とした", asked(mark(Confirmations.skipOf(mode))).isEmpty())
        assertTrue("どちらにも答えた", asked(mark(Confirmations.of(mode)), mark(Confirmations.skipOf(vehicle))).isEmpty())

        // 1日まとめて確かめる前に、あとに残る件数を知らせる（移動手段を確かめたあとに聞くものも数える）
        fun undecided(vararg marks: ConfirmationEntity) = QualityState(1, date)
            .reviewed(listOf(QualityDay(day, both, listOf(trip(0, 10)))), marks.toList(), QualityFilter.OPEN, date.plusDays(1)).reviews.getValue(date).undecided
        assertEquals(1, undecided())
        assertEquals(1, undecided(*dayMarks(trip(0, 10)).toTypedArray()))
        assertEquals("「今回は保留する」としたものは残らない", 0, undecided(mark(Confirmations.skipOf(vehicle))))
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
        assertTrue("同じ答えなら、まとめて付けた印も残す", Confirmations.replacedBy(before[1], marks).isEmpty())
        assertTrue("途切れは区間の印を入れ替えない",
            Confirmations.replacedBy(Target(QualityKind.GAP.name, 0, 200 * minute), marks).isEmpty())
    }

    @Test
    fun `確かめた候補と保留にした候補を分け、途切れなどは出したまま件数に数えない`() {
        val mode = QualityIssue(QualityKind.MODE, 60 * minute, 80 * minute, "", mode = MovementMode.VEHICLE.name)
        val other = mode.copy(start = 100 * minute, end = 120 * minute)
        val gap = QualityIssue(QualityKind.GAP, 300 * minute, 400 * minute, "")
        val found = listOf(QualityDay(day, listOf(gap, other, mode), listOf(visit(0, 60), trip(60, 80), trip(100, 120))))
        val skip = mark(Confirmations.skipOf(other))
        val marks = listOf(mark(Confirmations.of(mode)), skip)
        fun state(today: LocalDate, marks: List<ConfirmationEntity>) = QualityState(1, date).reviewed(found, marks, filter = QualityFilter.OPEN, today = today)

        val state = state(date.plusDays(1), marks)
        assertEquals(mapOf(date to listOf(gap)), state.issues)
        assertEquals(mapOf(date to listOf(mode)), state.confirmed)
        assertEquals(mapOf(date to listOf(other)), state.held)
        assertEquals("保留は確認済みに数えない", listOf(1, 1), listOf(QualityFilter.CONFIRMED, QualityFilter.HELD).map { filter -> state.list(filter).values.sumOf { it.size } })
        assertEquals(mapOf(date to listOf(gap)), state.problems)
        assertTrue("途切れは確認するものに入れない", state.list(QualityFilter.OPEN).isEmpty())
        val review = state.reviews.getValue(date)
        assertEquals("保留も、まとめて確かめる件数に入ることを伝える", listOf(1, 2, 1, 1), listOf(review.visits, review.trips, review.candidates, review.held))
        assertEquals(DayState.NONE, review.state)
        assertTrue("今日はまだ続くので、まとめて確かめない", state(date, marks).reviews.isEmpty())
        val undone = state(date, marks - skip)
        assertEquals("印を外すと確認するものに戻る", mapOf(date to listOf(other)), undone.list(QualityFilter.OPEN))
        assertFalse("手段が変わったら、また聞く", Confirmations.isSkipped(other.copy(mode = MovementMode.BICYCLE.name), marks))
        assertEquals("「保留」は、1日の確認の答えにならない", DayState.NONE, Confirmations.dayState(date, listOf(Confirmations.of(other)), marks))

        // まとめて確かめると、滞在・移動の候補も確かめたことになる（途切れは表示したまま）
        val all = dayMarks(*Confirmations.ofDay(found.single()).toTypedArray())
        val confirmed = QualityState(1, date).reviewed(found, all, filter = QualityFilter.OPEN, today = date.plusDays(1))
        assertEquals(mapOf(date to listOf(gap)), confirmed.issues)
        assertEquals(DayState.CONFIRMED, confirmed.reviews.getValue(date).state)
        assertEquals(0, confirmed.reviews.getValue(date).candidates)
    }

    @Test
    fun `前に確かめた判定が変わったら、未確認に戻して何が変わったかを伝える`() {
        val place = QualityIssue(QualityKind.PLACE, 60 * minute, 120 * minute, "", placeId = 1)
        val mode = QualityIssue(QualityKind.MODE, 120 * minute, 140 * minute, "", mode = MovementMode.VEHICLE.name)
        val marks = listOf(mark(Confirmations.of(place)), mark(Confirmations.of(mode)))
        assertEquals("滞在先", Confirmations.changedSince(place.copy(placeId = 2), marks))
        assertEquals("移動手段", Confirmations.changedSince(mode.copy(mode = MovementMode.BICYCLE.name), marks))
        assertEquals("時間帯", Confirmations.changedSince(place.copy(end = 260 * minute), marks))
        assertEquals("ほかの時間の印は関係ない", null, Confirmations.changedSince(place.copy(start = 300 * minute, end = 360 * minute, placeId = 2), marks))
        assertEquals("保留は確かめたことにならない", null, Confirmations.changedSince(place.copy(placeId = 2), listOf(mark(Confirmations.skipOf(place)))))

        val moved = place.copy(placeId = 2)
        val state = QualityState(1, date).reviewed(listOf(QualityDay(day, listOf(moved), listOf(visit(60, 120, 2)))), marks, QualityFilter.OPEN, date)
        assertEquals(mapOf(Picked(date, moved) to "滞在先"), state.changed)
        assertEquals(mapOf(date to listOf(moved)), state.list(QualityFilter.OPEN))
    }
}
