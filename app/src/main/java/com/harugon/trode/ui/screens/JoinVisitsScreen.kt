package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.VisitEdits
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.VisitSave
import com.harugon.trode.ui.span
import java.time.ZoneId

/**
 * 滞在を結合（隣の滞在と、間の移動・記録なしを1つの滞在にする）
 *
 * @param previous 前の滞在から [item] まで（時刻順。前に滞在がなければ空）
 * @param next [item] から次の滞在まで（時刻順。次に滞在がなければ空）
 * @param onJoin 結合する区間と、場所を残す滞在
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun JoinVisitsScreen(
    item: TimelineItem,
    previous: List<TimelineItem>,
    next: List<TimelineItem>,
    onClose: () -> Unit,
    onJoin: (parts: List<TimelineItem>, keep: TimelineItem) -> Unit,
    save: VisitSave = VisitSave.Idle,
    onReload: () -> Unit = {},
    nested: Boolean = false
) {
    val zone = LocalAppClock.current.zone()
    // 前と次のどちらもあるときは、間が短い方を初めに選んでおく
    var side by rememberSaveable(item.startTime) {
        mutableIntStateOf(if (previous.isEmpty() || (next.isNotEmpty() && gapOf(next) < gapOf(previous))) 1 else 0)
    }
    // 読み直して選んでいた側の相手がいなくなったら、もう一方を出す
    val parts = if (previous.isEmpty() || (side == 1 && next.isNotEmpty())) next else previous
    val first = parts.firstOrNull()
    val last = parts.lastOrNull()
    val samePlace = first != null && last != null && first.placeId != null && first.placeId == last.placeId
    var keepLast by rememberSaveable(item.startTime, side) {
        mutableStateOf(first != null && last != null && VisitEdits.longer(first.span, last.span) != first.span)
    }
    val keep = if (keepLast) last else first
    EditorScaffold(
        title = txt(R.string.join_stays), subtitle = visitCaption(item, zone), onClose = onClose, nested = nested, save = save, onReload = onReload,
        action = EditorAction(if (keep == null) txt(R.string.join) else txt(R.string.join_into_one_stay_at, detailTitle(keep)), enabled = keep != null) { if (keep != null) onJoin(parts, keep) }
    ) {
        if (first == null || last == null || keep == null) {
            item { EditorNote(txt(R.string.there_are_no_stays_to_join_before_or)) }
            return@EditorScaffold
        }
        if (previous.isNotEmpty() && next.isNotEmpty()) {
            editorSection(txt(R.string.join_with_which_one))
            item(key = "side") {
                ChoiceButtons(
                    listOf(txt(R.string.previous_stay), txt(R.string.next_stay)), side, { side = it }, Modifier.padding(bottom = 8.dp)
                )
            }
        }
        editorSection(txt(R.string.section_to_join), txt(R.string.earliest_first))
        parts.forEachIndexed { i, part ->
            item(key = "part:${part.startTime}") { PartItem(part, i, parts.size, zone) }
        }
        if (!samePlace) {
            editorSection(txt(R.string.place_to_keep), txt(R.string.the_place_of_the_longer_stay_is_selected))
            item(key = "keep") {
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    listOf(first, last).forEachIndexed { i, visit ->
                        ChoiceItem(
                            i, 2, selected = keep == visit, title = detailTitle(visit), detail = txt(R.string.range_and_duration, timeRangeText(visit, zone), detailDuration(visit.dayDurationMs))
                        ) { keepLast = i == 1 }
                    }
                }
            }
        }
        editorSection(txt(R.string.after_joining))
        item(key = "result") {
            val result = remember(first, last) { VisitEdits.join(first.span, last.span, keep.placeId).corrections.single() }
            StatsHeroCard(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(detailDuration(spanDuration(result.startTime, result.endTime)), style = MaterialTheme.typography.displaySmallEmphasized)
                    Text(timeRangeText(result.startTime, result.endTime, result.openEnd, zone), style = MaterialTheme.typography.titleMedium)
                    Text(detailTitle(keep), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        item(key = "note") {
            EditorNote(txt(R.string.trips_and_times_without_records_in))
        }
    }
}

/** 2つの滞在の間の長さ */
private fun gapOf(parts: List<TimelineItem>): Long = parts.last().startTime - parts.first().endTime

/** 結合する1区間（滞在は濃く、間の移動・記録なしは控えめに） */
@Composable
private fun PartItem(part: TimelineItem, index: Int, count: Int, zone: ZoneId) {
    SegmentedListItem(
        shapes = ListItemDefaults.segmentedShapes(index, count),
        colors = editorItemColors(),
        leadingContent = { Icon(activityStyle(part).icon, contentDescription = null, tint = activityStyle(part).contentColor()) },
        supportingContent = { Text(txt(R.string.range_and_duration, timeRangeText(part, zone), detailDuration(part.dayDurationMs)) + if (part.isVisit) "" else txt(R.string.becomes_part_of_the_stay)) }
    ) { Text(detailTitle(part)) }
}

/** 1つを選ぶ、つながった項目（[number] は、地図の印と見比べるための番号） */
@Composable
internal fun ChoiceItem(
    index: Int,
    count: Int,
    selected: Boolean,
    title: String,
    detail: String?,
    number: Int? = null,
    onClick: () -> Unit
) {
    SegmentedListItem(
        selected = selected, onClick = onClick, modifier = Modifier.semantics { role = Role.RadioButton },
        shapes = ListItemDefaults.segmentedShapes(index, count),
        colors = editorItemColors(),
        leadingContent = { RadioButton(selected, onClick = null) },
        supportingContent = detail?.let { { Text(it) } },
        trailingContent = number?.let { { MapNumber(it) } }
    ) { Text(title) }
}

/** 地図の印に添えた番号と同じもの */
@Composable
private fun MapNumber(number: Int) = Surface(shape = CircleShape, color = MaterialTheme.colorScheme.inverseSurface) {
    Box(
        Modifier.defaultMinSize(minWidth = 24.dp, minHeight = 24.dp).clearAndSetSemantics { contentDescription = txt(R.string.number_on_the_map, number) },
        contentAlignment = Alignment.Center
    ) {
        Text("$number", style = MaterialTheme.typography.labelMedium)
    }
}
