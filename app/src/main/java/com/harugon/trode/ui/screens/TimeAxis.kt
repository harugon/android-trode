package com.harugon.trode.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.RangeSliderState
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.TimePickerDialogDefaults
import androidx.compose.material3.TimePickerDisplayMode
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.TimeRange
import com.harugon.trode.timeline.VisitEdits
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.track.drawTrack
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// 時刻を直す部品（時刻の欄・時刻の入力・前後の区間を描いた時間軸）

private const val MINUTE_MS = 60_000L
private val clockFormat = DateTimeFormatter.ofPattern("H:mm")
private val dateFormat by localized { DateTimeFormatter.ofPattern(txt(R.string.eee_mmm_d), textLocale()) }

internal fun clockText(time: Long, zone: ZoneId): String = clockFormat.format(Instant.ofEpochMilli(time).atZone(zone))
internal fun dateText(time: Long, zone: ZoneId): String = dateFormat.format(Instant.ofEpochMilli(time).atZone(zone))

/** [start]〜[end] の長さ（日の終わりの 23:59:59.999 は、1分短く出ないよう翌日の 0:00 とみなす） */
internal fun spanDuration(start: Long, end: Long): Long = (if (Math.floorMod(end, MINUTE_MS) == MINUTE_MS - 1) end + 1 else end) - start

private fun floorMinute(time: Long) = time - Math.floorMod(time, MINUTE_MS)

/** 1分刻みの時間軸（[start] は分の始まり、[end] は置ける時刻の終わり） */
internal data class TimeAxis(val start: Long, val end: Long) {
    /** 目盛りの数（終わりの半端な分も1つと数える） */
    val steps: Int = ((end - start + MINUTE_MS - 1) / MINUTE_MS).toInt().coerceAtLeast(1)

    fun stepOf(time: Long): Int = Math.floorDiv(time - start, MINUTE_MS).toInt().coerceIn(0, steps)

    /** [step] 番目の時刻（[original] と同じ分なら、秒以下も元のまま） */
    fun timeAt(step: Int, original: Long): Long =
        if (step == stepOf(original)) original else min(start + step * MINUTE_MS, end)

    fun fraction(time: Long): Float = ((time - start).toFloat() / (end - start)).coerceIn(0f, 1f)

    companion object {
        /** [start]〜[end] の前後に、長さの半分（15分〜2時間）の余白を付けた軸（[allowed] の外へは広げない） */
        fun around(start: Long, end: Long, allowed: TimeRange): TimeAxis {
            val margin = ((end - start) / 2).coerceIn(15 * MINUTE_MS, 120 * MINUTE_MS)
            val from = min(start, max(allowed.start, start - margin))
            return TimeAxis(floorMinute(from), max(end, min(allowed.end, end + margin)))
        }
    }
}

