package com.harugon.trode.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.diagnostics.Confirmations.DayState
import com.harugon.trode.diagnostics.QualityIssue
import com.harugon.trode.diagnostics.QualityKind
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.timeline.PoiCandidate
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.TimelineTarget
import com.harugon.trode.ui.target
import com.harugon.trode.ui.toItem
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.ui.DayReview
import com.harugon.trode.ui.Picked
import com.harugon.trode.ui.QualityFilter
import com.harugon.trode.ui.QualityState
import com.harugon.trode.ui.QualityViewModel
import com.harugon.trode.ui.UiFormats
import com.harugon.trode.ui.components.AppLoadingIndicator
import kotlinx.coroutines.flow.collectLatest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import com.harugon.trode.ui.components.ReadableLazyColumn

private val qualityDate = DateTimeFormatter.ofPattern("yyyy年M月d日(E)", Locale.JAPANESE)
private val qualityTime = DateTimeFormatter.ofPattern("H:mm", Locale.JAPANESE)
private val periods = listOf(1, 7, 30)

/**
 * 確認の操作
 *
 * @property confirm 「正しい」と確かめる（1件でも、まとめてでも）
 * @property skip 正しいとも正しくないとも決めずに、「済んだもの」に移す
 * @property fix 自動の判定が正しくない・決めきれなかったので、選んでもらう
 * @property vehicle 電車か車かを決める
 * @property restore 「済んだもの」を、「確認する」に戻す
 * @property confirmDay 1日をまとめて確かめる
 * @property clearDay その日のまとめての確認を取り消す（1件ずつの答えは残す）
 */
internal class QualityActions(
    val confirm: (List<Picked>) -> Unit = {},
    val skip: (List<Picked>) -> Unit = {},
    val fix: (LocalDate, QualityIssue) -> Unit = { _, _ -> },
    val vehicle: (QualityIssue, VehicleKind) -> Unit = { _, _ -> },
    val filter: (QualityFilter) -> Unit = {},
    val restore: (List<Picked>) -> Unit = {},
    val confirmDay: (LocalDate) -> Unit = {},
    val clearDay: (LocalDate) -> Unit = {}
)

/** @param problems 記録の問題（途切れ・測位）だけを出すか（自動の判定の確認とは別に、診断から開く） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QualityScreen(onBack: () -> Unit, onOpenDay: (TimelineTarget) -> Unit, problems: Boolean = false, viewModel: QualityViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.returned() }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(viewModel) {
        viewModel.messages.collectLatest { message ->
            val result = snackbar.showSnackbar(
                message.text, actionLabel = "元に戻す".takeIf { message.undo != null }, duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) message.undo?.invoke()
        }
    }
    var fixing by remember { mutableStateOf<Pair<LocalDate, QualityIssue>?>(null) }
    val actions = remember(viewModel) {
        QualityActions(
            confirm = { viewModel.confirm(it) },
            skip = { viewModel.skip(it) },
            fix = { date, issue -> fixing = date to issue },
            vehicle = { issue, kind -> viewModel.correctTrip(issue, TripModeChoice(MovementMode.VEHICLE, kind)) },
            filter = { viewModel.setFilter(it) },
            restore = { viewModel.restore(it) },
            confirmDay = { viewModel.confirmDay(it) },
            clearDay = { viewModel.clearDay(it) }
        )
    }
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, topBar = {
        TopAppBar(
            title = { Text(if (problems) "記録の問題" else "記録の品質") },
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "戻る") }
            },
            actions = {
                IconButton(onClick = viewModel::reload) { Icon(Icons.Default.Refresh, "再チェック") }
            }
        )
    }) { padding ->
        QualityContent(state, viewModel::setDays, viewModel::reload, Modifier.padding(padding), actions, problems) { date, issue ->
            viewModel.open()
            onOpenDay(issue.target(date))
        }
    }
    fixing?.let { (date, issue) -> FixDialog(date, issue, viewModel) { fixing = null } }
}

/** 正しい場所・移動手段・路線を選ぶダイアログ（タイムラインの詳細から直すときと同じもの） */
@Composable
private fun FixDialog(date: LocalDate, issue: QualityIssue, viewModel: QualityViewModel, close: () -> Unit) {
    when (issue.kind) {
        QualityKind.VISIT, QualityKind.PLACE -> {
            val choices by produceState<List<Pair<PlaceEntity, Double>>?>(null, issue) { value = viewModel.placeChoices(issue) }
            val facilities by produceState(emptyList<PoiCandidate>(), issue) { value = viewModel.facilityChoices(issue) }
            AssignPlaceDialog(
                issue.toItem(), choices, onDismiss = close,
                onPick = { viewModel.assignPlace(issue, it); close() },
                onUnknown = { viewModel.rejectPlace(date, issue); close() },
                facilities = facilities,
                onPickFacility = { viewModel.assignFacility(issue, it); close() }
            )
        }
        QualityKind.MODE -> TripModeDialog(
            issue.toItem(), onDismiss = close, onSelect = { choice -> choice?.let { viewModel.correctTrip(issue, it) }; close() }
        )
        QualityKind.RAIL -> RailFixDialog(
            current = null, choices = issue.rail?.choices.orEmpty().map { it.first },
            onPick = { viewModel.chooseRail(issue, it); close() }, onUnknown = close,
            onNotRail = { viewModel.chooseRail(issue, null); close() }, onDismiss = close
        )
        else -> Unit
    }
}

