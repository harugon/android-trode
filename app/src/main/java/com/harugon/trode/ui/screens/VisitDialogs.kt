package com.harugon.trode.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.timeline.PoiCandidate
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.VisitNeighbors
import com.harugon.trode.ui.joinedVisit
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

// 滞在の編集（名前・場所・時刻・分ける・つなげる・自動判定に戻す）

private val hourMinute = DateTimeFormatter.ofPattern("H:mm")

private fun Long.zoned(zone: ZoneId): ZonedDateTime = Instant.ofEpochMilli(this).atZone(zone)

/** 例: 9:05〜12:30 */
fun timeRangeText(item: TimelineItem, zone: ZoneId): String = timeRangeText(item.startTime, item.endTime, item.isOngoing, zone)

private fun timeRangeText(start: Long, end: Long, ongoing: Boolean, zone: ZoneId): String =
    "${hourMinute.format(start.zoned(zone))}〜${if (ongoing) "現在" else hourMinute.format(end.zoned(zone))}"

/**
 * 滞在をタップしたときの操作の一覧。
 * 「見る」「場所」「写真」と、開閉する「滞在を修正」に分けて並べる。滞在の区切りや時刻を変える操作は、
 * 見るつもりで押してしまわないよう「滞在を修正」を開いたときだけ出す
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VisitActionsSheet(
    item: TimelineItem,
    neighbors: VisitNeighbors,
    onDismiss: () -> Unit,
    onEditPlace: () -> Unit,
    onOpenPlace: () -> Unit,
    onAssignPlace: () -> Unit,
    onRetime: () -> Unit,
    onSplit: () -> Unit,
    onJoinPrevious: () -> Unit,
    onJoinNext: () -> Unit,
    onReset: () -> Unit,
    onAddPhotos: (() -> Unit)? = null,
    onRestorePhotos: (() -> Unit)? = null,
    onEditNote: (() -> Unit)? = null
) {
    val zone = LocalAppClock.current.zone()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var editingVisit by remember(item) { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
                Text(
                    text = item.placeName ?: PlaceEntity.UNKNOWN_PLACE_NAME,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = timeRangeText(item, zone) + if (item.isVisitCorrected) "（手で直した滞在）" else "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            if (item.placeId != null) {
                SheetSection("見る")
                SheetAction(Icons.Default.History, "この場所の訪問履歴", "いつ・何回来たか", onClick = onOpenPlace)
            }

            SheetSection("場所")
            if (item.placeId != null) {
                SheetAction(Icons.Default.Edit, "場所の名前・種別を編集", "この場所のほかの訪問にも反映", onClick = onEditPlace)
            }
            SheetAction(Icons.Default.AddLocationAlt, "この滞在の場所を変更", "この時間帯の滞在先を選び直す", onClick = onAssignPlace)

            onEditNote?.let {
                SheetSection("メモ")
                SheetAction(
                    Icons.Default.EditNote,
                    if (item.notes.isEmpty()) "この訪問にメモ" else "この訪問のメモを直す",
                    "この日時の訪問だけに付く（場所のメモは訪問履歴から）",
                    onClick = it
                )
            }

            if (onAddPhotos != null || onRestorePhotos != null) {
                SheetSection("写真")
                onAddPhotos?.let { SheetAction(Icons.Default.AddPhotoAlternate, "写真を追加", "この滞在に写真を付ける", onClick = it) }
                onRestorePhotos?.let { SheetAction(Icons.Default.Restore, "外した写真を戻す", "この滞在の時間に撮った写真で、外したもの", onClick = it) }
            }

            HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
            ListItem(
                headlineContent = { Text("滞在を修正") },
                supportingContent = { Text("時刻・分割・結合" + if (item.isVisitCorrected) "・自動判定に戻す" else "") },
                leadingContent = { Icon(Icons.Default.Tune, contentDescription = null) },
                trailingContent = {
                    Icon(
                        if (editingVisit) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (editingVisit) "閉じる" else "開く"
                    )
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable { editingVisit = !editingVisit }
            )
            AnimatedVisibility(visible = editingVisit) {
                Column {
                    SheetAction(Icons.Default.AccessTime, "時刻を直す", "到着・出発の時刻", onClick = onRetime)
                    SheetAction(Icons.AutoMirrored.Filled.CallSplit, "ここで分ける", "1つの滞在を2つにする", onClick = onSplit)
                    neighbors.previous?.let { prev ->
                        SheetAction(
                            Icons.Default.Link,
                            "前の滞在とつなげる",
                            "${prev.placeName ?: PlaceEntity.UNKNOWN_PLACE_NAME}（${timeRangeText(prev, zone)}）と1つにする",
                            onClick = onJoinPrevious
                        )
                    }
                    neighbors.next?.let { next ->
                        SheetAction(
                            Icons.Default.Link,
                            "次の滞在とつなげる",
                            "${next.placeName ?: PlaceEntity.UNKNOWN_PLACE_NAME}（${timeRangeText(next, zone)}）と1つにする",
                            onClick = onJoinNext
                        )
                    }
                    if (item.isVisitCorrected) {
                        SheetAction(Icons.Default.Restore, "自動判定に戻す", "この滞在の修正を消す", onClick = onReset)
                    }
                }
            }
            Text(
                text = "直した内容は「設定 → バックアップとデータ → 編集の履歴」からいつでも取り消せます",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
            )
        }
    }
}

/** 操作シートの区切りの見出し */
@Composable
internal fun SheetSection(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 2.dp)
    )
}

