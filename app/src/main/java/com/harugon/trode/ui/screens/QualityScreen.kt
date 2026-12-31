package com.harugon.trode.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GpsNotFixed
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SensorsOff
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Update
import androidx.compose.material.icons.filled.WrongLocation
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.R
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.diagnostics.Confirmations.DayState
import com.harugon.trode.diagnostics.QualityIssue
import com.harugon.trode.diagnostics.QualityKind
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
import com.harugon.trode.ui.TimelineTarget
import com.harugon.trode.ui.target
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.PoiCandidate
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.DayReview
import com.harugon.trode.ui.Picked
import com.harugon.trode.ui.QualityFilter
import com.harugon.trode.ui.QualityState
import com.harugon.trode.ui.QualityViewModel
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.UiFormats
import com.harugon.trode.ui.VisitSave
import com.harugon.trode.ui.components.AppLoadingIndicator
import com.harugon.trode.ui.components.ReadableLazyColumn
import com.harugon.trode.ui.screens.settings.SettingsCategory
import com.harugon.trode.ui.toItem
import kotlinx.coroutines.flow.collectLatest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val qualityDate by localized { DateTimeFormatter.ofPattern(txt(R.string.eee_mmm_d_yyyy), textLocale()) }
private val qualityTime by localized { DateTimeFormatter.ofPattern("H:mm", textLocale()) }
private val periods = listOf(1, 7, 30)

/**
 * 確認の操作
 *
 * @property confirm 「合っている」と確かめる（1件でも、まとめてでも）
 * @property keepUnknown 特定できていない滞在先を、決めないままでよいとする
 * @property hold 合っているとも違うとも決めずに、「保留」に移す
 * @property fix 自動の判定が違う・決めきれなかったので、選んでもらう
 * @property vehicle 電車か車かを決める
 * @property rail 乗った路線を決める（選べる路線の番号）
 * @property restore 確認済み・保留を、「未確認」に戻す
 * @property confirmDay 1日をまとめて確かめる
 * @property clearDay その日のまとめての確認を取り消す（1件ずつの答えは残す）
 * @property problems 同じ期間の「記録の問題」を開く
 */
internal class QualityActions(
    val confirm: (List<Picked>) -> Unit = {},
    val keepUnknown: (Picked) -> Unit = {},
    val hold: (List<Picked>) -> Unit = {},
    val fix: (LocalDate, QualityIssue) -> Unit = { _, _ -> },
    val vehicle: (QualityIssue, VehicleKind) -> Unit = { _, _ -> },
    val rail: (QualityIssue, Int) -> Unit = { _, _ -> },
    val filter: (QualityFilter) -> Unit = {},
    val restore: (List<Picked>) -> Unit = {},
    val confirmDay: (LocalDate) -> Unit = {},
    val clearDay: (LocalDate) -> Unit = {},
    val problems: () -> Unit = {},
    val settings: (SettingsCategory) -> Unit = {}
)

/** まとめて決めるために選んでいるもの（[active] の間は、カードを押すと選ぶ・外す）。候補を開いて戻っても、画面を回転しても残す */
@Stable
internal class QualitySelection(active: Boolean = false, keys: Set<String> = emptySet()) {
    var active by mutableStateOf(active)
        private set
    private var keys by mutableStateOf(keys)

    val count: Int get() = keys.size

    operator fun contains(one: Picked): Boolean = one.key in keys

    fun start() { active = true }

    fun check(items: List<Picked>, on: Boolean) {
        val changed = items.map { it.key }.toSet()
        keys = if (on) keys + changed else keys - changed
    }

    /** [items] にないものを外す */
    fun retain(items: List<Picked>) { keys = items.map { it.key }.toSet().let { shown -> keys intersect shown } }

    fun close() {
        active = false
        keys = emptySet()
    }