@Composable
internal fun QualityContent(
    state: QualityState,
    onDays: (Int) -> Unit,
    retry: () -> Unit,
    modifier: Modifier = Modifier,
    actions: QualityActions = QualityActions(),
    problems: Boolean = false,
    open: (LocalDate, QualityIssue) -> Unit
) {
    val zone = LocalAppClock.current.zone()
    val filter = state.filter
    val shown = remember(state, problems) { if (problems) state.problems else state.list(state.filter) }
    // 絞り込みと期間を変えたら、見えないものを選んだままにしない
    // （候補を地図で見て戻っても、選んだものは残す）
    var checkedKeys by rememberSaveable(filter, state.days) { mutableStateOf(emptyList<String>()) }
    val listed = remember(shown) { shown.mapValues { (date, found) -> found.map { Picked(date, it) } } }
    val picked = remember(listed, checkedKeys) { checkedKeys.toSet().let { keys -> listed.values.flatten().filter { it.key in keys } } }
    val checked = remember(picked) { picked.toSet() }
    fun check(items: List<Picked>, on: Boolean) {
        val keys = items.map { it.key }.toSet()
        checkedKeys = checkedKeys.filterNot { it in keys }.let { if (on) it + keys else it }
    }

    Column(modifier.fillMaxSize()) {
        ReadableLazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                ChoiceButtons(
                    listOf(if (state.today) "今日" else "1日", "7日間", "30日間"),
                    periods.indexOf(state.days), { onDays(periods[it]) }
                )
            }
            state.end?.let { end ->
                item {
                    val first = end.minusDays(state.days - 1L)
                    StatsSectionHeader(
                        if (first == end) qualityDate.format(end) else "${qualityDate.format(first)}〜${qualityDate.format(end)}",
                        subtitle = if (problems) "記録の途切れと、測位の問題です。答えることはありません。" else "自動の判定のうち、合っているか確かめてほしいものです。"
                    )
                }
            }
            when {
                state.failed -> item {
                    Text("記録を読み込めませんでした")
                    TextButton(onClick = retry) { Text("もう一度試す") }
                }
                state.issues == null -> item { AppLoadingIndicator() }
                else -> {
                    if (!problems) item {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            QualityFilter.entries.forEach { choice ->
                                FilterChip(
                                    selected = choice == filter, onClick = { actions.filter(choice) },
                                    label = { Text("${choice.label} ${state.list(choice).values.sumOf { it.size }}") }
                                )
                            }
                        }
                    }
                    if (shown.isEmpty()) item {
                        StatsEmpty(Icons.AutoMirrored.Filled.FactCheck, if (problems) "この期間に記録の問題はありません" else filter.empty)
                    }
                    // 「確認する」では、確かめたあとに変わった日も出す（1日だけのときは、確認するものがなくてもまとめて確かめられる）
                    val reviews = if (problems || filter != QualityFilter.OPEN) emptyMap()
                    else state.reviews.filterValues { state.days == 1 || it.state == DayState.CHANGED }
                    (shown.keys + reviews.keys).sortedDescending().forEach { date ->
                        val items = listed[date].orEmpty()
                        item {
                            DayHeader(date, items, checked, !problems && items.isNotEmpty()) { check(items, it) }
                        }
                        items(items) { one ->
                            IssueCard(
                                one.issue, zone, onOpen = { open(date, one.issue) },
                                checked = (one in checked).takeIf { !problems }, onCheck = { check(listOf(one), it) },
                                answer = "今は設定しない".takeIf { one.issue in state.skipped[date].orEmpty() }
                                    ?: "正しい".takeIf { !problems && filter == QualityFilter.DONE }
                            ) { spoken -> IssueButtons(one, spoken, filter, actions) }
                        }
                        reviews[date]?.let { review ->
                            item { DayReviewCard(review, { actions.confirmDay(date) }, { actions.clearDay(date) }) }
                        }
                    }
                }
            }
        }
        if (picked.isNotEmpty()) {
            SelectionBar(picked, filter, actions) { checkedKeys = emptyList() }
        }
    }
}

