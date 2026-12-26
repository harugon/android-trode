package com.harugon.trode.tracker

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 歩数センサーの設定の初期値（オン）と、自分でオフにした設定を保つこと
 */
@RunWith(RobolectricTestRunner::class)
class StepSensorSettingsTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `一度も設定していなければ記録する`() {
        assertTrue(StepSensorSettings(context).enabled.value)
    }

    @Test
    fun `自分でオフにした設定は、作り直してもオフのまま`() {
        StepSensorSettings(context).setEnabled(false)

        assertFalse(StepSensorSettings(context).enabled.value)
    }

    @Test
    fun `オフにしてからオンに戻せる`() {
        val settings = StepSensorSettings(context)
        settings.setEnabled(false)
        settings.setEnabled(true)

        assertTrue(settings.enabled.value)
        assertTrue(StepSensorSettings(context).enabled.value)
    }
}
