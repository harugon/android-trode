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

    internal const val EARTH_RADIUS_M = 6371000.0

    /**
     * 経度を [-180, 180) に戻す。範囲内の値はそのまま返し、丸め誤差を増やさない。
     */
    fun normalizeLongitude(longitude: Double): Double =
        if (longitude >= -180.0 && longitude < 180.0) longitude
        else ((longitude % 360.0 + 540.0) % 360.0) - 180.0

    /** 経度の最短の符号付き差（東向きが正）。180度ちょうどでは元の向きを残す。 */
    fun longitudeDelta(from: Double, to: Double): Double {
        val delta = to - from
        return if (delta in -180.0..180.0) delta else normalizeLongitude(delta)
    }

    /** reference に一番近い、longitude と同じ位置を指す経度（範囲外でもよい）。 */
    fun unwrapLongitude(reference: Double, longitude: Double): Double =
        if (longitude - reference in -180.0..180.0) longitude else reference + longitudeDelta(reference, longitude)

    /** 2点を最短方向に結ぶ経度。端の点は保存された値のまま。 */
    fun interpolateLongitude(from: Double, to: Double, fraction: Double): Double = when (fraction) {
        0.0 -> from
        1.0 -> to
        else -> normalizeLongitude(from + longitudeDelta(from, to) * fraction)
    }

    /** 近くに集まった経度の平均・中央値（離れた半球の点を混ぜる用途ではない）。 */
    fun meanLongitude(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val reference = values.first()
        return normalizeLongitude(values.sumOf { unwrapLongitude(reference, it) } / values.size)
    }

    fun medianLongitude(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val reference = values.first()
        return normalizeLongitude(median(values.map { unwrapLongitude(reference, it) }))
    }

    /** 西端から東端へ広がる範囲を、日付変更線をまたがない検索範囲に分ける。 */
    fun longitudeRanges(west: Double, east: Double): List<ClosedFloatingPointRange<Double>> {
        require(west.isFinite() && east.isFinite() && east >= west)
        if (east - west >= 360.0) return listOf(-180.0..180.0)
        val start = normalizeLongitude(west)
        val end = if (west == start) east else start + (east - west)
        return when {
            end >= 180.0 -> listOf(start..180.0, -180.0..(end - 360.0))
            start == -180.0 -> listOf(180.0..180.0, start..end)
            else -> listOf(start..end)
        }
    }

    /**
     * 経度の集合を囲む最小の円弧。日付変更線をまたぐ場合は東端が180度を超えてよい。
     * 通常の狭い範囲は従来の最小値・最大値のまま。
     */
    fun longitudeSpan(values: List<Double>): ClosedFloatingPointRange<Double> {
        require(values.isNotEmpty())
        val min = values.min()
        val max = values.max()
        if (min >= -180.0 && max < 180.0 && max - min <= 180.0) return min..max
        val sorted = values.map(::normalizeLongitude).sorted()
        var gap = sorted.first() + 360.0 - sorted.last()
        var start = sorted.first()
        var end = sorted.last()
        for (i in 1 until sorted.size) {
            val nextGap = sorted[i] - sorted[i - 1]
            if (nextGap > gap) {
                gap = nextGap
                start = sorted[i]
                end = sorted[i - 1] + 360.0
            }
        }
        return start..end
    }

    /**
     * GeoJSON等に渡す線を日付変更線で切り、両側に境界の点を足す。
     * 入力・出力はいずれも (緯度, 経度)。点が2つ未満の線は返さない。
     */
    fun splitAtDateline(points: List<Pair<Double, Double>>): List<List<Pair<Double, Double>>> {
        if (points.size < 2) return emptyList()
        if ((1 until points.size).none { kotlin.math.abs(points[it].second - points[it - 1].second) > 180.0 }) return listOf(points)
        val parts = mutableListOf<List<Pair<Double, Double>>>()
        var part = mutableListOf(points.first())
        fun flush() {
            if (part.size >= 2) parts += part
        }
        for (i in 1 until points.size) {
            val a = part.last()
            val b = points[i]
            if (kotlin.math.abs(b.second - a.second) <= 180.0) {
                part += b
                continue
            }
            val delta = longitudeDelta(a.second, b.second)
            // +180度と-180度が同じ子午線上にあるときは表現をそろえる。
            if (delta == 0.0) {
                part += b.first to a.second
                continue
            }
            val edge = if (delta > 0) 180.0 else -180.0
            val fraction = ((edge - a.second) / delta).coerceIn(0.0, 1.0)
            val lat = a.first + (b.first - a.first) * fraction
            val end = lat to edge
            if (part.last() != end) part += end
            flush()
            part = mutableListOf(lat to -edge)
            if (part.last() != b) part += b
        }
        flush()
        return parts
    }

    /**
     * ハバーサイン公式による2点間距離（メートル）
     */
    fun distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(longitudeDelta(lon1, lon2))
        val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLon / 2) * sin(dLon / 2)
        val clamped = a.coerceIn(0.0, 1.0)
        return EARTH_RADIUS_M * 2 * atan2(sqrt(clamped), sqrt(1 - clamped))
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
