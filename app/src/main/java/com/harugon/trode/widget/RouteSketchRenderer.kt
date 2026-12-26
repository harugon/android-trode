package com.harugon.trode.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.ui.theme.ActivityColors
import com.harugon.trode.ui.theme.DarkColorScheme
import com.harugon.trode.ui.theme.LightColorScheme
import com.harugon.trode.ui.theme.activityColors
import com.harugon.trode.ui.track.TrackShape
import kotlin.math.hypot

/**
 * 今日の経路の図を画像にする（ウィジェットは Compose で線を描けないので、画像にして載せる）
 *
 * 背景は透明。移動は手段ごとの跡の形（[TrackShape]）で、滞在した場所は縁取りした点で示す
 * （地図・タイムラインと同じ色と形）。
 */
object RouteSketchRenderer {

    /** 跡の形の単位1つ分の大きさ・縁取りの太さ・点の大きさ（dp） */
    private const val UNIT_DP = 0.72f
    private const val CASING_DP = 12f
    private const val STOP_RADIUS_DP = 5f
    private const val STOP_RING_DP = 2f

    /** 線の左右へずらした線を作るときに、点を取る間（dp） */
    private const val OFFSET_STEP_DP = 2f

    /** 図のまわりの余白（dp。縁取りと点がはみ出さないように） */
    const val PADDING_DP = 10f

    /** 画像の1辺の上限（px。ウィジェットの画像の大きさには上限があるので、大きすぎる端末でも抑える） */
    private const val MAX_SIDE_PX = 1200

    fun render(sketch: RouteSketch, widthDp: Float, heightDp: Float, density: Float, night: Boolean): Bitmap {
        val scale = minOf(density, MAX_SIDE_PX / maxOf(widthDp, heightDp, 1f))
        val w = (widthDp * scale).toInt().coerceAtLeast(1)
        val h = (heightDp * scale).toInt().coerceAtLeast(1)
        val bitmap = createBitmap(w, h)
        val canvas = Canvas(bitmap)
        val t = sketch.fit(w.toFloat(), h.toFloat(), PADDING_DP * scale)
        val paths = sketch.strokes.map { stroke ->
            stroke to Path().apply {
                stroke.points.forEachIndexed { i, p -> if (i == 0) moveTo(t.x(p), t.y(p)) else lineTo(t.x(p), t.y(p)) }
            }
        }

        // 線が交わるところで下の跡と混ざらないよう、地と同じ色で縁取ってから描く
        val casing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = CASING_DP * scale
            color = WidgetColors.surface(night)
        }
        for ((stroke, path) in paths) {
            canvas.drawPath(path, casing)
            drawTrack(canvas, path, TrackShape.of(stroke.mode), WidgetColors.mode(stroke.mode, night), UNIT_DP * scale, OFFSET_STEP_DP * scale)
        }

        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WidgetColors.surface(night) }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WidgetColors.stay(night) }
        for (p in sketch.stops) {
            canvas.drawCircle(t.x(p), t.y(p), (STOP_RADIUS_DP + STOP_RING_DP) * scale, ring)
            canvas.drawCircle(t.x(p), t.y(p), STOP_RADIUS_DP * scale, dot)
        }
        return bitmap
    }

    /** 曲がった線 [path] に沿って跡の形を描く（[k] は形の単位1つ分の px） */
    private fun drawTrack(canvas: Canvas, path: Path, shape: TrackShape, color: Int, k: Float, step: Float) {
        val measure = PathMeasure(path, false)
        val total = measure.length
        if (total <= 0f) return
        val at = FloatArray(2)
        val tan = FloatArray(2)
        /** 線の [distance] の位置から、進む向きに [x]・右に [y] ずれた点 */
        fun point(distance: Float, x: Float, y: Float): Pair<Float, Float>? {
            if (!measure.getPosTan(distance.coerceIn(0f, total), at, tan)) return null
            val length = hypot(tan[0], tan[1]).takeIf { it > 0f } ?: return null
            val ux = tan[0] / length
            val uy = tan[1] / length
            return at[0] + ux * x - uy * y to at[1] + uy * x + ux * y
        }

        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            this.color = color
        }
        for (line in shape.lines) {
            stroke.strokeWidth = line.width * k
            if (line.offset == 0f) {
                canvas.drawPath(path, stroke)
                continue
            }
            val shifted = Path()
            val count = (total / step).toInt().coerceAtLeast(1)
            var started = false
            for (i in 0..count) {
                val (x, y) = point(total * i / count, 0f, line.offset * k) ?: continue
                if (started) shifted.lineTo(x, y) else shifted.moveTo(x, y)
                started = true
            }
            canvas.drawPath(shifted, stroke)
        }

        val stamp = shape.stamp ?: return
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        stamp.centers(total / k).forEachIndexed { i, center ->
            val corners = stamp.corners(i)
            val mark = Path()
            for (c in 0 until 4) {
                val (x, y) = point(center * k, corners[c * 2] * k, corners[c * 2 + 1] * k) ?: return@forEachIndexed
                if (c == 0) mark.moveTo(x, y) else mark.lineTo(x, y)
            }
            mark.close()
            canvas.drawPath(mark, fill)
        }
    }
}

/**
 * ウィジェットの滞在・移動手段の色（ARGB。タイムライン・地図と同じ色）
 */
object WidgetColors {
    private val day: ActivityColors = activityColors(LightColorScheme, darkTheme = false, harmonize = false)
    private val dark: ActivityColors = activityColors(DarkColorScheme, darkTheme = true, harmonize = false)

    private fun of(night: Boolean): ActivityColors = if (night) dark else day

    /** ウィジェットの地の色（跡の縁取り・滞在の点の縁に使う） */
    fun surface(night: Boolean): Int = (if (night) DarkColorScheme else LightColorScheme).surface.toArgb()

    fun stay(night: Boolean): Int = of(night).visit.color.toArgb()

    fun mode(mode: MovementMode, night: Boolean): Int = when (mode) {
        MovementMode.WALKING -> of(night).walking
        MovementMode.RUNNING -> of(night).running
        MovementMode.BICYCLE -> of(night).bicycle
        MovementMode.VEHICLE -> of(night).vehicle
    }.color.toArgb()
}
