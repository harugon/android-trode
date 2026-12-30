package com.harugon.trode.ui

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.PressureSampleEntity
import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.timeline.TrackAltitudes

/** グラフの1点（時刻と値） */
data class ProfilePoint(val time: Long, val value: Double)

/** 移動の途中にいた位置（グラフで選んだ時刻の地点を地図に示す） */
data class TripPosition(val latitude: Double, val longitude: Double)

/**
 * 移動の速度・高度の推移（移動の詳細のグラフ）
 *
 * @property speed 速度（km/h）。位置が長く途切れたところで線を分ける（途切れた間を線でつながない）
 * @property altitude 高度（m。海面からの高さ。記録の古い移動では楕円体からの高さ。TrackAltitudes）。高度の分かる点だけ
 * @property climb 累積の上り・下りと、最高・最低地点（気圧で高さをならせた移動で、はっきりした上り下りがあるときだけ）
 * @property maxSpeedKmh 最高速度（速度の分かる点がなければ null）
 * @property modalSpeedKmh 最も長く出ていた速度（止まっていた時間は除く。[TripProfiles.MODAL_BIN_KMH] 刻みの中央の値）
 */
data class TripProfile(
    val speed: List<List<ProfilePoint>>,
    val altitude: List<List<ProfilePoint>>,
    val maxSpeedKmh: Double?,
    val modalSpeedKmh: Double?,
    val climb: TripClimb? = null
) {
    val hasSpeed: Boolean get() = speed.sumOf { it.size } >= 2
    val hasAltitude: Boolean get() = altitude.sumOf { it.size } >= 2
}

/**
 * 移動の上り下り
 *
 * @property up / down 累積の上り・下り（m。TrackAltitudes.MIN_CLIMB_M 以上の上下だけを、続けて記録できた区間ごとに数えて足す）
 * @property highest / lowest 最高・最低地点の時刻と高さ
 */
data class TripClimb(val up: Double, val down: Double, val highest: ProfilePoint, val lowest: ProfilePoint)

/**
 * 移動の点から、速度・高度の推移を作る（純粋な計算。JVM のテストで確かめる）
 */
object TripProfiles {

    /** これより長く位置が途切れたら、線を分ける */
    const val MAX_GAP_MS = 3 * 60 * 1000L

    /** これより速い値は測位の飛びとみなして使わない */
    const val MAX_SPEED_KMH = 400.0

    /** 最頻速度を数える刻み */
    const val MODAL_BIN_KMH = 5.0

    /** これより遅いときは止まっていたとみなし、最頻速度に数えない */
    const val STOPPED_KMH = 2.0

    /**
     * @param pressure 移動の間の気圧（あれば、高さの揺れをならし、累積の上り・下りも求める。前後に少し広げて渡す）
     */
    fun of(points: List<LocationEntity>, pressure: List<PressureSampleEntity> = emptyList()): TripProfile {
        val sorted = points.sortedBy { it.fixTime }
        val speed = splitAtGaps(speeds(sorted))
        // 海面からの高さ（ない点は同じ移動の点から求める。TrackAltitudes）
        val fused = TrackAltitudes.withPressure(sorted, pressure)
        val heights = fused ?: TrackAltitudes.of(sorted)
        val profile = sorted.mapIndexedNotNull { i, p -> heights[i]?.let { ProfilePoint(p.fixTime, it) } }
        val altitude = splitAtGaps(profile)
        return TripProfile(
            speed = speed,
            altitude = altitude,
            maxSpeedKmh = speed.flatten().maxOfOrNull { it.value },
            modalSpeedKmh = modalSpeed(speed),
            // GPS だけの高さは揺れが大きく、足すと水増しされるので、上り下りは出さない
            climb = if (fused == null) null else climbOf(altitude)
        )
    }

