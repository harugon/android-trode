package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.PressureSampleEntity
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * 移動の点の高さ（グラフ・GPX に出す値）を選ぶ
 *
 * 海面からの高さ（[LocationEntity.mslAltitude]）を使う。GPS の楕円体からの高さ（[LocationEntity.altitude]）は、
 * 日本では海面からの高さより 30〜40m ほど大きい。
 * - 海面からの高さのない点（海面からの高さを残し始める前の点・換算できなかった点）は、同じ移動で両方の分かる点の
 *   差（ジオイドの高さ。数十 km では 1〜2m しか変わらない）の中央値を楕円体からの高さから引いて求める
 *   （移動の途中で値が 30m 以上跳ばないようにする）
 * - 移動の中に両方の分かる点が1つもなければ、楕円体からの高さをそのまま使う（これまでの記録の見え方は変えない）
 *
 * 気圧の記録がある移動では、短い時間の上下は気圧、全体の高さは GPS で求める（[withPressure]）。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object TrackAltitudes {

    /** 気圧から求めた高さを GPS の高さに合わせるとき、前後のこの時間の差の中央値を使う */
    const val ALIGN_WINDOW_MS = 5 * 60_000L

    /** 合わせる差を求める時刻の間隔（間は直線で結ぶ） */
    private const val ALIGN_STEP_MS = 60_000L

    /** 気圧の値がこれより離れていれば、その間の高さは分からない（変わらなくても5分ごとに残す。PressureSampleThrottle） */
    private const val MAX_PRESSURE_GAP_MS = 2 * PressureEvidence.SAMPLE_REACH_MS

    /** 高さの分かる点のうち、気圧でも高さを求められた点の割合の下限（足りなければ気圧を使わない） */
    private const val MIN_PRESSURE_COVERAGE = 0.95

    /**
     * 気圧と GPS の高さの差が、天気・端末の温度で変わりうる幅（メートル。[MAX_DRIFT_BASE_M] + 1時間あたり [MAX_DRIFT_M_PER_HOUR]）
     *
     * 実際の移動では、25分で約6m までだった。これより大きく変わるのは、気圧を調整した客室（飛行機など）にいて、
     * 気圧が高さを表していないとき。
     */
    private const val MAX_DRIFT_BASE_M = 10.0
    private const val MAX_DRIFT_M_PER_HOUR = 40.0

    /** GPS の高さとの食い違い（小さい方から9割の点が収まる幅）の上限。これより合わなければ、どちらが正しいか分からない */
    private const val MAX_DISAGREEMENT_M = 8.0

    /**
     * 累積の上り・下りに数える、上下の大きさの下限（メートル）
     *
     * 小さな揺れを足すと、平らな道でも水増しされる。同じ道の繰り返しで比べると、5m では移動ごとに 3m ほどばらつき、
     * 10m ではほぼそろった（標準偏差 0.4m）。
     */
    const val MIN_CLIMB_M = 10.0

    /**
     * [points] の各点の高さ（メートル。高度の分からない点は null。[points] と同じ順・同じ数）
     */
    fun of(points: List<LocationEntity>): List<Double?> {
        val separations = points.mapNotNull { p ->
            val ellipsoid = p.altitude ?: return@mapNotNull null
            p.mslAltitude?.let { ellipsoid - it }
        }
        // 両方の分かる点がない（海面からの高さを残す前の移動）: 楕円体からの高さのまま
        if (separations.isEmpty()) return points.map { it.mslAltitude ?: it.altitude }
        val separation = median(separations)
        return points.map { p -> p.mslAltitude ?: p.altitude?.let { it - separation } }
    }

    /**
     * [points] の各点の高さを、気圧も使って求める（メートル。高度の分からない点は null。[points] と同じ順・同じ数）
     *
     * GPS の高さは数 m の幅で揺れる。気圧は揺れが小さい代わりに、天気と端末の温度で少しずつずれる。そこで、気圧から求めた
     * 高さに、前後 [ALIGN_WINDOW_MS] の「GPS − 気圧」の中央値を足し、上下は気圧、全体の高さは GPS に合わせる。
     *
     * @param points 時刻順の点
     * @param pressure 移動の間の気圧（前後に少し広げて渡す）
     * @return 気圧が足りない・途中で登録が変わった・気圧が高さを表していない（気圧を調整した客室など）なら null（GPS だけを使う）
     */
    fun withPressure(points: List<LocationEntity>, pressure: List<PressureSampleEntity>): List<Double?>? {
        val measured = of(points)
        val samples = pressure.filter { it.pressure.isFinite() && it.pressure > 0f }.sortedBy { it.time }
        if (samples.isEmpty()) return null
        val barometric = barometricHeights(points, samples) ?: return null
        val both = points.indices.filter { measured[it] != null && barometric[it] != null }
        if (both.size < 2 || both.size < MIN_PRESSURE_COVERAGE * measured.count { it != null }) return null

        val times = both.map { points[it].fixTime }
        val differences = both.map { measured[it]!! - barometric[it]!! }
        val offsets = Alignment(times, differences)
        val hours = (times.last() - times.first()) / 3_600_000.0
        if (offsets.range > MAX_DRIFT_BASE_M + MAX_DRIFT_M_PER_HOUR * hours) return null
        val residuals = both.indices.map { abs(differences[it] - offsets.at(times[it])) }.sorted()
        if (residuals[((residuals.size - 1) * 0.9).toInt()] > MAX_DISAGREEMENT_M) return null

        return points.indices.map { i ->
            val height = barometric[i]
            if (measured[i] == null || height == null) null else height + offsets.at(points[i].fixTime)
        }
    }

    /** 気圧から求めた高さ（標準大気の式。気圧のずれの分だけ全体がずれる。登録が途中で変わっていれば null） */
    private fun barometricHeights(points: List<LocationEntity>, samples: List<PressureSampleEntity>): List<Double?>? {
        val first = points.firstOrNull()?.fixTime ?: return null
        val last = points.last().fixTime
        // 登録が変わると端末のずれも変わりうるので、移動の前後まで含めて1つの登録のものだけを使う
        val from = samples.indexOfLast { it.time <= first }.coerceAtLeast(0)
        val to = samples.indexOfFirst { it.time >= last }.let { if (it < 0) samples.lastIndex else it }
        if (from > to || (from..to).any { samples[it].sessionId != samples[from].sessionId }) return null
        var next = from
        return points.map { p ->
            while (next <= to && samples[next].time < p.fixTime) next++
            val b = samples.getOrNull(next)?.takeIf { next <= to } ?: return@map null
            if (b.time == p.fixTime) return@map standardHeight(b.pressure.toDouble())
            val a = samples.getOrNull(next - 1)?.takeIf { next > from && b.time - it.time <= MAX_PRESSURE_GAP_MS } ?: return@map null
            val f = (p.fixTime - a.time).toDouble() / (b.time - a.time)
            standardHeight(a.pressure + (b.pressure - a.pressure) * f)
        }
    }

    private fun standardHeight(hPa: Double): Double = 44_330.0 * (1 - (hPa / 1013.25).pow(1 / 5.255))

    /** 気圧から求めた高さに足す差（[ALIGN_STEP_MS] ごとに求め、間は直線で結ぶ） */
    private class Alignment(times: List<Long>, differences: List<Double>) {
        private val start = times.first()
        private val knots: DoubleArray

        init {
            val count = ((times.last() - start) / ALIGN_STEP_MS).toInt() + 2
            val values = arrayOfNulls<Double>(count)
            var from = 0
            var to = 0
            for (k in 0 until count) {
                val time = start + k * ALIGN_STEP_MS
                while (to < times.size && times[to] <= time + ALIGN_WINDOW_MS) to++
                while (from < to && times[from] < time - ALIGN_WINDOW_MS) from++
                if (from < to) values[k] = median(differences.subList(from, to))
            }
            // 前後に点のない時刻（長く途切れた間）は、分かる時刻の間を直線で結ぶ
            val known = values.indices.filter { values[it] != null }
            knots = DoubleArray(count) { k ->
                val before = known.lastOrNull { it <= k } ?: known.first()
                val after = known.firstOrNull { it >= k } ?: known.last()
                val a = values[before]!!
                if (after <= before) a else a + (values[after]!! - a) * (k - before) / (after - before)
            }
        }

        /** 差の幅（移動の間に、天気などでどれだけずれたか） */
        val range: Double get() = knots.max() - knots.min()

        fun at(time: Long): Double {
            val x = ((time - start).toDouble() / ALIGN_STEP_MS).coerceIn(0.0, knots.lastIndex.toDouble())
            val i = min(x.toInt(), max(knots.lastIndex - 1, 0))
            return knots[i] + (knots[min(i + 1, knots.lastIndex)] - knots[i]) * (x - i)
        }
    }

    /** 累積の上り・下り（メートル） */
    data class Climb(val up: Double, val down: Double)

    /**
     * [heights]（順に並べた高さ）の累積の上り・下り
     *
     * [MIN_CLIMB_M] 以上続けて上った・下ったところだけを数える（向きが変わったとみなすのは、反対に [MIN_CLIMB_M] 以上動いたとき）。
     */
    fun climb(heights: List<Double>): Climb {
        var up = 0.0
        var down = 0.0
        if (heights.isEmpty()) return Climb(up, down)
        var low = heights.first()
        var high = heights.first()
        // 1 = 上っている、-1 = 下っている、0 = まだどちらとも言えない
        var direction = 0
        for (h in heights) {
            if (direction > 0 && h > high) up += h - high
            if (direction < 0 && h < low) down += low - h
            high = max(high, h)
            low = min(low, h)
            if (direction <= 0 && h - low >= MIN_CLIMB_M) {
                up += h - low
                direction = 1
                high = h
            } else if (direction >= 0 && high - h >= MIN_CLIMB_M) {
                down += high - h
                direction = -1
                low = h
            }
        }
        return Climb(up, down)
    }

    private fun median(values: List<Double>): Double {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
    }
}
