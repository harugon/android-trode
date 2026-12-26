package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.StepSampleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 歩数センサーの累積値から歩数を求める処理（StepCounts）のテスト
 *
 * 再起動・センサーを登録していない間・異常な増え方・長い静止のあとの歩き出しで、
 * 歩数を誤った時刻に割り当てないことを確かめる。
 */
class StepCountsTest {

    private val second = 1000L
    private val minute = 60 * second

    /** 端末の起動時刻（time - elapsedMs） */
    private val bootAt = 1_700_000_000_000L

    private fun sample(time: Long, steps: Long, session: Long = 1, boot: Long = bootAt) =
        StepSampleEntity(time = time, elapsedMs = time - boot, receivedAt = time, steps = steps, sessionId = session)

    private val t0 = bootAt + 60 * minute

    @Test
    fun `歩いている間の差分は、2つのサンプルの間に歩いたものとして数える`() {
        val intervals = StepCounts.intervals(
            listOf(sample(t0, 1000), sample(t0 + 10 * second, 1018), sample(t0 + 20 * second, 1037))
        )

        assertEquals(2, intervals.size)
        assertTrue(intervals.all { it.kind == StepInterval.Kind.COUNTED })
        assertEquals(t0, intervals[0].start)
        assertEquals(t0 + 10 * second, intervals[0].end)
        assertEquals(37L, intervals.sumOf { it.steps })
    }

    @Test
    fun `長い静止のあとの歩き出しは、後のサンプルの直前に置き、静止の時間に混ぜない`() {
        // 1時間静止してから、最初の通知で 8歩増えた
        val intervals = StepCounts.intervals(listOf(sample(t0, 1000), sample(t0 + 60 * minute, 1008)))

        val interval = intervals.single()
        assertEquals(StepInterval.Kind.COUNTED, interval.kind)
        assertEquals(t0 + 60 * minute - 8 * second, interval.start)
        assertEquals(0.0, StepCounts.summarize(intervals, t0, t0 + 59 * minute).counted, 0.001)
        assertEquals(8.0, StepCounts.summarize(intervals, t0 + 59 * minute, t0 + 61 * minute).counted, 0.001)
    }

    @Test
    fun `センサーを登録していない間に増えた歩数は、いつ歩いたか分からないものとして割り当てない`() {
        // アプリの再起動・記録の停止で登録が変わった（同じ起動の中）
        val intervals = StepCounts.intervals(
            listOf(sample(t0, 1000, session = 1), sample(t0 + 3 * 60 * minute, 4000, session = 2))
        )

        val interval = intervals.single()
        assertEquals(StepInterval.Kind.UNATTRIBUTED, interval.kind)
        assertEquals(3000L, interval.steps)
        val summary = StepCounts.summarize(intervals, t0 + 60 * minute, t0 + 61 * minute)
        assertEquals("一瞬の歩行として数えない", 0.0, summary.counted, 0.001)
        assertEquals("途中の時間帯には出さない", 0L, summary.unattributed)
        assertEquals("差分の終わりが入る時間帯で1回だけ数える", 3000L, StepCounts.summarize(intervals, t0, t0 + 3 * 60 * minute).unattributed)
    }

    @Test
    fun `再起動をまたぐ差分は捨てる（値が巻き戻る・起動時刻が変わる）`() {
        val rebootAt = t0 + 2 * 60 * minute
        val intervals = StepCounts.intervals(
            listOf(
                sample(t0, 5000, session = 1),
                // 再起動後は 0 から数え直す
                sample(rebootAt + 5 * minute, 120, session = 2, boot = rebootAt),
                sample(rebootAt + 5 * minute + 10 * second, 135, session = 2, boot = rebootAt)
            )
        )

        assertEquals(1, intervals.size)
        assertEquals(15L, intervals.single().steps)
        assertEquals(StepInterval.Kind.COUNTED, intervals.single().kind)
    }

