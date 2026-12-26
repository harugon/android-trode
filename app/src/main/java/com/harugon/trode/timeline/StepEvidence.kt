package com.harugon.trode.timeline

import com.harugon.trode.data.local.DiagnosticsDao
import com.harugon.trode.data.local.StepSampleEntity
import com.harugon.trode.diagnostics.StepCounts
import com.harugon.trode.diagnostics.StepInterval
import com.harugon.trode.diagnostics.UncountedSpan

/**
 * 判定の補助に使う、端末の歩数センサーの手がかり
 *
 * 歩数は補助の証拠で、これだけで滞在や移動を作らない。数えていたと確かめられる時間帯にだけ答え、
 * 分からなければ null を返す（呼ぶ側は今までの判定のままにする）。
 *
 * 数えていたとみなすのは、時間帯の前と後に同じ登録・同じ起動の値（登録をやめた印は除く）があり、その間に
 * 数えていないかもしれない時間帯（StepCounts.uncounted）も、記録を消した境目の印もないときだけ。センサーがない・歩数の記録をオフにしている・
 * 記録を止めていた時間帯では、歩数 0 を「歩いていない」と取り違えない。
 *
 * 同じ登録の中でも、途中の値が残っていない（保存に失敗した）ことがある。そのときの増分は後の値の直前に
 * 歩いたものとして置かれるので（StepCounts.interval）、実際に歩いた時間帯が 0 歩に見える。保存は歩いている間
 * 10秒ごとに行い（StepSampleThrottle）、静かな時間の後は歩き出しの数歩で残すので、間が長いのに大きく増えた
 * 値の間（[isMissingBetween]）は、いつ歩いたか分からないとみなす。長く歩かなかっただけの間（増えていない・
 * 歩き出しの数歩だけ増えた）は、今までどおり数えていたとみなす。
 * 移動の詳細に出す歩数（StepCounts）は今までどおり按分する。判定に使う証拠だけを厳しくする。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 *
 * @param samples 歩数の値（順不同。判定する範囲の少し前から少し後までを渡す）
 * @param recordedBefore [samples] より前にも値があるか（なければ、最初の値より前は数えていない）
 */
class StepEvidence(samples: List<StepSampleEntity>, recordedBefore: Boolean) {

    private val sorted = samples.sortedWith(compareBy({ it.time }, { it.sampleId }))
    private val intervals: List<StepInterval> = StepCounts.intervals(sorted)
    private val uncounted: List<UncountedSpan> = StepCounts.uncounted(sorted, recordedBefore) + missingSpans(sorted)

    // 判定では移動の点ごと（1日に数千回）に呼ぶので、毎回すべての値をなめないよう、時刻の順に並べて二分探索で引く。
    // 答えは素直に全部をなめたとき（StepCounts.counted など）と同じになる

    /** 記録を消した境目の印を除いた値と、その時刻（[sorted] の順） */
    private val values = sorted.filter { !it.isBreak }
    private val valueTimes = LongArray(values.size) { values[it].time }

    /** 記録を消した境目の印の時刻（昇順） */
    private val breakTimes = sorted.filter { it.isBreak }.map { it.time }.toLongArray()

    /** 数えていないかもしれない時間帯を始まりの順に並べたものと、先頭からそこまでの終わりの最大値 */
    private val uncountedByStart = uncounted.sortedBy { it.start }
    private val uncountedStarts = LongArray(uncountedByStart.size) { uncountedByStart[it].start }
    private val uncountedMaxEnd = LongArray(uncountedByStart.size).also { maxEnd ->
        var m = Long.MIN_VALUE
        uncountedByStart.forEachIndexed { i, span -> m = maxOf(m, span.end); maxEnd[i] = m }
    }

    /**
     * いつ歩いたかが分かる差分（[StepInterval.Kind.COUNTED]）
     *
     * 隣り合う値の差分なので、始まりも終わりも時刻の順に並び、重ならない（StepCounts.interval の始まりは前の値の時刻以後）。
     */
    private val countedIntervals = intervals.filter { it.kind == StepInterval.Kind.COUNTED }
    private val countedEnds = LongArray(countedIntervals.size) { countedIntervals[it].end }

