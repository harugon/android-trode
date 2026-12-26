package com.harugon.trode.timeline

import com.harugon.trode.data.local.StepSampleEntity
import com.harugon.trode.diagnostics.StepCounts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 判定に使う歩数（StepEvidence）のテスト
 *
 * 歩数を数えていたと確かめられる時間帯でだけ歩数を返し、数えていないかもしれない時間帯では
 * 歩数 0 を「歩いていない」と取り違えないことを確かめる。
 */
class StepEvidenceTest {

    private val second = 1000L
    private val minute = 60 * second

    /** 端末の起動時刻（time - elapsedMs） */
    private val bootAt = 1_700_000_000_000L
    private val t0 = bootAt + 60 * minute

    private fun sample(time: Long, steps: Long, session: Long = 1, boot: Long = bootAt) =
        StepSampleEntity(time = time, elapsedMs = time - boot, receivedAt = time, steps = steps, sessionId = session)

    @Test
    fun `前後に同じ登録の値があり、歩数が増えていなければ0歩`() {
        val evidence = StepEvidence(listOf(sample(t0, 1000), sample(t0 + 30 * minute, 1000)), recordedBefore = true)

        assertEquals(0.0, evidence.countedSteps(t0 + 10 * minute, t0 + 13 * minute)!!, 0.001)
    }

    /** [start] から [durationMs] の間、1秒に [stepsPerSecond] 歩で歩いたときに残る値（10秒ごとに保存する） */
    private fun walk(start: Long, durationMs: Long, fromSteps: Long, stepsPerSecond: Double = 100.0 / 60): List<StepSampleEntity> =
        (0..durationMs step 10 * second).map { offset ->
            sample(start + offset, fromSteps + (offset / 1000.0 * stepsPerSecond).toLong())
        }

    @Test
    fun `時間帯の中で歩いた歩数を数える`() {
        val evidence = StepEvidence(
            listOf(sample(t0, 1000)) + walk(t0 + 10 * minute, 3 * minute, 1000) + sample(t0 + 30 * minute, 1300),
            recordedBefore = true
        )

        assertEquals(300.0, evidence.countedSteps(t0 + 10 * minute, t0 + 13 * minute)!!, 0.001)
    }

    @Test
    fun `途中の値が残っていない間に大きく増えたなら分からない`() {
        // 10:05〜10:08 に200歩歩いたが保存に失敗し、10:20 に1歩歩いた値だけが残った
        val evidence = StepEvidence(
            listOf(sample(t0, 1000), sample(t0 + 20 * minute, 1201), sample(t0 + 40 * minute, 1201)),
            recordedBefore = true
        )

        assertNull(evidence.countedSteps(t0 + 5 * minute, t0 + 8 * minute))
        // 残っていない間のあとは、残った値どうしではさめるので数えられる
        assertEquals(0.0, evidence.countedSteps(t0 + 25 * minute, t0 + 30 * minute)!!, 0.001)
    }

    @Test
    fun `長く歩かず歩き出しの数歩だけ増えたなら_歩いていないと数える`() {
        // 30分歩かず、歩き出しの最初の通知で数歩まとめて増えた
        val evidence = StepEvidence(
            listOf(sample(t0, 1000), sample(t0 + 30 * minute, 1000 + StepCounts.BURST_STEPS)),
            recordedBefore = true
        )

        assertEquals(0.0, evidence.countedSteps(t0 + 10 * minute, t0 + 13 * minute)!!, 0.001)
    }

