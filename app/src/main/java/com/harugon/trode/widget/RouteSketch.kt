package com.harugon.trode.widget

import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VisitSegment
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * ウィジェットに描く今日の経路の図（地図は描かない。線と点だけ。android.* に依存しない）
 *
 * 座標は緯度経度をそのまま平面に写したもの（東西は緯度に合わせて縮める）。単位は度。
 * 描く大きさに合わせるのは [fit]。
 *
 * @property strokes 移動の線（移動手段ごと。点は間引いてある）
 * @property stops 滞在した場所（中心）
 */
data class RouteSketch(
    val strokes: List<Stroke>,
    val stops: List<Point>
) {
    data class Point(val x: Double, val y: Double)

    /** 移動1回分の線 */
    data class Stroke(val mode: MovementMode, val points: List<Point>)

    /** 描くものがないか */
    val isEmpty: Boolean get() = strokes.isEmpty() && stops.isEmpty()

    /**
     * 図を幅 [width]・高さ [height] の枠に、縦横の比を保って真ん中に収める変換
     *
     * 範囲がとても狭い（同じ場所にずっといた）ときは、[RouteSketches.MIN_SPAN_DEGREES] の広さがあるものとして描く
     * （わずかな位置のずれを大きく見せない）。
     *
     * @param padding 四辺の余白（width・height と同じ単位）
     */
    fun fit(width: Float, height: Float, padding: Float): Transform {
        val all = strokes.flatMap { it.points } + stops
        if (all.isEmpty() || width <= 0f || height <= 0f) return Transform(1.0, 0.0, 0.0, width / 2.0, height / 2.0)
        val minX = all.minOf { it.x }
        val maxX = all.maxOf { it.x }
        val minY = all.minOf { it.y }
        val maxY = all.maxOf { it.y }
        val spanX = max(maxX - minX, RouteSketches.MIN_SPAN_DEGREES)
        val spanY = max(maxY - minY, RouteSketches.MIN_SPAN_DEGREES)
        val innerW = max(width - padding * 2, 1f)
        val innerH = max(height - padding * 2, 1f)
        val scale = min(innerW / spanX, innerH / spanY)
        return Transform(scale, (minX + maxX) / 2, (minY + maxY) / 2, width / 2.0, height / 2.0)
    }

    /** 図の座標を描く枠の座標にする（北が上） */
    data class Transform(val scale: Double, val centerX: Double, val centerY: Double, val originX: Double, val originY: Double) {
        fun x(p: Point): Float = (originX + (p.x - centerX) * scale).toFloat()
        fun y(p: Point): Float = (originY - (p.y - centerY) * scale).toFloat()
    }
}

object RouteSketches {

    /** 1本の線に残す点の数の上限（ウィジェットの画像は小さいので、これで十分なめらか） */
    const val MAX_POINTS_PER_STROKE = 120

    /** 図のいちばん狭い範囲（度。約100m） */
    const val MIN_SPAN_DEGREES = 0.001

    fun of(entries: List<TimelineEntry>): RouteSketch {
        val lats = entries.flatMap<TimelineEntry, Double> { e ->
            when (val s = e.segment) {
                is TripSegment -> s.points.map { it.latitude }
                is VisitSegment -> listOf(s.latitude)
                // 記録なしの区間は描かない
                else -> emptyList()
            }
        }
        if (lats.isEmpty()) return RouteSketch(emptyList(), emptyList())
        // 東西の縮み（緯度が高いほど経度1度が短い）
        val shrink = cos(lats.average() * PI / 180)
        val longitudes = entries.flatMap { e ->
            when (val s = e.segment) {
                is TripSegment -> s.points.map { it.longitude }
                is VisitSegment -> listOf(s.longitude)
                else -> emptyList()
            }
        }
        val span = GeoMath.longitudeSpan(longitudes)
        val reference = (span.start + span.endInclusive) / 2
        fun point(lat: Double, lon: Double) = RouteSketch.Point(GeoMath.unwrapLongitude(reference, lon) * shrink, lat)

        val strokes = entries.mapNotNull { e ->
            val s = e.segment as? TripSegment ?: return@mapNotNull null
            if (s.points.size < 2) return@mapNotNull null
            RouteSketch.Stroke(s.mode, thin(s.points.map { point(it.latitude, it.longitude) }, MAX_POINTS_PER_STROKE))
        }
        val stops = entries.mapNotNull { e ->
            val s = e.segment as? VisitSegment ?: return@mapNotNull null
            point(s.latitude, s.longitude)
        }
        return RouteSketch(strokes, stops)
    }

    /** 点を [max] 個以下に間引く（等間隔に選ぶ。最初と最後の点は必ず残す） */
    fun <T> thin(points: List<T>, max: Int): List<T> {
        if (points.size <= max || max < 2) return points
        val step = (points.size - 1).toDouble() / (max - 1)
        return List(max) { i -> points[(i * step).toInt().coerceAtMost(points.size - 1)] }
            .let { it.dropLast(1) + points.last() }
    }

    /**
     * ウィジェットの選択画面のプレビュー用（架空の形。実際の位置・履歴は使わない）
     *
     * 家から歩いて駅へ、電車で移動し、自転車でカフェへ寄る1日。
     */
    fun sample(): RouteSketch {
        fun p(x: Double, y: Double) = RouteSketch.Point(x * 0.001, y * 0.001)
        return RouteSketch(
            strokes = listOf(
                RouteSketch.Stroke(MovementMode.WALKING, listOf(p(0.0, 0.0), p(0.6, 0.3), p(1.1, 0.2), p(1.6, 0.7))),
                RouteSketch.Stroke(MovementMode.VEHICLE, listOf(p(1.6, 0.7), p(2.6, 1.3), p(3.8, 1.5), p(5.0, 2.3))),
                RouteSketch.Stroke(MovementMode.BICYCLE, listOf(p(5.0, 2.3), p(5.6, 1.9), p(6.1, 2.4), p(6.6, 2.1)))
            ),
            stops = listOf(p(0.0, 0.0), p(5.0, 2.3), p(6.6, 2.1))
        )
    }
}
