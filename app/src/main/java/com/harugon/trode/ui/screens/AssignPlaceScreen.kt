package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.PoiCandidate
import com.harugon.trode.timeline.PoiSource
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.UiFormats
import com.harugon.trode.ui.VisitSave
import com.harugon.trode.ui.components.AppLoadingIndicator
import com.harugon.trode.ui.components.SingleLinePlaceholder
import kotlin.math.roundToInt

/** 滞在先として選んだもの */
internal sealed interface PlaceAnswer {
    /** 前に行った場所 */
    data class Known(val placeId: Long) : PlaceAnswer

    /** 端末内のデータの、近くの施設 */
    data class Facility(val poi: PoiCandidate) : PlaceAnswer

    /** 滞在の位置に作る、新しい場所 */
    data object New : PlaceAnswer

    /** 自動で決めた、現在の滞在先で合っている（特定できていなければ、このままでよい） */
    data object Correct : PlaceAnswer

    /** 今の候補ではない（どこかは決めずに、自動で選び直す） */
    data object NotHere : PlaceAnswer

    /** 決めずに、後で確かめる（記録は変えない） */
    data object Hold : PlaceAnswer
}

/** 選べる1行（[key] は選んだ印を覚える名前。候補が後から届いて並びが変わっても、選んだものがずれない） */
private class PlaceRow(
    val key: String, val title: String, val detail: String, val answer: PlaceAnswer, val confirm: String, vararg val words: String?,
    val position: Pair<Double, Double>? = null, val category: String? = null
)

/**
 * 滞在先を変更（タイムラインの編集・「修正する」・記録の確認の、どこから開いても同じもの）
 *
 * 選んだだけでは変わらず、下のボタンで1回だけ保存する。候補の絞り込みは出ている候補の中だけで行い、外へ問い合わせない。
 *
 * @param candidates 近くの場所と距離（近い順）。null なら読み込み中
 * @param allowNotHere 「今の候補ではない」と答えられるか（自動で決めた場所のときだけ。特定できていない場所には出さない）
 * @param map 候補の上に出す地図（滞在の位置と近くの候補。選んだ候補は、ほかの場所のものでも出す。null なら出さない）
 * @param asking この滞在先を確かめている途中か（現在の滞在先で合っている・今回は保留する、とも答えられる）
 */
