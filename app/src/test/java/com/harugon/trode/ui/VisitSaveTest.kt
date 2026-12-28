package com.harugon.trode.ui

import com.harugon.trode.timeline.TimeRange
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisitSaveTest {
    private fun visit(start: Long, end: Long, place: Long?, ongoing: Boolean = false) =
        TimelineItem(kind = TimelineItem.Kind.VISIT, startTime = start, endTime = end, placeId = place, isOngoing = ongoing)

    private fun trip(start: Long, end: Long) = TimelineItem(kind = TimelineItem.Kind.TRIP, startTime = start, endTime = end)

    private val seen = listOf(visit(0, 100, 1), trip(100, 120), visit(120, 200, 2), trip(200, 230), visit(230, 300, 3))
    private val range = TimeRange(110, 200)

    private fun changed(index: Int, item: TimelineItem) = seen.toMutableList().also { it[index] = item }

    @Test
    fun `範囲に重なるか接する区間が同じなら、並び順や範囲の外の違いは問わない`() {
        assertTrue(sameWithin(range, seen, seen.reversed()))
        assertTrue("範囲の外の滞在", sameWithin(range, seen, changed(0, visit(0, 100, 9))))
        assertTrue("範囲の外の端", sameWithin(range, seen, changed(1, trip(90, 120))))
        assertTrue("範囲の外の端", sameWithin(range, seen, changed(3, trip(200, 220))))
    }

    @Test
    fun `範囲の中の境目・種類・場所・件数のどれかが変われば、違うとみなす`() {
        assertFalse("境目", sameWithin(range, seen, changed(1, trip(100, 115))))
        assertFalse("種類", sameWithin(range, seen, changed(1, visit(100, 120, null))))
        assertFalse("場所", sameWithin(range, seen, changed(2, visit(120, 200, 9))))
        assertFalse("接する移動がなくなった", sameWithin(range, seen, seen.filterIndexed { i, _ -> i != 3 }))
        assertFalse("分かれた", sameWithin(range, seen, seen.take(2) + visit(120, 160, 2) + visit(160, 200, 2) + seen.drop(3)))
    }

    @Test
    fun `初めての場所に後から付いた場所と、続いている滞在が伸びた分は、変わったとみなさない`() {
        val unknown = changed(2, visit(120, 200, null))
        assertTrue(sameWithin(range, unknown, seen))
        assertFalse("付いていた場所が外れた", sameWithin(range, seen, unknown))

        val now = listOf(trip(100, 120), visit(120, 200, 2, ongoing = true))
        val wide = TimeRange(110, 400)
        assertTrue(sameWithin(wide, now, listOf(now[0], visit(120, 260, 2, ongoing = true))))
        assertFalse("出発した", sameWithin(wide, now, listOf(now[0], visit(120, 260, 2))))
    }
}