    companion object {
        val Saver = listSaver<QualitySelection, String>(
            save = { listOf(it.active.toString()) + it.keys }, restore = { QualitySelection(it.first().toBoolean(), it.drop(1).toSet()) }
        )
    }
}

/**
 * 記録の確認（自動の判定が合っているかを答える）と、記録の問題（途切れ・測位の問題の知らせ。答えは求めない）
 *
 * @param problems 記録の問題を出すか
 * @param onOpenProblems 同じ期間の「記録の問題」を開く（最後の日と日数。今日までなら null）
 */
@Composable
fun QualityScreen(
    onBack: () -> Unit,
    onOpenDay: (TimelineTarget) -> Unit,
    problems: Boolean = false,
    onOpenProblems: (LocalDate?, Int) -> Unit = { _, _ -> },
    onOpenSettings: (SettingsCategory) -> Unit = {},
    viewModel: QualityViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.returned() }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(viewModel) {
        viewModel.messages.collectLatest { message ->
            val result = snackbar.showSnackbar(
                message.text, actionLabel = txt(R.string.undo).takeIf { message.undo != null },
                duration = if (message.undo == null) SnackbarDuration.Short else SnackbarDuration.Long
            )
            if (result == SnackbarResult.ActionPerformed) message.undo?.invoke()
        }
    }
    // 画面を回転しても、選びかけの画面を閉じない
    var fixing by rememberSaveable { mutableStateOf<String?>(null) }
    val actions = remember(viewModel, onOpenDay, onOpenProblems, onOpenSettings) {
        QualityActions(
            confirm = { viewModel.confirm(it) },
            keepUnknown = { viewModel.keepUnknown(it) },
            hold = { viewModel.hold(it) },
            fix = { date, issue ->
                // 滞在していたかの確認は、時刻や区切りも直せるよう、その日のタイムラインで滞在の確認を開く
                if (issue.kind == QualityKind.VISIT) {
                    viewModel.open()
                    onOpenDay(issue.target(date).copy(review = true))
                } else fixing = Picked(date, issue).key
            },
            vehicle = { issue, kind -> viewModel.correctTrip(issue, TripModeChoice(MovementMode.VEHICLE, kind)) },
            rail = { issue, choice -> viewModel.chooseRail(issue, choice) },
            filter = { viewModel.setFilter(it) },
            restore = { viewModel.restore(it) },
            confirmDay = { viewModel.confirmDay(it) },
            clearDay = { viewModel.clearDay(it) },
            problems = { viewModel.state.value.let { now -> onOpenProblems(now.end.takeUnless { now.today }, now.days) } },
            settings = onOpenSettings
        )
    }
    val selection = rememberSaveable(saver = QualitySelection.Saver) { QualitySelection() }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { QualityTopBar(problems, selection, onBack, viewModel::reload) }
    ) { padding ->
        QualityContent(state, viewModel::setDays, viewModel::reload, Modifier.padding(padding), actions, problems, selection) { date, issue ->
            viewModel.open()
            onOpenDay(issue.target(date))
        }
    }
    val save by viewModel.placeSave.collectAsStateWithLifecycle()
    val close = {
        fixing = null
        viewModel.leavePlaceEdit()
    }
    LaunchedEffect(save) { if (save is VisitSave.Saved) close() }
    val one = remember(fixing, state) { fixing?.let(state::find) }
    if (one != null) FixDialog(one, viewModel, save, asking = state.isOpen(one), close = close)
}

private fun QualityState.find(key: String): Picked? =
    QualityFilter.entries.firstNotNullOfOrNull { filter -> list(filter).firstNotNullOfOrNull { (date, found) -> found.map { Picked(date, it) }.firstOrNull { it.key == key } } }

