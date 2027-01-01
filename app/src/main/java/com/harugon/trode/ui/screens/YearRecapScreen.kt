package com.harugon.trode.ui.screens

import com.harugon.trode.timeline.RecordSource
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.R
import com.harugon.trode.i18n.monthText
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
import com.harugon.trode.i18n.txtCount
import com.harugon.trode.ui.AdaptiveLayout
import com.harugon.trode.ui.components.AppLoadingIndicator
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.YearRecap
import com.harugon.trode.ui.YearRecapText
import com.harugon.trode.ui.YearRecapUiState
import com.harugon.trode.ui.YearRecapViewModel
import com.harugon.trode.ui.theme.LocalActivityColors
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter

/**
 * 年間のまとめ（1年の振り返りを、左右にめくるカードで見せる）
 *
 * 距離・移動手段・訪れた場所・長く過ごした場所・記録・まとめ の順に並べる。最後のカードから数字だけを共有できる
 * （場所の名前・住所は共有する文に入れない）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YearRecapScreen(
    onBack: () -> Unit,
    onOpenPlace: (Long) -> Unit = {},
    viewModel: YearRecapViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(txt(R.string.in_review, viewModel.year)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = txt(R.string.back))
                    }
                }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.Center
        ) {
            when (val s = state) {
                YearRecapUiState.Loading -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    AppLoadingIndicator()
                    Spacer(Modifier.height(16.dp))
                    Text(txt(R.string.adding_up_a_year_of_records), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                YearRecapUiState.Failed -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Text(txt(R.string.couldnt_create_the_review), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = viewModel::load) { Text(txt(R.string.again)) }
                }
                is YearRecapUiState.Ready -> if (s.recap.hasData) {
                    RecapPager(s.recap, onOpenPlace, s.source, s.otherDays)
                } else {
                    Text(
                        txt(R.string.no_records_for_yet, s.recap.year),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp)
                    )
                }
            }
        }
    }
}

/** 年間のまとめの1ページの幅の上限 */
private const val RECAP_PAGE_MAX_WIDTH_DP = 640f

@Composable
internal fun RecapPager(
    recap: YearRecap,
    onOpenPlace: (Long) -> Unit,
    source: RecordSource = RecordSource.TRODE,
    otherDays: Int = 0
) {
    val pages: List<@Composable () -> Unit> = listOf(
        { IntroPage(recap, recapSourceNote(source, otherDays)) },
        { DistancePage(recap) },
        { ModesPage(recap) },
        { PlacesPage(recap, onOpenPlace) },
        { FavoritesPage(recap, onOpenPlace) },
        { RecordsPage(recap) },
        { SummaryPage(recap) }
    )
    val pagerState = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    Column(modifier = Modifier.fillMaxSize()) {
        // 広い画面では1枚の幅を抑えて中央に置く（前後のページが左右に見える）
        val side = maxOf(24f, AdaptiveLayout.sideGutter(LocalWindowInfo.current.containerDpSize.width.value, RECAP_PAGE_MAX_WIDTH_DP)).dp
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = side),
            pageSpacing = 12.dp
        ) { index ->
            Card(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(vertical = 16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                shape = MaterialTheme.shapes.extraLargeIncreased
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(24.dp)
                ) {
                    pages[index]()
                }
            }
        }
        // ページの位置と、前後へのボタン（めくる操作に気づかない人・読み上げのため）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = { scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) } },
                enabled = pagerState.currentPage > 0
            ) { Text(txt(R.string.previous_2)) }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clearAndSetSemantics { contentDescription = txt(R.string.page_of, pagerState.currentPage + 1, pages.size) },
                horizontalArrangement = Arrangement.Center
            ) {
                repeat(pages.size) { i ->
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 3.dp)
                            .size(if (i == pagerState.currentPage) 10.dp else 6.dp)
                            .clip(CircleShape)
                            .background(
                                if (i == pagerState.currentPage) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant
                            )
                    )
                }
            }
            TextButton(
                onClick = { scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) } },
                enabled = pagerState.currentPage < pages.lastIndex
            ) { Text(txt(R.string.next)) }
        }
    }
}