    @Test
    fun `再起動後に前の値より大きくなっていても、起動時刻が違えばつなげない`() {
        val rebootAt = t0 + 30 * minute
        val intervals = StepCounts.intervals(
            listOf(sample(t0, 100, session = 1), sample(rebootAt + 60 * minute, 5000, session = 2, boot = rebootAt))
        )

        assertTrue(intervals.isEmpty())
    }

    @Test
    fun `時間に対して多すぎる増え方は異常として数えない`() {
        val intervals = StepCounts.intervals(listOf(sample(t0, 1000), sample(t0 + 10 * second, 3000)))

        assertEquals(StepInterval.Kind.ANOMALOUS, intervals.single().kind)
        val summary = StepCounts.summarize(intervals, t0, t0 + minute)
        assertEquals(0.0, summary.counted, 0.001)
        assertEquals(1, summary.anomalies)
    }

    @Test
    fun `歩き始めにまとめて数える分は異常にしない`() {
        // 静止の直後、1秒で 12歩分がまとめて届いた
        val intervals = StepCounts.intervals(listOf(sample(t0, 1000), sample(t0 + second, 1012)))

        assertEquals(StepInterval.Kind.COUNTED, intervals.single().kind)
    }

    @Test
    fun `増えていない差分は区間にしない`() {
        val intervals = StepCounts.intervals(listOf(sample(t0, 1000), sample(t0 + 30 * minute, 1000)))

        assertTrue(intervals.isEmpty())
    }

    @Test
    fun `時間帯をまたぐ区間は重なる割合で按分する`() {
        val intervals = StepCounts.intervals(listOf(sample(t0, 1000), sample(t0 + 20 * second, 1040)))

        val head = StepCounts.summarize(intervals, t0, t0 + 5 * second)
        val rest = StepCounts.summarize(intervals, t0 + 5 * second, t0 + 20 * second)
        assertEquals(10.0, head.counted, 0.001)
        assertEquals(30.0, rest.counted, 0.001)
        assertEquals("15秒で30歩なら毎分120歩", 120.0, rest.perMinute(15 * second), 0.001)
    }

    @Test
    fun `サンプルの順序が保存順と違っても時刻順に並べて求める`() {
        val intervals = StepCounts.intervals(
            listOf(sample(t0 + 20 * second, 1030), sample(t0, 1000), sample(t0 + 10 * second, 1015))
        )

        assertEquals(listOf(15L, 15L), intervals.map { it.steps })
    }

    @Test
    fun `記録を消した境目の印の前後は、差分でつながない`() {
        val intervals = StepCounts.intervals(
            listOf(
                sample(t0, 1000),
                StepSampleEntity.breakAt(t0 + 20 * minute, now = t0 + 20 * minute),
                sample(t0 + 30 * minute, 1200),
                sample(t0 + 30 * minute + 10 * second, 1215)
            )
        )

        assertEquals("印の後の差分だけ数える", listOf(15L), intervals.map { it.steps })
    }

    @Test
    fun `日をまたいで増えた時刻の分からない歩数は、続いた2日の両方では数えない`() {
        val midnight = t0 + 6 * 60 * minute
        val intervals = StepCounts.intervals(
            listOf(sample(midnight - 60 * minute, 1000, session = 1), sample(midnight + 60 * minute, 3000, session = 2))
        )

        val before = StepCounts.summarize(intervals, midnight - 24 * 60 * minute, midnight)
        val after = StepCounts.summarize(intervals, midnight, midnight + 24 * 60 * minute)
        assertEquals(0L, before.unattributed)
        assertEquals(2000L, after.unattributed)
    }

    // ── 数えていないかもしれない時間帯（uncounted） ──

    /** [session] の登録を [time] にやめた印（歩数は最後の値） */
    private fun end(time: Long, steps: Long, session: Long = 1, boot: Long = bootAt) =
        StepSampleEntity.sessionEnd(session, time = time, elapsedMs = time - boot, steps = steps, now = time)

