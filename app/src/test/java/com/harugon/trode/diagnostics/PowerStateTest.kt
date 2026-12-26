package com.harugon.trode.diagnostics

import android.app.usage.UsageStatsManager
import android.os.PowerManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerStateTest {

    @Test
    fun `残した形から読み戻せる`() {
        val state = PowerState(
            standbyBucket = UsageStatsManager.STANDBY_BUCKET_RARE,
            powerSave = true,
            locationPowerSaveMode = PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF
        )
        assertEquals(state, PowerState.decode(state.encode()))
    }

    @Test
    fun `制限の段階が読めなかった状態も読み戻せる`() {
        val state = PowerState(standbyBucket = null, powerSave = false, locationPowerSaveMode = PowerManager.LOCATION_MODE_NO_CHANGE)
        assertEquals(state, PowerState.decode(state.encode()))
    }

    @Test
    fun `読めない形は null`() {
        assertNull(PowerState.decode(null))
        assertNull(PowerState.decode("壊れた値"))
    }

    @Test
    fun `ふだんの状態は問題にしない`() {
        val state = PowerState(UsageStatsManager.STANDBY_BUCKET_ACTIVE, powerSave = false, PowerManager.LOCATION_MODE_NO_CHANGE)
        assertTrue(state.problems.isEmpty())
    }

    @Test
    fun `省電力モードでも位置情報の扱いを変えなければ問題にしない`() {
        val state = PowerState(UsageStatsManager.STANDBY_BUCKET_ACTIVE, powerSave = true, PowerManager.LOCATION_MODE_NO_CHANGE)
        assertTrue(state.problems.isEmpty())
    }

    @Test
    fun `省電力モードでGPSを止める設定は問題にする`() {
        val state = PowerState(
            UsageStatsManager.STANDBY_BUCKET_ACTIVE, powerSave = true, PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF
        )
        assertEquals(listOf("省電力モードで、画面が消えている間はGPSを止める"), state.problems)
    }

    @Test
    fun `まれに使う・制限の段階は問題にする`() {
        listOf(UsageStatsManager.STANDBY_BUCKET_RARE, UsageStatsManager.STANDBY_BUCKET_RESTRICTED).forEach { bucket ->
            val state = PowerState(bucket, powerSave = false, PowerManager.LOCATION_MODE_NO_CHANGE)
            assertEquals(1, state.problems.size)
            assertTrue(state.problems.single().startsWith("システムがアプリを制限"))
        }
        listOf(UsageStatsManager.STANDBY_BUCKET_WORKING_SET, UsageStatsManager.STANDBY_BUCKET_FREQUENT).forEach { bucket ->
            assertTrue(PowerState(bucket, powerSave = false, PowerManager.LOCATION_MODE_NO_CHANGE).problems.isEmpty())
        }
    }
}
