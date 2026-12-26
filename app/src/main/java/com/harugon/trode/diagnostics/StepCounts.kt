package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.StepSampleEntity
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 歩数の区間（2つのサンプルの差分）
 *
 * @property start 歩いたとみなす区間の始まり（[kind] が COUNTED のとき。それ以外は前のサンプルの時刻）
 * @property end 区間の終わり（後のサンプルの時刻）
 */
data class StepInterval(
    val start: Long,
    val end: Long,
    val steps: Long,
    val kind: Kind
) {
    enum class Kind {
        /** 途切れずに受け取っていたので、いつ歩いたかが分かる */
        COUNTED,

        /** センサーを登録していない間に増えた（アプリの再起動・記録の停止）。いつ歩いたかは分からない */
        UNATTRIBUTED,

        /** 時間に対して多すぎる増え方。センサーの異常として数えない */
        ANOMALOUS
    }
}

/**
 * 歩数を数えていないかもしれない時間帯（StepCounts.uncounted）
 *
 * [start] が Long.MIN_VALUE なら最初の値より前、[end] が Long.MAX_VALUE なら登録をやめたあと今まで。
 */
data class UncountedSpan(val start: Long, val end: Long)

/**
 * ある時間帯の歩数
 *
 * @property counted いつ歩いたかが分かる歩数（区間と重なる割合で按分）
 * @property unattributed いつ歩いたか分からない歩数（按分しない。参考）。差分の終わり（後のサンプル）が
 *   時間帯に入るものだけを数えるので、続いた時間帯（1日ずつなど）で同じ歩数を二重に数えない
 * @property anomalies 異常として数えなかった区間の数（[unattributed] と同じく、終わりが時間帯に入るもの）
 */
data class StepSummary(
    val counted: Double,
    val unattributed: Long,
    val anomalies: Int
) {
    /** 1分あたりの歩数（[durationMs] が0なら0） */
    fun perMinute(durationMs: Long): Double = if (durationMs > 0) counted / (durationMs / 60_000.0) else 0.0
}

