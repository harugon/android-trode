package com.harugon.trode.tracker

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 歩数センサーを使えるかの判定のテスト（接続した機器のセンサーは使わない）
 */
class StepSensorAvailabilityTest {

    @Test
    fun `端末本体の歩数センサーがあり権限があれば使える`() {
        assertEquals(StepSensorAvailability.AVAILABLE, StepSensorAvailability.of(true, false, true))
    }

    @Test
    fun `歩数センサーがない端末では使わない`() {
        assertEquals(StepSensorAvailability.NO_SENSOR, StepSensorAvailability.of(false, false, true))
    }

    @Test
    fun `後から接続した機器のセンサーは、権限があっても使わない`() {
        assertEquals(StepSensorAvailability.EXTERNAL_SENSOR, StepSensorAvailability.of(true, true, true))
    }

    @Test
    fun `身体活動の権限がなければ使わない`() {
        assertEquals(StepSensorAvailability.NO_PERMISSION, StepSensorAvailability.of(true, false, false))
    }
}
