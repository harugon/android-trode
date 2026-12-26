package com.harugon.trode.tracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 歩数センサーの通知の間引き（StepSampleThrottle）のテスト
 *
 * 間引いても、歩き出しと歩き終わりの値が残ることを確かめる。
 */
class StepSampleThrottleTest {

    private val t0 = 1_700_000_000_000L

    private fun reading(offsetMs: Long, steps: Long) =
        StepReading(time = t0 + offsetMs, elapsedMs = 1_000_000 + offsetMs, receivedAt = t0 + offsetMs, steps = steps)

    @Test
    fun `登録して最初の値は必ず残す`() {
        val throttle = StepSampleThrottle()

        assertEquals(listOf(reading(0, 500)), throttle.offer(reading(0, 500)))
    }

    @Test
    fun `最後に受け取った値は、保存を見送った値も含めて返す（登録をやめた印の歩数に使う）`() {
        val throttle = StepSampleThrottle(minIntervalMs = 10_000, quietMs = 10_000)
        assertNull(throttle.latest)

        throttle.offer(reading(0, 500))
        throttle.offer(reading(2_000, 503))

        assertTrue(throttle.hasPending)
        assertEquals(503L, throttle.latest?.steps)
        throttle.flush()
        assertEquals(503L, throttle.latest?.steps)
    }

    @Test
    fun `歩いている間は間隔ごとに間引いて残す`() {
        val throttle = StepSampleThrottle(minIntervalMs = 10_000, quietMs = 10_000)
        throttle.offer(reading(0, 500))

        // 0.5秒に1歩で 30秒歩く
        val saved = (1..60).flatMap { i -> throttle.offer(reading(i * 500L, 500L + i)) }

        assertEquals(listOf(520L, 540L, 560L), saved.map { it.steps })
        assertFalse(throttle.hasPending)
    }

    @Test
    fun `静かな時間をはさむと、歩き終わりと歩き出しの値を両方残す`() {
        val throttle = StepSampleThrottle(minIntervalMs = 10_000, quietMs = 10_000)
        throttle.offer(reading(0, 500))
        throttle.offer(reading(10_000, 520))
        // 歩き終わり（間引かれて保留になる）
        assertTrue(throttle.offer(reading(13_000, 526)).isEmpty())
        assertTrue(throttle.hasPending)

        // 5分後に歩き出した
        val saved = throttle.offer(reading(313_000, 527))

        assertEquals(listOf(526L, 527L), saved.map { it.steps })
        assertEquals(13_000L, saved[0].time - t0)
    }

    @Test
    fun `保留中の値は、次が来なくても flush で残せる`() {
        val throttle = StepSampleThrottle(minIntervalMs = 10_000, quietMs = 10_000)
        throttle.offer(reading(0, 500))
        throttle.offer(reading(2_000, 503))

        assertEquals(503L, throttle.flush()?.steps)
        assertNull("二度は返さない", throttle.flush())
    }

    @Test
    fun `値が変わらない通知は残さない`() {
        val throttle = StepSampleThrottle()
        throttle.offer(reading(0, 500))

        assertTrue(throttle.offer(reading(60_000, 500)).isEmpty())
        assertFalse(throttle.hasPending)
    }
}
