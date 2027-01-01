package com.harugon.trode.ui.screens

import com.harugon.trode.timeline.RecordSource
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.i18n.txtCount
import com.harugon.trode.ui.TimelineTarget
import com.harugon.trode.ui.components.AppLoadingIndicator
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.items
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.EditHistory
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.timeline.DaySummary
import com.harugon.trode.timeline.FrequentPlace
import com.harugon.trode.timeline.StatsPeriod
import com.harugon.trode.timeline.YearRecaps
import com.harugon.trode.ui.AdaptiveLayout
import com.harugon.trode.ui.PlaceLook
import com.harugon.trode.ui.PlaceTime
import com.harugon.trode.ui.StatsViewModel
import com.harugon.trode.ui.UiFormats
import com.harugon.trode.ui.theme.ActivityColors
import com.harugon.trode.ui.theme.LocalActivityColors

/**
 * 統計画面（日・週・月・年）
 *
 * どの期間も「期間の見出し（前後へ移る）→ 合計 → 内訳 → 場所」の順に並べる。
 * 日の統計も前後の日へ移れる。場所の行をタップすると場所の詳細（訪問履歴）を開く。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatsScreen(
    onOpenMovie: () -> Unit = {},
    viewModel: StatsViewModel = hiltViewModel(),
    onOpenPlace: (Long) -> Unit = {},
    onOpenYearRecap: (year: Int, source: RecordSource) -> Unit = { _, _ -> },
    onOpenTrip: (TimelineTarget) -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val frequentPlaces by viewModel.frequentPlaces.collectAsStateWithLifecycle()
    val period by viewModel.period.collectAsStateWithLifecycle()
    val periodState by viewModel.periodState.collectAsStateWithLifecycle()

    var showTrips by remember(uiState.date, period) { mutableStateOf(false) }
    val day = uiState.day
    if (showTrips && day != null) {
        val zone = LocalAppClock.current.zone()
        AlertDialog(
            onDismissRequest = { showTrips = false },
            title = { Text(txt(R.string.distance_by_travel_mode)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 440.dp)) {
                    items(uiState.trips) { trip ->
                        val whole by produceState<Double?>(null, trip, day) {
                            value = viewModel.wholeDistance(day, trip)
                        }
                        Column(Modifier.fillMaxWidth().clickable(onClickLabel = txt(R.string.open_trip)) {
                            showTrips = false
                            viewModel.openTrip(day.date, trip, onOpenTrip)
                        }.padding(vertical = 12.dp)) {
                            Text(EditHistory.timeRangeLabel(trip.startTime, trip.endTime, zone) + "　" + trip.mode.label)
                            val distance = UiFormats.distance(trip.distanceMeters)
                            Text(whole?.let { txt(R.string.this_day_whole_trip, distance, UiFormats.distance(it)) } ?: distance,
                                color = MaterialTheme.colorScheme.primary)
                        }
                        HorizontalDivider()
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showTrips = false }) { Text(txt(R.string.close)) } }
        )
    }

    val activityColors = LocalActivityColors.current
    val rows = remember(uiState.summary, activityColors) { breakdownRows(uiState.summary, activityColors) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(txt(R.string.stats)) },
                actions = { TextButton(onClick = onOpenMovie) { Text(txt(R.string.movie_title)) } },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { paddingValues ->
        StatsGrid(modifier = Modifier.padding(paddingValues)) { wide ->
            // 年間のまとめ（年の統計では表示中の年、それ以外は12月・1月にだけ案内する。表示中の日ではなく今日で決める）
            val recapYear = if (period == StatsPeriod.YEAR) periodState.first.year else YearRecaps.bannerYear(uiState.today)
            val shownDay = period == StatsPeriod.DAY
            statsTop(
                wide = wide,
                // 日・週・月・年
                selector = { StatsPeriodSelector(selected = period, onSelect = viewModel::setPeriod) },
                recap = recapYear?.let { year -> { YearRecapBanner(year = year, onClick = {
                    // 年の統計で見ている方の記録でまとめる
                    onOpenYearRecap(year, periodState.summary?.source?.takeIf { period == StatsPeriod.YEAR } ?: RecordSource.TRODE)
                }) } },
                // 期間の見出し（前・次の期間へ。今の期間でなければ「今日」などで戻れる）
                header = {
                    StatsPeriodHeader(
                        period = period,
                        first = if (shownDay) uiState.date else periodState.first,
                        last = if (shownDay) uiState.date else periodState.last,
                        today = uiState.today,
                        onShift = viewModel::shift,
                        onCurrent = viewModel::goToCurrent
                    )
                }
            )

            if (period != StatsPeriod.DAY) {
                val summary = periodState.summary
                if (summary == null) {
                    item(key = "loading", span = StaggeredGridItemSpan.FullLine) {
                        Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                            AppLoadingIndicator()
                        }
                    }
                } else {
                    if (summary.otherDays > 0) {
                        item(key = "source", span = StaggeredGridItemSpan.FullLine) { RecordSourceSelector(summary.source, viewModel::setSource) }
                    } else if (summary.source == RecordSource.GOOGLE_TIMELINE) {
                        item(key = "source", span = StaggeredGridItemSpan.FullLine) { ImportedRecordsNote() }
                    }
                    item(key = "summary") { SummaryCard(summary = summary.total, footnote = periodFootnote(summary.total, summary.recordedDays)) }
                    item(key = "chart") { PeriodDistanceChart(summary) }
                    item(key = "breakdown") {
                        StatsSection(txt(R.string.by_activity)) { ActivityBreakdownCard(rows = breakdownRows(summary.total, activityColors)) }
                    }
                    // 1週間の過ごし方（月・年。週では1日ずつしかないので出さない）
                    summary.week?.takeIf { period != StatsPeriod.WEEK && it.hasData }?.let { week ->
                        item(key = "week") {
                            StatsSection(txt(R.string.how_you_spend_your_week), subtitle = txt(R.string.what_took_longest_for_each_day_and_hour)) { WeekPatternCard(week) }
                        }
                    }
                    item(key = "places") { StatsSection(txt(R.string.where_you_stayed_most)) { PeriodPlacesCard(summary, onOpenPlace) } }
                    // 場所の種類（施設の種類から）
                    item(key = "kinds") {
                        StatsSection(txt(R.string.types_of_places), subtitle = txt(R.string.time_at_places_with_a_known_type_except)) { PlaceKindsCard(summary.kinds) }
                    }
                }
                return@StatsGrid
            }

            if (uiState.isImported) item(key = "source", span = StaggeredGridItemSpan.FullLine) { ImportedRecordsNote() }

            // 日の合計
            item(key = "summary") {
                SummaryCard(summary = uiState.summary, onDistance = if (uiState.trips.isEmpty()) null else ({ showTrips = true }))
            }

            // 1日の過ごし方（滞在と移動手段ごとの時間）
            item(key = "breakdown") {
                StatsSection(txt(R.string.how_you_spent_the_day), subtitle = txt(R.string.time_by_stay_and_travel_mode_time)) { ActivityBreakdownCard(rows = rows) }
            }

            // 訪問した場所
            item(key = "places") { StatsSection(txt(R.string.places_visited_2)) { PlacesCard(places = uiState.places, onOpenPlace = onOpenPlace) } }

            // よく行く場所（直近30日）
            item(key = "frequent") {
                StatsSection(txt(R.string.places_you_go_often), subtitle = txt(R.string.longest_stays_in_the_last_30_days)) { FrequentPlacesCard(places = frequentPlaces, onOpenPlace = onOpenPlace) }
            }
        }
    }
}

/**
 * 統計のカードの並べ方（Material 3 の feed の並べ方）
 *
 * 狭い画面では1列、広い画面では2列にし、高さの違うカードを短い方の列から詰める。広すぎる画面では中央に寄せる。
 */
