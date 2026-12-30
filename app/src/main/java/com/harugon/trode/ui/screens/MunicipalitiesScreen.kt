package com.harugon.trode.ui.screens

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Hotel
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.R
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.time.today
import com.harugon.trode.timeline.MunicipalityEvent
import com.harugon.trode.timeline.MunicipalityLevel
import com.harugon.trode.timeline.MunicipalityMap
import com.harugon.trode.timeline.MunicipalityRecords
import com.harugon.trode.ui.LocalWindowLayout
import com.harugon.trode.ui.MunicipalitiesUiState
import com.harugon.trode.ui.MunicipalitiesViewModel
import com.harugon.trode.ui.WorldPaint
import com.harugon.trode.ui.TimelineTarget
import com.harugon.trode.ui.components.AppLoadingIndicator
import com.harugon.trode.ui.components.MapPaneScaffold
import com.harugon.trode.ui.components.MunicipalityColors
import com.harugon.trode.ui.components.MunicipalityMapView
import com.harugon.trode.ui.components.ReadableLazyColumn
import com.harugon.trode.ui.components.TintedIcon
import com.harugon.trode.ui.components.mapControlContainerColor
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 場所タブの「市区町村」（訪れた市区町村を、泊まった・立ち寄った・通過した の3段階で塗り分ける）
 *
 * 日本の外の記録があれば、国を塗り分けた世界の地図を先に出し、日本の市区町村へ切り替えられる（日本の記録があるとき）。
 * 日本の記録だけなら、国の地図は出さない。
 *
 * 初めは、いちばん多く訪れた都道府県を出す。「全国を見る」で全国の地図と都道府県ごとの達成率に変わる。
 *
 * @param onOpenDay 塗った日を開いた（この画面の上に、その日を重ねる）
 * @param header 左右に並べるとき、右のパネルの上に置くもの
 */
@Composable
internal fun MunicipalitiesScreen(
    onOpenDay: (TimelineTarget) -> Unit,
    header: @Composable () -> Unit,
    viewModel: MunicipalitiesViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    MunicipalitiesContent(state, viewModel::select, { viewModel.openEvent(it, onOpenDay) }, viewModel::retry, onShowWorld = viewModel::selectWorld, header = header)
}