@Composable
internal fun AssignPlaceScreen(
    item: TimelineItem,
    candidates: List<Pair<PlaceEntity, Double>>?,
    facilities: List<PoiCandidate>,
    onClose: () -> Unit,
    onAnswer: (PlaceAnswer) -> Unit,
    allowNotHere: Boolean = false,
    asking: Boolean = false,
    save: VisitSave = VisitSave.Idle,
    onReload: () -> Unit = {},
    nested: Boolean = false,
    map: PlaceMap? = null
) {
    val zone = LocalAppClock.current.zone()
    val current = detailTitle(item)
    var selected by rememberSaveable(item.startTime) { mutableStateOf<String?>(null) }
    var query by rememberSaveable(item.startTime) { mutableStateOf("") }
    var showAll by rememberSaveable(item.startTime) { mutableStateOf(false) }
    var showAllNear by rememberSaveable(item.startTime) { mutableStateOf(false) }

    val near = remember(candidates, facilities, item.placeName) { nearRows(candidates, facilities, item.placeName) }
    val others = remember(candidates, near) {
        candidates.orEmpty().map { (place, distance) -> placeRow(place, distance) }.filterNot { row -> near.any { it.key == row.key } }
    }
    val fallback = listOfNotNull(
        PlaceRow(NEW, txt(R.string.new_place), txt(R.string.create_a_new_place_at_the_position_of), PlaceAnswer.New, txt(R.string.change_to_a_new_place)).takeIf { item.centerLatitude != null },
        PlaceRow(NOT_HERE, txt(R.string.none_of_the_current_candidates), txt(R.string.record_that_it_wasnt_and_choose_again, current), PlaceAnswer.NotHere, txt(R.string.record_that_it_wasnt, current)).takeIf { allowNotHere && !item.isPlaceUnknown },
        PlaceRow(HOLD, txt(R.string.put_off_for_now), txt(R.string.records_arent_changed_you_can_check_it), PlaceAnswer.Hold, txt(R.string.put_off_for_now)).takeIf { asking }
    )
    val keep = when {
        !asking || item.placeId == null -> null
        item.isPlaceUnknown -> PlaceRow(CURRENT, current, txt(R.string.choose_this_if_you_dont_need_to_decide, UNKNOWN_PLACE), PlaceAnswer.Correct, KEEP_UNKNOWN)
        else -> PlaceRow(CURRENT, current, txt(R.string.choose_this_if_it_is_correct, visitStatus(item)), PlaceAnswer.Correct, txt(R.string.is_correct, current))
    }
    val picked = (listOfNotNull(keep) + near + others + fallback).firstOrNull { it.key == selected }
    fun matching(rows: List<PlaceRow>) = if (query.isBlank()) rows
    else rows.filter { row -> (row.words.toList() + row.title).any { it?.contains(query.trim(), ignoreCase = true) == true } }
    val nearShown = matching(near)
    val othersShown = matching(others)
    val stay = item.centerLatitude?.let { latitude -> item.centerLongitude?.let { latitude to it } }
    val shownOnMap = map != null && stay != null
    // 続きを開くまでは、近い数件だけを出す（地図の番号も、出している分だけ）
    val nearVisible = collapse(near, LIKELY_COUNT, showAllNear, selected)
    // 番号は近くの候補だけに付ける（一覧を絞り込んでも変えない）
    fun numberOf(row: PlaceRow) = if (shownOnMap) near.indexOf(row).takeIf { it >= 0 }?.plus(1) else null
    val pins = remember(nearVisible, picked?.key, shownOnMap) {
        (nearVisible + listOfNotNull(picked?.takeIf { it !in nearVisible })).mapNotNull { row ->
            row.position?.let { (latitude, longitude) -> PlacePin(row.key, row.title, latitude, longitude, numberOf(row), row.category) }
        }
    }
    val radius = remember(item) { stayRadius(item) }

    EditorScaffold(
        title = txt(R.string.change_place), subtitle = visitCaption(item, zone), onClose = onClose, nested = nested, changed = picked != null, save = save, onReload = onReload,
        action = EditorAction(picked?.confirm ?: txt(R.string.choose_where_you_stayed), enabled = picked != null) { picked?.let { onAnswer(it.answer) } },
        pane = if (map == null || stay == null) null else {
            { modifier -> map(PlaceMapState(stay.first, stay.second, radius, pins, selected) { if (!save.isBusy) selected = it }, modifier) }
        }
    ) {
        editorSection(txt(R.string.current_place))
        if (keep != null) rows(listOf(keep), selected) { selected = it }
        else item(key = "current") {
            SegmentedListItem(
                shapes = ListItemDefaults.segmentedShapes(0, 1), colors = editorItemColors(),
                leadingContent = { Icon(placeIcon(item.placeCategory), contentDescription = null, tint = activityStyle(item).contentColor()) },
                supportingContent = { Text(visitStatus(item)) }
            ) { Text(current) }
        }
        if (near.size + others.size >= FILTER_FROM) item(key = "filter") { FilterField(query, { query = it }) }
        if (candidates == null) item(key = "loading") { LoadingRow(txt(R.string.looking_for_candidates)) }
        if (nearShown.isNotEmpty()) {
            editorSection(txt(R.string.nearby_candidates))
            foldedRows(nearShown, if (query.isBlank()) nearVisible else nearShown, selected, "more-near", { showAllNear = true }, ::numberOf) { selected = it }
        }
        if (candidates != null && query.isNotBlank() && nearShown.isEmpty() && othersShown.isEmpty()) {
            item(key = "none") { EditorNote(txt(R.string.no_candidates_match_if_you_choose_a_new, query.trim())) }
        }
        if (candidates != null && others.isEmpty() && near.isEmpty()) {
            item(key = "empty") { EditorNote(txt(R.string.there_are_no_other_recorded_places)) }
        }
        if (othersShown.isNotEmpty()) {
            editorSection(txt(R.string.other_places), txt(R.string.places_recorded_within_1_km_nearest))
            foldedRows(othersShown, collapse(othersShown, OTHERS_COUNT, showAll || query.isNotBlank(), selected), selected, "more", { showAll = true }) { selected = it }
        }
        if (fallback.isNotEmpty()) {
            editorSection(txt(R.string.not_in_the_list))
            rows(fallback, selected) { selected = it }
        }
        item(key = "scope") { EditorNote(txt(R.string.only_this_stay_changes_the_places_name)) }
    }
}

/** 折りたたんでいる間に出す行（[count] 件と、選んだ行。残りが1件だけなら折りたたまない） */
private fun collapse(rows: List<PlaceRow>, count: Int, expanded: Boolean, selected: String?): List<PlaceRow> =
    if (expanded || rows.size <= count + 1) rows else rows.filterIndexed { i, row -> i < count || row.key == selected }