@Composable
internal fun StatsGrid(modifier: Modifier = Modifier, content: LazyStaggeredGridScope.(wide: Boolean) -> Unit) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth.value >= AdaptiveLayout.STATS_TWO_COLUMN_MIN_DP
        val gutter = AdaptiveLayout.sideGutter(maxWidth.value, AdaptiveLayout.STATS_MAX_WIDTH_DP).dp
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Fixed(if (wide) 2 else 1),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp + gutter, vertical = 16.dp),
            verticalItemSpacing = 16.dp,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) { content(wide) }
    }
}

/** 統計の上端（期間の切り替え・年間のまとめの案内・期間の見出し）。2列のときは、切り替えと見出しを横に並べる */
internal fun LazyStaggeredGridScope.statsTop(
    wide: Boolean,
    selector: @Composable () -> Unit,
    recap: (@Composable () -> Unit)?,
    header: @Composable () -> Unit
) {
    val full = StaggeredGridItemSpan.FullLine
    if (wide) {
        item(key = "period", span = full) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { selector() }
                Box(Modifier.weight(1f)) { header() }
            }
        }
        if (recap != null) item(key = "recap", span = full) { recap() }
    } else {
        item(key = "period", span = full) { selector() }
        if (recap != null) item(key = "recap", span = full) { recap() }
        item(key = "header", span = full) { header() }
    }
}

