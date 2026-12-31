package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/**
 * 飛行機の経路を、地球の丸みに沿った最短の弧（大圏）にする
 *
 * 飛んでいる間は位置が取れないことが多い。前後の2点をそのまま直線で結ぶと、実際の飛び方と大きく違い（サンフランシスコ〜成田なら、
 * 地図の上ではアラスカの南まで北へふくらむ）、距離も直線の見た目と合わない。途切れた区間に、弧の上の点を足す。
 *
 * 足した点の間も、位置の途切れた区間（[isPositionGap]）のままになる長さに分けるので、地図では点線で描かれ、測った経路とは区別できる。
 * リプレイの印・カメラも、同じ点をたどる。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object FlightPaths {
    /** 1つの途切れた区間に足す点の数の上限（10時間の便で約100kmごと） */
    private const val MAX_STEPS = 80

    /** これより近い2点の間は、弧と直線の差が見えない */
    private const val MIN_ARC_M = 50_000.0

    /** 途切れた区間に弧の上の点を足す（足すところがなければ、渡したリストをそのまま返す） */
    fun arc(points: List<LocationEntity>): List<LocationEntity> {
        if (points.zipWithNext().none { (a, b) -> steps(a, b) > 1 }) return points
        val result = ArrayList<LocationEntity>()
        for ((a, b) in points.zipWithNext()) {
            result += a
            val steps = steps(a, b)
            for (k in 1 until steps) {
                val f = k.toDouble() / steps
                val (latitude, longitude) = between(a.latitude, a.longitude, b.latitude, b.longitude, f)
                val time = a.fixTime + ((b.fixTime - a.fixTime) * f).toLong()
                result += LocationEntity(
                    fixTime = time, receivedAt = time, savedAt = time, latitude = latitude, longitude = longitude,
                    accuracy = null, provider = a.provider, isAdopted = true
                )
            }
        }
        result += points.last()
        return result
    }

    private fun steps(a: LocationEntity, b: LocationEntity): Int {
        if (!isPositionGap(a, b) || GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude) < MIN_ARC_M) return 1
        // 端数の切り捨てで、分けた区間が途切れとみなす長さを下回らないようにする
        return max(1L, (b.fixTime - a.fixTime) / (TimelineConfig.INFER_MIN_GAP_MS + 1_000)).coerceAtMost(MAX_STEPS.toLong()).toInt()
    }

    /** 2点を結ぶ大圏の上で、[fraction] だけ進んだ点（緯度, 経度）。地球の真裏どうしは、どの向きでも同じ長さなので直線で結ぶ */
    internal fun between(lat1: Double, lon1: Double, lat2: Double, lon2: Double, fraction: Double): Pair<Double, Double> {
        val angle = GeoMath.distance(lat1, lon1, lat2, lon2) / GeoMath.EARTH_RADIUS_M
        val s = sin(angle)
        if (s < 1e-9) return lat1 + (lat2 - lat1) * fraction to GeoMath.interpolateLongitude(lon1, lon2, fraction)
        val a = sin((1 - fraction) * angle) / s
        val b = sin(fraction * angle) / s
        val (p1, l1, p2, l2) = listOf(lat1, lon1, lat2, lon2).map(Math::toRadians)
        val x = a * cos(p1) * cos(l1) + b * cos(p2) * cos(l2)
        val y = a * cos(p1) * sin(l1) + b * cos(p2) * sin(l2)
        val z = a * sin(p1) + b * sin(p2)
        return Math.toDegrees(atan2(z, hypot(x, y))) to GeoMath.normalizeLongitude(Math.toDegrees(atan2(y, x)))
    }
}
