package com.harugon.trode.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Train
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.R
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
import com.harugon.trode.i18n.txtCount
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.time.today
import com.harugon.trode.timeline.RailLine
import com.harugon.trode.timeline.RailLineRecord
import com.harugon.trode.timeline.RailNetwork
import com.harugon.trode.timeline.RailOption
import com.harugon.trode.timeline.RailQuestion
import com.harugon.trode.timeline.RailRejection
import com.harugon.trode.timeline.RailRide
import com.harugon.trode.timeline.RailRides
import com.harugon.trode.timeline.RailSection
import com.harugon.trode.ui.LocalWindowLayout
import com.harugon.trode.ui.RailLineDetail
import com.harugon.trode.ui.RailwaysUiState
import com.harugon.trode.ui.RailwaysViewModel
import com.harugon.trode.ui.TimelineTarget
import com.harugon.trode.ui.components.AppLoadingIndicator
import com.harugon.trode.ui.components.MapPaneScaffold
import com.harugon.trode.ui.components.MiniMapView
import com.harugon.trode.ui.components.RailOverlay
import com.harugon.trode.ui.components.ReadableLazyColumn
import com.harugon.trode.ui.components.TintedIcon
import com.harugon.trode.ui.components.tintedContainer
import com.harugon.trode.ui.theme.LocalActivityColors
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 鉄道の画面の操作 */
internal class RailwaysActions(
    val onSelect: (Int?) -> Unit = {},
    val onOpenRide: (RailRide) -> Unit = {},
    val onConfirm: (RailQuestion, RailOption) -> Unit = { _, _ -> },
    val onReject: (RailQuestion) -> Unit = {},
    val onRemove: (RailRide) -> Unit = {},
    val onAskAgain: (RailRide) -> Unit = {},
    val onRestore: (RailRejection) -> Unit = {},
    val onRetry: () -> Unit = {},
    val onCorrect: (RailRide) -> Unit = {},
    val onWrong: (RailRide, RailOption?) -> Unit = { _, _ -> }
)

/**
 * 場所タブの「鉄道」（乗った路線を地図に塗り、路線ごとの達成率を出す）
 *
 * @param onOpenDay 乗った日を開いた（この画面の上に、その日を重ねる）
 * @param onOpenHere 地図を長押しした地点に、いつ来たかを調べる
 * @param header 左右に並べるとき、右のパネルの上に置くもの
 */