    @Test
    fun `途中の値が残っていないとみなす間の境目`() {
        val gap = StepEvidence.MAX_WALKING_SAVE_GAP_MS
        val many = 1000 + StepCounts.BURST_STEPS + 1
        // 間が短ければ、大きく増えても途中の値が残っている（歩いている間の保存の間隔）
        assertFalse(StepEvidence.isMissingBetween(sample(t0, 1000), sample(t0 + gap, many)))
        assertTrue(StepEvidence.isMissingBetween(sample(t0, 1000), sample(t0 + gap + 1, many)))
        // 歩き出しにまとめて数える歩数までは、長い間でも歩いていない
        assertFalse(StepEvidence.isMissingBetween(sample(t0, 1000), sample(t0 + 10 * gap, 1000 + StepCounts.BURST_STEPS)))
        // 登録が違えば、いつ歩いたか分からない歩数として別に扱う（StepCounts.uncounted）
        assertFalse(StepEvidence.isMissingBetween(sample(t0, 1000), sample(t0 + 10 * gap, many, session = 2)))
    }

    @Test
    fun `時間帯のあとにまだ値がなければ分からない`() {
        val evidence = StepEvidence(listOf(sample(t0, 1000)), recordedBefore = true)

        assertNull(evidence.countedSteps(t0 + 10 * minute, t0 + 13 * minute))
    }

    @Test
    fun `最初の値より前は分からない`() {
        val evidence = StepEvidence(listOf(sample(t0, 1000), sample(t0 + 30 * minute, 1000)), recordedBefore = false)

        assertNull(evidence.countedSteps(t0 - 10 * minute, t0 + 3 * minute))
    }

    @Test
    fun `登録をやめていた間は分からない`() {
        val evidence = StepEvidence(
            listOf(sample(t0, 1000), sample(t0 + 5 * minute, 1000, session = -1), sample(t0 + 30 * minute, 1000, session = 2)),
            recordedBefore = true
        )

        assertNull(evidence.countedSteps(t0 + 10 * minute, t0 + 13 * minute))
    }

    @Test
    fun `端末を再起動していれば分からない`() {
        val reboot = t0 + 20 * minute
        val evidence = StepEvidence(
            listOf(sample(t0, 1000), sample(t0 + 30 * minute, 0, boot = reboot)),
            recordedBefore = true
        )

        assertNull(evidence.countedSteps(t0 + 10 * minute, t0 + 13 * minute))
    }

    @Test
    fun `記録を消した境目をまたぐなら分からない`() {
        val evidence = StepEvidence(
            listOf(sample(t0, 1000), StepSampleEntity.breakAt(t0 + 11 * minute, t0), sample(t0 + 30 * minute, 1000)),
            recordedBefore = true
        )

        assertNull(evidence.countedSteps(t0 + 10 * minute, t0 + 13 * minute))
    }

    @Test
    fun `値が1つもなければ使わない`() {
        assertNull(StepEvidence.of(emptyList(), recordedBefore = false))
        assertNotNull(StepEvidence.of(listOf(sample(t0, 1000)), recordedBefore = false))
    }

    @Test
    fun `後ろが登録をやめた印だけなら分からない`() {
        // 解除の前に溜まった歩数を届けてもらえなかったときも、印は最後に受け取った歩数で残る
        val evidence = StepEvidence(
            listOf(sample(t0, 1000), sample(t0 + 10 * minute, 1000), sample(t0 + 13 * minute, 1000, session = -1)),
            recordedBefore = true
        )

        assertNull(evidence.countedSteps(t0 + 10 * minute, t0 + 12 * minute))
    }