@Composable
internal fun SheetAction(icon: ImageVector, title: String, subtitle: String? = null, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis) } },
        leadingContent = { Icon(icon, contentDescription = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick)
    )
}

/**
 * 滞在をつなげる前の確認（間の移動・記録なしが消え、長い方の滞在の場所になることを先に見せる）
 */
@Composable
fun JoinVisitsDialog(
    first: TimelineItem,
    second: TimelineItem,
    onDismiss: () -> Unit,
    onJoin: () -> Unit
) {
    val zone = LocalAppClock.current.zone()
    val place = joinedVisit(first, second).placeName ?: PlaceEntity.UNKNOWN_PLACE_NAME
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Link, contentDescription = null) },
        title = { Text("滞在をつなげる") },
        text = {
            Text(
                "${timeRangeText(first.startTime, second.endTime, second.isOngoing, zone)} を「$place」の1つの滞在にまとめます。" +
                        "間の移動や記録のない時間も、この滞在に変わります。\n\n" +
                        "場所は、長い方の滞在（「$place」）のものを使います。"
            )
        },
        confirmButton = { TextButton(onClick = onJoin) { Text("つなげる") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("キャンセル") } }
    )
}

/**
 * 自動判定に戻す前の確認（この時間帯に手で直した内容が消えることを先に見せる）
 */
@Composable
fun ResetVisitDialog(
    item: TimelineItem,
    onDismiss: () -> Unit,
    onReset: () -> Unit
) {
    val zone = LocalAppClock.current.zone()
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Restore, contentDescription = null) },
        title = { Text("自動判定に戻す") },
        text = {
            Text(
                "${timeRangeText(item, zone)} に手で直した内容（分割・結合・時刻・滞在先）を消して、自動判定の結果に戻します。\n\n" +
                        "場所の名前・種別はそのまま残ります。"
            )
        },
        confirmButton = { TextButton(onClick = onReset) { Text("戻す") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("キャンセル") } }
    )
}

/** 選んだ時刻（時・分）を [base] の日の時刻にする。時・分が元のままなら元の時刻（秒以下）を保つ */
@OptIn(ExperimentalMaterial3Api::class)
private fun TimePickerState.toMillis(base: Long, zone: ZoneId): Long {
    val zoned = base.zoned(zone)
    if (zoned.hour == hour && zoned.minute == minute) return base
    return zoned.withHour(hour).withMinute(minute).withSecond(0).withNano(0).toInstant().toEpochMilli()
}