    @Test
    fun `登録をやめた印は最後の値と同じ歩数なので、差分には何も足さない`() {
        val intervals = StepCounts.intervals(
            listOf(sample(t0, 1000), sample(t0 + 10 * second, 1015), end(t0 + 5 * minute, 1015))
        )

        assertEquals(listOf(15L), intervals.map { it.steps })
    }

    @Test
    fun `登録をやめた印のあと次の値がなければ、そこから数えていない`() {
        val spans = StepCounts.uncounted(listOf(sample(t0, 1000), end(t0 + 5 * minute, 1000)), recordedBefore = true)

        assertEquals(listOf(UncountedSpan(t0 + 5 * minute, Long.MAX_VALUE)), spans)
    }

    @Test
    fun `登録し直した値が増えていなければ、やめていた間は途切れにしない`() {
        val samples = listOf(sample(t0, 1000), end(t0 + 5 * minute, 1000), sample(t0 + 20 * minute, 1000, session = 2))

        assertEquals(emptyList<UncountedSpan>(), StepCounts.uncounted(samples, recordedBefore = true))
    }

    @Test
    fun `やめていた間に歩数が増えていれば、やめた印から登録し直すまでを途切れにする`() {
        val samples = listOf(sample(t0, 1000), end(t0 + 5 * minute, 1000), sample(t0 + 20 * minute, 1300, session = 2))

        assertEquals(listOf(UncountedSpan(t0 + 5 * minute, t0 + 20 * minute)), StepCounts.uncounted(samples, recordedBefore = true))
    }

    @Test
    fun `再起動をまたぐ間は、歩数が分からないので途切れにする`() {
        val rebootAt = t0 + 30 * minute
        val samples = listOf(sample(t0, 5000), sample(rebootAt + 10 * minute, 40, session = 2, boot = rebootAt))

        assertEquals(listOf(UncountedSpan(t0, rebootAt + 10 * minute)), StepCounts.uncounted(samples, recordedBefore = true))
    }

    @Test
    fun `記録を始める前は途切れにし、前にも値があれば途切れにしない`() {
        val samples = listOf(sample(t0, 1000), sample(t0 + 10 * second, 1015))

        assertEquals(listOf(UncountedSpan(Long.MIN_VALUE, t0)), StepCounts.uncounted(samples, recordedBefore = false))
        assertEquals(emptyList<UncountedSpan>(), StepCounts.uncounted(samples, recordedBefore = true))
    }

    @Test
    fun `記録を消した境目の印の前後は途切れにしない`() {
        val samples = listOf(
            sample(t0, 1000),
            StepSampleEntity.breakAt(t0 + 20 * minute, now = t0 + 20 * minute),
            sample(t0 + 30 * minute, 1200, session = 2)
        )

        assertEquals(emptyList<UncountedSpan>(), StepCounts.uncounted(samples, recordedBefore = true))
    }

    @Test
    fun `同じ起動なのに累積値が減った間は、歩数が分からないので途切れにする`() {
        val samples = listOf(sample(t0, 5000), sample(t0 + 2 * minute, 5100), sample(t0 + 4 * minute, 100), sample(t0 + 30 * minute, 100))

        assertEquals(listOf(UncountedSpan(t0 + 2 * minute, t0 + 4 * minute)), StepCounts.uncounted(samples, recordedBefore = true))
    }

    @Test
    fun `同じ時刻の値の前後で減って見えるだけなら途切れにしない`() {
        // 実データでは、同じ時刻の2つの値が保存の順番で入れ替わり、1歩減って見えることがある
        val samples = listOf(sample(t0, 1000), sample(t0 + minute, 1031), sample(t0 + minute, 1030), sample(t0 + 30 * minute, 1030))

        assertEquals(emptyList<UncountedSpan>(), StepCounts.uncounted(samples, recordedBefore = true))
    }
}
