package com.harugon.trode.ui.replay

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.ui.ReplayPosition
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.TripProfiles
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 移動1つの経路を、進んだ距離でたどれるようにしたもの（ナビの進む向き・曲がり角）
 *
 * カメラ・矢印・再生の速さの調整が、同じ向きの求め方を使う（別々に測ると、カメラと矢印の向きがずれる）。
 *
 * 向きは時刻ではなく**進んだ距離**で測る。信号待ちで止まっている間は距離が増えないので、最後の向きのまま変わらない。
 * 3分より長く空いた点の間（[TripProfiles.MAX_GAP_MS]）はまたがず、空く前の向きを保つ（架空の向きを作らない）。
 */
class ReplayTrack private constructor(private val points: List<LocationEntity>) {
    /** 点ごとの、最初の点から経路に沿って進んだ距離 */
    private val walked = DoubleArray(points.size)

    /** 点ごとの、続いている部分（長く空いたところで区切る）の最初と最後の点の番号 */
    private val partStart = IntArray(points.size)
    private val partEnd = IntArray(points.size)

    init {
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            walked[i] = walked[i - 1] + GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude)
            partStart[i] = if (isSparse(i - 1)) i else partStart[i - 1]
        }
        for (i in points.indices.reversed()) {
            partEnd[i] = if (i == points.lastIndex || isSparse(i)) i else partEnd[i + 1]
        }
    }

    /** 経路の長さ（m） */
    val length: Double get() = walked.lastOrNull() ?: 0.0

    /** 点 [i] と次の点の間が長く空いているか */
    private fun isSparse(i: Int): Boolean = points[i + 1].fixTime - points[i].fixTime > TripProfiles.MAX_GAP_MS

    /** 時刻 [time] までに進んだ距離 */
    fun distanceAt(time: Long): Double {
        if (points.isEmpty()) return 0.0
        val next = ReplayCameraPolicy.indexAfter(points, time)
        if (next <= 0) return 0.0
        if (next >= points.size) return length
        val a = points[next - 1]
        val b = points[next]
        val f = (time - a.fixTime).toDouble() / (b.fixTime - a.fixTime)
        return walked[next - 1] + (walked[next] - walked[next - 1]) * f
    }

    /**
     * 時刻 [time] に進んでいる向き（度。経路がほとんど動いていなければ null）
     *
     * 今の位置の前後 [halfSpanM] の経路を結んだ方角。前だけを見ると曲がる手前で曲がった先を向いてしまうので、
     * 前後を同じだけ見る（角の頂点で、ちょうど半分曲がった向きになる）。
     * 端末が測った移動方位（bearing）の精度がよく、経路の向きとも合っていれば、それも混ぜる（[gpsBearing]）。
     *
     * @param leadM この距離だけ先の向きにする（カメラが回り始める分の先読み）
     */
    fun headingAt(time: Long, halfSpanM: Double, leadM: Double = 0.0): Double? {
        if (points.size < 2) return null
        val at = (ReplayCameraPolicy.indexAfter(points, time) - 1).coerceIn(0, points.lastIndex)
        val from = walked[partStart[at]]
        val to = walked[partEnd[at]]
        // 長く空いた間にいるときは、空く前の部分の終わりの向き
        val d = (min(distanceAt(time), to) + leadM).coerceIn(from, to)
        return headingAtDistance(d, halfSpanM, from, to, partStart[at], partEnd[at])
    }

    private fun headingAtDistance(d: Double, halfSpanM: Double, from: Double, to: Double, first: Int, last: Int): Double? {
        val back = max(from, d - halfSpanM)
        val ahead = min(to, d + halfSpanM)
        if (ahead - back < ReplayCameraPolicy.MIN_HEADING_DISTANCE_M) return null
        val a = positionAt(back, first, last)
        val b = positionAt(ahead, first, last)
        val chord = GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude)
        val path = if (chord >= (ahead - back) * MIN_CHORD_RATIO) {
            ReplayCameraPolicy.bearing(a.latitude, a.longitude, b.latitude, b.longitude)
        } else {
            // 折り返しでは前後が重なって向きが決まらないので、これから進む方（先がなければ来た方）だけで測る
            val here = positionAt(d, first, last)
            if (ahead - d >= d - back) ReplayCameraPolicy.bearing(here.latitude, here.longitude, b.latitude, b.longitude)
            else ReplayCameraPolicy.bearing(a.latitude, a.longitude, here.latitude, here.longitude)
        }
        // 広い範囲の向き（速い倍率）には、その瞬間の方位を混ぜない
        if (halfSpanM > MAX_GPS_SPAN_M) return path
        return gpsBearing(d, first, last)?.let { (bearing, weight) ->
            val delta = ReplayCameraPolicy.shortestDelta(path, bearing)
            // 経路と食い違うほど信じない（磁気や反射で外れた方位に振られない）
            val agreement = ((GPS_DISAGREE_DEG - abs(delta)) / (GPS_DISAGREE_DEG - GPS_AGREE_DEG)).coerceIn(0.0, 1.0)
            ReplayCameraPolicy.normalizeAngle(path + delta * weight * agreement)
        } ?: path
    }

    /** 距離 [d] での、端末が測った移動方位と混ぜる割合（前後の点の両方で信じられるときだけ） */
    private fun gpsBearing(d: Double, first: Int, last: Int): Pair<Double, Double>? {
        val i = indexAtDistance(d, first, last)
        val a = points[i]
        val b = points[i + 1]
        if (b.fixTime - a.fixTime > MAX_GPS_LEG_MS) return null
        val wa = gpsWeight(a)
        val wb = gpsWeight(b)
        if (wa <= 0.0 || wb <= 0.0) return null
        val f = fraction(d, i)
        val bearing = a.bearing!! + ReplayCameraPolicy.shortestDelta(a.bearing.toDouble(), b.bearing!!.toDouble()) * f
        return bearing to MAX_GPS_WEIGHT * (wa + (wb - wa) * f)
    }

    /** 距離 [d] の位置（点 [first]〜[last] の間で探す） */
    private fun positionAt(d: Double, first: Int, last: Int): ReplayPosition {
        val i = indexAtDistance(d, first, last)
        val a = points[i]
        val b = points[i + 1]
        val f = fraction(d, i)
        return ReplayPosition(a.latitude + (b.latitude - a.latitude) * f, GeoMath.interpolateLongitude(a.longitude, b.longitude, f))
    }

    private fun fraction(d: Double, i: Int): Double {
        val leg = walked[i + 1] - walked[i]
        return if (leg <= 0.0) 0.0 else ((d - walked[i]) / leg).coerceIn(0.0, 1.0)
    }

    /** 距離 [d] を含む、点と次の点の間の番号（[first] 以上 [last] 未満） */
    private fun indexAtDistance(d: Double, first: Int, last: Int): Int {
        var low = first
        var high = last - 1
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (walked[mid] <= d) low = mid else high = mid - 1
        }
        return low
    }

    /**
     * 曲がり角（進む順。続いている部分ごとに探し、長く空いたところは曲がり角にしない）
     *
     * 前後それぞれ [halfSpanM] の2倍の範囲を比べて、向きが [MIN_TURN_DEG] 度以上変わり、その中でいちばん大きく変わるところ。
     */
    fun turns(halfSpanM: Double): List<Turn> {
        val result = ArrayList<Turn>()
        var first = 0
        while (first < points.size) {
            val last = partEnd[first]
            val from = walked[first]
            val to = walked[last]
            var best: Turn? = null
            var d = from + halfSpanM
            while (d <= to - halfSpanM) {
                val before = headingAtDistance(d - halfSpanM, halfSpanM, from, to, first, last)
                val after = headingAtDistance(d + halfSpanM, halfSpanM, from, to, first, last)
                val delta = if (before == null || after == null) 0.0 else ReplayCameraPolicy.shortestDelta(before, after)
                val current = best
                if (current != null && d - current.distanceM > halfSpanM * 2) {
                    result += current
                    best = null
                }
                if (abs(delta) >= MIN_TURN_DEG && abs(delta) > abs(best?.degrees ?: 0.0)) best = Turn(d, delta)
                d += halfSpanM / 4
            }
            best?.let { result += it }
            first = last + 1
        }
        return result
    }

    /**
     * 曲がり角
     *
     * @property distanceM 移動の始めからの距離
     * @property degrees 曲がる角度（右が正、左が負）
     */
    data class Turn(val distanceM: Double, val degrees: Double)

    companion object {
        /** 前後を結んだ距離が経路の長さのこの割合より短ければ、折り返しとみなす */
        private const val MIN_CHORD_RATIO = 0.3

        /** 曲がり角とみなす角度 */
        const val MIN_TURN_DEG = 50.0

        /** 端末の移動方位を混ぜる割合の上限 */
        private const val MAX_GPS_WEIGHT = 0.5
        private const val MAX_GPS_LEG_MS = 15_000L
        private const val MAX_GPS_SPAN_M = 60.0
        private const val GPS_AGREE_DEG = 20.0
        private const val GPS_DISAGREE_DEG = 50.0

        /** 端末の移動方位を信じ始める・いっぱいに信じる速さ（m/s。遅いと方位は揺れるだけ） */
        private const val GPS_MIN_MPS = 1.5
        private const val GPS_FULL_MPS = 4.0

        /** これより誤差の大きい方位は使わない（度） */
        private const val GPS_MAX_ERROR_DEG = 30.0

        /** 端末が測った移動方位を信じる度合い（0〜1。方位・精度・速さのどれかがなければ 0） */
        internal fun gpsWeight(p: LocationEntity): Double {
            val speed = p.speed ?: return 0.0
            val error = p.bearingAccuracy ?: return 0.0
            if (p.bearing == null || error <= 0f) return 0.0
            val moving = ((speed - GPS_MIN_MPS) / (GPS_FULL_MPS - GPS_MIN_MPS)).coerceIn(0.0, 1.0)
            return moving * (1.0 - error / GPS_MAX_ERROR_DEG).coerceIn(0.0, 1.0)
        }

        @Volatile
        private var last: ReplayTrack? = null

        /** 移動の経路（毎フレーム呼ぶので、同じ移動なら前に作ったものを使う） */
        fun of(item: TimelineItem): ReplayTrack {
            last?.let { if (it.points === item.locations) return it }
            return ReplayTrack(item.locations).also { last = it }
        }
    }
}
