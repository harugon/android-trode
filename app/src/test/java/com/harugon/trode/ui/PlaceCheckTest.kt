package com.harugon.trode.ui

import com.harugon.trode.data.local.ConfirmationEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** 滞在の詳細に出す「正しい」「正しくない」の状態 */
class PlaceCheckTest {
    private val hour = 60 * 60_000L
    private val item = TimelineItem(TimelineItem.Kind.VISIT, 0, hour, placeId = 1)

    private fun check(target: String, placeId: Long = 1) = runBlocking {
        val mark = ConfirmationEntity(confirmationId = 9, target = target, localDate = 0, startTime = 0, endTime = hour, placeId = placeId, createdAt = 0)
        PlaceCheck.of(item, listOf(mark), named = false, reasons = emptyList()) { "場所$it" }
    }

    @Test
    fun `正しいと答えた印だけを、確かめたものとする`() {
        assertEquals(
            listOf(true, true, false, false),
            listOf(ConfirmationEntity.VISIT, ConfirmationEntity.DAY_VISIT, ConfirmationEntity.SKIP_VISIT, ConfirmationEntity.VISIT_NOT).map { check(it).confirmed }
        )
        assertEquals("ほかの場所への答え", false, check(ConfirmationEntity.VISIT, placeId = 2).confirmed)
        assertEquals(listOf(PlaceCheck.Denied("場所2", listOf(9L))), check(ConfirmationEntity.VISIT_NOT, placeId = 2).denied)
    }
}
