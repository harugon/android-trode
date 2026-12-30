package com.harugon.trode.ui.replay

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.timeline.isPositionGap
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.TripProfiles
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * ナビで見せる経路（点の間の折れ線を、道のような曲線でつなぐ）
 *
 * 再生の間だけ使う写しを作る。**記録した位置は変えない**（ナビ以外の見せ方・距離や速さの数字は、もとの点のまま）。
 * 印・カメラ・地図の経路は、どれも同じ写しから作るので、印は描いた線の上を進む。
 *
 * - 測位の揺れは、記録の点を作るときにすでに除いてある（TrackSmoother）。ここでは重ねてならさない
 * - 止まっている間の点は1か所にまとめる（信号待ちで印がふらつかない）
 * - 曲がっているところだけ、点の間に曲線（3次エルミート）の点を足す。通る点は変えず、直線からは [MAX_OFFSET_M] までしか離さない
 * - 曲線の向きは前後の点と、精度のよい移動方位（bearing）から決める
 * - 長く空いた間は直線のまま。線路に乗せた電車・飛行機はそのまま使う
 */
object ReplaySmoothPath {
    /** 曲線が、点を結ぶ直線から離れてよい距離 */
    const val MAX_OFFSET_M = 8.0

    /** この範囲にこれより長くとどまっていたら、止まっていたとみなす */
    private const val STOP_RADIUS_M = 8.0
    private const val STOP_MS = 15_000L

    /** 曲線の点の間隔と、2点の間に足す数の上限 */
    private const val SAMPLE_M = 5.0
    private const val MAX_SAMPLES = 12

    /** 向きの違いがこれより小さければ、直線のまま（点を増やさない） */
    private const val STRAIGHT_DEG = 4.0

    /** 1日の移動を、ナビで見せる経路にする */
    fun of(items: List<TimelineItem>): List<TimelineItem> = items.map { item ->
        val skip = item.kind != TimelineItem.Kind.TRIP || item.locations.size < 3 || item.recordedLocations != null ||
            ReplayMotionProfile.of(item) == ReplayMotionProfile.FLIGHT
        // 数字（速さ・進んだ距離）はもとの点から測るので、もとの点も持たせる
        if (skip) item else item.copy(locations = curve(mergeStops(item.locations)), recordedLocations = item.measuredLocations)
    }

    /** 止まっている間の点を、その平均の位置にまとめる（時刻はそのまま） */
    internal fun mergeStops(points: List<LocationEntity>): List<LocationEntity> {
        val out = ArrayList<LocationEntity>(points.size)
        var i = 0
        while (i < points.size) {
            var j = i
            while (j < points.lastIndex && !isGap(points[j], points[j + 1]) && distance(points[i], points[j + 1]) <= STOP_RADIUS_M) j++
            if (j > i && points[j].fixTime - points[i].fixTime >= STOP_MS) {
                val stop = points.subList(i, j + 1)
                val lat = stop.sumOf { it.latitude } / stop.size
                val lng = GeoMath.meanLongitude(stop.map { it.longitude })
                stop.mapTo(out) { it.copy(latitude = lat, longitude = lng) }
                i = j + 1
            } else {
                out += points[i]
                i++
            }
        }
        return out
    }

    /** 曲がっているところに曲線の点を足す */
    internal fun curve(points: List<LocationEntity>): List<LocationEntity> {
        if (points.size < 3) return points
        val velocities = points.indices.map { velocityAt(points, it) }
        val out = ArrayList<LocationEntity>(points.size * 2)
        for (i in points.indices) {
            out += points[i]
            if (i < points.lastIndex) addCurve(out, points[i], points[i + 1], velocities[i], velocities[i + 1])
        }
        return out
    }

    /** 東・北へのずれ（m）または速さ（m/s） */
    private class Vec(val x: Double, val y: Double) {
        val size: Double get() = hypot(x, y)
        val degrees: Double get() = Math.toDegrees(atan2(x, y))
    }

