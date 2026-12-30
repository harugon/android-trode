package com.harugon.trode.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.time.inZone
import com.harugon.trode.ui.ProfilePoint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/**
 * 移動の詳細で選んでいる時刻（グラフをタップする・なぞると選ぶ。選んでいなければ null）
 *
 * 速度と高度のグラフ、地図の印で同じ時刻を共有する。なぞるたびに変わるので、読むのはグラフと地図の印だけにして、
 * 画面全体を組み立て直さない。区間を開き直したら作り直す（選び直してもらう）。
 */
@Stable
class TripCursor {
    var time: Long? by mutableStateOf(null)
}

/**
 * 移動の速度・高度の推移のグラフ
 *
 * - 横軸は移動の開始から終了まで。位置が長く途切れたところは線をつながない
 * - 右に目盛り、下に時刻、[average] があれば横線と値を左に添える
 * - [cursor] を渡すと、タップする・横になぞると時刻を選べる（いちばん近い記録の点に合わせる）。
 *   選んだ時刻に縦線と点を描き、右上の範囲の代わりに、その時刻と値を出す。選んだ縦線の近くをもう一度タップすると解除する
 * - 読み上げでは、グラフの代わりに範囲と平均を1文で伝え、選んだ時刻と値を状態として伝える。
 *   時刻は操作（後の時刻・前の時刻・解除）で選ぶ
 *
 * @param segments 途切れごとに分けた点（時刻順）
 * @param floorAtZero 縦軸を0から始めるか（速度）。高度は値の範囲に合わせる
 * @param format 値を文字にする（目盛り・平均・範囲）
 * @param cursor 選んでいる時刻（ほかのグラフ・地図と共有する）。null なら選べない
 */