@Composable
internal fun MunicipalitiesContent(
    state: MunicipalitiesUiState,
    onSelectPrefecture: (Int?) -> Unit,
    onOpenEvent: (MunicipalityEvent) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onShowWorld: () -> Unit = {},
    header: @Composable () -> Unit = {}
) {
    val twoPane = LocalWindowLayout.current?.useTwoPane == true
    val world = state.world?.takeIf { state.showWorld }
    val map = world?.map ?: state.map
    val records = world?.records ?: state.records
    // 地図でタップした市区町村（都道府県を変えたら選び直す）
    var selected by rememberSaveable(state.prefecture, world != null) { mutableStateOf<Int?>(null) }

    @Composable
    fun MapPanel(topInset: Dp, bottomInset: Dp, panel: Modifier) = Box(panel) {
        if (map == null) return@Box
        MunicipalityMapView(
            map = map,
            prefecture = state.prefecture.takeIf { world == null },
            records = records,
            world = world != null,
            modifier = Modifier.fillMaxSize(),
            topInset = topInset,
            bottomInset = bottomInset,
            selected = selected,
            onSelect = { tapped ->
                // 全国では市区町村が小さいので、まずその都道府県へ寄る
                if (world == null && state.prefecture == null) tapped?.let { onSelectPrefecture(it.prefecture) }
                else selected = tapped?.code?.takeIf { it != selected }
            }
        )
        selected?.let { code ->
            SelectedMunicipality(
                map, records, code, onOpenEvent,
                Modifier.align(Alignment.TopStart).padding(top = topInset).padding(8.dp)
            )
        }
        // 出典を示すことが利用の条件
        Text(
            if (world != null) txt(R.string.made_with_natural_earth) else txt(R.string.based_on_mlit_national_land_numerical),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.BottomEnd).padding(bottom = bottomInset).padding(horizontal = 12.dp, vertical = 4.dp)
        )
    }

    @Composable
    fun Sheet(sheet: Modifier) {
        if (map == null) Box(sheet, contentAlignment = Alignment.TopCenter) {
            if (state.failed) PassProgress(null, true, LOAD_FAILED, onRetry) else AppLoadingIndicator(Modifier.padding(top = 48.dp))
        } else if (world != null) CountryList(world, state, { onSelectPrefecture(null) }, onOpenEvent, onRetry, sheet)
        else MunicipalityList(map, state, onSelectPrefecture, onShowWorld, onOpenEvent, onRetry, sheet)
    }

    if (twoPane) MapPaneScaffold(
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

private val LOAD_FAILED: String get() = txt(R.string.couldnt_check_the_municipalities_you)
private val WORLD_LOAD_FAILED: String get() = txt(R.string.couldnt_check_the_areas_you_passed)

/** 初めに並べる「新しく塗った」の数（続きは「すべて見る」で出す） */
private const val PAINTED_LIMIT = 5

@Composable
private fun MunicipalityList(
    map: MunicipalityMap,
    state: MunicipalitiesUiState,
    onSelectPrefecture: (Int?) -> Unit,
    onShowWorld: () -> Unit,
    onOpenEvent: (MunicipalityEvent) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier
) {
    val prefecture = state.prefecture
    val records = state.records
    val unit = MunicipalityMap.unit(prefecture)
    val targets = remember(map, prefecture) { map.of(prefecture).filter { it.counted } }
    val painted = remember(records, prefecture) { records.painted.filter { prefecture == null || it.code / 1000 == prefecture } }
    var showAll by rememberSaveable(prefecture) { mutableStateOf(false) }
    val today = LocalAppClock.current.today()
    ReadableLazyColumn(modifier, contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "summary") {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    val count = targets.count { it.code in records.levels }
                    val name = prefecture?.let(map::prefectureName) ?: txt(R.string.all_japan)
                    Column(
                        Modifier.weight(1f).clearAndSetSemantics { contentDescription = txt(R.string.of_colored_in, name, targets.size, unit, count) }
                    ) {
                        Text(name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row {
                            Text("%,d".format(Locale.ROOT, count), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, modifier = Modifier.alignByBaseline())
                            Text(" / %,d %s".format(Locale.ROOT, targets.size, unit), style = MaterialTheme.typography.titleMedium, modifier = Modifier.alignByBaseline())
                        }
                    }
                    if (prefecture != null) ScopeChip(txt(R.string.all_japan_2), Icons.Default.Map) { onSelectPrefecture(null) }
                    else if (state.world != null) ScopeChip(txt(R.string.world), Icons.Default.Public, onShowWorld)
                }
                LevelSummary(remember(records, targets) { LEVELS.map { it to records.count(targets, it) } })
            }
        }
        if (state.progress != null || state.failed) item(key = "progress") { PassProgress(state.progress, state.failed, LOAD_FAILED, onRetry) }
        if (painted.isNotEmpty()) {
            sectionTitle(txt(R.string.newly_colored, unit))
            items(if (showAll) painted else painted.take(PAINTED_LIMIT), key = { "${it.code}-${it.level}" }) { event ->
                PaintedRow(map, event, today, showPrefecture = prefecture == null, onOpen = { onOpenEvent(event) })
            }
            if (!showAll && painted.size > PAINTED_LIMIT) item(key = "all") {
                TextButton(onClick = { showAll = true }, modifier = Modifier.padding(horizontal = 4.dp)) { Text(txt(R.string.see_all, painted.size)) }
            }
        } else if (state.progress == null && !state.failed) item(key = "empty") {
            StatsEmpty(Icons.Default.Map, if (prefecture == null) txt(R.string.municipalities_you_visit_are_colored_in) else txt(R.string.you_havent_visited_any_in_yet, map.prefectureName(prefecture), unit))
        }
        if (prefecture == null) {
            sectionTitle(txt(R.string.prefectures))
            items((1..MunicipalityMap.PREFECTURE_COUNT).toList(), key = { "prefecture-$it" }) { PrefectureRow(map, records, it) { onSelectPrefecture(it) } }
        } else {
            val rest = targets.filter { it.code !in records.levels }
            // 通過を調べ終えるまでは、通っただけの市区町村が「まだ」に混ざるので出さない
            if (rest.isNotEmpty() && painted.isNotEmpty() && state.progress == null && !state.failed) {
                sectionTitle(txt(R.string.not_visited_yet, unit, rest.size))
                item(key = "rest") {
                    Text(
                        rest.joinToString(txt(R.string.dot_separator)) { it.name },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
            }
        }
    }
}

/** 塗った国と地域（全部で何か国かは数え方が分かれるので、訪れた数だけを出す） */
@Composable
private fun CountryList(
    world: WorldPaint,
    state: MunicipalitiesUiState,
    onShowJapan: () -> Unit,
    onOpenEvent: (MunicipalityEvent) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier
) {
    val records = world.records
    var showAll by rememberSaveable { mutableStateOf(false) }
    val today = LocalAppClock.current.today()
    ReadableLazyColumn(modifier, contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "summary") {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f).clearAndSetSemantics { contentDescription = txt(R.string.countries_and_regions_visited, records.levels.size) }) {
                        Text(txt(R.string.countries_and_regions_visited_2), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("${records.levels.size}", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                    }
                    if (state.japan) ScopeChip(txt(R.string.japan_by_municipality), Icons.Default.Map, onShowJapan)
                }
                if (records.levels.isNotEmpty()) LevelSummary(
                    remember(records) { LEVELS.filterNotNull().map { level -> level to records.levels.values.count { it == level } } }
                )
            }
        }
        if (state.progress != null || state.failed) item(key = "progress") { PassProgress(state.progress, state.failed, WORLD_LOAD_FAILED, onRetry) }
        if (records.painted.isNotEmpty()) {
            sectionTitle(txt(R.string.newly_colored_countries_and_regions))
            items(if (showAll) records.painted else records.painted.take(PAINTED_LIMIT), key = { "${it.code}-${it.level}" }) { event ->
                PaintedRow(world.map, event, today, showPrefecture = false, onOpen = { onOpenEvent(event) })
            }
            if (!showAll && records.painted.size > PAINTED_LIMIT) item(key = "all") {
                TextButton(onClick = { showAll = true }, modifier = Modifier.padding(horizontal = 4.dp)) { Text(txt(R.string.see_all, records.painted.size)) }
            }
        } else if (state.progress == null && !state.failed) item(key = "empty") {
            StatsEmpty(Icons.Default.Public, txt(R.string.countries_you_visit_are_colored_in_here))
        }
    }
}