/**
 * 1つの時刻の欄（時刻を押すと入力、－・＋で1分ずつ動かす）
 *
 * @param error 直せないわけ（この欄の下に出す）
 * @param fixed 動かせない時刻なら、時刻の代わりに出す言葉
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TimeField(
    label: String,
    time: Long,
    allowed: TimeRange,
    onChange: (Long) -> Unit,
    onPick: () -> Unit,
    modifier: Modifier = Modifier,
    error: String? = null,
    fixed: String? = null
) {
    val zone = LocalAppClock.current.zone()
    StatsCard(modifier) {
        Column(
            Modifier.fillMaxWidth()
                .then(if (fixed == null) Modifier.clickable(onClickLabel = txt(R.string.enter_time, label), role = Role.Button, onClick = onPick) else Modifier)
                .semantics(mergeDescendants = true) { error?.let { error(it) } }
                .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 8.dp)
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                fixed ?: clockText(time, zone),
                style = if (fixed == null) MaterialTheme.typography.displaySmallEmphasized else MaterialTheme.typography.headlineSmall,
                color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
            )
            Text(
                if (fixed == null) dateText(time, zone) else txt(R.string.decided_when_you_start_moving),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (fixed == null) Row(
            Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
        ) {
            StepButton(-1, label, time, allowed, onChange)
            StepButton(1, label, time, allowed, onChange)
        }
        error?.let {
            Text(
                it, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StepButton(minutes: Int, label: String, time: Long, allowed: TimeRange, onChange: (Long) -> Unit) {
    val moved = floorMinute(time) + minutes * MINUTE_MS
    val haptic = LocalHapticFeedback.current
    FilledTonalIconButton(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
            onChange(moved)
        },
        enabled = if (minutes < 0) moved >= allowed.start else moved <= allowed.end,
        shapes = IconButtonDefaults.shapes()
    ) {
        Icon(if (minutes < 0) Icons.Default.Remove else Icons.Default.Add, if (minutes < 0) txt(R.string.make_1_minute_earlier, label) else txt(R.string.make_1_minute_later, label))
    }
}

/** 時刻の入力（24時間。文字盤と数字の入力を切り替えられる。高さの足りない画面では数字だけ） */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ClockDialog(label: String, time: Long, onDismiss: () -> Unit, onPick: (hour: Int, minute: Int) -> Unit) {
    val zone = LocalAppClock.current.zone()
    val now = remember(time, zone) { Instant.ofEpochMilli(time).atZone(zone) }
    val state = rememberTimePickerState(now.hour, now.minute, is24Hour = true)
    val short = LocalWindowInfo.current.containerDpSize.height < 560.dp
    var typing by rememberSaveable { mutableStateOf(false) }
    TimePickerDialog(
        onDismissRequest = onDismiss,
        title = { Text(txt(R.string.time, label), Modifier.padding(bottom = 16.dp), style = MaterialTheme.typography.labelLarge) },
        confirmButton = { TextButton(onClick = { onPick(state.hour, state.minute) }) { Text(txt(R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(txt(R.string.cancel_2)) } },
        modeToggleButton = if (short) null else {
            {
                TimePickerDialogDefaults.DisplayModeToggle(
                    onDisplayModeChange = { typing = !typing }, displayMode = if (typing) TimePickerDisplayMode.Input else TimePickerDisplayMode.Picker
                )
            }
        }
    ) {
        if (typing || short) TimeInput(state, TimePickerDefaults.shapes()) else TimePicker(state, TimePickerDefaults.shapes())
    }
}

/**
 * 前後の区間を描いた時間軸。つまみで1分ずつ動かす
 *
 * @param items 軸の上に描く区間（いまの見通し）
 * @param settled [items] が、いまのつまみの時刻のものか（計算している間は薄く描く）
 * @param thumbs つまみの時刻（1つか2つ。古い順）
 * @param originals つまみの元の時刻（同じ分に戻すと、秒以下も元に戻る）
 * @param description 読み上げる今の値（例: 到着 10:30、出発 11:50）
 * @param onChange 動かしたつまみの時刻（[thumbs] と同じ並び）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeAxisSlider(
    axis: TimeAxis,
    items: List<TimelineItem>,
    thumbs: List<Long>,
    originals: List<Long>,
    names: List<String>,
    description: String,
    allowed: TimeRange,
    settled: Boolean = true,
    onChange: (List<Long>) -> Unit
) {
    val zone = LocalAppClock.current.zone()
    val haptic = LocalHapticFeedback.current
    val range = 0f..axis.steps.toFloat()
    fun move(steps: List<Float>) {
        val times = steps.mapIndexed { i, step -> axis.timeAt(step.roundToInt(), originals[i]) }
        if (times != thumbs) {
            haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            onChange(times)
        }
    }
    // 読み上げでは「何番目の目盛り」ではなく時刻で伝え、1分ずつ動かす操作を付ける
    val nudges = thumbs.flatMapIndexed { i, time ->
        listOf(-1 to txt(R.string.n1_minute_earlier), 1 to txt(R.string.n1_minute_later)).mapNotNull { (minutes, label) ->
            val moved = floorMinute(time) + minutes * MINUTE_MS
            if (moved !in allowed.start..allowed.end) null
            else CustomAccessibilityAction(txt(R.string.chosen_name_label, names[i], label)) { onChange(thumbs.toMutableList().also { it[i] = moved }); true }
        }
    }
    StatsCard {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            AxisStrip(axis, items, settled)
            Box(
                Modifier.clearAndSetSemantics {
                    contentDescription = txt(R.string.time_axis)
                    stateDescription = description
                    customActions = nudges
                }
            ) {
                val steps = (axis.steps - 1).coerceAtLeast(0)
                if (thumbs.size == 1) {
                    val state = remember(axis) { SliderState(axis.stepOf(thumbs[0]).toFloat(), steps, range) }
                    state.value = axis.stepOf(thumbs[0]).toFloat()
                    Slider(state = state, onValueChange = { move(listOf(it)) }, track = {
                        SliderDefaults.Track(sliderState = it, drawStopIndicator = null, drawTick = { _, _ -> })
                    })
                } else {
                    val (from, to) = thumbs.map { axis.stepOf(it).toFloat() }
                    val state = remember(axis) { RangeSliderState(from, to, steps, range) }
                    state.startValue = from
                    state.endValue = to
                    RangeSlider(state = state, onValueChange = { move(listOf(it.start, it.endInclusive)) }, track = {
                        SliderDefaults.Track(rangeSliderState = it, drawStopIndicator = null, drawTick = { _, _ -> })
                    })
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                for (edge in listOf(axis.start, axis.end)) {
                    Text(clockText(edge, zone), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** 計算している間の、帯の濃さ */
private const val PENDING_ALPHA = 0.35f

/** 軸の上の、前後の区間の帯（滞在は塗った帯、移動と記録なしはタイムラインと同じ跡の形。言葉は下の一覧で伝える） */
@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun AxisStrip(axis: TimeAxis, items: List<TimelineItem>, settled: Boolean) {
    val alpha by animateFloatAsState(if (settled) 1f else PENDING_ALPHA, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "axisStrip")
    val shown = items.filter { it.startTime < axis.end && it.endTime > axis.start }.map { it to activityStyle(it).color }
    // つまみの幅の半分だけ、軸の両端が内側にある
    Canvas(Modifier.fillMaxWidth().padding(horizontal = 2.dp).height(20.dp).alpha(alpha).clearAndSetSemantics {}) {
        val gap = 1.dp.toPx()
        for ((item, color) in shown) {
            val left = axis.fraction(item.startTime) * size.width + gap
            val right = axis.fraction(item.endTime) * size.width - gap
            if (right <= left) continue
            if (item.isVisit) {
                val height = 12.dp.toPx()
                drawRoundRect(color, Offset(left, center.y - height / 2), Size(right - left, height), CornerRadius(height / 3))
            } else {
                drawTrack(trackShape(item), Offset(left, center.y), Offset(right, center.y), color)
            }
        }
    }
}
