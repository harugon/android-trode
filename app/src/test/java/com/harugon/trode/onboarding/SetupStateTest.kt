package com.harugon.trode.onboarding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupStateTest {

    @Test
    fun `済んだ手順は飛ばして次の手順へ進む`() {
        val state = SetupState(locationGranted = true, activityGranted = true, notificationsGranted = true)
        assertEquals(SetupStep.BACKGROUND, state.next(SetupStep.WELCOME))
    }

    @Test
    fun `Galaxy 以外では端末ごとの設定を案内しない`() {
        assertFalse(SetupStep.MAKER in SetupState(isSamsung = false).steps)
        assertEquals(SetupStep.MAKER, SetupState(isSamsung = true, ignoringBatteryOptimizations = true).next(SetupStep.BATTERY))
    }

    @Test
    fun `端末ごとの設定は「設定した」と答えたら済みになり、開き直したときは見直せる`() {
        assertFalse(SetupState(isSamsung = true).isDone(SetupStep.MAKER))
        val confirmed = SetupState(isSamsung = true, makerConfirmed = true, ignoringBatteryOptimizations = true)
        assertTrue(confirmed.isDone(SetupStep.MAKER))
        assertEquals(SetupStep.MAKER, confirmed.next(SetupStep.BATTERY))
        assertEquals(SetupStep.START, confirmed.next(SetupStep.MAKER))
    }

    @Test
    fun `バッテリーは最適化の対象外で、制限もないときに済み`() {
        assertFalse(SetupState(ignoringBatteryOptimizations = true, backgroundRestricted = true).isDone(SetupStep.BATTERY))
    }

    @Test
    fun `記録を始めたら最後の手順の後はない`() {
        assertNull(SetupState(recording = true).next(SetupStep.START))
    }

    @Test
    fun `施設データは勧めるものがあるときだけ、記録を始める前に案内する`() {
        assertFalse(SetupStep.REGION in SetupState().steps)
        val state = SetupState(regionSuggested = true, ignoringBatteryOptimizations = true)
        assertEquals(SetupStep.REGION, state.next(SetupStep.BACKGROUND))
        assertEquals(SetupStep.START, state.next(SetupStep.REGION))
        assertTrue(state.copy(regionAccepted = true).isDone(SetupStep.REGION))
    }
}
