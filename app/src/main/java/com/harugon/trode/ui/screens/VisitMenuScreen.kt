package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.JoinFull
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.VisitEdits
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.VisitNeighbors
import com.harugon.trode.ui.VisitSave
import com.harugon.trode.ui.span
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

// 滞在の編集メニュー（何を変えるかを、変わる範囲ごとに分けて並べる）

private val hourMinute = DateTimeFormatter.ofPattern("H:mm")

private fun Long.zoned(zone: ZoneId): ZonedDateTime = Instant.ofEpochMilli(this).atZone(zone)

/** 例: 9:05〜12:30 */
internal fun timeRangeText(item: TimelineItem, zone: ZoneId): String = timeRangeText(item.startTime, item.endTime, item.isOngoing, zone)

internal fun timeRangeText(start: Long, end: Long, ongoing: Boolean, zone: ZoneId): String =
    "${hourMinute.format(start.zoned(zone))}〜${if (ongoing) "現在" else hourMinute.format(end.zoned(zone))}"

/** 編集画面の見出しの下に出す、どの滞在を直しているか（例: 喫茶ノラ ・ 10月3日(土) 10:20〜12:45・2時間25分） */
internal fun visitCaption(item: TimelineItem, zone: ZoneId): String =
    "${detailTitle(item)} ・ ${detailSubtitle(item.startTime, item.endTime, item.isOngoing, zone, item.continued)}"

/** 滞在の範囲と場所が、いまどう決まっているか */
internal fun visitStatus(item: TimelineItem): String = when {
    item.isPlaceChosen -> "滞在先を選択済み"
    item.isVisitCorrected -> "手で直した滞在"
    item.isImported -> "取り込んだ記録"
    else -> "自動判定"
}

/** 編集メニューから開く操作（[photos] と [restorePhotos] は、写真の設定がオフなら null） */
internal class VisitMenuActions(
    val assignPlace: () -> Unit = {},
    val retime: () -> Unit = {},
    val join: () -> Unit = {},
    val split: () -> Unit = {},
    val makeTrip: () -> Unit = {},
    val reset: () -> Unit = {},
    val note: () -> Unit = {},
    val photos: (() -> Unit)? = null,
    val restorePhotos: (() -> Unit)? = null,
    val editPlace: () -> Unit = {},
    val history: () -> Unit = {}
)

/** メニューの1項目（[onClick] が null なら使えない項目で、[detail] にそのわけを書く） */
private class MenuEntry(val icon: ImageVector, val title: String, val detail: String, val onClick: (() -> Unit)?)

private fun LazyListScope.entries(entries: List<MenuEntry>) = entries.forEachIndexed { i, entry ->
    item(key = entry.title) {
        EditorItem(i, entries.size, entry.icon, entry.title, entry.detail, entry.onClick, trailing = entry.onClick?.let {
            { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) }
        })
    }
}

/**
 * 滞在を編集
 *
 * 「この滞在だけ」と「同じ場所への訪問すべて」を分けて並べ、使えない操作も隠さずにわけを添える。
 */