/**
 * 滞在の時刻を直すダイアログ（到着・出発。進行中の滞在は到着だけ）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VisitTimeDialog(
    item: TimelineItem,
    onDismiss: () -> Unit,
    onSave: (start: Long, end: Long) -> Unit
) {
    val zone = LocalAppClock.current.zone()
    val start = item.startTime.zoned(zone)
    val end = item.endTime.zoned(zone)
    val startState = rememberTimePickerState(start.hour, start.minute, is24Hour = true)
    val endState = rememberTimePickerState(end.hour, end.minute, is24Hour = true)
    val newStart = startState.toMillis(item.startTime, zone)
    val newEnd = if (item.isOngoing) item.endTime else endState.toMillis(item.endTime, zone)
    val valid = newEnd - newStart >= 60_000L

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.AccessTime, contentDescription = null) },
        title = { Text("時刻を直す") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("到着", style = MaterialTheme.typography.labelMedium)
                TimeInput(state = startState)
                if (item.isOngoing) {
                    Text("出発: 滞在中", style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text("出発", style = MaterialTheme.typography.labelMedium)
                    TimeInput(state = endState)
                }
                Text(
                    text = if (valid) {
                        "前後の移動は、直した時刻に合わせて短く（長く）なります"
                    } else {
                        if (item.isOngoing) "滞在中です。到着は現在より1分以上前にしてください"
                        else "出発は到着の1分以上後にしてください"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (valid) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.error
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(newStart, newEnd) }, enabled = valid) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("キャンセル") } }
    )
}

/**
 * 滞在を分けるダイアログ（分ける時刻を選ぶ）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SplitVisitDialog(
    item: TimelineItem,
    onDismiss: () -> Unit,
    onSplit: (at: Long) -> Unit
) {
    val zone = LocalAppClock.current.zone()
    val mid = ((item.startTime + item.endTime) / 2).zoned(zone)
    val state = rememberTimePickerState(mid.hour, mid.minute, is24Hour = true)
    val at = state.toMillis((item.startTime + item.endTime) / 2, zone)
    val valid = at - item.startTime >= 60_000L && item.endTime - at >= 60_000L

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.AutoMirrored.Filled.CallSplit, contentDescription = null) },
        title = { Text("ここで分ける") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "${timeRangeText(item, zone)} の滞在を、選んだ時刻で2つに分けます。後半は位置から場所を当てはめ直します（違えば「この滞在の場所を変更」で選べます）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TimeInput(state = state)
                if (!valid) {
                    Text(
                        text = "分けた後の滞在がそれぞれ1分以上になる時刻を選んでください",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSplit(at) }, enabled = valid) { Text("分ける") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("キャンセル") } }
    )
}

/**
 * 滞在先を選び直すダイアログ（「正しくない」・滞在の編集・「記録の品質」の、どこから開いても同じもの）
 *
 * ありそうな候補を先に出し、離れた場所と新しい場所は「ほかの場所」を開いたときだけ出す（候補がなければ初めから開いておく）。
 *
 * @param candidates 近くの場所と距離（近い順）。null なら読み込み中
 * @param onPick 選んだ場所（null なら滞在の位置に新しい場所を作る）
 * @param onUnknown 今の場所は正しくないが、どこかは分からない（自動で決めた場所のときだけ）
 */
