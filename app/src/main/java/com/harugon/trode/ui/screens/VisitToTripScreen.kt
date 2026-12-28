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
        title = "移動の一部にする", subtitle = visitCaption(item, zone), onClose = onClose, nested = nested, save = save, onReload = onReload,
        action = EditorAction("この滞在を移動に含める", enabled = forecast != Forecast.Calculating && !item.isOngoing, onClick = onSave)
    ) {
        item(key = "about") {
            EditorNote("並んだ・待った・ゆっくり歩いたなど、滞在と呼びたくない時間に使います。変わるのはこの日のこの時間だけで、同じ場所へのほかの訪問は変わりません。")
        }
        editorSection("いまの区間")
        around.forEachIndexed { i, part ->
            item(key = "part:${part.startTime}") { NowItem(part, i, around.size, zone) }
        }
        editorSection("変更した後")
        item(key = "result") { ResultCard(item, forecast, items, zone) }
        item(key = "note") {
            Column {
                if (around.none { !it.isVisit && !it.isGap }) EditorNote("前後に移動がないので、1つの移動にします。移動手段は後から直せます。")
                EditorNote("止まっていた間の位置の揺れは、移動の距離に足しません。")
                if (item.continued != null) EditorNote("日付をまたぐ滞在のうち、この日の分だけが変わります。")
                if (item.notes.isNotEmpty()) EditorNote("この滞在のメモは消えません。「付け先がなくなったメモ」に移るので、移動に付け直せます。")
                EditorNote("記録した位置は消えません。保存した後の「元に戻す」のほか、編集の履歴や移動の「移動手段を直す」からも滞在に戻せます。")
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
            Text("${timeRangeText(part, zone)} ・ ${detailDuration(part.dayDurationMs)}" + if (part.isVisit) " ・ 滞在をやめます" else "")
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
                trip == null -> Text("変更した後の区間を計算できませんでした。保存した後に再判定します", style = MaterialTheme.typography.titleMedium)
                else -> {
                    Text(knownTitle(trip, now), style = MaterialTheme.typography.displaySmallEmphasized)
                    Text(timeRangeText(trip, zone), style = MaterialTheme.typography.titleMedium)
                    Text(
                        listOfNotNull(detailDuration(trip.dayDurationMs), trip.distanceMeters.takeIf { it > 0 }?.let(UiFormats::distance)).joinToString(" ・ "),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    if (inside.any { it.isVisit }) Text("一部は滞在のまま残ります", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