// ── カードの部品 ──

@Composable
private fun PageTitle(icon: ImageVector, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    }
    Spacer(Modifier.height(20.dp))
}

/** 大きな数字と単位 */
@Composable
private fun BigNumber(value: String, unit: String) {
    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.semantics(mergeDescendants = true) {}) {
        Text(value, style = MaterialTheme.typography.displayMediumEmphasized)
        Spacer(Modifier.width(6.dp))
        Text(unit, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 8.dp))
    }
}

@Composable
private fun Caption(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun LabeledValue(label: String, value: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
    }
}

/** 場所の行（タップで場所の訪問履歴へ） */
@Composable
private fun PlaceRow(name: String, detail: String, onClick: (() -> Unit)?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .then(if (onClick != null) Modifier.clickableRow(onClick) else Modifier)
            .heightIn(min = 48.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun Modifier.clickableRow(onClick: () -> Unit): Modifier =
    clickable(onClickLabel = txt(R.string.open_visit_history_of_this_place), onClick = onClick)

// ── 各カード ──

/** どちらの記録のまとめか（取り込んだ記録がない年は、何も書かない） */
internal fun recapSourceNote(source: RecordSource, otherDays: Int): String? = when {
    source == RecordSource.GOOGLE_TIMELINE -> txt(R.string.records_imported_from_google_timeline)
    otherDays > 0 -> txtCount(R.plurals.imported_days_not_included, otherDays, otherDays)
    else -> null
}

@Composable
private fun IntroPage(recap: YearRecap, sourceNote: String?) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(24.dp))
        Text("${recap.year}", style = MaterialTheme.typography.displayLargeEmphasized)
        Text(txt(R.string.your_year_of_travel), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        Caption(txtCount(R.plurals.looking_back_on_days_of_records, recap.recordedDays, recap.recordedDays))
        sourceNote?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(48.dp))
        Text(txt(R.string.swipe_left_or_right), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DistancePage(recap: YearRecap) {
    PageTitle(Icons.Default.Public, txt(R.string.distance_traveled_3))
    BigNumber(YearRecapText.km(recap.total.distanceMeters), "km")
    YearRecapText.comparison(recap.total.distanceMeters)?.let { Caption(it) }
    Spacer(Modifier.height(24.dp))
    MonthlyChart(recap)
    recap.busiestMonth?.let {
        Spacer(Modifier.height(12.dp))
        Caption(txt(R.string.you_traveled_most_in_km, monthText(it.month), YearRecapText.km(it.distanceMeters)))
    }
}

/** 月ごとの移動距離の棒グラフ（いちばん移動した月を強調する） */
@Composable
private fun MonthlyChart(recap: YearRecap) {
    val max = recap.months.maxOf { it.distanceMeters }.takeIf { it > 0 } ?: return
    val busiest = recap.busiestMonth?.month
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(140.dp)
            .clearAndSetSemantics {
                contentDescription = txt(R.string.distance_by_month) + recap.months.filter { it.distanceMeters > 0 }
                    .joinToString(txt(R.string.list_separator)) { txt(R.string.km, monthText(it.month), YearRecapText.km(it.distanceMeters)) }
            },
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        recap.months.forEach { month ->
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    val fraction = (month.distanceMeters / max).toFloat()
                    if (fraction > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .fillMaxHeight(fraction.coerceAtLeast(0.02f))
                                .clip(MaterialTheme.shapes.extraSmall)
                                .background(
                                    if (month.month == busiest) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                                )
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text("${month.month}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ModesPage(recap: YearRecap) {
    PageTitle(Icons.Default.Explore, txt(R.string.travel_mode))
    val colors = LocalActivityColors.current
    val modes = (recap.total.byGroundMode.map { (mode, total) -> Triple(mode.label, modeStyle(mode, colors), total) } +
        listOf(VehicleKind.PLANE to recap.total.flight, VehicleKind.SHIP to recap.total.voyage).map { (kind, total) ->
            Triple(kind.label, vehicleStyle(MovementMode.VEHICLE, kind, null, colors), total)
        })
        .filter { (_, _, total) -> total.distanceMeters > 0 || total.durationMs > 0 }
    val maxDistance = modes.maxOfOrNull { (_, _, total) -> total.distanceMeters }?.takeIf { it > 0 } ?: 1.0
    if (modes.isEmpty()) Caption(txt(R.string.no_trips))
    modes.forEach { (label, style, total) ->
        Column(
            modifier = Modifier
                .padding(vertical = 8.dp)
                .semantics(mergeDescendants = true) {}
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(style.icon, contentDescription = null, tint = style.color)
                Spacer(Modifier.width(8.dp))
                Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(
                    txt(R.string.km_2, YearRecapText.km(total.distanceMeters), YearRecapText.hours(total.durationMs)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(MaterialTheme.shapes.extraSmall)
                    .background(style.containerColor())
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth((total.distanceMeters / maxDistance).toFloat().coerceIn(0.02f, 1f))
                        .fillMaxHeight()
                        .background(style.color)
                )
            }
        }
    }
    if (recap.onFootMeters >= 1000) {
        Spacer(Modifier.height(16.dp))
        Caption(txt(R.string.km_on_foot_2, YearRecapText.km(recap.onFootMeters)) +
                (YearRecapText.comparison(recap.onFootMeters)?.let { txt(R.string.in_parentheses, it) } ?: ""))
    }
    val vehicle = recap.total.byGroundMode[MovementMode.VEHICLE]
    if (vehicle != null && vehicle.durationMs >= 60 * 60_000L) {
        Spacer(Modifier.height(8.dp))
        Caption(txt(R.string.in_cars_and_trains, YearRecapText.hours(vehicle.durationMs)))
    }
}

@Composable
private fun PlacesPage(recap: YearRecap, onOpenPlace: (Long) -> Unit) {
    PageTitle(Icons.Default.EmojiEvents, txt(R.string.places_visited_4))
    BigNumber(YearRecapText.count(recap.visitedPlaces), txtCount(R.plurals.unit_places, recap.visitedPlaces))
    if (recap.newPlaces.isNotEmpty()) {
        Caption(txt(R.string.of_them_for_the_first_time_2, YearRecapText.count(recap.newPlaces.size)))
        Spacer(Modifier.height(16.dp))
        Text(txt(R.string.places_visited_for_the_first_time), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(4.dp))
        recap.newPlaces.take(NEW_PLACES_SHOWN).forEach { place ->
            PlaceRow(place.displayName, "", onClick = { onOpenPlace(place.placeId) })
        }
        if (recap.newPlaces.size > NEW_PLACES_SHOWN) {
            Text(txt(R.string.more_3, recap.newPlaces.size - NEW_PLACES_SHOWN), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    recap.mostVisited?.let { p ->
        Spacer(Modifier.height(20.dp))
        Text(txt(R.string.where_you_went_most_often), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(4.dp))
        PlaceRow(p.place.displayName, txt(R.string.scan_count, YearRecapText.count(p.visits)), onClick = { onOpenPlace(p.place.placeId) })
    }
}

private const val NEW_PLACES_SHOWN = 5

@Composable
private fun FavoritesPage(recap: YearRecap, onOpenPlace: (Long) -> Unit) {
    PageTitle(Icons.Default.Home, txt(R.string.where_you_spent_a_long_time))
    if (recap.homeMs > 0) {
        val (number, unit) = YearRecapText.hoursWithUnit(recap.homeMs)
        BigNumber(number, unit)
        val share = recap.homeMs.toDouble() / (recap.total.visitMs + recap.total.movingMs).coerceAtLeast(1L)
        Caption(txt(R.string.time_at_home_of_your_records, Math.round(share * 100)))
        Spacer(Modifier.height(20.dp))
    }
    if (recap.favoritePlaces.isEmpty()) {
        Caption(txt(R.string.there_is_no_place_other_than_home_where))
    } else {
        Text(txt(R.string.places_other_than_home_where_you_spent_a), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(4.dp))
        recap.favoritePlaces.forEachIndexed { index, p ->
            PlaceRow(
                "${index + 1}. ${p.place.displayName}",
                txt(R.string.visits_3, YearRecapText.hours(p.durationMs), YearRecapText.count(p.visits)),
                onClick = { onOpenPlace(p.place.placeId) }
            )
        }
    }
}

@Composable
private fun RecordsPage(recap: YearRecap) {
    PageTitle(Icons.Default.EmojiEvents, txt(R.string.your_records_this_year))
    val dateFormat = DateTimeFormatter.ofPattern(txt(R.string.eee_mmm_d), textLocale())
    recap.farthestDay?.let { day ->
        Text(txt(R.string.most_traveled_day), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(4.dp))
        BigNumber(YearRecapText.km(day.distanceMeters), "km")
        Caption(dateFormat.format(day.date))
        Spacer(Modifier.height(24.dp))
    }
    recap.longestTrip?.let { trip ->
        Text(txt(R.string.longest_trip), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(4.dp))
        BigNumber(YearRecapText.km(trip.distanceMeters), "km")
        Caption(txt(R.string.three_parts, dateFormat.format(trip.date), trip.mode.label, YearRecapText.duration(trip.durationMs)))
        val from = trip.from?.displayName
        val to = trip.to?.displayName
        if (from != null || to != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                "${from ?: txt(R.string.question_mark)} → ${to ?: txt(R.string.question_mark)}",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(24.dp))
    }
    LabeledValue(txt(R.string.trips_4), txt(R.string.scan_count, YearRecapText.count(recap.total.tripCount)))
    LabeledValue(txt(R.string.stays_2), txt(R.string.scan_count, YearRecapText.count(recap.total.visitCount)))
    LabeledValue(txt(R.string.time_traveling), YearRecapText.hours(recap.total.movingMs))
}

@Composable
private fun SummaryPage(recap: YearRecap) {
    val context = LocalContext.current
    PageTitle(Icons.Default.AutoAwesome, txt(R.string.in_review, recap.year))
    LabeledValue(txt(R.string.distance_traveled_3), "${YearRecapText.km(recap.total.distanceMeters)} km")
    YearRecapText.comparison(recap.total.distanceMeters)?.let { LabeledValue(txt(R.string.in_comparison), it) }
    LabeledValue(txt(R.string.places_visited_4), txtCount(R.plurals.places_4, recap.visitedPlaces, YearRecapText.count(recap.visitedPlaces)))
    LabeledValue(txt(R.string.places_visited_for_the_first_time), txtCount(R.plurals.places_4, recap.newPlaces.size, YearRecapText.count(recap.newPlaces.size)))
    if (recap.onFootMeters > 0) LabeledValue(txt(R.string.distance_on_foot), "${YearRecapText.km(recap.onFootMeters)} km")
    LabeledValue(txt(R.string.days_recorded), txtCount(R.plurals.days_2, recap.recordedDays, YearRecapText.count(recap.recordedDays)))
    Spacer(Modifier.height(24.dp))
    Button(
        onClick = {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, YearRecapText.shareText(recap))
            }
            context.startActivity(Intent.createChooser(send, txt(R.string.share_in_review, recap.year)))
        },
        modifier = Modifier.fillMaxWidth(),
        contentPadding = ButtonDefaults.ButtonWithIconContentPadding
    ) {
        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(txt(R.string.share_the_numbers))
    }
    Spacer(Modifier.height(8.dp))
    Text(
        txt(R.string.only_distances_the_number_of_places_and),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
