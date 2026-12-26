package com.harugon.trode.tracker

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * センサーの登録をやめるまでの間の状態（SensorStopGate）のテスト
 *
 * 記録を止めたあと、溜まった値が届き終わるのを待つ間に届いた値のうち、止める前に測ったものだけを使うことを確かめる。
 */
class SensorStopGateTest {

    private val second = 1000L

    @Test
    fun `記録している間は、どの値も使う`() {
        val gate = SensorStopGate()

        assertTrue(gate.accepts(10 * second))
        assertFalse(gate.stopping)
    }

    @Test
    fun `止めたあとに届いた値は、止める前に測ったものだけを使う`() {
        val gate = SensorStopGate()

        gate.requestStop(100 * second)

        assertTrue(gate.stopping)
        // 端末に溜まっていて、止めたあとに届いた値
        assertTrue(gate.accepts(95 * second))
        // 止めたあとに測った値
        assertFalse(gate.accepts(100 * second))
        assertFalse(gate.accepts(105 * second))
    }

    @Test
    fun `止めてからまた記録したら、止めていた間に測った値だけを使わない`() {
        val gate = SensorStopGate()
        gate.requestStop(100 * second)

        assertTrue(gate.resume(103 * second))

        assertFalse(gate.stopping)
        assertTrue(gate.accepts(99 * second))
        assertFalse(gate.accepts(101 * second))
        assertTrue(gate.accepts(103 * second))
    }

    @Test
    fun `止めていなければ、続けたことにしない`() {
        assertFalse(SensorStopGate().resume(100 * second))
    }

    @Test
    fun `新しく登録したら、前の登録の止めた時刻は使わない`() {
        val gate = SensorStopGate()
        gate.requestStop(100 * second)
        gate.resume(103 * second)

        gate.reset()

        assertTrue(gate.accepts(101 * second))
        assertFalse(gate.stopping)
    }

    @Test
    fun `頼んだ flush が届き終わったら、登録をやめてよい`() {
        val gate = SensorStopGate()
        gate.requestStop(100 * second)
        gate.flushRequested()

        assertTrue(gate.flushCompleted())
    }

    @Test
    fun `止める・また記録・止める と続いたら、2回目の flush が届き終わるまで登録をやめない`() {
        val gate = SensorStopGate()
        gate.requestStop(100 * second)
        gate.flushRequested()
        gate.resume(101 * second)
        gate.requestStop(102 * second)
        gate.flushRequested()

        // 最初の flush の届き終わり（2回目の分ではない）
        assertFalse(gate.flushCompleted())
        assertTrue(gate.stopping)
        // 2回目の flush の届き終わり
        assertTrue(gate.flushCompleted())
    }

    @Test
    fun `また記録している間に届いた最初の flush の知らせでは、登録をやめない`() {
        val gate = SensorStopGate()
        gate.requestStop(100 * second)
        gate.flushRequested()
        gate.resume(101 * second)

        assertFalse(gate.flushCompleted())
        // そのあと止めて頼んだ flush の分を待つ
        gate.requestStop(110 * second)
        gate.flushRequested()
        assertTrue(gate.flushCompleted())
    }

    @Test
    fun `頼んでいない届き終わりの知らせでは、登録をやめない`() {
        val gate = SensorStopGate()
        gate.requestStop(100 * second)

        // flush を頼めずにすぐやめる・時間切れでやめたあとの知らせなど
        assertFalse(gate.flushCompleted())
    }

    @Test
    fun `新しく登録したら、前の登録で待っていた flush の数は数えない`() {
        val gate = SensorStopGate()
        gate.requestStop(100 * second)
        gate.flushRequested()
        gate.flushRequested()
        // 時間切れで登録をやめ、新しく登録した
        gate.reset()

        gate.requestStop(200 * second)
        gate.flushRequested()
        assertTrue(gate.flushCompleted())
    }
}