    /** 点 [i] を通るときの速さと向き（止まっている点は 0。端では null で、隣の点へまっすぐ） */
    private fun velocityAt(points: List<LocationEntity>, i: Int): Vec? {
        val p = points[i]
        val prev = points.getOrNull(i - 1)?.takeIf { !isGap(it, p) }
        val next = points.getOrNull(i + 1)?.takeIf { !isGap(p, it) }
        if (prev == null || next == null) return null
        val dt1 = (p.fixTime - prev.fixTime) / 1000.0
        val dt2 = (next.fixTime - p.fixTime) / 1000.0
        if (dt1 <= 0 || dt2 <= 0) return null
        val a = offset(prev, p).let { Vec(it.x / dt1, it.y / dt1) }
        val b = offset(p, next).let { Vec(it.x / dt2, it.y / dt2) }
        if (a.size < 0.01 || b.size < 0.01) return null
        // 前後の速さから、間の短い方を重く見て決める
        val mean = Vec((a.x * dt2 + b.x * dt1) / (dt1 + dt2), (a.y * dt2 + b.y * dt1) / (dt1 + dt2))
        if (mean.size < 0.01) return null
        var degrees = mean.degrees
        val weight = ReplayTrack.gpsWeight(p)
        if (weight > 0.0) {
            val delta = ReplayCameraPolicy.shortestDelta(degrees, p.bearing!!.toDouble())
            if (abs(delta) <= MAX_GPS_DELTA_DEG) degrees += delta * weight
        }
        // 遅い側に合わせる（行きすぎて膨らまない）
        val size = min(mean.size, 2 * min(a.size, b.size))
        val rad = Math.toRadians(degrees)
        return Vec(size * sin(rad), size * cos(rad))
    }

    private fun addCurve(out: MutableList<LocationEntity>, a: LocationEntity, b: LocationEntity, va: Vec?, vb: Vec?) {
        if (isGap(a, b)) return
        val chord = offset(a, b)
        val dt = (b.fixTime - a.fixTime) / 1000.0
        if (dt <= 0 || chord.size < SAMPLE_M * 1.5) return
        val straight = Vec(chord.x / dt, chord.y / dt)
        val v0 = va ?: straight
        val v1 = vb ?: straight
        val bend = max(turn(v0, chord), turn(v1, chord))
        if (bend < STRAIGHT_DEG) return
        val count = ceil(chord.size / SAMPLE_M).toInt().coerceIn(2, MAX_SAMPLES)
        // 直線からのずれ（3次エルミートの、端の傾きから決まる分）
        val offsets = (1 until count).map { k ->
            val u = k.toDouble() / count
            val h1 = u * (1 - u) * (1 - u) * dt
            val h2 = -u * u * (1 - u) * dt
            Vec(h1 * (v0.x - straight.x) + h2 * (v1.x - straight.x), h1 * (v0.y - straight.y) + h2 * (v1.y - straight.y))
        }
        val scale = min(1.0, MAX_OFFSET_M / max(1e-6, offsets.maxOf { it.size }))
        offsets.forEachIndexed { index, o ->
            val u = (index + 1).toDouble() / count
            val time = a.fixTime + Math.round((b.fixTime - a.fixTime) * u)
            if (time <= out.last().fixTime || time >= b.fixTime) return@forEachIndexed
            out += a.copy(
                fixTime = time,
                latitude = a.latitude + (b.latitude - a.latitude) * u + o.y * scale / METERS_PER_DEGREE,
                longitude = GeoMath.normalizeLongitude(GeoMath.interpolateLongitude(a.longitude, b.longitude, u) + o.x * scale / metersPerDegreeLng(a.latitude)),
                bearing = between(a.bearing, b.bearing) { x, y -> x + ReplayCameraPolicy.shortestDelta(x, y) * u },
                bearingAccuracy = between(a.bearingAccuracy, b.bearingAccuracy) { x, y -> max(x, y) },
                speed = between(a.speed, b.speed) { x, y -> x + (y - x) * u }
            )
        }
    }

    private fun between(a: Float?, b: Float?, f: (Double, Double) -> Double): Float? =
        if (a == null || b == null) null else f(a.toDouble(), b.toDouble()).toFloat()

    private fun turn(a: Vec, b: Vec): Double = abs(ReplayCameraPolicy.shortestDelta(a.degrees, b.degrees))

    private fun isGap(a: LocationEntity, b: LocationEntity): Boolean =
        isPositionGap(a, b) || b.fixTime - a.fixTime > TripProfiles.MAX_GAP_MS

    private fun distance(a: LocationEntity, b: LocationEntity) = GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude)

    private fun offset(a: LocationEntity, b: LocationEntity) = Vec(
        ReplayCameraPolicy.shortestDelta(a.longitude, b.longitude) * metersPerDegreeLng(a.latitude),
        (b.latitude - a.latitude) * METERS_PER_DEGREE
    )

    private fun metersPerDegreeLng(latitude: Double) = METERS_PER_DEGREE * max(0.01, cos(Math.toRadians(latitude)))

    private const val METERS_PER_DEGREE = 111_320.0
    private const val MAX_GPS_DELTA_DEG = 50.0
}
