package com.harugon.trode.service.health

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationAccuracyPromptPolicyTest {

    private val day = 24 * 60 * 60 * 1000L
    private val now = 1_000 * day

    private fun shouldCheck(
        recordingEnabled: Boolean = true,
        locationPermitted: Boolean = true,
        locationEnabled: Boolean = true,
        lastDeclinedAt: Long = 0L
    ) = LocationAccuracyPromptPolicy.shouldCheck(recordingEnabled, locationPermitted, locationEnabled, lastDeclinedAt, now)

    @Test
    fun `記録中で断られていなければ確かめる`() {
        assertTrue(shouldCheck())
    }

    @Test
    fun `記録していないときは確かめない`() {
        assertFalse(shouldCheck(recordingEnabled = false))
    }

    @Test
    fun `権限がない・位置情報がオフのときは、記録を止める設定の警告に任せて確かめない`() {
        assertFalse(shouldCheck(locationPermitted = false))
        assertFalse(shouldCheck(locationEnabled = false))
    }

    @Test
    fun `断られてから1週間は確かめず、過ぎたらまた確かめる`() {
        assertFalse(shouldCheck(lastDeclinedAt = now - 6 * day))
        assertFalse(shouldCheck(lastDeclinedAt = now - LocationAccuracyPromptPolicy.REMIND_INTERVAL_MS + 1))
        assertTrue(shouldCheck(lastDeclinedAt = now - LocationAccuracyPromptPolicy.REMIND_INTERVAL_MS))
    }

    @Test
    fun `端末の時計が断った時刻より前に戻されたら確かめる`() {
        assertTrue(shouldCheck(lastDeclinedAt = now + day))
    }
}