private fun QualityState.isOpen(one: Picked) = one.issue in issues?.get(one.date).orEmpty()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QualityTopBar(problems: Boolean, selection: QualitySelection, onBack: () -> Unit, onReload: () -> Unit) {
    if (selection.active) TopAppBar(
        title = { Text(txt(R.string.selected_text_2, selection.count)) },
        navigationIcon = { IconButton(onClick = selection::close) { Icon(Icons.Default.Close, txt(R.string.stop_selecting)) } },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) else TopAppBar(
        title = { Text(if (problems) txt(R.string.recording_problems) else txt(R.string.check_records)) },
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, txt(R.string.back)) } },
        actions = { IconButton(onClick = onReload) { Icon(Icons.Default.Refresh, txt(R.string.check_again)) } }
    )
}

/** 正しい場所・移動手段・路線を選ぶ画面（タイムラインから直すときと同じもの。[asking] は、まだ答えていないものか） */
@Composable
private fun FixDialog(one: Picked, viewModel: QualityViewModel, save: VisitSave, asking: Boolean, close: () -> Unit) {
    val issue = one.issue
    when (issue.kind) {
        QualityKind.PLACE -> {
            // 施設名を読み終えるまでは開かない（聞くはずのことを聞かずに、保存できてしまわないように）
            val stay by produceState<TimelineItem?>(null, issue) { value = viewModel.placeItem(issue) }
            stay?.let { item ->
                EditorDialog(onDismiss = { if (!save.isBusy) close() }) {
                    val choices by produceState<List<Pair<PlaceEntity, Double>>?>(null, issue) { value = viewModel.placeChoices(issue) }
                    val facilities by produceState(emptyList<PoiCandidate>(), issue) { value = viewModel.facilityChoices(issue) }
                    val otherVisits by produceState<Int?>(null, issue) { value = viewModel.otherVisits(issue) }
                    AssignPlaceScreen(
                        item, choices, facilities, onClose = close, onAnswer = { answer, everyVisit -> viewModel.answerPlace(one, answer, everyVisit) }, otherVisits = otherVisits,
                        allowNotHere = issue.placeId != null, asking = asking, save = save, map = CandidateMap
                    )
                }
            }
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun QualityContent(
    state: QualityState,
    onDays: (Int) -> Unit,
    retry: () -> Unit,
    modifier: Modifier = Modifier,
    actions: QualityActions = QualityActions(),
    problems: Boolean = false,
    selection: QualitySelection = rememberSaveable(saver = QualitySelection.Saver) { QualitySelection() },
    open: (LocalDate, QualityIssue) -> Unit
) {
    val zone = LocalAppClock.current.zone()
    val filter = state.filter
    val shown = remember(state, problems) { if (problems) state.problems else state.list(state.filter) }
    val listed = remember(shown) { shown.mapValues { (date, found) -> found.map { Picked(date, it) } } }
    val picked = listed.values.flatten().filter { it in selection }
    // 見えなくなったもの（候補を開いた先で答えたなど）は、選んだままにしない。読み込み中は、選んだものを残しておく
    LaunchedEffect(listed) { if (state.issues != null) selection.retain(listed.values.flatten()) }
    BackHandler(enabled = selection.active, onBack = selection::close)

    Box(modifier.fillMaxSize()) {
        ReadableLazyColumn(
            modifier = Modifier.fillMaxSize(),
            // まとめて決める操作が、最後のカードに重ならないようにする
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = if (selection.active) 160.dp else 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "period") {
                ChoiceButtons(
                    listOf(if (state.today) txt(R.string.today) else txt(R.string.n1_day), txt(R.string.n7_days), txt(R.string.n30_days_2)),
                    periods.indexOf(state.days), { selection.close(); onDays(periods[it]) }
                )
            }
            state.end?.let { end ->
                item(key = "range") {
                    val first = end.minusDays(state.days - 1L)
                    val range = if (first == end) qualityDate.format(end) else txt(R.string.time_range_2, qualityDate.format(first), qualityDate.format(end))
                    if (problems) StatsSectionHeader(txt(R.string.no_answer_needed), subtitle = txt(R.string.a_record_of_what_happened_while_getting, range))
                    else StatsSectionHeader(range, subtitle = txt(R.string.automatic_results_that_you_may_want_to))
                }
            }
            when {
                state.failed -> item(key = "failed") {
                    Text(txt(R.string.couldnt_load_the_records))
                    TextButton(onClick = retry) { Text(txt(R.string.try_again)) }
                }
                state.issues == null -> item(key = "loading") { AppLoadingIndicator() }
                else -> {
                    if (problems) {
                        if (shown.isNotEmpty()) item(key = "kinds") { ProblemKinds(shown.values.flatten()) }
                    } else item(key = "filter") {
                        Column {
                            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                QualityFilter.entries.forEach { choice ->
                                    FilterChip(
                                        selected = choice == filter, onClick = { selection.close(); actions.filter(choice) },
                                        label = { Text("${choice.label} ${state.list(choice).values.sumOf { it.size }}") }
                                    )
                                }
                            }
                            if (shown.isNotEmpty() && !selection.active) TextButton(onClick = selection::start) {
                                Icon(Icons.Default.Checklist, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                                Text(txt(R.string.select_several))
                            }
                        }
                    }
                    if (shown.isEmpty()) item(key = "empty") {
                        StatsEmpty(Icons.AutoMirrored.Filled.FactCheck, if (problems) txt(R.string.no_recording_problems_in_this_period) else filter.empty)
                    }
                    // 「未確認」では、確かめたあとに変わった日も出す（1日だけのときは、確認するものがなくてもまとめて確かめられる）
                    val reviews = if (problems || selection.active || filter != QualityFilter.OPEN) emptyMap()
                    else state.reviews.filterValues { state.days == 1 || it.state == DayState.CHANGED }
                    (shown.keys + reviews.keys).sortedDescending().forEach { date ->
                        val items = listed[date].orEmpty()
                        item(key = "day:$date") { DayHeader(date, items, selection) }
                        items(items, key = { it.key }) { one ->
                            when {
                                problems -> ProblemCard(one.issue, zone) { open(date, one.issue) }
                                else -> IssueCard(
                                    one.issue, zone, onOpen = { open(date, one.issue) },
                                    checked = (one in selection).takeIf { selection.active }, onCheck = { selection.check(listOf(one), it) },
                                    changed = state.changed[one]
                                ) { spoken -> IssueButtons(one, spoken, filter, actions) }
                            }
                        }
                        reviews[date]?.let { review ->
                            item(key = "review:$date") { DayReviewCard(review, { actions.confirmDay(date) }, { actions.clearDay(date) }) }
                        }
                    }
                    if (problems) item(key = "help") { ProblemHelp(actions.settings) }
                    else if (!selection.active) item(key = "problems") { ProblemsLink(state.problems.values.sumOf { it.size }, actions.problems) }
                }
            }
        }
        if (selection.active) SelectionToolbar(picked, filter, actions, selection::close, Modifier.align(Alignment.BottomCenter))
    }
}

/** 日付の見出し（まとめて選んでいる間は、その日のものをすべて選ぶチェックを付ける） */
@Composable
private fun DayHeader(date: LocalDate, items: List<Picked>, selection: QualitySelection) {
    if (!selection.active || items.isEmpty()) return StatsSectionHeader(qualityDate.format(date))
    val state = when (items.count { it in selection }) {
        0 -> ToggleableState.Off
        items.size -> ToggleableState.On
        else -> ToggleableState.Indeterminate
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .triStateToggleable(state, role = Role.Checkbox) { selection.check(items, state != ToggleableState.On) }
            .semantics { contentDescription = txt(R.string.select_all_on, qualityDate.format(date), items.size) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.weight(1f)) { StatsSectionHeader(qualityDate.format(date)) }
        Text(txt(R.string.select_all), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TriStateCheckbox(state, onClick = null, modifier = Modifier.padding(12.dp))
    }
}

/** 選んだものをまとめて決める操作（ボタンに、実際に変わる件数を書く） */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SelectionToolbar(picked: List<Picked>, filter: QualityFilter, actions: QualityActions, close: () -> Unit, modifier: Modifier) {
    HorizontalFloatingToolbar(
        expanded = true, shape = MaterialTheme.shapes.extraLarge,
        modifier = modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(16.dp)
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            if (filter == QualityFilter.OPEN) {
                // 電車か車か・路線・特定できていない場所は、選んで決めるものなので、まとめて「合っている」とはしない
                val answered = picked.count { it.issue.hasAnswer }
                Button(onClick = { actions.confirm(picked); close() }, enabled = answered > 0) { Text(txt(R.string.mark_as_correct, answered)) }
                FilledTonalButton(onClick = { actions.hold(picked); close() }, enabled = picked.isNotEmpty()) { Text(txt(R.string.put_on_hold_3, picked.size)) }
            } else {
                Button(onClick = { actions.restore(picked); close() }, enabled = picked.isNotEmpty()) { Text(txt(R.string.set_back_to_not_checked_3, picked.size)) }
            }
        }
    }
}

/** ボタンで直接選べる路線の数（これより多ければ、残りは一覧から選ぶ） */
private const val RAIL_CHOICES_SHOWN = 2

/** 1件ずつの操作（[spoken] は、読み上げでどれの操作か分かるようにする言葉） */
@Composable
private fun IssueButtons(one: Picked, spoken: String, filter: QualityFilter, actions: QualityActions) {
    val (date, issue) = one
    fun Modifier.described(label: String) = semantics { contentDescription = txt(R.string.name_and_summary, spoken, label) }
    @Composable
    fun choose(label: String, onClick: () -> Unit) = FilledTonalButton(onClick = onClick, modifier = Modifier.described(label)) { Text(label) }
    @Composable
    fun quiet(label: String, onClick: () -> Unit) = TextButton(onClick = onClick, modifier = Modifier.described(label)) { Text(label) }

    when (filter) {
        QualityFilter.HELD -> choose(txt(R.string.set_back_to_not_checked_4)) { actions.restore(listOf(one)) }
        QualityFilter.CONFIRMED -> {
            quiet(txt(R.string.undo_the_check)) { actions.restore(listOf(one)) }
            quiet(txt(R.string.edit)) { actions.fix(date, issue) }
        }
        QualityFilter.OPEN -> {
            when {
                issue.isPlaceUnknown -> {
                    choose(CHOOSE_PLACE) { actions.fix(date, issue) }
                    quiet(KEEP_UNKNOWN) { actions.keepUnknown(one) }
                }
                issue.hasAnswer -> AnswerButtons(spoken, onCorrect = { actions.confirm(listOf(one)) }, onFix = { actions.fix(date, issue) })
                issue.kind == QualityKind.VEHICLE -> VehicleKind.entries.forEach { kind -> choose(kind.label) { actions.vehicle(issue, kind) } }
                else -> {
                    val choices = issue.rail?.choices.orEmpty()
                    choices.take(RAIL_CHOICES_SHOWN).forEachIndexed { i, (name, _) -> choose(name) { actions.rail(issue, i) } }
                    quiet(if (choices.isEmpty()) txt(R.string.choose_line) else txt(R.string.other_answer)) { actions.fix(date, issue) }
                }
            }
            quiet(txt(R.string.put_off_for_now)) { actions.hold(listOf(one)) }
        }
    }
}

/** 確かめてほしいこと */
internal fun questionText(kind: QualityKind): String = when (kind) {
    QualityKind.VISIT -> txt(R.string.were_you_staying_here)
    QualityKind.PLACE -> txt(R.string.is_this_the_right_place)
    QualityKind.MODE -> txt(R.string.is_the_travel_mode_correct)
    QualityKind.VEHICLE -> txt(R.string.was_it_a_train_or_a_car)
    QualityKind.RAIL -> txt(R.string.which_line_did_you_ride)
    else -> kind.label
}

private fun times(issue: QualityIssue, zone: ZoneId): String {
    fun time(at: Long) = qualityTime.format(Instant.ofEpochMilli(at).atZone(zone))
    return txt(R.string.time_range_2, time(issue.start), time(issue.end))
}

/**
 * 確認の候補の1件（質問・自動の判定・そう判定したわけ。上を押すとタイムラインで開き、下に答えを並べる）
 *
 * @param checked まとめて決めるために選んでいるか（まとめて選んでいなければ null。選んでいる間は、カード全体で選ぶ）
 * @param changed 前に確かめたあとで変わったところ
 * @param buttons 操作のボタン（引数は、読み上げでどの候補の操作か分かるようにする言葉）
 */
@Composable
private fun IssueCard(
    issue: QualityIssue,
    zone: ZoneId,
    onOpen: () -> Unit,
    checked: Boolean?,
    onCheck: (Boolean) -> Unit,
    changed: String?,
    buttons: @Composable (String) -> Unit
) {
    val item = remember(issue) { issue.toItem() }
    val result = issue.title ?: item.mode?.label ?: PlaceEntity.UNKNOWN_PLACE_NAME
    val style = activityStyle(item)
    val color = if (checked == true) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
    StatsCard {
        ListItem(
            modifier = if (checked == null) Modifier.clickable(onClickLabel = txt(R.string.see_in_timeline), role = Role.Button, onClick = onOpen)
            else Modifier.toggleable(checked, role = Role.Checkbox, onValueChange = onCheck),
            colors = ListItemDefaults.colors(containerColor = color),
            leadingContent = { Icon(style.icon, contentDescription = null, tint = style.contentColor()) },
            overlineContent = { Text(if (issue.isPlaceUnknown) txt(R.string.where_were_you) else questionText(issue.kind)) },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(txt(R.string.range_and_duration, times(issue, zone), UiFormats.duration(issue.end - issue.start)))
                    if (changed != null) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Update, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(16.dp))
                        Text(txt(R.string.changed_after_you_checked, changed), color = MaterialTheme.colorScheme.tertiary)
                    }
                    if (issue.reasons.isNotEmpty()) ReasonLines(issue.reasons)
                    if (issue.reason.isNotEmpty()) Text(issue.reason)
                    if (checked == null) TimelineLink()
                }
            },
            trailingContent = checked?.let { { Checkbox(it, onCheckedChange = null) } }
        ) { Text(result, style = MaterialTheme.typography.titleMedium) }
        if (checked == null) FlowRow(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) { buttons(txt(R.string.result_at_time, times(issue, zone), result)) }
    }
}