    @Test
    fun `同じ起動なのに累積値が減った時間帯は分からない`() {
        val evidence = StepEvidence(
            listOf(sample(t0, 5000), sample(t0 + 2 * minute, 5100), sample(t0 + 4 * minute, 100), sample(t0 + 30 * minute, 100)),
            recordedBefore = true
        )

        assertNull(evidence.countedSteps(t0 + 2 * minute, t0 + 5 * minute))
        // 減ったあとの時間帯は、減ったあとの値どうしではさめるので数えられる
        assertEquals(0.0, evidence.countedSteps(t0 + 10 * minute, t0 + 13 * minute)!!, 0.001)
    }
    /** すべての値をなめる素朴な実装。二分探索で引く実装と答えが同じことを確かめる */
    private fun referenceCountedSteps(samples: List<StepSampleEntity>, recordedBefore: Boolean, start: Long, end: Long): Double? {
        if (end <= start) return null
        val sorted = samples.sortedWith(compareBy({ it.time }, { it.sampleId }))
        val intervals = StepCounts.intervals(sorted)
        val uncounted = StepCounts.uncounted(sorted, recordedBefore) +
            sorted.zipWithNext().filter { (a, b) -> StepEvidence.isMissingBetween(a, b) }.map { (a, b) -> com.harugon.trode.diagnostics.UncountedSpan(a.time, b.time) }
        val before = sorted.lastOrNull { !it.isBreak && it.time <= start } ?: return null
        val after = sorted.firstOrNull { !it.isBreak && it.time >= end } ?: return null
        if (before.isSessionEnd || after.isSessionEnd) return null
        if (after.sessionId != before.sessionId || !StepCounts.sameBoot(before, after)) return null
        if (sorted.any { it.isBreak && it.time in before.time..after.time }) return null
        if (uncounted.any { it.start < end && it.end > start }) return null
        return StepCounts.counted(intervals, start, end)
    }

    @Test
    fun `二分探索で引いても_すべての値をなめたときと同じ答えになる`() {
        val random = kotlin.random.Random(7)
        var answered = 0
        repeat(200) { round ->
            // 歩く・止まる・登録をやめる・登録し直す・再起動・記録を消した境目・保存の抜けを混ぜた値の並び
            val samples = mutableListOf<StepSampleEntity>()
            var time = t0
            var steps = 1000L
            var session = 1L
            var boot = bootAt
            var id = 1L
            repeat(random.nextInt(5, 80)) {
                time += if (random.nextInt(8) == 0) random.nextLong(1, 15 * minute) else random.nextLong(1, minute)
                when (random.nextInt(60)) {
                    0 -> samples += StepSampleEntity(sampleId = id++, time = time, elapsedMs = time - boot, receivedAt = time, steps = 0, sessionId = StepSampleEntity.BREAK_SESSION)
                    1 -> samples += StepSampleEntity(sampleId = id++, time = time, elapsedMs = time - boot, receivedAt = time, steps = steps, sessionId = -session)
                    2 -> session++
                    3 -> { boot = time - random.nextLong(1, minute); steps = random.nextLong(0, 50) }
                    else -> steps += if (random.nextBoolean()) 0 else random.nextLong(1, 60)
                }
                if (random.nextInt(6) != 0) {
                    samples += StepSampleEntity(sampleId = id++, time = time, elapsedMs = time - boot, receivedAt = time, steps = steps, sessionId = session)
                }
                // 同じ時刻の値も混ぜる
                if (random.nextInt(10) == 0) {
                    samples += StepSampleEntity(sampleId = id++, time = time, elapsedMs = time - boot, receivedAt = time, steps = steps + 1, sessionId = session)
                }
            }
            val recordedBefore = random.nextBoolean()
            val shuffled = samples.shuffled(random)
            val evidence = StepEvidence(shuffled, recordedBefore)
            repeat(100) {
                val start = t0 - 10 * minute + random.nextLong(0, time - t0 + 20 * minute)
                val end = start + random.nextLong(-minute, 30 * minute)
                val expected = referenceCountedSteps(shuffled, recordedBefore, start, end)
                assertEquals("round $round $start..$end", expected, evidence.countedSteps(start, end))
                if (expected != null && expected > 0) answered++
            }
            // 値の時刻ちょうどの境目も確かめる
            for (a in samples) for (b in samples.take(10)) {
                assertEquals("round $round edge", referenceCountedSteps(shuffled, recordedBefore, a.time, b.time), evidence.countedSteps(a.time, b.time))
            }
        }
        // 歩数を数えていたと確かめられる（0 歩でない）答えも十分に比べている
        assertTrue("answered $answered", answered >= 500)
    }
}
