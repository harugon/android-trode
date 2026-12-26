package com.harugon.trode.timeline

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * タイムラインエンジン用の純粋な幾何計算
 *
 * android.location.Location に依存しないため、JVMユニットテストでそのまま検証できる。
 */
object GeoMath {

    private const val EARTH_RADIUS_M = 6371000.0

    /**
     * ハバーサイン公式による2点間距離（メートル）
     */
    fun distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLon / 2) * sin(dLon / 2)
        return EARTH_RADIUS_M * 2 * atan2(sqrt(a), sqrt(1 - a))
    }

    /**
     * ソート済みリストのパーセンタイル（線形補間なし、最近傍）
     */
    fun percentile(sorted: List<Double>, p: Double): Double {
        if (sorted.isEmpty()) return 0.0
        val index = ((sorted.size - 1) * p).toInt().coerceIn(0, sorted.size - 1)
        return sorted[index]
    }

    /**
     * 重み付きパーセンタイル（最近傍）
     *
     * 値を昇順に並べて重みの幅で並べた帯のうち、位置 p ×（重みの合計 − 平均の重み）を含む値を返す。
     * 重みがすべて等しいときは [percentile] と同じ値になる。
     *
     * @param values 値と重みの組（重みは正）
     */
    fun weightedPercentile(values: List<Pair<Double, Double>>, p: Double): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sortedBy { it.first }
        val total = sorted.sumOf { it.second }
        val target = p * (total - total / sorted.size)
        // 浮動小数の誤差で、重みが等しいときの境目（ちょうど target）を取りこぼさないようにする
        val tolerance = total * 1e-9
        var start = 0.0
        var result = sorted.first().first
        for ((value, weight) in sorted) {
            if (start > target + tolerance) break
            result = value
            start += weight
        }
        return result
    }

    /**
     * 中央値
     */
    fun median(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2.0 else sorted[mid]
    }
}