@Composable
fun TripProfileChart(
    title: String,
    segments: List<List<ProfilePoint>>,
    start: Long,
    end: Long,
    color: Color,
    format: (Double) -> String,
    floorAtZero: Boolean,
    average: Double? = null,
    cursor: TripCursor? = null,
    modifier: Modifier = Modifier
) {
    val values = segments.flatten().map { it.value }
    if (values.isEmpty()) return
    val min = values.min()
    val max = values.max()
    val spoken = buildString {
        append(txt(R.string.from_to, title, format(min), format(max)))
        average?.let { append(txt(R.string.average_2, format(it))) }
    }
    val scale = ChartScale.forValues(values, floorAtZero, average)
    val grid = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val selectionColor = MaterialTheme.colorScheme.primary
    val ringColor = MaterialTheme.colorScheme.surface
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = labelColor)
    val averageStyle = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
    val zone = LocalAppClock.current.zone()
    val timeFormat = remember(zone) { SimpleDateFormat("H:mm", Locale.getDefault()).inZone(zone) }
    val spokenTimeFormat = remember(zone) { SimpleDateFormat(txt(R.string.h_mm), Locale.getDefault()).inZone(zone) }

    // 選んでいる時刻と、その時刻の値（このグラフの線がない時刻なら null）
    val selected = cursor?.time
    val selectedValue = selected?.let { ProfileCursor.valueAt(segments, it) }
    val selectedText = selectedValue?.let(format) ?: NO_VALUE
    val stepMs = ((end - start) * ProfileCursor.STEP_FRACTION).toLong().coerceAtLeast(1L)
    fun step(forward: Boolean): Boolean {
        val target = ProfileCursor.step(segments, cursor?.time, forward, stepMs) ?: return false
        cursor?.time = target.time
        return true
    }

    Column(
        modifier = modifier.fillMaxWidth().clearAndSetSemantics {
            contentDescription = spoken
            if (cursor != null) {
                selected?.let { stateDescription = txt(R.string.name_and_summary, spokenTimeFormat.format(Date(it)), selectedText) }
                customActions = listOfNotNull(
                    CustomAccessibilityAction(ACTION_NEXT) { step(forward = true) },
                    CustomAccessibilityAction(ACTION_PREVIOUS) { step(forward = false) },
                    selected?.let { CustomAccessibilityAction(ACTION_CLEAR) { cursor.time = null; true } }
                )
            }
        }
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.weight(1f))
            // 選んでいる間は、範囲の代わりに選んだ時刻と値を出す（同じ場所・同じ段階の文字なので、高さは変わらない）
            if (selected != null) {
                Text(
                    "${timeFormat.format(Date(selected))} · $selectedText",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = selectionColor
                )
            } else {
                Text("${format(min)} - ${format(max)}", style = MaterialTheme.typography.bodySmall, color = labelColor)
            }
        }
        val haptic = LocalHapticFeedback.current
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
                .height(160.dp)
                .then(if (cursor != null) Modifier.selectTime(cursor, segments, start, end, haptic) else Modifier)
        ) {
            val plotRight = size.width - CHART_LABEL_WIDTH.toPx()
            val plotBottom = size.height - CHART_BOTTOM_LABEL.toPx()
            val span = (end - start).coerceAtLeast(1L).toFloat()
            fun x(time: Long) = ((time - start) / span).coerceIn(0f, 1f) * plotRight
            fun y(value: Double) = (plotBottom - ((value - scale.low) / (scale.high - scale.low)).toFloat() * plotBottom)
                .coerceIn(0f, plotBottom)

            // 目盛り（横の点線と、右の値）
            scale.ticks.forEach { tick ->
                val ty = y(tick)
                drawLine(grid, Offset(0f, ty), Offset(plotRight, ty), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
                val text = measurer.measure(format(tick), labelStyle)
                drawText(text, topLeft = Offset(plotRight + 6.dp.toPx(), (ty - text.size.height / 2f).coerceIn(0f, plotBottom - text.size.height)))
            }
            // 時刻（始め・中ほど・終わり）
            listOf(start, start + (end - start) / 2, end).forEachIndexed { i, time ->
                val text = measurer.measure(timeFormat.format(Date(time)), labelStyle)
                val left = when (i) {
                    0 -> 0f
                    2 -> plotRight - text.size.width
                    else -> x(time) - text.size.width / 2f
                }
                drawText(text, topLeft = Offset(left, plotBottom + 2.dp.toPx()))
            }
            // 推移の線（点が1つだけの区切りは点で描く）
            segments.forEach { segment ->
                if (segment.size == 1) {
                    drawCircle(color, radius = 2.5.dp.toPx(), center = Offset(x(segment[0].time), y(segment[0].value)))
                } else {
                    val path = Path()
                    segment.forEachIndexed { i, p ->
                        if (i == 0) path.moveTo(x(p.time), y(p.value)) else path.lineTo(x(p.time), y(p.value))
                    }
                    drawPath(path, color, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
            // 平均（横線と、左上に値）
            average?.let { avg ->
                val ay = y(avg)
                drawLine(color.copy(alpha = 0.7f), Offset(0f, ay), Offset(plotRight, ay), strokeWidth = 1.dp.toPx())
                val text = measurer.measure(format(avg), averageStyle)
                drawText(text, topLeft = Offset(0f, (ay - text.size.height - 2.dp.toPx()).coerceAtLeast(0f)))
            }
            // 選んだ時刻（縦線と、線の上の点。線のない時刻なら縦線だけ）
            selected?.let { time ->
                val cx = x(time)
                drawLine(selectionColor, Offset(cx, 0f), Offset(cx, plotBottom), strokeWidth = 1.5.dp.toPx())
                selectedValue?.let { value ->
                    val center = Offset(cx, y(value))
                    drawCircle(ringColor, radius = 6.dp.toPx(), center = center)
                    drawCircle(color, radius = 4.dp.toPx(), center = center)
                }
            }
        }
    }
}

/**
 * グラフをタップする・横になぞると時刻を選ぶ（いちばん近い記録の点に合わせる）
 *
 * 縦のスクロールは一覧に任せる（横に動かしたときだけなぞる操作にする）。選んだ縦線の近くをタップすると解除する。
 */
private fun Modifier.selectTime(
    cursor: TripCursor,
    segments: List<List<ProfilePoint>>,
    start: Long,
    end: Long,
    haptic: HapticFeedback
): Modifier =
    pointerInput(cursor, segments, start, end) {
        detectTapGestures { offset ->
            val current = cursor.time
            cursor.time = if (current != null && abs(xOf(current, start, end) - offset.x) <= CLEAR_TAP_RADIUS.toPx()) {
                null
            } else {
                ProfileCursor.nearest(segments, timeAt(offset.x, start, end))?.time
            }
        }
    }.pointerInput(cursor, segments, start, end) {
        fun select(x: Float) {
            val point = ProfileCursor.nearest(segments, timeAt(x, start, end)) ?: return
            val previous = cursor.time
            cursor.time = point.time
            // なぞっている間、目盛り（移動の時間の 1/SCRUB_TICKS）を越えるたびに細かく刻む
            if (previous != null && ProfileCursor.scrubTick(previous, start, end) != ProfileCursor.scrubTick(point.time, start, end)) {
                haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            }
        }
        detectHorizontalDragGestures(onDragStart = { select(it.x) }) { change, _ ->
            change.consume()
            select(change.position.x)
        }
    }

/** グラフの横の位置にあたる時刻（線を描く範囲の外は端の時刻） */
private fun PointerInputScope.timeAt(x: Float, start: Long, end: Long): Long {
    val plotRight = (size.width - CHART_LABEL_WIDTH.toPx()).coerceAtLeast(1f)
    return start + ((x / plotRight).coerceIn(0f, 1f) * (end - start)).toLong()
}

/** 時刻にあたるグラフの横の位置 */
private fun PointerInputScope.xOf(time: Long, start: Long, end: Long): Float {
    val plotRight = (size.width - CHART_LABEL_WIDTH.toPx()).coerceAtLeast(1f)
    return ((time - start).toFloat() / (end - start).coerceAtLeast(1L)).coerceIn(0f, 1f) * plotRight
}

/** 右の目盛りの幅 */
private val CHART_LABEL_WIDTH = 64.dp

/** 下の時刻の高さ */
private val CHART_BOTTOM_LABEL = 18.dp

/** 選んだ縦線からこの距離の中をタップしたら解除する（指で押しやすい 48dp の半分） */
private val CLEAR_TAP_RADIUS = 24.dp

/** 選んだ時刻にこのグラフの線がないとき（高度が分からない時刻など） */
private val NO_VALUE: String get() = txt(R.string.no_records)

internal val ACTION_NEXT: String get() = txt(R.string.choose_a_later_time)
internal val ACTION_PREVIOUS: String get() = txt(R.string.choose_an_earlier_time)
internal val ACTION_CLEAR: String get() = txt(R.string.clear_the_selected_time)

/**
 * グラフで選んだ時刻の扱い（Compose に依存しない）
 */
internal object ProfileCursor {

    /** 読み上げの操作で時刻を進める・戻す幅（移動の時間に対する割合。端から端まで約20回） */
    const val STEP_FRACTION = 0.05

    /** なぞるときに手応えを返す目盛りの数（端から端まで。点ごとに返すと、記録の多い移動では震え続ける） */
    const val SCRUB_TICKS = 24

    /** [time] が [start]〜[end] を [SCRUB_TICKS] に分けた何番目の目盛りにあるか */
    fun scrubTick(time: Long, start: Long, end: Long): Int {
        if (end <= start) return 0
        val f = ((time - start).toDouble() / (end - start)).coerceIn(0.0, 1.0)
        return (f * SCRUB_TICKS).toInt().coerceAtMost(SCRUB_TICKS - 1)
    }

    /** [time] にいちばん近い記録の点（点がなければ null。同じだけ離れていれば先の点） */
    fun nearest(segments: List<List<ProfilePoint>>, time: Long): ProfilePoint? =
        segments.asSequence().flatten().minByOrNull { abs(it.time - time) }

    /**
     * [time] の値（線の上の値。前後の点を直線で補間する）
     *
     * 位置が途切れて線を分けたところ・線の範囲の外は、線がないので null（ほかのグラフで選んだ時刻に、このグラフの点がないとき）。
     */
    fun valueAt(segments: List<List<ProfilePoint>>, time: Long): Double? {
        val segment = segments.firstOrNull { it.isNotEmpty() && it.first().time <= time && time <= it.last().time } ?: return null
        val i = segment.indexOfFirst { it.time >= time }
        val b = segment[i]
        if (b.time == time || i == 0) return b.value
        val a = segment[i - 1]
        return a.value + (b.value - a.value) * (time - a.time) / (b.time - a.time)
    }

    /**
     * 読み上げの「後の時刻・前の時刻」で選ぶ点
     *
     * 今の時刻から [stepMs] 以上進んだ（戻った）最初の点。その先に点が足りなければ端の点、すでに端なら null。
     * 何も選んでいなければ、後へは最初の点、前へは最後の点。
     */
    fun step(segments: List<List<ProfilePoint>>, from: Long?, forward: Boolean, stepMs: Long): ProfilePoint? {
        val points = segments.flatten()
        if (points.isEmpty()) return null
        if (from == null) return if (forward) points.first() else points.last()
        return if (forward) {
            points.firstOrNull { it.time >= from + stepMs } ?: points.last().takeIf { it.time > from }
        } else {
            points.lastOrNull { it.time <= from - stepMs } ?: points.first().takeIf { it.time < from }
        }
    }
}

/**
 * 縦軸の範囲と目盛り（きりのよい刻みで3〜5本）
 */
internal data class ChartScale(val low: Double, val high: Double, val ticks: List<Double>) {
    companion object {
        /**
         * 値と平均線が収まる範囲（平均は推定の区間を含めて求めるので、測った値の範囲の外にあることもある。
         * その場合も平均線が端に張り付かず、数値と同じ高さに引けるようにする）
         */
        fun forValues(values: List<Double>, floorAtZero: Boolean, average: Double? = null): ChartScale {
            val all = values + listOfNotNull(average)
            return of(if (floorAtZero) minOf(0.0, all.min()) else all.min(), all.max())
        }

        fun of(min: Double, max: Double): ChartScale {
            val range = (max - min).takeIf { it > 0 } ?: maxOf(1.0, kotlin.math.abs(max) * 0.1)
            val step = niceStep(range / 4)
            val low = floor(min / step) * step
            val high = maxOf(ceil(max / step) * step, low + step)
            val ticks = generateSequence(low) { it + step }.takeWhile { it <= high + step / 2 }.toList()
            return ChartScale(low, high, ticks)
        }

        /** 1・2・5 × 10 の累乗のうち、[rough] 以上で最も小さい刻み */
        private fun niceStep(rough: Double): Double {
            val magnitude = Math.pow(10.0, floor(kotlin.math.log10(rough)))
            return listOf(1.0, 2.0, 5.0, 10.0).map { it * magnitude }.first { it >= rough }
        }
    }
}