/** 日付の見出し（[selectable] なら、その日のものをまとめて選ぶチェックを付ける） */
@Composable
private fun DayHeader(date: LocalDate, items: List<Picked>, checked: Set<Picked>, selectable: Boolean, onCheck: (Boolean) -> Unit) {
    if (!selectable) return StatsSectionHeader(qualityDate.format(date))
    val count = items.count { it in checked }
    val state = when (count) {
        0 -> ToggleableState.Off
        items.size -> ToggleableState.On
        else -> ToggleableState.Indeterminate
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .triStateToggleable(state, role = Role.Checkbox) { onCheck(state != ToggleableState.On) }
            .semantics { contentDescription = "${qualityDate.format(date)}の${items.size}件をすべて選ぶ" },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.weight(1f)) { StatsSectionHeader(qualityDate.format(date)) }
        Text("すべて選ぶ", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TriStateCheckbox(state, onClick = null, modifier = Modifier.padding(12.dp))
    }
}

/** 選んだものをまとめて決める操作（一覧の下に出す） */
@Composable
private fun SelectionBar(picked: List<Picked>, filter: QualityFilter, actions: QualityActions, clear: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), itemVerticalAlignment = Alignment.CenterVertically
        ) {
            Text("${picked.size}件を選択中", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = clear) { Text("選択を解除") }
            if (filter == QualityFilter.OPEN) {
                OutlinedButton(onClick = { actions.skip(picked); clear() }) { Text("まとめて設定しない") }
                Button(onClick = { actions.confirm(picked); clear() }) { Text("まとめて正しい") }
            } else {
                Button(onClick = { actions.restore(picked); clear() }) { Text("まとめて確認に戻す") }
            }
        }
    }
}

/** 1件ずつの操作（[spoken] は、読み上げでどれの操作か分かるようにする言葉） */
@Composable
private fun IssueButtons(one: Picked, spoken: String, filter: QualityFilter, actions: QualityActions) {
    val (date, issue) = one
    fun Modifier.described(label: String) = semantics { contentDescription = "$spoken、$label" }
    @Composable
    fun choose(label: String, onClick: () -> Unit) = OutlinedButton(onClick = onClick, modifier = Modifier.described(label)) { Text(label) }
    @Composable
    fun quiet(label: String, onClick: () -> Unit) = TextButton(onClick = onClick, modifier = Modifier.described(label)) { Text(label) }

    if (filter != QualityFilter.OPEN) return quiet("確認に戻す") { actions.restore(listOf(one)) }
    when {
        issue.kind.hasAnswer -> AnswerButtons(spoken, onCorrect = { actions.confirm(listOf(one)) }, onWrong = { actions.fix(date, issue) })
        issue.kind == QualityKind.VEHICLE -> VehicleKind.entries.forEach { kind -> choose(kind.label) { actions.vehicle(issue, kind) } }
        else -> choose("路線を選ぶ") { actions.fix(date, issue) }
    }
    quiet("今は設定しない") { actions.skip(listOf(one)) }
}

