package com.harugon.trode.integration

import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * 移動経路を小さく送るための間引きと符号化
 *
 * - Douglas-Peucker で形を保ったまま点を減らす（許容誤差はメートル）
 * - Google の Encoded Polyline（精度 1e-5）で文字列にする。
 *   Leaflet / Mapbox / Google Maps / @mapbox/polyline などでそのまま復元できる
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object PathEncoding {

    /** 地図に描くのに十分で、GPS の揺れは落とせる程度の許容誤差 */
    const val DEFAULT_TOLERANCE_M = 10.0

    private const val EARTH_RADIUS_M = 6_371_000.0

    /**
     * Douglas-Peucker で点を間引く（始点と終点は必ず残す）
     *
     * 点は (緯度, 経度)。距離は始点付近の正距円筒図法で近似する（数km程度の区間なら十分正確）。
     */
    fun simplify(points: List<Pair<Double, Double>>, toleranceM: Double = DEFAULT_TOLERANCE_M): List<Pair<Double, Double>> {
        if (points.size < 3) return points
        val lat0 = Math.toRadians(points.first().first)
        val xy = points.map { (lat, lon) ->
            Math.toRadians(lon) * cos(lat0) * EARTH_RADIUS_M to Math.toRadians(lat) * EARTH_RADIUS_M
        }

        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.lastIndex] = true
        // 再帰ではなくスタックで処理する（長い経路でもスタックが溢れない）
        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.addLast(0 to points.lastIndex)
        while (stack.isNotEmpty()) {
            val (first, last) = stack.removeLast()
            var maxDistance = 0.0
            var index = -1
            for (i in first + 1 until last) {
                val d = distanceToSegment(xy[i], xy[first], xy[last])
                if (d > maxDistance) {
                    maxDistance = d
                    index = i
                }
            }
            if (index >= 0 && maxDistance > toleranceM) {
                keep[index] = true
                stack.addLast(first to index)
                stack.addLast(index to last)
            }
        }
        return points.filterIndexed { i, _ -> keep[i] }
    }

    /** Encoded Polyline（https://developers.google.com/maps/documentation/utilities/polylinealgorithm） */
    fun encode(points: List<Pair<Double, Double>>): String = buildString {
        var prevLat = 0L
        var prevLon = 0L
        for ((lat, lon) in points) {
            val eLat = (lat * 1e5).roundToLong()
            val eLon = (lon * 1e5).roundToLong()
            encodeValue(eLat - prevLat, this)
            encodeValue(eLon - prevLon, this)
            prevLat = eLat
            prevLon = eLon
        }
    }

    /** encode の逆（テストと受信側の参考用） */
    fun decode(encoded: String): List<Pair<Double, Double>> {
        val result = mutableListOf<Pair<Double, Double>>()
        var index = 0
        var lat = 0L
        var lon = 0L
        fun next(): Long {
            var shift = 0
            var value = 0L
            while (true) {
                val b = encoded[index++].code - 63
                value = value or ((b and 0x1f).toLong() shl shift)
                shift += 5
                if (b < 0x20) break
            }
            return if (value and 1L != 0L) (value shr 1).inv() else value shr 1
        }
        while (index < encoded.length) {
            lat += next()
            lon += next()
            result += lat / 1e5 to lon / 1e5
        }
        return result
    }

    private fun encodeValue(value: Long, out: StringBuilder) {
        var v = if (value < 0) (value shl 1).inv() else value shl 1
        while (v >= 0x20) {
            out.append(((0x20 or (v and 0x1f).toInt()) + 63).toChar())
            v = v shr 5
        }
        out.append((v.toInt() + 63).toChar())
    }

    private fun distanceToSegment(p: Pair<Double, Double>, a: Pair<Double, Double>, b: Pair<Double, Double>): Double {
        val dx = b.first - a.first
        val dy = b.second - a.second
        val lengthSq = dx * dx + dy * dy
        val t = if (lengthSq == 0.0) 0.0
        else (((p.first - a.first) * dx + (p.second - a.second) * dy) / lengthSq).coerceIn(0.0, 1.0)
        val x = a.first + t * dx - p.first
        val y = a.second + t * dy - p.second
        return sqrt(x * x + y * y)
    }
}
