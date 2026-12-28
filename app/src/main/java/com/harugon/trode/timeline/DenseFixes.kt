package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import kotlin.math.max

/**
 * 1秒ごとに測った点（Android Auto につなぎ、有線で給電している車の移動。FastFixMonitor）の扱い
 *
 * 滞在・移動手段の判定と外れ点の除去は、3秒ごとの点を前提に調整している（続けて跳んだ点は3つまで除く、など）。
 * そこで、判定には3秒ほどの間隔に間引いた点を使い（[thin]）、経路を描くときだけ間の点を戻す（[restore]）。
 *
 * 「1秒ごとに測った点」は、短い間隔が続いているかで見分ける（[denseRuns]）。3秒・5秒ごとの記録に、たまたま近い時刻の点が
 * 混ざっただけのところは間引かないので、これまでの記録の判定は変わらない。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
internal object DenseFixes {

    /** 判定に使う点の間隔（ミリ秒。TrackingConfig.INTERVAL_VEHICLE と同じ） */
    const val JUDGED_INTERVAL_MS = 3_000L

    /** これ以下の間隔が続くところを、1秒ごとに測ったとみなす（1点抜けても続いているとみなす幅） */
    private const val MAX_STEP_MS = 2_000L

    /** 短い間隔がこの回数以上続いていること */
    private const val MIN_STEPS = 5

    /** 間引いた後の間隔の下限（届く時刻は前後するので、3秒より少し短くする） */
    private const val KEEP_AFTER_MS = 2_500L

    /** 判定に使った点の間がこれより空いていれば、間の点は戻さない（間の点を外れ点として除いた・測位が途切れた） */
    private const val MAX_RESTORED_GAP_MS = 5_000L

    /** 判定に使った2点を結ぶ線からこれより離れた点は、戻さない（3秒の間に曲がっても、ここまでは離れない） */
    private const val MAX_OFFSET_M = 30.0

    /** 1秒ごとに測ったところ（点の番号の範囲） */
    private fun denseRuns(points: List<LocationEntity>): List<IntRange> {
        val runs = mutableListOf<IntRange>()
        var start = 0
        for (i in 1..points.size) {
            if (i < points.size && points[i].fixTime - points[i - 1].fixTime <= MAX_STEP_MS) continue
            if (i - 1 - start >= MIN_STEPS) runs += start..i - 1
            start = i
        }
        return runs
    }

    /**
     * 判定に使う点（1秒ごとに測ったところを、3秒ほどの間隔に間引く。なければ [points] をそのまま返す）
     *
     * 測位が途切れる直前の点と、記録の最後の点は残す（トンネルの入口や記録をやめた場所を、手前にずらさない）。
     *
     * @param points 時刻順の点
     */
    fun thin(points: List<LocationEntity>): List<LocationEntity> = thin(points, keepsLast = true)

    /**
     * 記録中に、続きが届いても変わらない点（[thin] から、3秒たっていない最後の点を除いたもの）
     *
     * 最後の点は続きが届くたびに入れ替わるので、これが変わったときだけ計算し直せば、判定を1秒ごとにやり直さずに済む。
     */
    fun settled(points: List<LocationEntity>): List<LocationEntity> = thin(points, keepsLast = false)

    private fun thin(points: List<LocationEntity>, keepsLast: Boolean): List<LocationEntity> {
        val runs = denseRuns(points)
        if (runs.isEmpty()) return points
        val result = ArrayList<LocationEntity>(points.size)
        var next = 0
        for (run in runs) {
            while (next <= run.first) result += points[next++]
            while (next <= run.last) {
                val p = points[next]
                val ends = next == run.last && (keepsLast || next < points.lastIndex)
                if (ends || p.fixTime - result.last().fixTime >= KEEP_AFTER_MS) result += p
                next++
            }
        }
        while (next < points.size) result += points[next++]
        return result
    }

    /**
     * 判定に使った点 [judged] の間に、間引いた点を戻す（経路を描く点。戻す点がなければ [judged] をそのまま返す）
     *
     * 判定で除いた外れ点と、判定に使った点を結ぶ線から離れた点は戻さない。
     *
     * @param all 間引く前の点（時刻順）
     */
    fun restore(judged: List<LocationEntity>, all: List<LocationEntity>): List<LocationEntity> {
        val runs = denseRuns(all)
        if (runs.isEmpty() || judged.size < 2) return judged
        val result = ArrayList<LocationEntity>(all.size)
        var next = 0
        var run = 0
        for (i in judged.indices) {
            val a = judged[i]
            result += a
            val c = judged.getOrNull(i + 1) ?: break
            while (next < all.size && all[next].fixTime <= a.fixTime) next++
            if (c.fixTime - a.fixTime > MAX_RESTORED_GAP_MS) continue
            while (next < all.size && all[next].fixTime < c.fixTime) {
                while (run < runs.size && runs[run].last < next) run++
                val inDense = run < runs.size && next in runs[run]
                if (inDense && TimelineEngine.offsetFromSegment(all[next], a, c) <= MAX_OFFSET_M) result += all[next]
                next++
            }
        }
        return if (result.size == judged.size) judged else result
    }

    /**
     * 点ごとの、平滑化で観測の分散に掛ける係数（1秒ごとに測ったところは約3、ほかは 1。なければ null）
     *
     * GPS の誤差は、何秒も同じ向きに続く。1秒ごとの点を別々の観測として足すと、同じ誤差を3回確かめたことになり、
     * ずれた位置を信じすぎる。3秒ごとに測ったときと同じ重みになるようにする。
     */
    fun varianceFactors(points: List<LocationEntity>): DoubleArray? {
        val runs = denseRuns(points)
        if (runs.isEmpty()) return null
        val factors = DoubleArray(points.size) { 1.0 }
        for (run in runs) {
            val step = (points[run.last].fixTime - points[run.first].fixTime).toDouble() / (run.last - run.first)
            for (i in run) factors[i] = max(1.0, JUDGED_INTERVAL_MS / max(step, 1.0))
        }
        return factors
    }
}
