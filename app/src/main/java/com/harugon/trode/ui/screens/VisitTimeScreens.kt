package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EventBusy
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.TimeRange
import com.harugon.trode.timeline.VisitEdit
import com.harugon.trode.timeline.VisitEdits
import com.harugon.trode.timeline.VisitEdits.RetimeProblem
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.VisitSave
import com.harugon.trode.ui.span
import kotlinx.coroutines.delay
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min

// 滞在の時刻を変更・滞在を分割（時刻の欄と時間軸で決め、変わったあとを先に見せる）

/** 編集を保存せずに当ててみて、その日の区間（時刻順）を返す（計算できなければ null） */
internal typealias VisitPreview = suspend (VisitEdit) -> List<TimelineItem>?

/** 直した滞在と、その直前・直後の区間 */
internal data class VisitSurroundings(val before: TimelineItem?, val visit: TimelineItem, val after: TimelineItem?) {
    companion object {
        /** 時刻順の [items] から、[start]〜[end] といちばん長く重なる滞在と、その前後を探す（なければ null） */
        fun of(items: List<TimelineItem>, start: Long, end: Long): VisitSurroundings? {
            val index = items.indices.filter { items[it].isVisit }
                .maxByOrNull { min(end, items[it].endTime) - max(start, items[it].startTime) } ?: return null
            return VisitSurroundings(items.getOrNull(index - 1), items[index], items.getOrNull(index + 1))
        }
    }
}

/** いまの編集を当てた見通しの状態（前の編集の結果を、いまの編集の結果として見せない） */
internal sealed interface Forecast {
    /** 計算している */
    data object Calculating : Forecast

    /** 計算できた（[items] は時刻順の1日の区間） */
    data class Ready(val items: List<TimelineItem>) : Forecast

    /** 計算できなかった（保存した後に決まる） */
    data object Unavailable : Forecast
}

/**
 * 編集の見通し
 *
 * @property strip 時間軸に描く区間（計算している間は、前に計算できたものを薄く描いておく）
 */
internal class Outlook(val forecast: Forecast, val strip: List<TimelineItem>)

/**
 * [edit] を当てた見通し（null なら、変わらない [now] のまま）
 *
 * つまみを動かしている間は計算を間引く。結果はどの編集のものかと一緒に持ち、いまの編集のものでなければ「計算している」とする。
 */
@Composable
internal fun rememberOutlook(edit: VisitEdit?, now: List<TimelineItem>, preview: VisitPreview): Outlook {
    var done by remember(preview) { mutableStateOf<Pair<VisitEdit, List<TimelineItem>?>?>(null) }
    LaunchedEffect(edit, preview) {
        if (edit == null || done?.first == edit) return@LaunchedEffect
        delay(PREVIEW_DELAY_MS)
        done = edit to preview(edit)
    }
    val items = done?.second
    return when {
        edit == null -> Outlook(Forecast.Ready(now), now)
        done?.first != edit -> Outlook(Forecast.Calculating, items ?: now)
        items == null -> Outlook(Forecast.Unavailable, now)
        else -> Outlook(Forecast.Ready(items), items)
    }
}

private const val PREVIEW_DELAY_MS = 60L
internal val CALCULATING: String get() = txt(R.string.calculating_the_result)

/** 時刻の欄を横に並べられる幅と文字の大きさ */
private val SIDE_BY_SIDE_WIDTH = 320.dp
private const val SIDE_BY_SIDE_FONT_SCALE = 1.3f