    /**
     * [start]〜[end] に数えた歩数（その間ずっと数えていたと確かめられなければ null）
     */
    fun countedSteps(start: Long, end: Long): Double? {
        if (end <= start) return null
        val before = values.getOrNull(upperBound(valueTimes, start) - 1) ?: return null
        val after = values.getOrNull(lowerBound(valueTimes, end)) ?: return null
        // 前の値が登録をやめた印なら、そのあとは数えていない
        if (before.isSessionEnd) return null
        // 後ろの値が登録をやめた印でも使わない。印は最後に受け取った歩数で残すので、解除する前に端末側に
        // 溜まっていた歩数を届けてもらえなかった（flush の失敗・時間切れ）ときは、歩いた分が抜けている
        if (after.isSessionEnd) return null
        // 同じ登録・同じ起動の値ではさめているか
        if (after.sessionId != before.sessionId || !StepCounts.sameBoot(before, after)) return null
        if (breakTimes.getOrNull(lowerBound(breakTimes, before.time))?.let { it <= after.time } == true) return null
        // 始まりが end より前の時間帯のうち、終わりが start より後のものがあれば重なる
        val startsBeforeEnd = lowerBound(uncountedStarts, end)
        if (startsBeforeEnd > 0 && uncountedMaxEnd[startsBeforeEnd - 1] > start) return null
        // 重なりうるのは、終わりが start 以後で始まりが end 以前の差分だけ（ほかは StepCounts.counted でも 0 を足す）
        var total = 0.0
        var i = lowerBound(countedEnds, start)
        while (i < countedIntervals.size && countedIntervals[i].start <= end) {
            total += StepCounts.counted(countedIntervals[i], start, end)
            i++
        }
        return total
    }

    companion object {
        /** 昇順の [sorted] で、[key] 以上の最初の位置（なければ size） */
        private fun lowerBound(sorted: LongArray, key: Long): Int {
            var lo = 0
            var hi = sorted.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (sorted[mid] < key) lo = mid + 1 else hi = mid
            }
            return lo
        }

        /** 昇順の [sorted] で、[key] より大きい最初の位置（なければ size） */
        private fun upperBound(sorted: LongArray, key: Long): Int {
            var lo = 0
            var hi = sorted.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (sorted[mid] <= key) lo = mid + 1 else hi = mid
            }
            return lo
        }

        /**
         * 歩いている間に保存した値の間隔として、長すぎる間（StepSampleThrottle は10秒ごとに保存する。
         * 歩き終わりを待つ時間と、端末がまとめて数える分の余裕を見込む）
         */
        const val MAX_WALKING_SAVE_GAP_MS = 60_000L

        /**
         * 2つの値の間で、途中の値が残っていないとみなすか
         *
         * 同じ登録・同じ起動の値で、[MAX_WALKING_SAVE_GAP_MS] より長い間に、歩き出しにまとめて数える歩数
         * （StepCounts.BURST_STEPS）より多く増えたとき。正しく保存していれば、その間に歩いた途中の値が残る。
         */
        fun isMissingBetween(a: StepSampleEntity, b: StepSampleEntity): Boolean =
            !a.isBreak && !b.isBreak && !a.isSessionEnd && a.sessionId == b.sessionId && StepCounts.sameBoot(a, b) &&
                b.time - a.time > MAX_WALKING_SAVE_GAP_MS && b.steps - a.steps > StepCounts.BURST_STEPS

        /** 途中の値が残っていないとみなす時間帯（[isMissingBetween]） */
        private fun missingSpans(sorted: List<StepSampleEntity>): List<UncountedSpan> =
            sorted.zipWithNext()
                .filter { (a, b) -> isMissingBetween(a, b) }
                .map { (a, b) -> UncountedSpan(a.time, b.time) }

        /** 歩数の値が1つもなければ null（歩数を記録していない・センサーがない） */
        fun of(samples: List<StepSampleEntity>, recordedBefore: Boolean): StepEvidence? =
            if (samples.none { !it.isBreak }) null else StepEvidence(samples, recordedBefore)

        /**
         * [start]〜[end] の判定に使う歩数を読む
         *
         * 範囲の前の最後の値と、後の最初の値も読む。歩数は増えたときにしか残らないので、歩かなければ次の値は
         * 何時間も先になる（夜に帰ってきて朝まで歩かないなど）。後の値がないと、範囲の終わりの近くの時間帯を
         * 「数えていた」と確かめられない。
         */
        suspend fun load(dao: DiagnosticsDao, start: Long, end: Long): StepEvidence? {
            val before = dao.getLastStepSampleBefore(start)
            val after = dao.getFirstStepSampleAfter(end)
            return of(
                listOfNotNull(before) + dao.getStepSamplesBetween(start, end) + listOfNotNull(after),
                recordedBefore = before != null
            )
        }
    }
}