/**
 * 候補・記録の問題の1件（上をタップするとタイムラインで開く。下に操作を並べる。途切れや測位の問題は表示だけで、操作は出さない）
 *
 * @param answer 前に答えたこと（まだなら null）
 * @param checked まとめて決めるために選んでいるか（選べないなら null）
 * @param buttons 操作のボタン（引数は、読み上げでどの候補の操作か分かるようにする言葉）
 */
@Composable
private fun IssueCard(
    issue: QualityIssue,
    zone: ZoneId,
    onOpen: () -> Unit,
    checked: Boolean?,
    onCheck: (Boolean) -> Unit,
    answer: String?,
    buttons: @Composable (String) -> Unit
) {
    val start = qualityTime.format(Instant.ofEpochMilli(issue.start).atZone(zone))
    val end = qualityTime.format(Instant.ofEpochMilli(issue.end).atZone(zone))
    val duration = UiFormats.duration(issue.end - issue.start)
    val spoken = "$start〜$end の${issue.kind.label}"
    StatsCard {
        ListItem(
            modifier = Modifier.clickable(onClickLabel = "タイムラインで確認", onClick = onOpen),
            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            overlineContent = { Text(listOfNotNull("$start〜$end", duration, issue.kind.label.takeIf { issue.title != null }).joinToString(" ・ ")) },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (issue.reasons.isNotEmpty()) ReasonLines(issue.reasons)
                    if (issue.reason.isNotEmpty()) Text(issue.reason)
                    answer?.let { Text("答え: $it", color = MaterialTheme.colorScheme.primary) }
                }
            },
            trailingContent = {
                if (checked == null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
                else Checkbox(checked, onCheck, Modifier.semantics { contentDescription = "$spoken を選ぶ" })
            }
        ) { Text(issue.title ?: issue.kind.label) }
        if (issue.kind.isJudgement) FlowRow(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            buttons(spoken)
        }
    }
}

/** 1日まとめての確認（終わった日の、滞在・移動と、「正しい」と答えられる残りの候補を確認済みにする） */
@Composable
private fun DayReviewCard(review: DayReview, onConfirm: () -> Unit, onClear: () -> Unit) {
    StatsCard {
        Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 8.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (review.state == DayState.CONFIRMED) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
                Text(
                    when (review.state) {
                        DayState.NONE -> "1日まとめて確認"
                        DayState.CONFIRMED -> "この日は確認済みです"
                        DayState.CHANGED -> "確認したあとに変わったところがあります"
                    },
                    style = MaterialTheme.typography.titleSmall
                )
            }
            val contents = listOfNotNull(
                "滞在${review.visits}件".takeIf { review.visits > 0 },
                "移動${review.trips}件".takeIf { review.trips > 0 },
                "確認候補${review.candidates}件".takeIf { review.candidates > 0 }
            ).joinToString("・")
            Text(
                if (review.state == DayState.CONFIRMED) "$contents。滞在や移動が変わったら、ここで知らせます"
                else "タイムラインを見て合っていれば、${contents}を確認済みにします。記録は変わらず、ほかの日の場所の選び方にも使いません（覚えさせるには、1件ずつ「正しい」を選びます）" +
                        if (review.undecided > 0) "。電車か車か・路線が決まっていない${review.undecided}件は残るので、1件ずつ選んでください" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, end = 8.dp)
            )
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (review.state != DayState.NONE) TextButton(onClick = onClear) { Text("確認を取り消す") }
                if (review.state != DayState.CONFIRMED) {
                    TextButton(onClick = onConfirm) {
                        Text(if (review.state == DayState.CHANGED) "もう一度まとめて確認" else "この日をまとめて確認")
                    }
                }
            }
        }
    }
}
