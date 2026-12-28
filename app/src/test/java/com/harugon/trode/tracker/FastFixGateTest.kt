package com.harugon.trode.tracker

import android.os.BatteryManager
import android.os.PowerManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 車の移動を1秒ごとに測る条件 */
class FastFixGateTest {
    private val usb = BatteryManager.BATTERY_PLUGGED_USB
    private val hold = TrackingConfig.FAST_FIX_HOLD_MS
    private val cool = TrackingConfig.FAST_FIX_COOL_MS
    private val gate = FastFixGate()

    private fun at(ms: Long, plugged: Int = usb, thermal: Int = PowerManager.THERMAL_STATUS_NONE, linked: Boolean = true) =
        gate.update(linked, plugged, thermal, ms)

    @Test
    fun `Android Auto と有線の給電が、しばらく続いてから始める`() {
        val first = at(1_000)
        assertFalse(first.enabled)
        assertEquals(hold, first.recheckAfterMs)
        assertFalse(at(1_000 + hold - 1).enabled)
        assertTrue(at(1_000 + hold).enabled)
        // AC と見える車の端子も同じ
        assertTrue(at(1_000 + hold, plugged = BatteryManager.BATTERY_PLUGGED_AC).enabled)
    }

    @Test
    fun `給電がない・ワイヤレス充電・Android Auto につながっていないときは始めない`() {
        for (ms in listOf(0L, hold, hold * 10)) {
            assertEquals("給電なし", at(ms, plugged = 0).reason)
            assertEquals("有線の給電ではない", at(ms, plugged = BatteryManager.BATTERY_PLUGGED_WIRELESS).reason)
            assertEquals("Android Auto につながっていない", at(ms, linked = false).reason)
        }
    }

    @Test
    fun `ケーブルを抜いたらすぐやめ、挿し直しても待ち直す`() {
        at(0)
        assertTrue(at(hold).enabled)
        assertFalse(at(hold + 1, plugged = 0).enabled)
        assertFalse(at(hold + 2).enabled)
        assertFalse(at(hold + 1 + hold).enabled)
        assertTrue(at(hold + 2 + hold).enabled)
    }

    @Test
    fun `端末が熱くなったらすぐやめ、熱が下がって5分たつまで戻さない`() {
        at(0)
        assertTrue("少し温かいだけなら続ける", at(hold, thermal = PowerManager.THERMAL_STATUS_LIGHT).enabled)
        assertEquals("端末が熱い", at(hold + 1, thermal = PowerManager.THERMAL_STATUS_MODERATE).reason)
        val cooling = at(hold + 60_000, thermal = PowerManager.THERMAL_STATUS_LIGHT)
        assertFalse(cooling.enabled)
        assertFalse(at(hold + cool).enabled)
        assertTrue(at(hold + 1 + cool).enabled)
        // つなぎ直しても、熱くなったことは忘れない
        at(hold + 2 + cool, thermal = PowerManager.THERMAL_STATUS_SEVERE)
        at(hold + 3 + cool, linked = false)
        at(hold + 4 + cool)
        assertFalse(at(hold + 4 + cool + hold).enabled)
    }
}