/**
 * 到着・出発の時刻を変更
 *
 * @param items 画面を開いたときの、その日の区間（時刻順。保存するときも、これと変わっていないことを確かめる）
 * @param allowed 到着・出発を置ける範囲（[VisitEdits.retimeRange]）
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun RetimeVisitScreen(
    item: TimelineItem,
    items: List<TimelineItem>,
    allowed: TimeRange,
    preview: VisitPreview,
    onClose: () -> Unit,
    onSave: (start: Long, end: Long) -> Unit,
    save: VisitSave = VisitSave.Idle,
    onReload: () -> Unit = {},
    nested: Boolean = false
) {
    val zone = LocalAppClock.current.zone()
    var start by rememberSaveable(item.startTime, item.endTime) { mutableLongStateOf(item.startTime) }
    var end by rememberSaveable(item.startTime, item.endTime) { mutableLongStateOf(item.endTime) }
    // 最後に触った欄（長さが足りないときに、わけを出す側）と、時刻を入力している欄
    var touchedEnd by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    val problem = VisitEdits.retimeProblem(item.span, start, end, allowed)
    val edit = remember(item, start, end) { VisitEdits.retime(item.span, start, end) }
    val outlook = rememberOutlook(edit.takeIf { problem == null }, items, preview)
    val problemText = problem?.let { retimeProblemText(it, item.isOngoing, allowed, zone) }
    val onEnd = problem == RetimeProblem.AFTER_RANGE || (problem == RetimeProblem.TOO_SHORT && touchedEnd)
    fun moveStart(time: Long) { start = time; touchedEnd = false }
    fun moveEnd(time: Long) { end = time; touchedEnd = true }

    EditorScaffold(
        title = txt(R.string.change_time), subtitle = visitCaption(item, zone), onClose = onClose, nested = nested, changed = edit != null, save = save, onReload = onReload,
        action = EditorAction(if (edit == null) txt(R.string.no_changes) else txt(R.string.change_to_this_time), enabled = edit != null && problem == null) { onSave(start, end) }
    ) {
        item(key = "fields") {
            val arrival: @Composable (Modifier) -> Unit = {
                TimeField(txt(R.string.arrival), start, allowed, ::moveStart, { picking = START }, it, error = problemText.takeIf { !onEnd })
            }
            val departure: @Composable (Modifier) -> Unit = {
                TimeField(txt(R.string.departure), end, allowed, ::moveEnd, { picking = END }, it, error = problemText.takeIf { onEnd }, fixed = txt(R.string.staying).takeIf { item.isOngoing })
            }
            BoxWithConstraints {
                if (maxWidth < SIDE_BY_SIDE_WIDTH || LocalDensity.current.fontScale > SIDE_BY_SIDE_FONT_SCALE) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { arrival(Modifier); departure(Modifier) }
                } else {
                    Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        arrival(Modifier.weight(1f).fillMaxHeight())
                        departure(Modifier.weight(1f).fillMaxHeight())
                    }
                }
            }
        }
        item(key = "axis") {
            Column(Modifier.padding(top = 8.dp)) {
                val axis = TimeAxis.around(min(start, item.startTime), max(end, item.endTime), allowed)
                val ongoing = item.isOngoing
                TimeAxisSlider(
                    axis = axis, items = outlook.strip, settled = outlook.forecast is Forecast.Ready,
                    thumbs = if (ongoing) listOf(start) else listOf(start, end),
                    originals = if (ongoing) listOf(item.startTime) else listOf(item.startTime, item.endTime),
                    names = if (ongoing) listOf(txt(R.string.arrival)) else listOf(txt(R.string.arrival), txt(R.string.departure)),
                    description = txt(R.string.arrival_departure, clockText(start, zone), if (ongoing) txt(R.string.staying) else clockText(end, zone)),
                    allowed = allowed
                ) { times ->
                    if (times[0] != start) moveStart(times[0])
                    times.getOrNull(1)?.let { if (it != end) moveEnd(it) }
                }
                EditorNote(txt(R.string.you_can_change_it_within, allowedText(allowed, zone)))
            }
        }
        if (edit != null && problem == null) {
            editorSection(txt(R.string.after_the_change))
            item(key = "result") {
                DurationCard(spanDuration(start, end), timeRangeText(start, end, item.isOngoing, zone), spanDuration(item.startTime, item.endTime), timeRangeText(item, zone))
            }
            neighborChanges(items, outlook.forecast, item, start, end, zone)
        }
    }
    picking?.let { field ->
        val isStart = field == START
        ClockDialog(if (isStart) txt(R.string.arrival) else txt(R.string.departure), if (isStart) start else end, onDismiss = { picking = null }) { hour, minute ->
            picking = null
            if (isStart) moveStart(VisitEdits.withClock(item.startTime, hour, minute, zone, allowed))
            else moveEnd(VisitEdits.withClock(item.endTime, hour, minute, zone, allowed))
        }
    }
}

private const val START = "start"
private const val END = "end"

private fun allowedText(allowed: TimeRange, zone: ZoneId) =
    txt(R.string.date_time_from, dateText(allowed.start, zone), clockText(allowed.start, zone)) +
            (if (dateText(allowed.start, zone) == dateText(allowed.end, zone)) "" else "${dateText(allowed.end, zone)} ") + clockText(allowed.end, zone)

/** 直せないわけ（どうすれば直せるかが分かる、具体的な時刻で） */
internal fun retimeProblemText(problem: RetimeProblem, ongoing: Boolean, allowed: TimeRange, zone: ZoneId) = when (problem) {
    RetimeProblem.TOO_SHORT -> if (ongoing) txt(R.string.arrival_must_be_at_least_1_minute_before) else txt(R.string.leave_at_least_1_minute_between_arrival)
    RetimeProblem.BEFORE_RANGE -> txt(R.string.choose_or_later, dateText(allowed.start, zone), clockText(allowed.start, zone))
    RetimeProblem.AFTER_RANGE -> txt(R.string.choose_or_earlier, dateText(allowed.end, zone), clockText(allowed.end, zone))
}

