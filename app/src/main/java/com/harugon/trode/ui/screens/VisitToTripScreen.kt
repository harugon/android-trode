package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.VisitCorrections
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.UiFormats
import com.harugon.trode.ui.VisitSave
import com.harugon.trode.ui.aroundVisit
import com.harugon.trode.ui.tripEdit
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min

/**
 * 移動の一部にする（滞在をやめて、前後の移動に含める）
 *
 * 並んだ・待った・ゆっくり歩いたなど、止まっていた時間を滞在と呼ぶかは人によって違うので、わけは聞かない。
 * どの移動に含まれるかは前後の区間で決まるので、変わったあとを先に見せる。
 *
 * @param items 画面を開いたときの、その日の区間（保存するときも、前後の区間がこれと変わっていないことを確かめる）
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun VisitToTripScreen(
    item: TimelineItem,
    items: List<TimelineItem>,
    preview: VisitPreview,
    onClose: () -> Unit,
    onSave: () -> Unit,
    save: VisitSave = VisitSave.Idle,
    onReload: () -> Unit = {},
    nested: Boolean = false
) {
    val zone = LocalAppClock.current.zone()
    val around = remember(item, items) { aroundVisit(item, items) }
    val outlook = rememberOutlook(remember(item, items) { tripEdit(item, items) }, items, preview)
    val forecast = outlook.forecast
    EditorScaffold(
        title = txt(R.string.make_it_part_of_a_trip), subtitle = visitCaption(item, zone), onClose = onClose, nested = nested, save = save, onReload = onReload,
        action = EditorAction(txt(R.string.add_this_stay_to_a_trip), enabled = forecast != Forecast.Calculating && !item.isOngoing, onClick = onSave)
    ) {
        item(key = "about") {
            EditorNote(txt(R.string.use_this_for_time_you_dont_want_to_call))
        }
        editorSection(txt(R.string.current_section))
        around.forEachIndexed { i, part ->
            item(key = "part:${part.startTime}") { NowItem(part, i, around.size, zone) }
        }
        editorSection(txt(R.string.after_the_change))
        item(key = "result") { ResultCard(item, forecast, items, zone) }
        item(key = "note") {
            Column {
                if (around.none { !it.isVisit && !it.isGap }) EditorNote(txt(R.string.there_is_no_trip_before_or_after_so_this))
                EditorNote(txt(R.string.position_drift_while_you_were_still_isnt))
                if (item.continued != null) EditorNote(txt(R.string.for_a_stay_that_crosses_midnight_only))
                if (item.notes.isNotEmpty()) EditorNote(txt(R.string.the_note_for_this_stay_isnt_deleted_it))
                EditorNote(txt(R.string.recorded_locations_arent_deleted_you_can))
            }
        }
    }
}

/** いまの区間の1つ（やめる滞在には、そのことを書く） */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NowItem(part: TimelineItem, index: Int, count: Int, zone: ZoneId) {
    val style = activityStyle(part)
    SegmentedListItem(
        shapes = ListItemDefaults.segmentedShapes(index, count),
        colors = editorItemColors(),
        leadingContent = { Icon(style.icon, contentDescription = null, tint = style.contentColor()) },
        supportingContent = {
            Text(txt(R.string.range_and_duration, timeRangeText(part, zone), detailDuration(part.dayDurationMs)) + if (part.isVisit) txt(R.string.no_longer_a_stay) else "")
        }
    ) { Text(detailTitle(part)) }
}

/** 滞在を含む移動が、変更した後にどうなるか */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ResultCard(item: TimelineItem, forecast: Forecast, now: List<TimelineItem>, zone: ZoneId) {
    fun overlap(part: TimelineItem) = min(part.endTime, item.endTime) - max(part.startTime, item.startTime)
    val inside = (forecast as? Forecast.Ready)?.items?.filter { overlap(it) >= VisitCorrections.MIN_FRAGMENT_MS }.orEmpty()
    val trip = inside.filter { !it.isVisit && !it.isGap }.maxByOrNull(::overlap)
    StatsHeroCard(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when {
                forecast == Forecast.Calculating -> Text(CALCULATING, style = MaterialTheme.typography.titleMedium)
                trip == null -> Text(txt(R.string.couldnt_calculate_the_sections_after_the), style = MaterialTheme.typography.titleMedium)
                else -> {
                    Text(knownTitle(trip, now), style = MaterialTheme.typography.displaySmallEmphasized)
                    Text(timeRangeText(trip, zone), style = MaterialTheme.typography.titleMedium)
                    Text(
                        listOfNotNull(detailDuration(trip.dayDurationMs), trip.distanceMeters.takeIf { it > 0 }?.let(UiFormats::distance)).joinToString(txt(R.string.dot_separator_wide)),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    if (inside.any { it.isVisit }) Text(txt(R.string.part_of_it_remains_a_stay), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