/** [all] のうち [visible] を並べ、隠れているものがあれば、続きを開く行を下に付ける */
private fun LazyListScope.foldedRows(
    all: List<PlaceRow>, visible: List<PlaceRow>, selected: String?, moreKey: String, onMore: () -> Unit,
    number: (PlaceRow) -> Int? = { null }, onSelect: (String) -> Unit
) {
    val hidden = all.size - visible.size
    rows(visible, selected, extra = if (hidden > 0) 1 else 0, number = number, onSelect = onSelect)
    if (hidden > 0) item(key = moreKey) {
        SegmentedListItem(
            onClick = onMore, shapes = ListItemDefaults.segmentedShapes(visible.size, visible.size + 1), colors = editorItemColors(),
            leadingContent = { Icon(Icons.Default.ExpandMore, contentDescription = null) }
        ) { Text(txt(R.string.show_the_other, hidden)) }
    }
}

private fun LazyListScope.rows(
    rows: List<PlaceRow>, selected: String?, extra: Int = 0, number: (PlaceRow) -> Int? = { null }, onSelect: (String) -> Unit
) = rows.forEachIndexed { i, row ->
    item(key = row.key) { ChoiceItem(i, rows.size + extra, row.key == selected, row.title, row.detail, number(row)) { onSelect(row.key) } }
}

/**
 * 前に行った店を先に、残りを近くの施設で埋める（場所を読み終えるまでは出さない。選んだ後で並びが変わらないように）
 *
 * 初めは [LIKELY_COUNT] 件だけ見せる。自動で決められずに確かめている施設は、前に行った店が多くても、その中に [HELD_COUNT] 件まで必ず出す（あふれた店は「ほかの場所」に出る）。
 */
private fun nearRows(candidates: List<Pair<PlaceEntity, Double>>?, facilities: List<PoiCandidate>, current: String?): List<PlaceRow> {
    val likely = candidates?.filter { (place, distance) -> !place.name.isNullOrBlank() && distance <= LIKELY_M }?.take(LIKELY_COUNT) ?: return emptyList()
    val known = likely.map { it.first.displayName } + current
    val fresh = facilities.filterNot { it.name in known }
    val visited = likely.take(LIKELY_COUNT - fresh.count { it.isHeld }.coerceAtMost(HELD_COUNT))
    return visited.map { (place, distance) -> placeRow(place, distance) } +
            fresh.map { poi ->
                PlaceRow(
                    "facility:${poi.externalId}:${poi.name}", poi.name, listOfNotNull(txt(R.string.about_m, poi.distanceM.roundToInt()).takeIf { !poi.isArea }, txt(R.string.nearby_venues, PoiSource.ofType(poi.type).label)).joinToString(txt(R.string.dot_separator_wide)),
                    PlaceAnswer.Facility(poi), txt(R.string.change_to, poi.name), position = poi.latitude to poi.longitude
                )
            }
}

private fun placeRow(place: PlaceEntity, distance: Double) = PlaceRow(
    "place:${place.placeId}", place.displayName, listOfNotNull(UiFormats.meters(distance.roundToInt()), txt(R.string.places_you_have_visited), place.addressShort).joinToString(txt(R.string.dot_separator_wide)),
    PlaceAnswer.Known(place.placeId), txt(R.string.change_to, place.displayName), place.address,
    position = place.latitude to place.longitude, category = place.effectiveCategory
)

private const val CURRENT = "keep"
private const val NEW = "new"
private const val NOT_HERE = "not-here"
private const val HOLD = "hold"

/** 「近くの候補」を初めに出す数と、そのうち確かめている施設に空けておく数、前に行った場所を出す距離（メートル） */
private const val LIKELY_COUNT = 4
private const val HELD_COUNT = 2
private const val LIKELY_M = 150.0

/** 「ほかの場所」を初めに出す数 */
private const val OTHERS_COUNT = 5

/** 候補がこの数以上なら、絞り込みの欄を出す */
private const val FILTER_FROM = 5

/** 出ている候補を、名前や住所で絞り込む欄 */
@Composable
private fun FilterField(query: String, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = query, onValueChange = onChange, singleLine = true,
        placeholder = { SingleLinePlaceholder(txt(R.string.filter_by_name_or_address)) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        trailingIcon = if (query.isEmpty()) null else {
            { IconButton(onClick = { onChange("") }) { Icon(Icons.Default.Clear, txt(R.string.clear_filter)) } }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp)
    )
}

/** 読み込み中（「0件」と見間違えないよう、何を待っているかを書く） */
@Composable
internal fun LoadingRow(text: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        AppLoadingIndicator()
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
