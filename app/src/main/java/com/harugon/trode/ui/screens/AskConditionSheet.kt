package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.harugon.trode.ask.HistoryAsk
import com.harugon.trode.ask.HistoryField
import com.harugon.trode.ask.HistoryOrder
import com.harugon.trode.ask.HistoryPeriod
import com.harugon.trode.ask.HistoryPeriods
import com.harugon.trode.ask.HistoryQuery
import com.harugon.trode.ask.HistorySubject
import com.harugon.trode.ask.HistoryWords
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.time.today
import com.harugon.trode.timeline.ArrivalBand
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.PlaceKind
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.components.SingleLinePlaceholder
import kotlinx.serialization.json.Json
import java.time.LocalDate

/**
 * 調べる条件を直すシート（すべての条件を1枚に並べる）
 *
 * @param field タップした札の条件（その欄が見える位置で開く）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AskConditionSheet(
    query: HistoryQuery,
    field: HistoryField,
    tags: List<String>,
    onDismiss: () -> Unit,
    onApply: (HistoryQuery) -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        AskConditionForm(query, field, tags, onApply)
    }
}

private val querySaver = Saver<HistoryQuery, String>(save = { Json.encodeToString(it) }, restore = { Json.decodeFromString(it) })

/** シートの中身（テストではシートなしで出す） */
@Composable
internal fun AskConditionForm(query: HistoryQuery, field: HistoryField, tags: List<String>, onApply: (HistoryQuery) -> Unit) {
    val today = LocalAppClock.current.today()
    var draft by rememberSaveable(stateSaver = querySaver) { mutableStateOf(query) }
    var words by rememberSaveable { mutableStateOf(query.words.joinToString(" ") { it.label }) }
    var noteText by rememberSaveable { mutableStateOf(query.noteText.orEmpty()) }
    var periodText by rememberSaveable { mutableStateOf("") }
    val typedPeriod = periodText.takeIf { it.isNotBlank() }?.let { HistoryPeriods.parse(it, today) }
    val fields = fieldsOf(draft.subject, tags.isNotEmpty() || draft.tags.isNotEmpty())
    val list = rememberLazyListState(initialFirstVisibleItemIndex = fields.indexOf(field).coerceAtLeast(0))

    Column(Modifier.imePadding().navigationBarsPadding()) {
        LazyColumn(state = list, modifier = Modifier.weight(1f, fill = false)) {
            items(fields, key = { it.name }) { section ->
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Text(section.label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    when (section) {
                        HistoryField.SUBJECT -> Choices(HistorySubject.entries, { it == draft.subject }, { it.label }, single = true) {
                            draft = draft.copy(subject = it).let { q -> if (q.ask.fits(it)) q else q.copy(ask = HistoryAsk.LIST) }
                        }
                        HistoryField.ASK -> Choices(HistoryAsk.entries.filter { it.fits(draft.subject) }, { it == draft.ask }, { it.label }, single = true) {
                            draft = draft.copy(ask = it, order = if (it == HistoryAsk.FIRST) HistoryOrder.OLDEST else draft.order)
                        }
                        HistoryField.PERIOD -> PeriodSection(draft.period, periodText, typedPeriod != null, today, { periodText = it }) {
                            periodText = ""
                            draft = draft.copy(period = it)
                        }
                        HistoryField.WORD -> OutlinedTextField(
                            value = words, onValueChange = { words = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            placeholder = { SingleLinePlaceholder("店の名前・住所・施設の種類（例: 歯科）") }
                        )
                        HistoryField.CATEGORY -> Choices(listOf(PlaceEntity.CATEGORY_HOME, PlaceEntity.CATEGORY_WORK), { it == draft.category }, { PlaceEntity.categoryLabel(it) ?: it }) {
                            draft = draft.copy(category = it.takeIf { _ -> it != draft.category })
                        }
                        HistoryField.KIND -> Choices(PlaceKind.entries, { it == draft.kind }, { it.label }) { draft = draft.copy(kind = it.takeIf { _ -> it != draft.kind }) }
                        HistoryField.MODE -> Choices(rideChoices, { it.mode == draft.mode && it.vehicle == draft.vehicle && draft.ride == null }, { it.label }) {
                            val same = it.mode == draft.mode && it.vehicle == draft.vehicle && draft.ride == null
                            draft = draft.copy(mode = it.mode.takeIf { !same }, vehicle = it.vehicle.takeIf { !same }, ride = null)
                        }
                        HistoryField.WEEKDAY -> Choices((1..7).toList(), { it in draft.weekdays }, HistoryQuery::weekdayName) {
                            draft = draft.copy(weekdays = if (it in draft.weekdays) draft.weekdays - it else draft.weekdays + it)
                        }
                        HistoryField.BAND -> Choices(ArrivalBand.entries, { it in draft.bands }, { it.label }) {
                            draft = draft.copy(bands = if (it in draft.bands) draft.bands - it else draft.bands + it)
                        }
                        HistoryField.NOTE_TEXT -> OutlinedTextField(
                            value = noteText, onValueChange = { noteText = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            placeholder = { SingleLinePlaceholder("メモに書いた言葉") }
                        )
                        HistoryField.TAG -> Choices((draft.tags + tags).distinct(), { it in draft.tags }, { "#$it" }) {
                            draft = draft.copy(tags = if (it in draft.tags) draft.tags - it else draft.tags + it)
                        }
                        HistoryField.ORDER -> Choices(
                            HistoryOrder.entries.filter { it != HistoryOrder.LONGEST || draft.subject != HistorySubject.NOTE }, { it == draft.order }, { it.label }, single = true
                        ) { draft = draft.copy(order = it) }
                    }
                }
            }
        }
        Button(
            onClick = {
                onApply(
                    draft.copy(
                        // 文字を変えていなければ、読み取った条件（同じものを指す別の言い方も探す）をそのまま使う
                        words = if (words == query.words.joinToString(" ") { it.label }) query.words
                        else words.split(Regex("[\\s、,]+")).filter { it.isNotBlank() }.map(HistoryWords::wordOf).distinctBy { it.label },
                        noteText = noteText.trim().ifEmpty { null },
                        period = typedPeriod ?: draft.period
                    ).normalized()
                )
            },
            enabled = periodText.isBlank() || typedPeriod != null,
            modifier = Modifier.fillMaxWidth().padding(16.dp)
        ) { Text("この条件で調べる") }
    }
}

/** 調べるものごとに、効く条件だけを出す */
private fun fieldsOf(subject: HistorySubject, hasTags: Boolean): List<HistoryField> = buildList {
    add(HistoryField.SUBJECT)
    add(HistoryField.ASK)
    if (subject == HistorySubject.NOTE) add(HistoryField.NOTE_TEXT)
    if (subject == HistorySubject.TRIP) add(HistoryField.MODE)
    add(HistoryField.WORD)
    if (subject != HistorySubject.NOTE) {
        add(HistoryField.KIND)
        add(HistoryField.CATEGORY)
    }
    add(HistoryField.PERIOD)
    add(HistoryField.WEEKDAY)
    if (subject != HistorySubject.NOTE) add(HistoryField.BAND)
    if (hasTags) add(HistoryField.TAG)
    add(HistoryField.ORDER)
}

private class RideChoice(val label: String, val mode: MovementMode, val vehicle: VehicleKind? = null)

private val rideChoices = listOf(
    RideChoice(MovementMode.WALKING.label, MovementMode.WALKING), RideChoice(MovementMode.RUNNING.label, MovementMode.RUNNING),
    RideChoice(MovementMode.BICYCLE.label, MovementMode.BICYCLE), RideChoice(MovementMode.VEHICLE.label, MovementMode.VEHICLE),
    RideChoice(VehicleKind.TRAIN.label, MovementMode.VEHICLE, VehicleKind.TRAIN),
    RideChoice(VehicleKind.ROAD_VEHICLE.label, MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE),
    RideChoice(VehicleKind.PLANE.label, MovementMode.VEHICLE, VehicleKind.PLANE),
    RideChoice(VehicleKind.SHIP.label, MovementMode.VEHICLE, VehicleKind.SHIP)
)

private val periodPresets = listOf("今日", "昨日", "今週", "先週", "今月", "先月", "今年", "去年")

@Composable
private fun PeriodSection(
    period: HistoryPeriod,
    text: String,
    readable: Boolean,
    today: LocalDate,
    onText: (String) -> Unit,
    onPeriod: (HistoryPeriod) -> Unit
) {
    val presets = listOf(HistoryPeriod.ALL) + periodPresets.mapNotNull { HistoryPeriods.parse(it, today) }
    // 質問から読み取った期間（例: 去年の夏）が候補になければ、先頭に足す
    Choices(if (presets.any { it == period }) presets else listOf(period) + presets, { text.isBlank() && it == period }, { it.label }, single = true, onPick = onPeriod)
    OutlinedTextField(
        value = text, onValueChange = onText, singleLine = true, modifier = Modifier.fillMaxWidth(),
        placeholder = { SingleLinePlaceholder("ほかの期間（例: 8月、去年の夏）") },
        isError = text.isNotBlank() && !readable,
        supportingText = if (text.isNotBlank() && !readable) { { Text("この期間は読み取れません") } } else null
    )
}

/** 選択肢の札（[single] は1つだけ選ぶもの） */
@Composable
private fun <T> Choices(options: List<T>, selected: (T) -> Boolean, label: (T) -> String, single: Boolean = false, onPick: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { option ->
            FilterChip(
                selected = selected(option),
                onClick = { onPick(option) },
                label = { Text(label(option)) },
                modifier = if (single) Modifier.semantics { role = Role.RadioButton } else Modifier
            )
        }
    }
}
