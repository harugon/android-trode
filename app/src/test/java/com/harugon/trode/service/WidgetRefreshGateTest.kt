package com.harugon.trode.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * ウィジェットを描き直すかの判定（位置が届くたびには描かない・状態と日付の変化では描く）
 */
class WidgetRefreshGateTest {

    private val today = LocalDate.of(2026, 10, 31)
    private val second = 1000L

    private fun key(status: RecordingStatus, day: LocalDate = today) = WidgetRefreshGate.Key(status, day)

    @Test
    fun `初めては描き、同じ状態・同じ日なら描かない`() {
        val gate = WidgetRefreshGate()
        assertTrue(gate.shouldRender(key(RecordingStatus.RECORDING), now = 0L))
        gate.rendered(key(RecordingStatus.RECORDING), 0L)

        assertFalse(gate.shouldRender(key(RecordingStatus.RECORDING), now = 10 * 60 * second))
    }

    @Test
    fun `状態か日付が変われば描く`() {
        val gate = WidgetRefreshGate()
        gate.rendered(key(RecordingStatus.RECORDING), 0L)

        assertTrue(gate.shouldRender(key(RecordingStatus.LOCATION_DELAYED), now = 5 * 60 * second))
        assertTrue(gate.shouldRender(key(RecordingStatus.RECORDING, today.plusDays(1)), now = 5 * 60 * second))
    }

    @Test
    fun `自動の確認では、前に描いてから1分は描かず、次の確認で描く`() {
        val gate = WidgetRefreshGate()
        gate.rendered(key(RecordingStatus.RECORDING), 0L)

        assertFalse(gate.shouldRender(key(RecordingStatus.LOCATION_OFF), now = 30 * second))
        assertTrue(gate.shouldRender(key(RecordingStatus.LOCATION_OFF), now = 60 * second))
    }

    @Test
    fun `記録の開始・停止など頼まれたときは、間隔にかかわらず描く`() {
        val gate = WidgetRefreshGate()
        gate.rendered(key(RecordingStatus.RECORDING), 0L)

        assertTrue(gate.shouldRender(key(RecordingStatus.RECORDING), now = second, force = true))
    }

    @Test
    fun `端末の時計が戻されたときは描く`() {
        val gate = WidgetRefreshGate()
        gate.rendered(key(RecordingStatus.RECORDING), 10 * 60 * second)

        assertTrue(gate.shouldRender(key(RecordingStatus.STOPPED), now = 0L))
    }
}