@Composable
internal fun VisitMenuScreen(
    item: TimelineItem,
    neighbors: VisitNeighbors,
    actions: VisitMenuActions,
    onClose: () -> Unit,
    save: VisitSave = VisitSave.Idle,
    onReload: () -> Unit = {}
) {
    val zone = LocalAppClock.current.zone()
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    val sides = listOfNotNull(
        neighbors.previous?.let { "前: ${detailTitle(it)}（${timeRangeText(it, zone)}）" },
        neighbors.next?.let { "次: ${detailTitle(it)}（${timeRangeText(it, zone)}）" }
    )
    val visit = listOfNotNull(
        MenuEntry(Icons.Default.AddLocationAlt, "滞在先を変更", "この時間にいた場所を選び直します", actions.assignPlace),
        MenuEntry(
            Icons.Default.AccessTime, "時刻を変更",
            if (item.isOngoing) "滞在中なので、到着だけ変更できます" else "到着と出発の時刻", actions.retime
        ),
        MenuEntry(
            Icons.Default.JoinFull, "前後の滞在と結合",
            if (sides.isEmpty()) "この日の前後に、結合できる滞在がありません" else sides.joinToString("\n"), actions.join.takeIf { sides.isNotEmpty() }
        ),
        VisitEdits.splitRange(item.span).let { range ->
            MenuEntry(
                Icons.AutoMirrored.Filled.CallSplit, "滞在を分割",
                if (range == null) "2分に満たない滞在は分割できません" else "途中の時刻で2件に分けます", actions.split.takeIf { range != null }
            )
        },
        MenuEntry(
            Icons.AutoMirrored.Filled.DirectionsWalk, "移動の一部にする",
            if (item.isOngoing) "滞在中は変更できません。出発してから選べます" else "並んだ・待ったなど、滞在と呼びたくない時間を前後の移動に含めます",
            actions.makeTrip.takeUnless { item.isOngoing }
        ),
        MenuEntry(Icons.Default.Restore, "自動判定に戻す", "この時間に手で変えた内容を取り消します") { confirmReset = true }.takeIf { item.isVisitCorrected }
    )
    val extras = listOfNotNull(
        MenuEntry(Icons.Default.EditNote, if (item.notes.isEmpty()) "メモを書く" else "メモを直す", "この日時の訪問だけに付きます", actions.note),
        actions.photos?.let { MenuEntry(Icons.Default.AddPhotoAlternate, "写真を追加", "撮った時刻に関係なく付けられます", it) },
        actions.restorePhotos?.let { MenuEntry(Icons.Default.Restore, "外した写真を戻す", "この時間に撮った写真のうち、外したもの", it) }
    )
    EditorScaffold(
        title = "滞在を編集", subtitle = "変わる範囲ごとに分けています", onClose = onClose, save = save, onReload = onReload
    ) {
        item(key = "visit") { VisitHeader(item, zone) }
        editorSection("この滞在だけを変更", "ほかの日の訪問は変わりません")
        entries(visit)
        editorSection("この滞在のメモ・写真")
        entries(extras)
        editorSection("場所そのものを変更", "過去の訪問も含めて、同じ場所への訪問すべてに反映します")
        entries(
            listOf(
                if (item.placeId != null) MenuEntry(Icons.Default.Edit, "場所の名前・種別", detailTitle(item), actions.editPlace)
                else MenuEntry(Icons.Default.Edit, "場所の名前・種別", "場所がまだ決まっていません。先に「滞在先を変更」で場所を選んでください", null)
            )
        )
        editorSection("変更した内容")
        entries(listOf(MenuEntry(Icons.Default.History, "編集の履歴", "これまでの変更を確かめて、取り消せます", actions.history)))
    }
    if (confirmReset) ResetVisitDialog(item, onDismiss = { confirmReset = false }) {
        confirmReset = false
        actions.reset()
    }
}

/** 直す滞在（場所の絵・名前・日付と時刻・いまの決まり方） */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun VisitHeader(item: TimelineItem, zone: ZoneId) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics(mergeDescendants = true) { heading() },
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = MaterialShapes.Cookie9Sided.toShape(), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(64.dp)
        ) {
            Icon(placeIcon(item.placeCategory), contentDescription = null, modifier = Modifier.padding(18.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(detailTitle(item), style = MaterialTheme.typography.titleLargeEmphasized)
            Text(
                detailSubtitle(item.startTime, item.endTime, item.isOngoing, zone, item.continued),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
                Text(visitStatus(item), Modifier.padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** 自動判定に戻す前の確認（この時間帯に手で直した内容が消えることを先に見せる） */
@Composable
internal fun ResetVisitDialog(item: TimelineItem, onDismiss: () -> Unit, onReset: () -> Unit) {
    val zone = LocalAppClock.current.zone()
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Restore, contentDescription = null) },
        title = { Text("自動判定に戻しますか？") },
        text = {
            Text(
                "${timeRangeText(item, zone)} に手で変えた内容（分割・結合・時刻・滞在先）を取り消して、自動判定の結果に戻します。" +
                        "場所の名前と種別は変わりません。"
            )
        },
        confirmButton = { TextButton(onClick = onReset) { Text("自動判定に戻す") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("キャンセル") } }
    )
}