    /**
     * @param segments 途切れたところで分けた高さ（[splitAtGaps]）。途切れた間（トンネルなど）の道の高さは測れていないので、
     *   前後の高さの差は上り下りに数えない（グラフの線も、そこで切れている）
     */
    private fun climbOf(segments: List<List<ProfilePoint>>): TripClimb? {
        val climbs = segments.map { segment -> TrackAltitudes.climb(segment.map { it.value }) }
        val up = climbs.sumOf { it.up }
        val down = climbs.sumOf { it.down }
        if (up == 0.0 && down == 0.0) return null
        val points = segments.flatten()
        return TripClimb(up, down, points.maxBy { it.value }, points.minBy { it.value })
    }

    /**
     * 各点の速度（km/h）
     *
     * 端末が測った速度（ドップラー）があればそれを使い、なければ1つ前の点からの距離と時間で求める。
     * 先頭の点で速度がなければ使わない。測位の飛びで極端に速くなった値も使わない。
     */
    private fun speeds(points: List<LocationEntity>): List<ProfilePoint> =
        points.mapIndexedNotNull { i, p ->
            val measured = p.speed?.takeIf { it >= 0f }?.let { it * 3.6 }
            val kmh = measured ?: points.getOrNull(i - 1)?.let { prev ->
                val dt = p.fixTime - prev.fixTime
                if (dt <= 0 || dt > MAX_GAP_MS) null
                else GeoMath.distance(prev.latitude, prev.longitude, p.latitude, p.longitude) / (dt / 1000.0) * 3.6
            }
            kmh?.takeIf { it <= MAX_SPEED_KMH }?.let { ProfilePoint(p.fixTime, it) }
        }

    /**
     * [time] にいた位置（グラフで選んだ時刻の地点を、地図に印で示す）
     *
     * 前後の点を時刻の割合で直線に補間する。地図の経路も同じ点を直線で結んで描くので、印は描いた線の上に乗る
     * （位置が取れずに前後を結んだ区間でも、地図の破線の上を進む）。移動の範囲の外は端の点にする。
     *
     * @param points 時刻順の点（TimelineItem.locations）
     * @return 点がなければ null
     */
    fun positionAt(points: List<LocationEntity>, time: Long): TripPosition? {
        val first = points.firstOrNull() ?: return null
        val last = points.last()
        if (time <= first.fixTime) return TripPosition(first.latitude, first.longitude)
        if (time >= last.fixTime) return TripPosition(last.latitude, last.longitude)
        // points[low].fixTime <= time < points[high].fixTime を保って、前後の点を二分探索で探す
        var low = 0
        var high = points.lastIndex
        while (high - low > 1) {
            val mid = (low + high) ushr 1
            if (points[mid].fixTime <= time) low = mid else high = mid
        }
        val a = points[low]
        val b = points[high]
        val f = (time - a.fixTime).toDouble() / (b.fixTime - a.fixTime)
        return TripPosition(a.latitude + (b.latitude - a.latitude) * f, GeoMath.interpolateLongitude(a.longitude, b.longitude, f))
    }

    /** 時刻の間が [MAX_GAP_MS] より空いたところで分ける */
    private fun splitAtGaps(points: List<ProfilePoint>): List<List<ProfilePoint>> {
        val result = mutableListOf<MutableList<ProfilePoint>>()
        points.forEach { p ->
            val current = result.lastOrNull()
            if (current == null || p.time - current.last().time > MAX_GAP_MS) result += mutableListOf(p)
            else current += p
        }
        return result
    }

    /** 隣り合う点の間の時間を重みにして、最も長く出ていた速度の刻みを選ぶ */
    private fun modalSpeed(segments: List<List<ProfilePoint>>): Double? {
        val weights = mutableMapOf<Int, Long>()
        segments.forEach { segment ->
            segment.zipWithNext { a, b ->
                val kmh = (a.value + b.value) / 2
                if (kmh >= STOPPED_KMH) {
                    val bin = (kmh / MODAL_BIN_KMH).toInt()
                    weights[bin] = (weights[bin] ?: 0L) + (b.time - a.time)
                }
            }
        }
        val bin = weights.maxByOrNull { it.value }?.key ?: return null
        return (bin + 0.5) * MODAL_BIN_KMH
    }
}
