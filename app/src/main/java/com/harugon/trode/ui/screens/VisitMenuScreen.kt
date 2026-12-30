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
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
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
    txt(R.string.time_range_2, hourMinute.format(start.zoned(zone)), if (ongoing) txt(R.string.now) else hourMinute.format(end.zoned(zone)))

/** 編集画面の見出しの下に出す、どの滞在を直しているか（例: 喫茶ノラ ・ 10月3日(土) 10:20〜12:45・2時間25分） */
internal fun visitCaption(item: TimelineItem, zone: ZoneId): String =
    txt(R.string.range_and_duration, detailTitle(item), detailSubtitle(item.startTime, item.endTime, item.isOngoing, zone, item.continued))

/** 滞在の範囲と場所が、いまどう決まっているか */
internal fun visitStatus(item: TimelineItem): String = when {
    item.isPlaceChosen -> txt(R.string.place_chosen)
    item.isVisitCorrected -> txt(R.string.stay_edited_by_you)
    item.isImported -> txt(R.string.imported_records)
    else -> txt(R.string.automatic)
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
        neighbors.previous?.let { txt(R.string.before, detailTitle(it), timeRangeText(it, zone)) },
        neighbors.next?.let { txt(R.string.after, detailTitle(it), timeRangeText(it, zone)) }
    )
    val visit = listOfNotNull(
        MenuEntry(Icons.Default.AddLocationAlt, txt(R.string.change_place), txt(R.string.choose_again_where_you_were_at_this_time), actions.assignPlace),
        MenuEntry(
            Icons.Default.AccessTime, txt(R.string.change_time),
            if (item.isOngoing) txt(R.string.you_are_still_here_so_only_the_arrival) else txt(R.string.arrival_and_departure_times), actions.retime
        ),
        MenuEntry(
            Icons.Default.JoinFull, txt(R.string.join_with_the_stay_before_or_after),
            if (sides.isEmpty()) txt(R.string.there_are_no_stays_to_join_before_or_2) else sides.joinToString("\n"), actions.join.takeIf { sides.isNotEmpty() }
        ),
        VisitEdits.splitRange(item.span).let { range ->
            MenuEntry(
                Icons.AutoMirrored.Filled.CallSplit, txt(R.string.split_stay),
                if (range == null) txt(R.string.stays_shorter_than_2_minutes_cant_be) else txt(R.string.splits_it_into_two_at_a_time_in_between), actions.split.takeIf { range != null }
            )
        },
        MenuEntry(
            Icons.AutoMirrored.Filled.DirectionsWalk, txt(R.string.make_it_part_of_a_trip),
            if (item.isOngoing) txt(R.string.cant_be_changed_during_the_stay_you_can) else txt(R.string.adds_time_you_dont_want_to_call_a_stay),
            actions.makeTrip.takeUnless { item.isOngoing }
        ),
        MenuEntry(Icons.Default.Restore, txt(R.string.set_back_to_automatic_3), txt(R.string.undoes_the_changes_you_made_to_this_time)) { confirmReset = true }.takeIf { item.isVisitCorrected }
    )
    val extras = listOfNotNull(
        MenuEntry(Icons.Default.EditNote, if (item.notes.isEmpty()) txt(R.string.write_a_note) else txt(R.string.edit_note), txt(R.string.attached_only_to_the_visit_at_this_date), actions.note),
        actions.photos?.let { MenuEntry(Icons.Default.AddPhotoAlternate, txt(R.string.add_photos), txt(R.string.can_be_added_regardless_of_when_they), it) },
        actions.restorePhotos?.let { MenuEntry(Icons.Default.Restore, txt(R.string.restore_removed_photos), txt(R.string.photos_taken_during_this_time_that_you), it) }
    )
    EditorScaffold(
        title = txt(R.string.edit_stay), subtitle = null, onClose = onClose, save = save, onReload = onReload
    ) {
        item(key = "visit") { VisitHeader(item, zone) }
        editorSection(txt(R.string.change_only_this_stay), txt(R.string.visits_on_other_days_dont_change))
        entries(visit)
        editorSection(txt(R.string.note_and_photos_for_this_stay))
        entries(extras)
        editorSection(txt(R.string.change_the_place_itself), txt(R.string.applies_to_all_visits_to_the_same_place_2))
        entries(
            listOf(
                if (item.placeId != null) MenuEntry(Icons.Default.Edit, txt(R.string.place_name_or_type), detailTitle(item), actions.editPlace)
                else MenuEntry(Icons.Default.Edit, txt(R.string.place_name_or_type), txt(R.string.the_place_isnt_decided_yet_choose_a), null)
            )
        )
        editorSection(txt(R.string.what_you_changed))
        entries(listOf(MenuEntry(Icons.Default.History, txt(R.string.edit_history), txt(R.string.review_earlier_changes_and_undo_them), actions.history)))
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
        title = { Text(txt(R.string.set_back_to_automatic_5)) },
        text = {
            Text(
                txt(R.string.undoes_the_changes_you_made_to_split, timeRangeText(item, zone))
            )
        },
        confirmButton = { TextButton(onClick = onReset) { Text(txt(R.string.set_back_to_automatic_3)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(txt(R.string.cancel_2)) } }
    )
}
