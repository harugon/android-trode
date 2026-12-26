package com.harugon.trode.tracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 気圧の値を平均し、残すものを選ぶ決まりを確かめる
 */
class PressureSampleThrottleTest {

    private val start = 1_700_000_000_000L

    /** [second] 秒目の通知（1秒ごと） */
    private fun reading(second: Int, hPa: Float) =
        PressureReading(time = start + second * 1000L, elapsedMs = second * 1000L, receivedAt = start + second * 1000L, hPa = hPa)

    /** [from] 秒目から [seconds] 秒分、同じ気圧を渡し、残ったものを返す */
    private fun PressureSampleThrottle.feed(from: Int, seconds: Int, hPa: Float): List<PressureAverage> =
        (from until from + seconds).flatMap { offer(reading(it, hPa)) }

    @Test
    fun `10秒分を平均し、最初の平均は残す`() {
        val throttle = PressureSampleThrottle()

        assertTrue(throttle.feed(0, 10, 1000f).isEmpty())
        val first = throttle.offer(reading(10, 1000f)).single()

        assertEquals(1000f, first.hPa, 1e-4f)
        assertEquals(10, first.sampleCount)
        assertEquals(4500L, first.elapsedMs)
        assertEquals(start + 4500L, first.time)
        // 平均した最初と最後の通知の時刻（記録の削除と重なるかを確かめる）
        assertEquals(start, first.firstTime)
        assertEquals(start + 9000L, first.lastTime)
    }

    @Test
    fun `変わらない間は残さず、5分ごとに1つ残す`() {
        val throttle = PressureSampleThrottle()

        val saved = throttle.feed(0, 10 * 60 + 11, 1000f)

        // 最初の平均（4.5秒目）と、そこから5分たった平均（304.5秒目）、さらに5分たった平均（604.5秒目）
        assertEquals(listOf(4500L, 304_500L, 604_500L), saved.map { it.elapsedMs })
    }

    @Test
    fun `0点05hPa 以上変わったら、変わる直前の平均と変わった平均を残す`() {
        val throttle = PressureSampleThrottle()
        throttle.feed(0, 60, 1000f)

        // 60秒目から 0.1hPa 下がる（エレベーターで 1m ほど上がった）
        val saved = throttle.feed(60, 11, 999.9f)

        assertEquals(listOf(54_500L, 64_500L), saved.map { it.elapsedMs })
        assertEquals(1000f, saved[0].hPa, 1e-4f)
        assertEquals(999.9f, saved[1].hPa, 1e-4f)
    }

    @Test
    fun `小さなばらつきでは残さない`() {
        val throttle = PressureSampleThrottle()

        val saved = (0..120).flatMap { throttle.offer(reading(it, if (it % 2 == 0) 1000.01f else 999.99f)) }

        assertEquals(1, saved.size)
    }

    @Test
    fun `登録をやめるときは、途中の平均を変わっていなくても残す`() {
        val throttle = PressureSampleThrottle()
        throttle.feed(0, 25, 1000f)

        val flushed = throttle.flush()

        // 14.5秒目の平均は変わらないので見送っていた。途中の 20〜24秒目の平均だけを残す
        assertEquals(listOf(22_000L), flushed.map { it.elapsedMs })
        assertEquals(5, flushed.single().sampleCount)
        assertTrue(throttle.flush().isEmpty())
    }

    @Test
    fun `登録をやめる直前の1回の通知だけでも残す`() {
        val throttle = PressureSampleThrottle()
        throttle.feed(0, 21, 1000f)

        // 20秒目の通知で 10〜19秒目の平均は閉じて見送られ、20秒目の通知だけが平均の途中にある
        val flushed = throttle.flush()

        assertEquals(listOf(20_000L), flushed.map { it.elapsedMs })
        assertEquals(1, flushed.single().sampleCount)
    }

    @Test
    fun `数でない値と 0 以下の値は捨てる`() {
        val throttle = PressureSampleThrottle()

        assertTrue(throttle.offer(reading(0, Float.NaN)).isEmpty())
        assertTrue(throttle.offer(reading(1, 0f)).isEmpty())
        assertTrue(throttle.flush().isEmpty())
    }
}