/** カードを押すとタイムラインで開くことの印 */
@Composable
private fun TimelineLink() = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(txt(R.string.see_in_timeline), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
}

/** 起きたことの種類の印と、記録への影響 */
private fun problemStyle(kind: QualityKind): Pair<ImageVector, String> = when (kind) {
    QualityKind.ACCURACY -> Icons.Default.GpsNotFixed to txt(R.string.low_accuracy_positions_arent_used_for)
    QualityKind.JUMP -> Icons.Default.WrongLocation to txt(R.string.positions_that_jumped_suddenly_arent)
    else -> Icons.Default.LocationOff to txt(R.string.there_are_no_positions_for_this_time)
}

/** 種類ごとの件数 */
@Composable
private fun ProblemKinds(issues: List<QualityIssue>) = StatsCard {
    val counts = issues.groupingBy { it.kind }.eachCount()
    counts.entries.sortedBy { it.key.ordinal }.forEach { (kind, count) ->
        val (icon, effect) = problemStyle(kind)
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            leadingContent = { Icon(icon, contentDescription = null) },
            supportingContent = { Text(effect) },
            trailingContent = { Text(txt(R.string.split_count, count), style = MaterialTheme.typography.titleMedium) }
        ) { Text(kind.label) }
    }
}

/** 記録の問題の1件（答えは求めない。押すと、タイムラインのその時刻を開く） */
@Composable
private fun ProblemCard(issue: QualityIssue, zone: ZoneId, onOpen: () -> Unit) = StatsCard {
    ListItem(
        modifier = Modifier.clickable(onClickLabel = txt(R.string.see_in_timeline), role = Role.Button, onClick = onOpen),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(problemStyle(issue.kind).first, contentDescription = null) },
        overlineContent = { Text(txt(R.string.range_and_duration, times(issue, zone), UiFormats.duration(issue.end - issue.start))) },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (issue.reason.isNotEmpty()) Text(issue.reason)
                TimelineLink()
            }
        }
    ) { Text(issue.kind.label) }
}

