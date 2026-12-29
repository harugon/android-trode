package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.ConfirmationEntity
import com.harugon.trode.data.local.ModeCorrectionEntity
import com.harugon.trode.data.local.VisitCorrectionEntity
import com.harugon.trode.diagnostics.SegmentOutline.Kind.TRIP
import com.harugon.trode.diagnostics.SegmentOutline.Kind.VISIT
import com.harugon.trode.timeline.MovementMode.BICYCLE
import com.harugon.trode.timeline.MovementMode.VEHICLE
import com.harugon.trode.timeline.MovementMode.WALKING
import com.harugon.trode.timeline.TimeRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 答え合わせ（時刻は、その日の始まりからの分で書く） */
class AnswerCheckTest {

    private val minute = 60_000L
    private val day = TimeRange(0, 24 * 60 * minute - 1)
    private fun m(value: Int) = value * minute

    private fun mark(target: String, start: Int, end: Int, mode: String? = null, createdAt: Long = 0) =
        ConfirmationEntity(target = target, localDate = 0, startTime = m(start), endTime = m(end), mode = mode, createdAt = createdAt)

    private fun visitFix(start: Int, end: Int, asTrip: Boolean = false, openEnd: Boolean = false) =
        VisitCorrectionEntity(startTime = m(start), endTime = m(end), asTrip = asTrip, openEnd = openEnd, createdAt = 0)

    private fun visit(start: Int, end: Int) = SegmentOutline(VISIT, m(start), m(end))
    private fun trip(start: Int, end: Int, mode: com.harugon.trode.timeline.MovementMode = WALKING) = SegmentOutline(TRIP, m(start), m(end), mode)

    private fun answers(
        marks: List<ConfirmationEntity> = emptyList(), modes: List<ModeCorrectionEntity> = emptyList(), visits: List<VisitCorrectionEntity> = emptyList()
    ) = AnswerCheck.answers(day, marks, modes, visits)

    @Test
    fun `時刻のずれは、自分で直した滞在だけで数える`() {
        val judged = listOf(visit(100, 200), trip(200, 220), visit(220, 400))
        val fixed = AnswerCheck.score(answers(visits = listOf(visitFix(105, 198))), judged)
        assertEquals(listOf(m(5)), fixed.startErrorsMs)
        assertEquals(listOf(m(2)), fixed.endErrorsMs)
        val confirmed = AnswerCheck.score(answers(marks = listOf(mark(ConfirmationEntity.VISIT, 105, 198))), judged)
        assertEquals(1, confirmed.visitsFound)
        assertTrue(confirmed.startErrorsMs.isEmpty() && confirmed.endErrorsMs.isEmpty())
    }

    @Test
    fun `日をまたぐ滞在と続いている滞在では、決めていない側の時刻を数えない`() {
        val across = answers(visits = listOf(visitFix(-60, 480))).visits.single()
        assertFalse(across.startGiven)
        assertTrue(across.endGiven)
        assertEquals(0L, across.range.start)
        assertFalse(answers(visits = listOf(visitFix(60, 480, openEnd = true))).visits.single().endGiven)
    }

    @Test
    fun `手直しと同じ時間の答えは、二度数えない`() {
        val found = answers(
            marks = listOf(
                mark(ConfirmationEntity.DAY_VISIT, 100, 200), mark(ConfirmationEntity.VISIT, 300, 400, createdAt = 2),
                mark(ConfirmationEntity.DAY_VISIT, 300, 410, createdAt = 1), mark(ConfirmationEntity.DAY_TRIP, 200, 220, "WALKING"),
                mark(ConfirmationEntity.VISIT_NOT, 500, 600), mark(ConfirmationEntity.SKIP_VISIT, 700, 800)
            ),
            modes = listOf(ModeCorrectionEntity(startTime = m(200), endTime = m(220), mode = "BICYCLE", createdAt = 0)),
            visits = listOf(visitFix(105, 198))
        )
        assertEquals(listOf(TimeRange(m(105), m(198)), TimeRange(m(300), m(400))), found.visits.map { it.range })
        assertEquals(listOf(BICYCLE), found.trips.map { it.mode })
        assertEquals(3, found.size)
    }

    @Test
    fun `滞在の中の余計な移動・消えた移動・移動手段を数える`() {
        val marked = answers(
            marks = listOf(mark(ConfirmationEntity.VISIT, 0, 300), mark(ConfirmationEntity.TRIP, 300, 340, "VEHICLE"), mark(ConfirmationEntity.TRIP, 600, 620, "WALKING"))
        )
        val score = AnswerCheck.score(marked, listOf(visit(0, 100), trip(100, 120), visit(120, 300), trip(300, 330, VEHICLE), trip(330, 340), visit(340, 900)))
        assertEquals(1, score.visitsFound)
        assertEquals(1, score.splits)
        assertEquals(2, score.trips)
        assertEquals("滞在に消えた移動", 1, score.tripsFound)
        assertEquals(m(60), score.tripMs)
        assertEquals(m(30), score.rightModeMs)
    }

    @Test
    fun `前後の滞在まで1つにつないだ判定は、合ったことにしない`() {
        assertEquals(0, AnswerCheck.score(answers(visits = listOf(visitFix(100, 200))), listOf(visit(0, 900))).visitsFound)
    }

    @Test
    fun `滞在ではないと答えた時間を滞在にしたら、余計な滞在に数える`() {
        val answer = answers(visits = listOf(visitFix(100, 120, asTrip = true)))
        assertEquals(1, AnswerCheck.score(answer, listOf(visit(100, 120))).wrongVisits)
        assertEquals(0, AnswerCheck.score(answer, listOf(trip(90, 130))).wrongVisits)
        assertEquals(0, answer.visits.size)
    }

    @Test
    fun `増えた移動と消えた移動を、新しい順に出す`() {
        val date = LocalDate.of(2026, 12, 20)
        val changes = AnswerCheck.changes(date, listOf(visit(0, 100), trip(100, 120), visit(120, 900)), listOf(visit(0, 500), trip(500, 520), visit(520, 900)))
        assertEquals(listOf(m(500) to true, m(100) to false), changes.map { it.trip.start to it.added })
    }
}
