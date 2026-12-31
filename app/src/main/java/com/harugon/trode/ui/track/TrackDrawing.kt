package com.harugon.trode.ui.track

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.hypot

/**
 * まっすぐな跡を [from] から [to] へ描く（タイムラインの縦の線・1日の距離の帯）
 *
 * @param unit 跡の形の単位1つ分の大きさ
 * @param part 行ごとに分けて描く跡の、どの部分か（null なら、これだけで1本の跡）
 */
fun DrawScope.drawTrack(shape: TrackShape, from: Offset, to: Offset, color: Color, unit: Dp = 1.dp, part: TrackPart? = null) {
    val total = hypot(to.x - from.x, to.y - from.y)
    if (total <= 0f) return
    val k = unit.toPx()
    // 進む向き（x）と、その右（y）
    val ux = (to.x - from.x) / total
    val uy = (to.y - from.y) / total
    fun at(x: Float, y: Float) = Offset(from.x + ux * x - uy * y, from.y + uy * x + ux * y)
    shape.lines.forEach { line ->
        drawLine(color, at(0f, line.offset * k), at(total, line.offset * k), strokeWidth = line.width * k)
    }
    val stamp = shape.stamp ?: return
    val marks = Path()
    val centers = if (part == null) stamp.centers(total / k) else stamp.fittedCenters(total / k, even = part == TrackPart.MIDDLE)
    // 移動の行は左の刻みで始まるので、その手前の跡は右の刻みで終える
    val first = if (part == TrackPart.START) centers.size % 2 else 0
    centers.forEachIndexed { i, center ->
        if (stamp.round) {
            drawCircle(color, radius = stamp.width / 2 * k, center = at(center * k, 0f))
        } else {
            val corners = stamp.corners(first + i)
            for (c in 0 until 4) {
                // 端の刻みが、線の端より先へはみ出さないようにする
                val p = at(((center + corners[c * 2]) * k).coerceIn(0f, total), corners[c * 2 + 1] * k)
                if (c == 0) marks.moveTo(p.x, p.y) else marks.lineTo(p.x, p.y)
            }
            marks.close()
        }
    }
    drawPath(marks, color)
}

/** 横向きの跡（1日の距離の帯の1区切り） */
@Composable
fun TrackBar(shape: TrackShape, color: Color, modifier: Modifier = Modifier, unit: Dp = 1.dp) {
    Canvas(modifier.height(unit * TrackShape.CASING_WIDTH)) {
        drawTrack(shape, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), color, unit)
    }
}