/** 見出しとカードの組（2列に並べても、見出しとカードが別の列に分かれないよう1つにまとめる） */
@Composable
internal fun StatsSection(title: String, subtitle: String? = null, card: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        StatsSectionHeader(title, subtitle = subtitle)
        card()
    }
}

/** 週・月・年の合計に添える一言（記録した日数と1日平均の移動距離） */
internal fun periodFootnote(total: DaySummary, recordedDays: Int): String? {
    if (recordedDays <= 0) return null
    return txt(R.string.days_recorded_daily_average, recordedDays, UiFormats.distance(total.distanceMeters / recordedDays))
}

/**
 * 合計のカード: 移動距離を大きく、移動時間と訪問場所をその下に並べる
 *
 * 文字はすべて onPrimaryContainer にする（半透明にするとコントラストが足りない）。
 * アイコンはタイムラインの1日のサマリーと同じもの（距離は経路、時間は時計、場所はピン）を使う。
 *
 * @param footnote 合計の下に添える一言（週・月・年の記録した日数など）
 */
@Composable
fun SummaryCard(summary: DaySummary, footnote: String? = null, onDistance: (() -> Unit)? = null) {
    StatsHeroCard {
        Column(modifier = Modifier.padding(20.dp)) {
            val distance = UiFormats.distance(summary.distanceMeters)
            val tap = if (onDistance == null) Modifier else Modifier.clickable(onClickLabel = txt(R.string.open_details), onClick = onDistance)
            Column(modifier = tap.semantics(mergeDescendants = true) { contentDescription = txt(R.string.distance_traveled, distance) }) {
                StatLabel(icon = Icons.Default.Route, label = if (onDistance == null) txt(R.string.distance_traveled_2) else txt(R.string.distance_traveled_see_details))
                Text(
                    text = heroNumber(distance, unitColor = MaterialTheme.colorScheme.onPrimaryContainer),
                    style = MaterialTheme.typography.displaySmallEmphasized,
                    maxLines = 1
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                StatItem(
                    value = UiFormats.duration(summary.movingMs, underMinute = txt(R.string.n0_min)),
                    label = txt(R.string.travel_time),
                    icon = Icons.Default.Schedule,
                    modifier = Modifier.weight(1f)
                )
                StatItem(
                    value = txtCount(R.plurals.places_2, summary.placeCount, summary.placeCount),
                    label = txt(R.string.places_visited_3),
                    icon = Icons.Default.Place,
                    modifier = Modifier.weight(1f)
                )
            }
            footnote?.let {
                Spacer(modifier = Modifier.height(12.dp))
                Text(text = it, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/**
 * アクティビティ別のカード: 上に割合の帯、下に滞在・移動手段ごとの時間と割合
 */
@Composable
fun ActivityBreakdownCard(rows: List<BreakdownRow>) {
    StatsCard {
        if (rows.isEmpty()) {
            StatsEmpty(icon = Icons.Default.Timeline, text = txt(R.string.there_are_no_records))
            return@StatsCard
        }
        val totalMs = rows.sumOf { it.durationMs }
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ActivityShareBar(segments = rows.map { ShareSegment(it.style.color, it.durationMs.toFloat()) })
            Spacer(modifier = Modifier.height(2.dp))
            rows.forEach { row ->
                ActivityTypeRow(row = row, totalMs = totalMs)
            }
        }
    }
}

/** アクティビティ別の1行（アイコン・名前・時間・割合。読み上げでは1つの項目にする） */
@Composable
fun ActivityTypeRow(
    row: BreakdownRow,
    totalMs: Long
) {
    val style = row.style
    val duration = UiFormats.duration(row.durationMs, underMinute = txt(R.string.n0_min))
    val percent = UiFormats.percent(row.durationMs, totalMs)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = listOfNotNull(row.label, duration, percent).joinToString(" ")
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(style.containerColor()),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = style.icon,
                contentDescription = null,
                tint = style.color,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = row.label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = duration,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        percent?.let {
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = it,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.widthIn(min = 36.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.End
            )
        }
    }
}

/**
 * その日に訪問した場所（滞在時間の長い順。タップで場所の詳細を開く）
 */
@Composable
fun PlacesCard(places: List<PlaceTime>, onOpenPlace: (Long) -> Unit = {}) {
    StatsCard {
        if (places.isEmpty()) {
            StatsEmpty(icon = Icons.Default.LocationOff, text = txt(R.string.no_stays_on_this_day))
            return@StatsCard
        }
        val longest = places.maxOf { it.durationMs }.coerceAtLeast(1L)
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            places.forEachIndexed { index, place ->
                StatsPlaceRow(
                    rank = index + 1,
                    name = place.name,
                    share = place.durationMs.toFloat() / longest,
                    trailing = UiFormats.duration(place.durationMs),
                    look = place.look,
                    onClick = place.placeId?.let { id -> { onOpenPlace(id) } }
                )
            }
        }
    }
}

/**
 * よく行く場所（直近30日の滞在時間の長い順。タップで場所の詳細を開く）
 */
@Composable
fun FrequentPlacesCard(places: List<FrequentPlace>, onOpenPlace: (Long) -> Unit = {}) {
    StatsCard {
        if (places.isEmpty()) {
            StatsEmpty(icon = Icons.Default.Place, text = txt(R.string.shown_after_you_have_recorded_some_stays))
            return@StatsCard
        }
        val longest = places.maxOf { it.stats.totalDurationMs }.coerceAtLeast(1L)
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            places.forEachIndexed { index, frequent ->
                val place = frequent.place
                StatsPlaceRow(
                    rank = index + 1,
                    name = place.displayName,
                    share = frequent.stats.totalDurationMs.toFloat() / longest,
                    supporting = placeSupporting(place, frequent.stats.visitCount),
                    look = PlaceLook.of(place),
                    trailing = UiFormats.duration(frequent.stats.totalDurationMs),
                    onClick = { onOpenPlace(place.placeId) }
                )
            }
        }
    }
}

/**
 * 場所の行の補足（自宅・職場なら種別を添える。名前を付け替えた自宅も、自宅と分かるように）
 */
internal fun placeSupporting(place: PlaceEntity?, visits: Int): String {
    val category = when (val c = place?.effectiveCategory) {
        PlaceEntity.CATEGORY_HOME, PlaceEntity.CATEGORY_WORK -> PlaceEntity.categoryLabel(c)
        else -> null
    }
    return listOfNotNull(category?.takeIf { it != place?.displayName }, txt(R.string.scan_count, visits)).joinToString(txt(R.string.dot_separator))
}

/**
 * 「アクティビティ別」の1行（滞在、または移動手段ごと）
 */
data class BreakdownRow(val label: String, val durationMs: Long, val style: ActivityStyle)

/**
 * 集計から「アクティビティ別」の行を作る（時間の長い順。記録なしは含めない）
 */
internal fun breakdownRows(summary: DaySummary, colors: ActivityColors): List<BreakdownRow> =
    (listOf(BreakdownRow(VISIT_LABEL, summary.visitMs, visitStyle(colors))) +
            summary.byGroundMode.map { (mode, total) -> BreakdownRow(mode.label, total.durationMs, modeStyle(mode, colors)) } +
            listOf(VehicleKind.PLANE to summary.flight, VehicleKind.SHIP to summary.voyage).map { (kind, total) ->
                BreakdownRow(kind.label, total.durationMs, vehicleStyle(MovementMode.VEHICLE, kind, null, colors))
            })
        .filter { it.durationMs > 0 }
        .sortedByDescending { it.durationMs }

/** 滞在の行の名前（タイムライン・区間の詳細と同じ言葉にする） */
internal val VISIT_LABEL: String get() = txt(R.string.stay_3)

/**
 * 統計画面から年間のまとめを開く案内
 */
@Composable
private fun YearRecapBanner(year: Int, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
        ),
        shape = MaterialTheme.shapes.large
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.AutoAwesome, contentDescription = null)
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(txt(R.string.in_review, year), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(txt(R.string.look_back_on_the_distance_places_and), style = MaterialTheme.typography.bodySmall)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        }
    }
}