@Composable
private fun ScopeChip(label: String, icon: ImageVector, onClick: () -> Unit) = AssistChip(
    onClick = onClick,
    label = { Text(label) },
    leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize)) }
)

/** 濃い順（最後は「まだ」） */
private val LEVELS: List<MunicipalityLevel?> = MunicipalityLevel.entries.sortedDescending() + null

private fun LazyListScope.sectionTitle(text: String) = item(key = text) {
    StatsSectionHeader(text, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 2.dp))
}

/** 段階ごとの数の帯と、色の見方を兼ねた数 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LevelSummary(counts: List<Pair<MunicipalityLevel?, Int>>) {
    Column(
        Modifier.fillMaxWidth().clearAndSetSemantics {
            contentDescription = counts.joinToString(txt(R.string.list_separator)) { (level, count) -> "${level?.label ?: txt(R.string.not_yet)} $count" }
        },
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        LevelBar(counts, 14.dp)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            counts.forEach { (level, count) ->
                // 数の桁が多くて詰まるときは、くっつけずに折り返す
                Row(Modifier.padding(end = if (level == null) 0.dp else 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Spacer(Modifier.size(8.dp).background(levelColor(level), CircleShape))
                    Text("${level?.label ?: txt(R.string.not_yet)} ${"%,d".format(Locale.ROOT, count)}", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun LevelBar(counts: List<Pair<MunicipalityLevel?, Int>>, height: Dp, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().height(height).clip(CircleShape), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        counts.forEach { (level, count) ->
            if (count > 0) Spacer(Modifier.weight(count.toFloat()).fillMaxHeight().background(levelColor(level)))
        }
    }
}

@Composable
private fun levelColor(level: MunicipalityLevel?): Color =
    if (level == null) MaterialTheme.colorScheme.surfaceContainerHighest else MunicipalityColors.of(MaterialTheme.colorScheme).of(level)

private val thisYear by localized { DateTimeFormatter.ofPattern(txt(R.string.eee_mmm_d), textLocale()) }
private val otherYear by localized { DateTimeFormatter.ofPattern(txt(R.string.eee_mmm_d_yyyy), textLocale()) }

private fun dateText(date: LocalDate, today: LocalDate): String = date.format(if (date.year == today.year) thisYear else otherYear)

private fun levelIcon(level: MunicipalityLevel): ImageVector = when (level) {
    MunicipalityLevel.SLEPT -> Icons.Default.Hotel
    MunicipalityLevel.STAYED -> Icons.Default.LocationOn
    MunicipalityLevel.PASSED -> Icons.Default.Route
}

@Composable
private fun PaintedRow(map: MunicipalityMap, event: MunicipalityEvent, today: LocalDate, showPrefecture: Boolean, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = txt(R.string.open_this_day), onClick = onOpen).heightIn(min = 60.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TintedIcon(levelIcon(event.level))
        Column(Modifier.weight(1f)) {
            Text((if (showPrefecture) map.prefectureName(event.code / 1000) + " " else "") + map[event.code]?.name.orEmpty(), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                txt(R.string.for_the_first_time, dateText(event.date, today), event.level.label),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHighest)
}

@Composable
private fun PrefectureRow(map: MunicipalityMap, records: MunicipalityRecords, prefecture: Int, onClick: () -> Unit) {
    val targets = remember(map, prefecture) { map.of(prefecture).filter { it.counted } }
    val counts = remember(records, targets) { LEVELS.map { it to records.count(targets, it) } }
    val painted = targets.size - counts.last().second
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = txt(R.string.show_on_the_map), onClick = onClick).heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(map.prefectureName(prefecture), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.widthIn(min = 72.dp))
        LevelBar(counts, 8.dp, Modifier.weight(1f))
        Text(
            "$painted / ${targets.size}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { contentDescription = txt(R.string.of_colored_in_2, targets.size, MunicipalityMap.unit(prefecture), painted) }
        )
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
}

/** 地図でタップした市区町村の名前と、今の段階（押すと、その段階になった日を開く） */
@Composable
private fun SelectedMunicipality(
    map: MunicipalityMap,
    records: MunicipalityRecords,
    code: Int,
    onOpenEvent: (MunicipalityEvent) -> Unit,
    modifier: Modifier
) {
    val municipality = map[code] ?: return
    val level = records.levels[code]
    val event = records.painted.firstOrNull { it.code == code && it.level == level }
    val today = LocalAppClock.current.today()
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = mapControlContainerColor(),
        shadowElevation = 3.dp,
        modifier = modifier.then(
            if (event != null) Modifier.clip(MaterialTheme.shapes.medium).clickable(onClickLabel = txt(R.string.open_this_day)) { onOpenEvent(event) } else Modifier
        )
    ) {
        Row(
            Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Spacer(Modifier.size(12.dp).background(levelColor(level), CircleShape))
            Column {
                Text(municipality.name, style = MaterialTheme.typography.titleSmall)
                Text(
                    if (event == null) txt(R.string.not_visited_yet_2) else txt(R.string.for_the_first_time_on, dateText(event.date, today), event.level.label),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (event != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(20.dp))
        }
    }
}