/** 直した滞在の長さ（変更前との差も） */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DurationCard(duration: Long, range: String, before: Long, beforeRange: String) {
    val change = duration / 60_000 - before / 60_000
    StatsHeroCard(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(detailDuration(duration), style = MaterialTheme.typography.displaySmallEmphasized)
            Text(
                range + when {
                    change > 0 -> txt(R.string.min_longer, change)
                    change < 0 -> txt(R.string.min_shorter, -change)
                    else -> ""
                },
                style = MaterialTheme.typography.titleMedium
            )
            Text(txt(R.string.before_2, beforeRange, detailDuration(before)), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** 直前・直後の区間がどう変わるか */
private fun LazyListScope.neighborChanges(now: List<TimelineItem>, forecast: Forecast, item: TimelineItem, start: Long, end: Long, zone: ZoneId) {
    editorSection(txt(R.string.sections_before_and_after))
    val old = VisitSurroundings.of(now, item.startTime, item.endTime)
    val new = (forecast as? Forecast.Ready)?.let { VisitSurroundings.of(it.items, start, end) }
    // 計算できていない間は、いまの区間の名前だけを出し、時刻は書かない（古い結果を新しい時刻のものと見間違えないように）
    val pending = when {
        new != null -> null
        forecast == Forecast.Calculating -> CALCULATING
        else -> txt(R.string.couldnt_calculate_the_sections_after_the)
    }
    listOf(Triple(txt(R.string.just_before), old?.before, new?.before), Triple(txt(R.string.just_after), old?.after, new?.after)).forEachIndexed { i, (label, before, after) ->
        item(key = label) { ChangeItem(i, 2, label, before, after, pending, now, zone) }
    }
}

/** 変わる区間の1つ（[pending] は、見通しがまだ出せないときに代わりに書く文） */
@Composable
private fun ChangeItem(
    index: Int, count: Int, label: String, before: TimelineItem?, after: TimelineItem?, pending: String?, now: List<TimelineItem>, zone: ZoneId
) {
    fun describe(item: TimelineItem) = txt(R.string.pack_and_size, timeRangeText(item, zone), detailDuration(item.dayDurationMs))
    val same = before != null && after != null && before.kind == after.kind && before.startTime == after.startTime && before.endTime == after.endTime
    val icon = (after ?: before)?.let { activityStyle(it) }
    SegmentedListItem(
        shapes = ListItemDefaults.segmentedShapes(index, count),
        colors = editorItemColors(),
        overlineContent = { Text(label) },
        leadingContent = {
            if (icon == null) Icon(Icons.Default.EventBusy, contentDescription = null) else Icon(icon.icon, contentDescription = null, tint = icon.contentColor())
        },
        supportingContent = {
            Text(
                when {
                    pending != null -> pending
                    after == null -> before?.let { txt(R.string.will_be_removed, detailTitle(it), describe(it)) } ?: txt(R.string.no_records_for_this_day)
                    same -> txt(R.string.no_change_4, describe(after))
                    before == null -> describe(after)
                    before.kind == after.kind -> txt(R.string.before_3, describe(after), describe(before))
                    else -> txt(R.string.before_4, describe(after), detailTitle(before), describe(before))
                },
                // 計算が終わるたびに、下の行が動かないようにする
                minLines = 2
            )
        }
    ) { Text(if (pending != null) before?.let(::detailTitle) ?: txt(R.string.decided_automatically_after_you_save) else after?.let { knownTitle(it, now) } ?: txt(R.string.none)) }
}

/** 区間の名前（地図で見分けた電車・車などの名前は見通しに含まれないので、同じ移動手段で重なる今の区間から取る） */
internal fun knownTitle(item: TimelineItem, now: List<TimelineItem>): String = detailTitle(
    now.firstOrNull { it.kind == item.kind && it.mode == item.mode && !it.isVisit && it.startTime < item.endTime && it.endTime > item.startTime } ?: item
)

/**
 * 滞在を2件に分割（前半はいまの場所のまま、後半は位置から場所を決め直す）
 *
 * @param onSplit 分ける時刻と、保存したら続けて後半の滞在先を選ぶか
 * @param movedOn 途中で別の場所へ移った、と答えて開いたか（初めから、続けて後半の滞在先を選ぶようにしておく）
 */
@Composable
internal fun SplitVisitScreen(
    item: TimelineItem,
    items: List<TimelineItem>,
    preview: VisitPreview,
    onClose: () -> Unit,
    onSplit: (at: Long, chooseSecond: Boolean) -> Unit,
    save: VisitSave = VisitSave.Idle,
    onReload: () -> Unit = {},
    nested: Boolean = false,
    movedOn: Boolean = false
) {
    val zone = LocalAppClock.current.zone()
    val range = VisitEdits.splitRange(item.span)
    val initial = VisitEdits.splitDefault(item.span) ?: item.startTime
    var at by rememberSaveable(item.startTime) { mutableLongStateOf(initial) }
    var chooseSecond by rememberSaveable(item.startTime) { mutableStateOf(movedOn) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val valid = range != null && at in range.start..range.end
    val edit = remember(item, at) { VisitEdits.split(item.span, at) }
    val outlook = rememberOutlook(edit.takeIf { valid }, items, preview)
    val second = (outlook.forecast as? Forecast.Ready)?.items?.firstOrNull { it.isVisit && it.startTime == at }

    EditorScaffold(
        title = txt(R.string.split_stay), subtitle = visitCaption(item, zone), onClose = onClose, nested = nested, changed = at != initial || chooseSecond != movedOn,
        save = save, onReload = onReload,
        action = EditorAction(if (valid) txt(R.string.split_into_two_at, clockText(at, zone)) else txt(R.string.split), enabled = valid) { onSplit(at, chooseSecond) }
    ) {
        if (range == null) {
            item { EditorNote(txt(R.string.stays_shorter_than_2_minutes_cant_be_2)) }
            return@EditorScaffold
        }
        item(key = "field") {
            TimeField(
                txt(R.string.time_to_split), at, range, { at = it }, { picking = true },
                error = if (valid) null else txt(R.string.choose_a_time_from_to_each_part_must_be, clockText((range.start + 59_999).coerceAtMost(range.end), zone), clockText(range.end, zone))
            )
        }
        item(key = "axis") {
            Column(Modifier.padding(top = 8.dp)) {
                TimeAxisSlider(
                    axis = remember(item) { TimeAxis(item.startTime - Math.floorMod(item.startTime, 60_000L), item.endTime) },
                    items = outlook.strip, settled = outlook.forecast is Forecast.Ready, thumbs = listOf(at), originals = listOf(initial), names = listOf(txt(R.string.time_to_split)),
                    description = txt(R.string.time_to_split_2, clockText(at, zone)), allowed = range
                ) { at = it.single() }
            }
        }
        editorSection(txt(R.string.after_the_split))
        item(key = "first") {
            HalfItem(0, txt(R.string.first_part), detailTitle(item), txt(R.string.pack_and_size, timeRangeText(item.startTime, at, false, zone), detailDuration(spanDuration(item.startTime, at))), item)
        }
        item(key = "second") {
            val title = when {
                second != null -> detailTitle(second)
                outlook.forecast == Forecast.Calculating -> CALCULATING
                else -> txt(R.string.decided_automatically_after_you_save)
            }
            HalfItem(1, txt(R.string.second_part), title, txt(R.string.pack_and_size, timeRangeText(at, item.endTime, item.isOngoing, zone), detailDuration(spanDuration(at, item.endTime))), second ?: item)
        }
        item(key = "note") {
            EditorNote(txt(R.string.the_first_part_keeps_the_current_place))
        }
        item(key = "next") {
            SegmentedListItem(
                checked = chooseSecond, onCheckedChange = { chooseSecond = it },
                shapes = ListItemDefaults.segmentedShapes(0, 1), colors = editorItemColors(),
                supportingContent = { Text(txt(R.string.after_saving_opens_the_screen_to_change)) },
                trailingContent = { Switch(chooseSecond, onCheckedChange = null) }
            ) { Text(txt(R.string.then_choose_the_place_of_the_second_part)) }
        }
    }
    if (picking) ClockDialog(txt(R.string.split_2), at, onDismiss = { picking = false }) { hour, minute ->
        picking = false
        at = VisitEdits.withClock(initial, hour, minute, zone, TimeRange(item.startTime, item.endTime))
    }
}

/** 分けた片方 */
@Composable
private fun HalfItem(index: Int, label: String, title: String, detail: String, item: TimelineItem) {
    SegmentedListItem(
        shapes = ListItemDefaults.segmentedShapes(index, 2),
        colors = editorItemColors(),
        overlineContent = { Text(label) },
        leadingContent = { Icon(placeIcon(item.placeCategory), contentDescription = null, tint = activityStyle(item).contentColor()) },
        supportingContent = { Text(detail) }
    ) { Text(title) }
}
