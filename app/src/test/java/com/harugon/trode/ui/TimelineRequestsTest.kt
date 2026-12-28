package com.harugon.trode.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/**
 * ほかの画面からタイムラインを開く依頼
 */
class TimelineRequestsTest {

    private val target = TimelineTarget(
        LocalDate.of(2026, 10, 3),
        TimelineFocus(TimelineItem.Kind.VISIT, 1_000L, 2_000L, placeId = 1)
    )

    @Test
    fun `開くものは、文字列にしても元に戻る`() {
        listOf(target, TimelineTarget(target.date), TimelineTarget(target.date, scrollTime = 1_500L), target.copy(review = true)).forEach {
            assertEquals(it, TimelineTarget.decode(it.encode()))
        }
        assertNull(TimelineTarget.decode("読めない"))
        assertNull(TimelineTarget.decode(null))
    }

    @Test
    fun `同じ日・同じ区間を続けて開いても、別の依頼として届く`() {
        val requests = TimelineRequests()
        requests.open(target)
        val first = requests.requested.value!!
        requests.consume(first)
        requests.open(target)
        val second = requests.requested.value!!
        assertEquals(first.target, second.target)
        assertNotEquals(first, second)
    }

    @Test
    fun `受け取る間に新しい依頼が来ていたら、受け取った依頼を消しても新しい依頼は残る`() {
        val requests = TimelineRequests()
        requests.open(target)
        val handled = requests.requested.value!!
        requests.open(target.copy(focus = null))
        requests.consume(handled)
        assertEquals(null, requests.requested.value?.target?.focus)
        assertEquals(target.date, requests.requested.value?.target?.date)

        requests.consume(requests.requested.value!!)
        assertNull(requests.requested.value)
    }
}