/**
 * 歩数センサーの累積値（step_samples）から、いつ何歩歩いたかを求める（移動の詳細の歩数・診断用）
 *
 * - センサーの値は端末の起動からの累積なので、サンプル間の差分を使う
 * - 再起動（値の巻き戻り・起動時刻の変化）をまたぐ差分は捨てる
 * - センサーを登録していない間（[StepSampleEntity.sessionId] が違う）の増分は、いつ歩いたか分からないので割り当てない
 *   （長い未受信の間の歩数を、一瞬の歩行として扱わない）
 * - 同じ登録の中では値の変化をすべて受け取っているので、増分は後のサンプルの直前に歩いたものとして、
 *   1歩あたり最大 [MS_PER_STEP_SLOWEST] の幅で置く（静かな時間の後の歩き出しを、前の静止に混ぜない）
 * - 記録を消した境目の印（[StepSampleEntity.isBreak]）の前後はつながない（消した歩数を数え直さない）
 * - センサーの登録をやめた印（[StepSampleEntity.isSessionEnd]）は最後の値と同じ歩数なので、差分には何も足さない
 * - 歩数が増えたかどうかとは別に、数えていないかもしれない時間帯を [uncounted] で求める
 *
 * タイムラインの判定には、歩数を数えていたと確かめられる時間帯でだけ補助に使う（StepEvidence）。
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object StepCounts {

    /** これより速い増え方は異常として数えない（全力疾走でも 1秒に4歩程度） */
    const val MAX_STEPS_PER_SECOND = 5.0

    /** 1回の通知でまとめて増えることがある歩数（歩き始めは数歩分まとめて数える端末がある）。速さの判定の余裕 */
    const val BURST_STEPS = 30L

    /** 歩いたとみなす区間の幅の、1歩あたりの上限（ゆっくり歩いても1秒に1歩程度） */
    const val MS_PER_STEP_SLOWEST = 1_000L

    /** 同じ起動とみなす、起動時刻（time - elapsedMs）のずれ（端末の時計の補正を見込む） */
    const val SAME_BOOT_TOLERANCE_MS = 10 * 60 * 1000L

    fun intervals(samples: List<StepSampleEntity>): List<StepInterval> =
        samples.sortedWith(compareBy({ it.time }, { it.sampleId })).zipWithNext().mapNotNull { (a, b) -> interval(a, b) }

    /** 2つのサンプルの差分（増えていない・再起動をまたぐなら null） */
    fun interval(a: StepSampleEntity, b: StepSampleEntity): StepInterval? {
        if (a.isBreak || b.isBreak) return null
        val steps = b.steps - a.steps
        if (steps <= 0 || !sameBoot(a, b)) return null
        if (a.sessionId != b.sessionId) return StepInterval(a.time, b.time, steps, StepInterval.Kind.UNATTRIBUTED)
        val spanMs = b.time - a.time
        if (steps > BURST_STEPS + MAX_STEPS_PER_SECOND * spanMs / 1000.0) {
            return StepInterval(a.time, b.time, steps, StepInterval.Kind.ANOMALOUS)
        }
        val start = max(a.time, b.time - steps * MS_PER_STEP_SLOWEST)
        return StepInterval(start, b.time, steps, StepInterval.Kind.COUNTED)
    }

    /** 同じ起動の中のサンプルか（再起動するとセンサーの値も時刻も0から数え直す） */
    fun sameBoot(a: StepSampleEntity, b: StepSampleEntity): Boolean =
        b.elapsedMs >= a.elapsedMs && abs((b.time - b.elapsedMs) - (a.time - a.elapsedMs)) <= SAME_BOOT_TOLERANCE_MS

    /**
     * 歩数を数えていないかもしれない時間帯
     *
     * 歩数の区間（[intervals]）は増えた歩数しか持たないので、増えたかどうか分からない途切れはここで別に求める。
     * - センサーを登録していない間に増えた・異常な増え方（UNATTRIBUTED / ANOMALOUS の区間）
     * - 端末の再起動をまたぐ（値が0から数え直すので、その間に歩いた歩数は分からない）
 * - 同じ起動なのに累積値が減った（センサーの異常。増えていないのと区別する）
     * - センサーの登録をやめた印のあと、次の値がまだない（登録し直すまで数えていない。
     *   登録し直した値が同じ起動で増えていなければ、その間は歩いていないので途切れにしない）
     * - 最初の値より前（[recordedBefore] が false のとき。歩数の記録を始める前）
     *
     * 記録を消した境目の印（[StepSampleEntity.isBreak]）の前後は、消した範囲なので途切れにしない。
     *
     * @param recordedBefore [samples] より前にも値があるか（なければ、最初の値より前は記録していない）
     */
    fun uncounted(samples: List<StepSampleEntity>, recordedBefore: Boolean): List<UncountedSpan> {
        val sorted = samples.sortedWith(compareBy({ it.time }, { it.sampleId }))
        val first = sorted.firstOrNull { !it.isBreak } ?: return emptyList()
        val spans = mutableListOf<UncountedSpan>()
        if (!recordedBefore) spans += UncountedSpan(Long.MIN_VALUE, first.time)
        for ((a, b) in sorted.zipWithNext()) {
            if (a.isBreak || b.isBreak) continue
            if (!sameBoot(a, b)) {
                spans += UncountedSpan(a.time, b.time)
                continue
            }
            // 同じ起動なのに累積値が減った（センサーの異常）。その間に歩いた歩数は分からない。
            // 同じ時刻の値どうしの前後（保存の順番の違い）は、減ったとはみなさない
            if (b.steps < a.steps && b.time > a.time) {
                spans += UncountedSpan(a.time, b.time)
                continue
            }
            val interval = interval(a, b) ?: continue
            if (interval.kind != StepInterval.Kind.COUNTED) spans += UncountedSpan(interval.start, interval.end)
        }
        val last = sorted.last()
        if (last.isSessionEnd) spans += UncountedSpan(last.time, Long.MAX_VALUE)
        return spans
    }

    /** [start]〜[end] の歩数（いつ歩いたか分からない歩数・異常は、差分の終わりが入る時間帯でだけ数える） */
    fun summarize(intervals: List<StepInterval>, start: Long, end: Long): StepSummary {
        var unattributed = 0L
        var anomalies = 0
        for (interval in intervals) {
            if (!endsIn(interval, start, end)) continue
            when (interval.kind) {
                StepInterval.Kind.COUNTED -> Unit
                StepInterval.Kind.UNATTRIBUTED -> unattributed += interval.steps
                StepInterval.Kind.ANOMALOUS -> anomalies++
            }
        }
        return StepSummary(counted(intervals, start, end), unattributed, anomalies)
    }

    /** [start]〜[end] の、いつ歩いたかが分かる歩数（区間と重なる割合で按分） */
    fun counted(intervals: List<StepInterval>, start: Long, end: Long): Double =
        intervals.filter { it.kind == StepInterval.Kind.COUNTED }.sumOf { counted(it, start, end) }

    /** いつ歩いたかが分かる差分 [interval] のうち、[start]〜[end] に入る歩数（按分） */
    fun counted(interval: StepInterval, start: Long, end: Long): Double = interval.steps * overlapShare(interval, start, end)

    /** 区間のうち [start]〜[end] に入る割合（幅0の区間は、終わりが入っていれば全部） */
    private fun overlapShare(interval: StepInterval, start: Long, end: Long): Double {
        val duration = interval.end - interval.start
        if (duration <= 0) return if (interval.end in start..end) 1.0 else 0.0
        val overlap = min(interval.end, end) - max(interval.start, start)
        return if (overlap <= 0) 0.0 else overlap.toDouble() / duration
    }

    /** 差分の終わりが [start]〜[end] に入るか（始まりは含めない。続いた時間帯の境目の差分を、両方で数えない） */
    private fun endsIn(interval: StepInterval, start: Long, end: Long): Boolean =
        interval.end > start && interval.end <= end
}