/** 次から起きにくくするための案内（過ぎた時間の位置は、設定を変えても戻らないことも伝える） */
@Composable
private fun ProblemHelp(open: (SettingsCategory) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
    StatsSectionHeader(txt(R.string.for_future_recording), subtitle = txt(R.string.changing_settings_helps_from_now_on_gaps), modifier = Modifier.padding(bottom = 6.dp))
    EditorItem(0, 2, Icons.Default.Tune, SettingsCategory.RECORDING.title, txt(R.string.review_how_to_record_and_which_sensors), { open(SettingsCategory.RECORDING) })
    EditorItem(1, 2, Icons.Default.MonitorHeart, SettingsCategory.QUALITY.title, txt(R.string.check_whether_permissions_or_power), { open(SettingsCategory.QUALITY) })
}

/** 「記録の問題」を開く（未確認の件数とは別に数える） */
@Composable
private fun ProblemsLink(count: Int, onOpen: () -> Unit) = EditorItem(
    0, 1, Icons.Default.SensorsOff, txt(R.string.recording_problems_2, count), if (count == 0) txt(R.string.no_gaps_or_location_problems) else txt(R.string.gaps_and_location_problems_no_answer), onOpen
)

/** 1日まとめての確認（終わった日の、滞在・移動と、「合っている」と答えられる残りの候補を確認済みにする） */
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
                        DayState.NONE -> txt(R.string.check_the_whole_day)
                        DayState.CONFIRMED -> txt(R.string.this_day_has_been_checked)
                        DayState.CHANGED -> txt(R.string.something_changed_after_you_checked)
                    },
                    style = MaterialTheme.typography.titleSmall
                )
            }
            val held = if (review.held > 0) txt(R.string.including_on_hold, review.held) else ""
            val contents = listOfNotNull(
                txt(R.string.stays, review.visits).takeIf { review.visits > 0 },
                txt(R.string.trips_3, review.trips).takeIf { review.trips > 0 },
                txt(R.string.to_check, review.candidates, held).takeIf { review.candidates > 0 }
            ).joinToString(txt(R.string.dot_separator))
            Text(
                if (review.state == DayState.CONFIRMED) txt(R.string.if_a_stay_or_trip_changes_it_is_shown, contents)
                else txt(R.string.if_the_timeline_looks_right_this_marks, contents) +
                        if (review.undecided > 0) txt(R.string.with_an_undecided_vehicle_or_rail_line, review.undecided) else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, end = 8.dp)
            )
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (review.state != DayState.NONE) TextButton(onClick = onClear) { Text(txt(R.string.undo_checking_the_whole_day)) }
                if (review.state != DayState.CONFIRMED) {
                    TextButton(onClick = onConfirm) {
                        Text(if (review.state == DayState.CHANGED) txt(R.string.check_the_whole_day_again) else txt(R.string.check_this_whole_day))
                    }
                }
            }
        }
    }
}