@Composable
internal fun RailwaysScreen(
    onOpenDay: (TimelineTarget) -> Unit,
    onOpenHere: (latitude: Double, longitude: Double) -> Unit,
    header: @Composable () -> Unit,
    viewModel: RailwaysViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(viewModel) {
        viewModel.messages.collect {
            if (snackbar.showSnackbar(it.text, actionLabel = txt(R.string.undo), duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) viewModel.undo(it)
        }
    }
    val actions = remember(viewModel, onOpenDay) {
        RailwaysActions(
            viewModel::select, { viewModel.openRide(it, onOpenDay) }, viewModel::confirm, viewModel::reject,
            viewModel::remove, viewModel::askAgain, viewModel::restore, viewModel::retry, viewModel::markCorrect, viewModel::markWrong
        )
    }
    BackHandler(state.detail != null) { viewModel.select(null) }
    Box(Modifier.fillMaxSize()) {
        RailwaysContent(state, actions, header = header) { overlay, top, bottom, modifier ->
            MiniMapView(
                locations = emptyList(), overlay = overlay, showByDefault = true, modifier = modifier,
                // 路線を選んだら、その路線に寄せる
                fitKey = state.detail?.record?.line?.id, topInset = top, bottomInset = bottom,
                onLongPress = { onOpenHere(it.latitude, it.longitude) }
            )
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}

/** @param map 地図（描く線・上と下が隠れる高さ・修飾。Robolectric では地図を描けないため、テストで差し替える） */
@Composable
internal fun RailwaysContent(
    state: RailwaysUiState,
    actions: RailwaysActions,
    modifier: Modifier = Modifier,
    header: @Composable () -> Unit = {},
    map: @Composable (RailOverlay, Dp, Dp, Modifier) -> Unit
) {
    @Composable
    fun MapPanel(top: Dp, bottom: Dp, panel: Modifier) = Box(panel) { state.overlay?.let { map(it, top, bottom, Modifier.fillMaxSize()) } }

    @Composable
    fun Sheet(sheet: Modifier) {
        val network = state.network
        val detail = state.detail
        when {
            network == null -> Box(sheet, contentAlignment = Alignment.TopCenter) {
                if (state.failed) PassProgress(null, true, LOAD_FAILED, actions.onRetry) else AppLoadingIndicator(Modifier.padding(top = 48.dp))
            }
            detail != null -> LineDetail(network, detail, actions, sheet)
            else -> LineList(network, state, actions, sheet)
        }
    }

    if (LocalWindowLayout.current?.useTwoPane == true) MapPaneScaffold(
        showMap = true,
        showPane = true,
        modifier = modifier,
        map = {
            MapPanel(
                WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
                WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(), it
            )
        },
        pane = { pane ->
            Column(pane) {
                header()
                Sheet(Modifier.fillMaxWidth().weight(1f).padding(top = 12.dp))
            }
        }
    ) else MapSheetScaffold(modifier, map = { MapPanel(0.dp, it, Modifier.fillMaxSize()) }, sheet = { Sheet(it) })
}

private val LOAD_FAILED: String get() = txt(R.string.couldnt_check_the_railways_you_rode)

/** 初めに並べる「確かめてほしい移動」の数（続きは「すべて見る」で出す） */
private const val QUESTION_LIMIT = 2

/** 初めに並べる区間・乗った日の数 */
private const val DETAIL_LIMIT = 5

@Composable
private fun LineList(network: RailNetwork, state: RailwaysUiState, actions: RailwaysActions, modifier: Modifier) {
    val records = state.records
    var allQuestions by rememberSaveable { mutableStateOf(false) }
    var showRejections by rememberSaveable { mutableStateOf(false) }
    val today = LocalAppClock.current.today()
    // 路線の詳細から戻ったとき、見ていた行に戻る
    ReadableLazyColumn(modifier, state = rememberLazyListState(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "summary") { Summary(network.totalMeters, records.riddenMeters, records.completed) }
        if (state.progress != null || state.failed) item(key = "progress") { PassProgress(state.progress, state.failed, LOAD_FAILED, actions.onRetry) }
        records.newest?.let { (ride, lines) -> item(key = "newest") { NewestBand(ride, lines, today) { actions.onSelect(lines.first().id) } } }
        if (records.questions.isNotEmpty()) {
            title(txt(R.string.trips_to_check_2, records.questions.size))
            items(if (allQuestions) records.questions else records.questions.take(QUESTION_LIMIT), key = { "question-${it.id}" }) {
                QuestionCard(network, it, today, actions)
            }
            if (!allQuestions && records.questions.size > QUESTION_LIMIT) showAll("questions", records.questions.size) { allQuestions = true }
            if (records.lines.isNotEmpty()) title(txt(R.string.lines_you_rode))
        }
        items(records.lines, key = { "line-${it.line.id}" }) { LineRow(it) { actions.onSelect(it.line.id) } }
        if (records.lines.isEmpty() && records.questions.isEmpty() && state.progress == null && !state.failed) item(key = "empty") {
            StatsEmpty(Icons.Default.Train, txt(R.string.when_you_record_train_trips_the_lines))
        }
        if (records.rejections.isNotEmpty()) {
            item(key = "rejections") {
                TextButton(onClick = { showRejections = !showRejections }, modifier = Modifier.padding(start = 4.dp, top = 8.dp)) {
                    Text(if (showRejections) txt(R.string.close_removed_trips) else txt(R.string.removed_trips, records.rejections.size))
                }
            }
            if (showRejections) items(records.rejections, key = { "rejection-${it.decisionIds}-${it.ride.start}" }) { RejectionRow(network, it, today, actions) }
        }
        item(key = "credit") {
            // 出典を示すことが利用の条件
            Text(
                txt(R.string.lines_are_matched_only_on_this_device),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp)
            )
        }
    }
}

private fun LazyListScope.title(text: String) = item(key = text) {
    StatsSectionHeader(text, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp))
}

private fun LazyListScope.showAll(key: String, count: Int, onClick: () -> Unit) = item(key = "all-$key") {
    TextButton(onClick = onClick, modifier = Modifier.padding(horizontal = 4.dp)) { Text(txt(R.string.see_all, count)) }
}

@Composable
private fun Summary(totalMeters: Long, riddenMeters: Long, completed: Int) {
    val ridden = kmText(riddenMeters)
    val total = "%,d".format(Locale.ROOT, totalMeters / 1000)
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 10.dp), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f).clearAndSetSemantics { contentDescription = txt(R.string.rode_of_km_of_railways_in_japan, total, ridden) }) {
            Text(txt(R.string.railways_ridden_in_japan), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row {
                Text(ridden, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, modifier = Modifier.alignByBaseline())
                Text(" / $total km", style = MaterialTheme.typography.titleMedium, modifier = Modifier.alignByBaseline())
            }
        }
        Column(Modifier.padding(bottom = 4.dp).clearAndSetSemantics { contentDescription = txt(R.string.lines_completed, completed) }, horizontalAlignment = Alignment.End) {
            Text(txt(R.string.completed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(txtCount(R.plurals.lines, completed, completed), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
    }
}

/** 電車の色の淡い地に置く文字の色（ライト・ダークとも読める濃さにする） */
@Composable
private fun onTint(): Color = lerp(LocalActivityColors.current.train.color, MaterialTheme.colorScheme.onSurface, 0.55f)

/** 自動で塗ったことを伝える帯（押すと、その路線を開く） */
@Composable
private fun NewestBand(ride: RailRide, lines: List<RailLine>, today: LocalDate, onClick: () -> Unit) {
    val rail = LocalActivityColors.current.train.color
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = tintedContainer(rail),
        contentColor = onTint(),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 4.dp)
    ) {
        Row(
            Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(Icons.Default.AutoAwesome, contentDescription = null)
            Text(
                buildAnnotatedString {
                    append(txt(R.string.from_trip_on, dateText(ride.date, today)))
                    lines.forEachIndexed { i, line ->
                        if (i > 0) append(txt(R.string.and))
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(line.title) }
                    }
                    append(txt(R.string.colored_in_automatically))
                },
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuestionCard(network: RailNetwork, question: RailQuestion, today: LocalDate, actions: RailwaysActions) {
    val ride = question.rides.first()
    val labels = remember(network, question) { RailRides.labels(network, question.options) }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
    ) {
        Column(Modifier.padding(bottom = 8.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable(onClickLabel = txt(R.string.open_this_day)) { actions.onOpenRide(ride) }.heightIn(min = 48.dp)
                    .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(RailRides.span(ride.legs), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        dateText(ride.date, today) + (if (question.rides.size > 1) txt(R.string.same_section_more_times, question.rides.size - 1) else "") +
                            if (question.partial) txt(R.string.did_you_ride_the_rest_too) else txt(R.string.which_line_did_you_ride_2),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
            }
            FlowRow(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                question.options.forEachIndexed { i, option ->
                    AssistChip(
                        onClick = { actions.onConfirm(question, option) },
                        label = { Text(labels[i]) },
                        leadingIcon = { Icon(Icons.Default.Train, contentDescription = null, tint = LocalActivityColors.current.train.color) }
                    )
                }
                AssistChip(onClick = { actions.onReject(question) }, label = { Text(if (question.partial) txt(R.string.didnt_ride) else txt(R.string.not_by_rail)) })
            }
        }
    }
}

/** 路線の名前と会社名、進み具合の棒と、乗った距離 */
@Composable
private fun LineRow(record: RailLineRecord, onClick: () -> Unit) {
    val line = record.line
    val rail = LocalActivityColors.current.train.color
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = txt(R.string.see_sections_ridden), onClick = onClick).heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 9.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TintedIcon(Icons.Default.Train, tint = rail)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                buildAnnotatedString {
                    append(line.name)
                    // 路線名に会社の名前が入っているもの（江ノ島電鉄線など）には、重ねて出さない
                    if (!line.name.startsWith(line.operator)) withStyle(
                        MaterialTheme.typography.bodySmall.toSpanStyle().copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ) { append(" ${line.operator}") }
                },
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            ShareBar(record.share)
        }
        Column(horizontalAlignment = Alignment.End) {
            Share(record)
            Text(riddenKm(record), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHighest)
}

/** すべて乗ったら「完乗」の印、まだなら割合 */
@Composable
private fun Share(record: RailLineRecord) {
    val fill = lerp(LocalActivityColors.current.train.color, Color.Black, 0.12f)
    if (record.complete) Surface(
        shape = CircleShape,
        color = fill,
        // 濃い青（ライト）には白、明るい青（ダーク）には黒の文字（差の大きい方）
        contentColor = if (fill.luminance() > 0.18f) Color.Black else Color.White
    ) {
        Text(txt(R.string.completed), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.dp))
    } else {
        // ほんの少しの区間でも 0% とは書かず、残りがあるうちは 100% とも書かない
        Text("${(record.share * 100).toInt().coerceIn(1, 99)}%", style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ShareBar(share: Float) {
    Box(Modifier.fillMaxWidth().height(7.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
        Spacer(Modifier.fillMaxWidth(share.coerceAtLeast(0.02f)).fillMaxHeight().background(LocalActivityColors.current.train.color, CircleShape))
    }
}

/** 路線の詳細（まだの区間・乗った区間・乗った日） */
@Composable
private fun LineDetail(network: RailNetwork, detail: RailLineDetail, actions: RailwaysActions, modifier: Modifier) {
    val record = detail.record
    val line = record.line
    var allRides by rememberSaveable(line.id) { mutableStateOf(false) }
    var allSections by rememberSaveable(line.id) { mutableStateOf(false) }
    val today = LocalAppClock.current.today()
    ReadableLazyColumn(modifier, contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "header") {
            Column(Modifier.padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { actions.onSelect(null) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = txt(R.string.back_to_the_list_of_lines)) }
                    Column(Modifier.weight(1f)) {
                        Text(line.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(line.operator, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Share(record)
                        Text(riddenKm(record), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Box(Modifier.padding(start = 16.dp)) { ShareBar(record.share) }
            }
        }
        if (detail.rest.isNotEmpty()) {
            title(txt(R.string.sections_left))
            sections(if (allSections) detail.rest else detail.rest.take(DETAIL_LIMIT), "rest")
            if (!allSections && detail.rest.size > DETAIL_LIMIT) showAll("rest", detail.rest.size) { allSections = true }
            title(txt(R.string.sections_ridden))
            sections(detail.ridden, "ridden")
        }
        title(txt(R.string.days_ridden, record.rides.size))
        items(if (allRides) record.rides else record.rides.take(DETAIL_LIMIT), key = { "ride-${it.start}" }) { RideRow(network, it, line.id, today, actions) }
        if (!allRides && record.rides.size > DETAIL_LIMIT) showAll("rides", record.rides.size) { allRides = true }
    }
}

private fun LazyListScope.sections(sections: List<RailSection>, key: String) = items(sections.size, key = { "$key-$it" }) { i ->
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(sectionText(sections[i]), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text("${lineKm(sections[i].meters)} km", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun sectionText(section: RailSection): String = when (section.ends.size) {
    0 -> txt(R.string.between_stations)
    1 -> txt(R.string.section_through, section.ends[0])
    2 -> section.ends.joinToString(txt(R.string.range_separator))
    else -> txt(R.string.between, section.ends.joinToString(txt(R.string.dot_separator)))
}

@Composable
private fun RideRow(network: RailNetwork, ride: RailRide, line: Int, today: LocalDate, actions: RailwaysActions) {
    var menu by remember { mutableStateOf(false) }
    var fixing by remember { mutableStateOf(false) }
    if (fixing) {
        val labels = remember(network, ride) { RailRides.labels(network, listOf(RailOption(ride.legs)) + ride.alternatives) }
        RailFixDialog(
            current = labels.first(), choices = labels.drop(1),
            onPick = { i -> fixing = false; actions.onWrong(ride, ride.alternatives[i]) },
            onUnknown = { fixing = false; actions.onWrong(ride, null) },
            onNotRail = { fixing = false; actions.onRemove(ride) },
            onDismiss = { fixing = false }
        )
    }
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = txt(R.string.open_this_day)) { actions.onOpenRide(ride) }.heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(RailRides.span(ride.legs, line).ifEmpty { txt(R.string.between_stations) }, style = MaterialTheme.typography.bodyLarge)
            Text(
                txt(R.string.pack_and_size, dateText(ride.date, today), if (ride.confirmed) txt(R.string.confirmed_line) else txt(R.string.automatic_2)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = txt(R.string.options_for_this_trip)) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (!ride.confirmed) DropdownMenuItem(text = { Text(txt(R.string.this_line_is_correct)) }, onClick = { menu = false; actions.onCorrect(ride) })
                DropdownMenuItem(text = { Text(txt(R.string.edit)) }, onClick = { menu = false; fixing = true })
                if (ride.confirmed) DropdownMenuItem(text = { Text(txt(R.string.set_back_to_automatic_2)) }, onClick = { menu = false; actions.onAskAgain(ride) })
                DropdownMenuItem(text = { Text(txt(R.string.remove_this_trip)) }, onClick = { menu = false; actions.onRemove(ride) })
            }
        }
    }
}

@Composable
private fun RejectionRow(network: RailNetwork, rejection: RailRejection, today: LocalDate, actions: RailwaysActions) {
    val ride = rejection.ride
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = txt(R.string.open_this_day)) { actions.onOpenRide(ride) }.heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(RailRides.span(ride.legs), style = MaterialTheme.typography.bodyLarge)
            Text(
                dateText(ride.date, today) + txt(R.string.dot_separator) + ride.legs.map { network.lines[it.line].title }.distinct().joinToString(" → ") +
                    if (rejection.count > 1) txt(R.string.same_section_times, rejection.count) else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        TextButton(onClick = { actions.onRestore(rejection) }) { Text(txt(R.string.undo)) }
    }
}

private val thisYear by localized { DateTimeFormatter.ofPattern(txt(R.string.eee_mmm_d), textLocale()) }
private val otherYear by localized { DateTimeFormatter.ofPattern(txt(R.string.eee_mmm_d_yyyy), textLocale()) }

private fun dateText(date: LocalDate, today: LocalDate): String = date.format(if (date.year == today.year) thisYear else otherYear)

/** 全体の距離（10km に満たないうちは小数1桁まで） */
private fun kmText(meters: Long): String =
    if (meters in 1 until 10_000) "%.1f".format(Locale.ROOT, meters / 1000.0) else "%,d".format(Locale.ROOT, meters / 1000)

/** 乗った長さと路線の長さ（完乗なら、構内の短い線が残っていても同じ数字にそろえる） */
private fun riddenKm(record: RailLineRecord): String =
    "${lineKm(if (record.complete) record.totalMeters else record.riddenMeters)} / ${lineKm(record.totalMeters)} km"

private fun lineKm(meters: Long): String = "%.1f".format(Locale.ROOT, meters / 1000.0)
