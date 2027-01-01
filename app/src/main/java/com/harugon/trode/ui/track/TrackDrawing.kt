package com.harugon.trode.ui.track

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.hypot

/** 刻みの角の丸み（[TrackShape] の単位。線の丸い端と並べても、刻みだけが角ばって見えないようにする） */
private const val STAMP_CORNER = 1f

/**
 * まっすぐな跡を [from] から [to] へ描く（タイムラインの縦の線・1日の距離の帯）
 *
 * 線の端は丸くする。丸みの分も [from] と [to] の間に収め、両端より先へはみ出さない。
 *
 * @param unit 跡の形の単位1つ分の大きさ
 */
fun DrawScope.drawTrack(shape: TrackShape, from: Offset, to: Offset, color: Color, unit: Dp = 1.dp) {
    val total = hypot(to.x - from.x, to.y - from.y)
    if (total <= 0f) return
    val k = unit.toPx()
    // 進む向き（x）と、その右（y）
    val ux = (to.x - from.x) / total
    val uy = (to.y - from.y) / total
    fun at(x: Float, y: Float) = Offset(from.x + ux * x - uy * y, from.y + uy * x + ux * y)
    shape.lines.forEach { line ->
        val y = line.offset * k
        // 太さより短い線は、長さに合わせて細くする（丸だけになって、はみ出さないように）
        val width = (line.width * k).coerceAtMost(total)
        drawLine(color, at(width / 2, y), at(total - width / 2, y), strokeWidth = width, cap = StrokeCap.Round)
    }
    val stamp = shape.stamp ?: return
    val centers = stamp.centers(total / k)
    if (stamp.round) {
        centers.forEach { drawCircle(color, radius = stamp.width / 2 * k, center = at(it * k, 0f)) }
        return
    }
    val marks = Path()
    centers.forEachIndexed { i, center ->
        val corners = stamp.corners(i)
        for (c in 0 until 4) {
            // 端の刻みが、線の端より先へはみ出さないようにする
            val p = at(((center + corners[c * 2]) * k).coerceIn(0f, total), corners[c * 2 + 1] * k)
            if (c == 0) marks.moveTo(p.x, p.y) else marks.lineTo(p.x, p.y)
        }
        marks.close()
    }
    val paint = Paint().apply {
        this.color = color
        pathEffect = PathEffect.cornerPathEffect(STAMP_CORNER * k)
    }
    drawIntoCanvas { it.drawPath(marks, paint) }
}

/** 横向きの跡（1日の距離の帯の1区切り） */
@Composable
fun TrackBar(shape: TrackShape, color: Color, modifier: Modifier = Modifier, unit: Dp = 1.dp) {
    Canvas(modifier.height(unit * TrackShape.CASING_WIDTH)) {
        drawTrack(shape, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), color, unit)
    }
}
