package com.harugon.trode.timeline

import com.harugon.trode.data.local.EditHistoryEntity
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 移動手段の編集の記録: 乗り物の手直しを足す前に残した記録も、同じように取り消せる
 */
class EditPayloadCompatTest {

    @Test
    fun `乗り物の項目がない古い記録は、移動手段だけを直した編集として読む`() {
        val old = EditHistoryEntity(
            kind = "CORRECT_MODE", summary = "", createdAt = 0,
            payload = """{"type":"correct_mode","range":{"start":1,"end":2},"before":[],"addedId":5}"""
        )

        assertEquals(
            EditPayload.CorrectMode(TimeRange(1, 2), emptyList(), 5, modeChanged = true, kindChanged = false),
            EditHistory.decode(old)
        )
    }

    @Test
    fun `乗り物の手直しを含む編集は、もとの ID ごと読み書きできる`() {
        val payload = EditPayload.CorrectMode(
            TimeRange(1, 2), emptyList(), null, modeChanged = false, kindChanged = true,
            kindBefore = listOf(VehicleKindCorrectionData(7, 1, 2, "TRAIN", 3)), kindAddedId = 8
        )

        val entity = EditHistoryEntity(kind = "CORRECT_MODE", summary = "", createdAt = 0, payload = EditHistory.encode(payload))
        assertEquals(payload, EditHistory.decode(entity))
    }
}