@Composable
fun AssignPlaceDialog(
    item: TimelineItem,
    candidates: List<Pair<PlaceEntity, Double>>?,
    onDismiss: () -> Unit,
    onPick: (placeId: Long?) -> Unit,
    onUnknown: (() -> Unit)? = null,
    facilities: List<PoiCandidate> = emptyList(),
    onPickFacility: (PoiCandidate) -> Unit = {}
) {
    val zone = LocalAppClock.current.zone()
    // 0 は「新しい場所」
    var selected by remember(item.startTime) { mutableStateOf<Long?>(null) }
    var showOthers by remember(item.startTime) { mutableStateOf(false) }
    val dimmed = MaterialTheme.colorScheme.onSurfaceVariant
    val likely = remember(candidates) {
        candidates.orEmpty().filter { (place, distance) -> !place.name.isNullOrBlank() && distance <= LIKELY_M }.take(LIKELY_COUNT)
    }
    val offered = remember(facilities, candidates, item.placeName) {
        // 前に行った場所を読み終えるまでは出さない（選んだあとで並びが変わらないように）
        if (candidates == null) return@remember emptyList()
        val known = likely.map { it.first.displayName } + item.placeName
        facilities.filterNot { it.name in known }.take(LIKELY_COUNT - likely.size)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Place, contentDescription = null) },
        title = { Text("本当はどこにいましたか？") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "${timeRangeText(item, zone)} の滞在先を選びます。場所そのもの（名前や過去の滞在）は変わりません",
                    style = MaterialTheme.typography.bodySmall,
                    color = dimmed
                )
                // 前に行った店を先に、残りを端末内のデータの近くの施設で埋める
                if (likely.isNotEmpty() || offered.isNotEmpty()) SectionLabel("近くの候補")
                likely.forEach { (place, distance) ->
                    ChoiceRow(selected == place.placeId, place.displayName, "${distance.roundToInt()}m ・ 前に行った場所") { selected = place.placeId }
                }
                offered.forEachIndexed { i, facility ->
                    ChoiceRow(selected == FACILITY - i, facility.name, "約${facility.distanceM.roundToInt()}m ・ 近くの施設（FSQ OS Places）") { selected = FACILITY - i }
                }
                if (onUnknown != null) {
                    ChoiceRow(
                        selected = selected == UNKNOWN_PLACE,
                        title = "分からない",
                        detail = "「${item.placeName ?: PlaceEntity.UNKNOWN_PLACE_NAME}」ではないと覚えて、自動で選び直す",
                        onClick = { selected = UNKNOWN_PLACE }
                    )
                }
                val hasLikely = likely.isNotEmpty() || offered.isNotEmpty()
                // 選んだあとで近くの施設が届いても、選んだものを隠さない
                fun pickOther(id: Long) { selected = id; showOthers = true }
                when {
                    candidates == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("探しています…", style = MaterialTheme.typography.bodySmall, color = dimmed)
                    }
                    hasLikely && !showOthers -> TextButton(onClick = { showOthers = true }) { Text("ほかの場所を探す") }
                    else -> {
                        SectionLabel("ほかの場所")
                        if (item.centerLatitude != null) {
                            ChoiceRow(selected == NEW_PLACE, "新しい場所", "この滞在の位置に場所を作る") { pickOther(NEW_PLACE) }
                        }
                        if (candidates.isEmpty()) Text("1km 以内にほかの場所はありません", style = MaterialTheme.typography.bodySmall, color = dimmed)
                        (candidates - likely.toSet()).forEach { (place, distance) ->
                            ChoiceRow(
                                selected = selected == place.placeId,
                                title = place.displayName,
                                detail = "${distance.roundToInt()}m" + (place.addressShort?.let { " ・ $it" } ?: ""),
                                onClick = { pickOther(place.placeId) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    selected?.let {
                        when {
                            it == UNKNOWN_PLACE -> onUnknown?.invoke()
                            it <= FACILITY -> offered.getOrNull((FACILITY - it).toInt())?.let(onPickFacility)
                            else -> onPick(it.takeUnless { id -> id == NEW_PLACE })
                        }
                    }
                },
                enabled = selected != null
            ) { Text("決定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("キャンセル") } }
    )
}

private const val NEW_PLACE = 0L
private const val UNKNOWN_PLACE = -1L

/** 近くの施設の1つ目（2つ目からは1つずつ小さい） */
private const val FACILITY = -10L

/** 「近くの候補」に出す数と、前に行った場所を出す距離（メートル） */
private const val LIKELY_COUNT = 4
private const val LIKELY_M = 150.0

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
}

@Composable
internal fun ChoiceRow(selected: Boolean, title: String, detail: String?, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
