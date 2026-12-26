package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.StepSampleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 移動の詳細に出す歩数（TripSteps）のテスト
 *
 * 歩いた移動には歩数を出し、乗り物の移動・歩数を記録していなかった移動には出さないこと、
 * 移動の途中で歩数を数えていない時間（登録し直した・記録をやめた・再起動した）があれば、そう添えることを確かめる。
 */
class TripStepsTest {

    private val second = 1000L
    private val minute = 60 * second

    /** 端末の起動時刻（time - elapsedMs） */
    private val bootAt = 1_700_000_000_000L
    private val t0 = bootAt + 60 * minute

    private fun sample(time: Long, steps: Long, session: Long = 1, boot: Long = bootAt) =
        StepSampleEntity(time = time, elapsedMs = time - boot, receivedAt = time, steps = steps, sessionId = session)

    /** [session] の登録を [time] にやめた印（歩数は最後の値） */
    private fun end(time: Long, steps: Long, session: Long = 1) =
        StepSampleEntity.sessionEnd(session, time = time, elapsedMs = time - bootAt, steps = steps, now = time)

    /** [start] から [minutes] 分、1分に100歩で歩いた値（10秒ごとに保存） */
    private fun walk(start: Long, minutes: Int, fromSteps: Long, session: Long = 1, boot: Long = bootAt): List<StepSampleEntity> =
        (0..minutes * 6).map { i -> sample(start + i * 10 * second, fromSteps + i * 100L / 6, session, boot) }

    /** 画面と同じく、値から歩数の区間と数えていない時間帯を求める（StepIntervalRepository） */
    private fun daySteps(samples: List<StepSampleEntity>, recordedBefore: Boolean = true) =
        DaySteps(StepCounts.intervals(samples), StepCounts.uncounted(samples, recordedBefore))

    @Test
    fun `歩いた移動には、その間の歩数を出す`() {
        // 10分歩いた（1000歩）。前後は静止
        val steps = daySteps(listOf(sample(t0 - 30 * minute, 500)) + walk(t0, 10, 500))

        val count = TripSteps.of(steps, t0, t0 + 10 * minute)!!

        assertEquals(1000L, count.steps)
        assertFalse(count.partial)
    }

    @Test
    fun `移動の時間帯と重なる分だけを数える`() {
        val steps = daySteps(walk(t0, 10, 0))

        // 歩いた10分のうち、後半の5分だけが移動
        assertEquals(500L, TripSteps.of(steps, t0 + 5 * minute, t0 + 10 * minute)!!.steps)
    }

    @Test
    fun `1歩も数えていない移動には出さない`() {
        // 乗り物で30分移動した（センサーは登録したまま、歩数は増えない）
        val steps = daySteps(listOf(sample(t0, 500), sample(t0 + 40 * minute, 530)))

        assertNull(TripSteps.of(steps, t0 + 5 * minute, t0 + 35 * minute))
    }

    @Test
    fun `歩数を記録していなかった移動には出さない`() {
        assertNull(TripSteps.of(DaySteps.NONE, t0, t0 + 10 * minute))
    }

    @Test
    fun `長さのない移動には出さない`() {
        val steps = daySteps(walk(t0, 10, 0))

        assertNull(TripSteps.of(steps, t0 + 5 * minute, t0 + 5 * minute))
    }

    @Test
    fun `途中でセンサーを登録し直したら、その間の歩数が入っていないと添える`() {
        // 5分歩いたところでアプリが再起動し、1分後に登録し直して、さらに4分歩いた
        val steps = daySteps(walk(t0, 5, 0, session = 1) + walk(t0 + 6 * minute, 4, 600, session = 2))

        val count = TripSteps.of(steps, t0, t0 + 10 * minute)!!

        // 登録していなかった1分の100歩は、いつ歩いたか分からないので数えない
        assertEquals(900L, count.steps)
        assertTrue(count.partial)
    }

    @Test
    fun `移動の途中で歩数の記録をやめたら、そのあとの値がなくても途切れたと添える`() {
        // 5分歩いたところで歩数の記録をオフにし、位置の記録だけ続けてさらに10分歩いた
        val steps = daySteps(walk(t0, 5, 0) + end(t0 + 5 * minute, 500))

        val count = TripSteps.of(steps, t0, t0 + 15 * minute)!!

        assertEquals(500L, count.steps)
        assertTrue(count.partial)
    }

    @Test
    fun `記録をやめていた間に歩数が増えていなければ、途切れたとは添えない`() {
        // 立ち止まっている間に記録をオフにして、オンに戻してからまた歩いた
        val steps = daySteps(walk(t0, 5, 0) + end(t0 + 6 * minute, 500) + walk(t0 + 8 * minute, 3, 500, session = 2))

        val count = TripSteps.of(steps, t0, t0 + 11 * minute)!!

        assertEquals(800L, count.steps)
        assertFalse(count.partial)
    }

    @Test
    fun `移動の途中で端末を再起動したら、途切れたと添える`() {
        // 5分歩いたところで再起動し、起動し直してからさらに4分歩いた（歩数は0から数え直す）
        val rebootAt = t0 + 6 * minute
        val steps = daySteps(walk(t0, 5, 3000) + walk(t0 + 7 * minute, 4, 20, session = 2, boot = rebootAt))

        val count = TripSteps.of(steps, t0, t0 + 11 * minute)!!

        assertEquals(900L, count.steps)
        assertTrue(count.partial)
    }

    @Test
    fun `歩き終えたあとに記録が途切れても、移動の終わりの少しだけなら途切れたとは添えない`() {
        // 10分歩いて着いた（到着の判定は最後の値の40秒後）。2時間後にアプリが終了され、翌朝に登録し直した
        val steps = daySteps(walk(t0, 10, 0) + sample(t0 + 14 * 60 * minute, 1200, session = 2))

        val count = TripSteps.of(steps, t0, t0 + 10 * minute + 40 * second)!!

        assertEquals(1000L, count.steps)
        assertFalse(count.partial)
    }

    @Test
    fun `歩き終えたあとに再起動しても、移動の終わりの少しだけなら途切れたとは添えない`() {
        val rebootAt = t0 + 3 * 60 * minute
        val steps = daySteps(walk(t0, 10, 0) + sample(rebootAt + 10 * minute, 30, session = 2, boot = rebootAt))

        assertFalse(TripSteps.of(steps, t0, t0 + 10 * minute + 40 * second)!!.partial)
    }

    @Test
    fun `移動の途中から歩数の記録を始めたら、途切れたと添える`() {
        // 歩き始めて5分後に歩数の記録を初めてオンにした（それより前の値はない）
        val samples = walk(t0 + 5 * minute, 5, 8000)

        val count = TripSteps.of(daySteps(samples, recordedBefore = false), t0, t0 + 10 * minute)!!
        assertEquals(500L, count.steps)
        assertTrue(count.partial)

        // 記録を始めてからの移動は途切れていない
        assertFalse(TripSteps.of(daySteps(samples, recordedBefore = false), t0 + 5 * minute, t0 + 10 * minute)!!.partial)
    }
}
