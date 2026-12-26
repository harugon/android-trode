package com.harugon.trode.ui.screens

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
import java.util.Locale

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
                title = { Text("${viewModel.year}年のまとめ") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る")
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
                    Text("1年分の記録を集計しています", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                YearRecapUiState.Failed -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Text("まとめを作れませんでした", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = viewModel::load) { Text("もう一度") }
                }
                is YearRecapUiState.Ready -> if (s.recap.hasData) {
                    RecapPager(s.recap, onOpenPlace)
                } else {
                    Text(
                        "${s.recap.year}年の記録はまだありません",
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
internal fun RecapPager(recap: YearRecap, onOpenPlace: (Long) -> Unit) {
    val pages: List<@Composable () -> Unit> = listOf(
        { IntroPage(recap) },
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
            ) { Text("前へ") }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clearAndSetSemantics { contentDescription = "${pagerState.currentPage + 1} / ${pages.size} ページ" },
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
            ) { Text("次へ") }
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
    clickable(onClickLabel = "この場所の訪問履歴を開く", onClick = onClick)

// ── 各カード ──

@Composable
private fun IntroPage(recap: YearRecap) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(24.dp))
        Text("${recap.year}", style = MaterialTheme.typography.displayLargeEmphasized)
        Text("あなたの1年の移動", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        Caption("${recap.recordedDays}日分の記録から振り返ります")
        Spacer(Modifier.height(48.dp))
        Text("左右にめくって見てください", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DistancePage(recap: YearRecap) {
    PageTitle(Icons.Default.Public, "移動した距離")
    BigNumber(YearRecapText.km(recap.total.distanceMeters), "km")
    YearRecapText.comparison(recap.total.distanceMeters)?.let { Caption(it) }
    Spacer(Modifier.height(24.dp))
    MonthlyChart(recap)
    recap.busiestMonth?.let {
        Spacer(Modifier.height(12.dp))
        Caption("いちばん移動したのは ${it.month}月（${YearRecapText.km(it.distanceMeters)} km）")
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
                contentDescription = "月ごとの移動距離: " + recap.months.filter { it.distanceMeters > 0 }
                    .joinToString("、") { "${it.month}月 ${YearRecapText.km(it.distanceMeters)} km" }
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
    PageTitle(Icons.Default.Explore, "移動手段")
    val colors = LocalActivityColors.current
    val modes = recap.total.byMode.filterValues { it.distanceMeters > 0 || it.durationMs > 0 }
    val maxDistance = modes.values.maxOfOrNull { it.distanceMeters }?.takeIf { it > 0 } ?: 1.0
    if (modes.isEmpty()) Caption("移動の記録はありません")
    modes.forEach { (mode, total) ->
        val style = modeStyle(mode, colors)
        Column(
            modifier = Modifier
                .padding(vertical = 8.dp)
                .semantics(mergeDescendants = true) {}
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(style.icon, contentDescription = null, tint = style.color)
                Spacer(Modifier.width(8.dp))
                Text(mode.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(
                    "${YearRecapText.km(total.distanceMeters)} km ・ ${YearRecapText.hours(total.durationMs)}",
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
        Caption("歩いた・走った距離は ${YearRecapText.km(recap.onFootMeters)} km" +
                (YearRecapText.comparison(recap.onFootMeters)?.let { "（$it）" } ?: ""))
    }
    val vehicle = recap.total.byMode[MovementMode.VEHICLE]
    if (vehicle != null && vehicle.durationMs >= 60 * 60_000L) {
        Spacer(Modifier.height(8.dp))
        Caption("車・電車に乗っていた時間は ${YearRecapText.hours(vehicle.durationMs)}")
    }
}

@Composable
private fun PlacesPage(recap: YearRecap, onOpenPlace: (Long) -> Unit) {
    PageTitle(Icons.Default.EmojiEvents, "訪れた場所")
    BigNumber(YearRecapText.count(recap.visitedPlaces), "か所")
    if (recap.newPlaces.isNotEmpty()) {
        Caption("そのうち ${YearRecapText.count(recap.newPlaces.size)} か所は、初めて訪れた場所です")
        Spacer(Modifier.height(16.dp))
        Text("初めて訪れた場所", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(4.dp))
        recap.newPlaces.take(NEW_PLACES_SHOWN).forEach { place ->
            PlaceRow(place.displayName, "", onClick = { onOpenPlace(place.placeId) })
        }
        if (recap.newPlaces.size > NEW_PLACES_SHOWN) {
            Text("ほか ${recap.newPlaces.size - NEW_PLACES_SHOWN} か所", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    recap.mostVisited?.let { p ->
        Spacer(Modifier.height(20.dp))
        Text("いちばん通った場所", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(4.dp))
        PlaceRow(p.place.displayName, "${YearRecapText.count(p.visits)}回", onClick = { onOpenPlace(p.place.placeId) })
    }
}

private const val NEW_PLACES_SHOWN = 5

@Composable
private fun FavoritesPage(recap: YearRecap, onOpenPlace: (Long) -> Unit) {
    PageTitle(Icons.Default.Home, "長く過ごした場所")
    if (recap.homeMs > 0) {
        val (number, unit) = YearRecapText.hours(recap.homeMs).let { text ->
            if (text.endsWith("時間")) text.removeSuffix("時間") to "時間" else text.removeSuffix("分") to "分"
        }
        BigNumber(number, unit)
        val share = recap.homeMs.toDouble() / (recap.total.visitMs + recap.total.movingMs).coerceAtLeast(1L)
        Caption("自宅で過ごした時間（記録のうち ${Math.round(share * 100)}%）")
        Spacer(Modifier.height(20.dp))
    }
    if (recap.favoritePlaces.isEmpty()) {
        Caption("自宅のほかに、長く過ごした場所はありません")
    } else {
        Text("自宅のほかに長く過ごした場所", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(4.dp))
        recap.favoritePlaces.forEachIndexed { index, p ->
            PlaceRow(
                "${index + 1}. ${p.place.displayName}",
                "${YearRecapText.hours(p.durationMs)} ・ ${YearRecapText.count(p.visits)}回",
                onClick = { onOpenPlace(p.place.placeId) }
            )
        }
    }
}

@Composable
private fun RecordsPage(recap: YearRecap) {
    PageTitle(Icons.Default.EmojiEvents, "この1年の記録")
    val dateFormat = DateTimeFormatter.ofPattern("M月d日(E)", Locale.JAPANESE)
    recap.farthestDay?.let { day ->
        Text("いちばん移動した日", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(4.dp))
        BigNumber(YearRecapText.km(day.distanceMeters), "km")
        Caption(dateFormat.format(day.date))
        Spacer(Modifier.height(24.dp))
    }
    recap.longestTrip?.let { trip ->
        Text("いちばん長い移動", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(4.dp))
        BigNumber(YearRecapText.km(trip.distanceMeters), "km")
        Caption("${dateFormat.format(trip.date)}・${trip.mode.label}・${YearRecapText.duration(trip.durationMs)}")
        val from = trip.from?.displayName
        val to = trip.to?.displayName
        if (from != null || to != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                "${from ?: "？"} → ${to ?: "？"}",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(24.dp))
    }
    LabeledValue("移動した回数", "${YearRecapText.count(recap.total.tripCount)}回")
    LabeledValue("滞在した回数", "${YearRecapText.count(recap.total.visitCount)}回")
    LabeledValue("移動していた時間", YearRecapText.hours(recap.total.movingMs))
}

@Composable
private fun SummaryPage(recap: YearRecap) {
    val context = LocalContext.current
    PageTitle(Icons.Default.AutoAwesome, "${recap.year}年のまとめ")
    LabeledValue("移動した距離", "${YearRecapText.km(recap.total.distanceMeters)} km")
    YearRecapText.comparison(recap.total.distanceMeters)?.let { LabeledValue("くらべると", it) }
    LabeledValue("訪れた場所", "${YearRecapText.count(recap.visitedPlaces)} か所")
    LabeledValue("初めて訪れた場所", "${YearRecapText.count(recap.newPlaces.size)} か所")
    if (recap.onFootMeters > 0) LabeledValue("歩いた・走った距離", "${YearRecapText.km(recap.onFootMeters)} km")
    LabeledValue("記録した日", "${YearRecapText.count(recap.recordedDays)}日")
    Spacer(Modifier.height(24.dp))
    Button(
        onClick = {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, YearRecapText.shareText(recap))
            }
            context.startActivity(Intent.createChooser(send, "${recap.year}年のまとめを共有"))
        },
        modifier = Modifier.fillMaxWidth(),
        contentPadding = ButtonDefaults.ButtonWithIconContentPadding
    ) {
        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text("数字を共有")
    }
    Spacer(Modifier.height(8.dp))
    Text(
        "共有するのは距離・場所の数・記録した日数だけです。場所の名前や住所は含めません。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
