package com.harugon.trode.ui.screens

import com.harugon.trode.photos.image
import com.harugon.trode.ui.TimelineTarget
import com.harugon.trode.ui.components.AppLoadingIndicator
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LocationSearching
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Timelapse
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.timeline.NoteTags
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.time.AppClock
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.time.today
import com.harugon.trode.timeline.ArrivalBand
import com.harugon.trode.timeline.PlaceHistory
import com.harugon.trode.ui.PlaceDetailViewModel
import com.harugon.trode.ui.PlaceLook
import com.harugon.trode.ui.UiFormats
import com.harugon.trode.ui.components.ReadableLazyColumn
import com.harugon.trode.ui.placeIcon
import com.harugon.trode.ui.placeKindText
import com.harugon.trode.ui.components.MiniMapView
import com.harugon.trode.ui.theme.LocalActivityColors
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private val visitDate = DateTimeFormatter.ofPattern("yyyy年M月d日(E)", Locale.JAPANESE)
private val visitDayFormat = DateTimeFormatter.ofPattern("M月d日(E)", Locale.JAPANESE)
private val visitTime = DateTimeFormatter.ofPattern("H:mm")

/** 例: 今日・昨日・3日前・10月2日・2025年10月2日（[clock] の今日から数える） */
fun relativeDay(time: Long, clock: AppClock): String {
    val zone = clock.zone()
    val date = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
    val today = clock.today(zone)
    val days = ChronoUnit.DAYS.between(date, today)
    return when {
        days <= 0L -> "今日"
        days == 1L -> "昨日"
        days < 7L -> "${days}日前"
        date.year == today.year -> "${date.monthValue}月${date.dayOfMonth}日"
        else -> "${date.year}年${date.monthValue}月${date.dayOfMonth}日"
    }
}

/**
 * 場所の詳細（訪問履歴）: いつ・何回来たか、月ごとの訪問、よく来る曜日・時間帯、月ごとに区切った訪問の一覧
 *
 * @param header 地図の上に重ねる場所の画像（写真の紐付けがあるとき）
 * @param besideMap 場所を示した大きな地図の隣に出しているか（同じ地図を二重に出さず、画像があるときだけ上に出す）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaceDetailScreen(
    onBack: () -> Unit,
    onOpenDay: (TimelineTarget) -> Unit,
    onOpenHere: (latitude: Double, longitude: Double) -> Unit = { _, _ -> },
    viewModel: PlaceDetailViewModel = hiltViewModel(),
    header: (@Composable (PlaceEntity) -> Unit)? = null,
    besideMap: Boolean = false
) {
    val zone = LocalAppClock.current.zone()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val photos by viewModel.photos.collectAsStateWithLifecycle()
    var viewingPhoto by remember { mutableStateOf<com.harugon.trode.photos.LinkedPhoto?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    // 地図とまとめのカード（名前を出す）が画面の外へ出たか
    val showHeader = !besideMap || photos.isNotEmpty() || history?.place?.image != null
    val summaryScrolledAway by remember(showHeader) {
        derivedStateOf { listState.firstVisibleItemIndex >= if (showHeader) 2 else 1 }
    }

    LaunchedEffect(viewModel) {
        viewModel.notices.collect { notice ->
            val result = snackbarHostState.showSnackbar(
                notice.message,
                actionLabel = notice.actionLabel,
                duration = SnackbarDuration.Long
            )
            if (result == SnackbarResult.ActionPerformed) notice.perform(viewModel::undo)
        }
    }

    viewingPhoto?.let { photo ->
        PhotoViewerDialog(
            photos = photos,
            start = photo,
            title = history?.place?.displayName,
            onDismiss = { viewingPhoto = null },
            onRemove = {
                viewModel.removePhoto(it)
                viewingPhoto = null
            }
        )
    }

    val placeNote by viewModel.placeNote.collectAsStateWithLifecycle()
    viewModel.noteEditor.draft?.let { draft ->
        val notes by viewModel.allNotes.collectAsStateWithLifecycle()
        NoteSheet(
            editor = viewModel.noteEditor,
            suggestions = remember(notes, draft.tags) { NoteTags.suggest(notes, draft.tags) },
            onSave = viewModel::saveNote,
            onDelete = viewModel::deleteNote
        )
    }

    val place = history?.place
    if (confirmDelete && place != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            icon = { Icon(Icons.Default.DeleteForever, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("この場所の記録を削除") },
            text = {
                Text(
                    "「${place.displayName}」にいた時間（${history?.visitCount ?: 0}回）の位置・行動の記録・メモと、場所そのものを削除します。" +
                            "削除した記録は元に戻せません。\n\n残しておきたい場合は、先に「設定 → バックアップとデータ → バックアップと復元」で書き出してください。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    viewModel.deletePlaceRecords(onBack)
                }) { Text("削除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("キャンセル") } }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                // 名前はまとめのカードに大きく出すので、上のバーにはカードが隠れてから出す
                title = {
                    Text(
                        if (place != null && summaryScrolledAway) place.displayName else "場所",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る") }
                },
                actions = {
                    if (place != null) {
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "その他") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                // 地図の長押しの代わり（長押しできない操作でも、同じ画面を開けるように）
                                DropdownMenuItem(
                                    text = { Text("このまわりにいつ来たか") },
                                    leadingIcon = { Icon(Icons.Default.LocationSearching, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        onOpenHere(place.latitude, place.longitude)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("この場所の記録を削除", color = MaterialTheme.colorScheme.error) },
                                    leadingIcon = {
                                        Icon(Icons.Default.DeleteForever, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                                    },
                                    onClick = {
                                        menu = false
                                        confirmDelete = true
                                    }
                                )
                            }
                        }
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        val h = history
        if (h == null) {
            Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                AppLoadingIndicator()
            }
            return@Scaffold
        }
        val months = remember(h.visits, zone) { visitsByMonth(h.visits, zone) }
        ReadableLazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (showHeader) item(key = "header") {
                Box(modifier = Modifier.fillMaxWidth().height(if (besideMap) 160.dp else 200.dp)) {
                    if (!besideMap) MiniMapView(
                        locations = emptyList(),
                        modifier = Modifier.fillMaxSize(),
                        showLoadButton = false,
                        defaultLatitude = h.place.latitude,
                        defaultLongitude = h.place.longitude,
                        markers = listOf(placeMarker(h.place, LocalActivityColors.current))
                    )
                    // 自分の写真 > Wikimedia Commons の画像（チェーン店はロゴを地図の上に小さく） > 地図
                    PlaceHeaderImage(
                        ownPhoto = photos.firstOrNull(),
                        commonsUrl = h.place.image?.url,
                        commonsAttribution = h.place.image?.attribution,
                        modifier = Modifier.matchParentSize(),
                        isLogo = h.place.image?.isLogo == true
                    )
                    header?.invoke(h.place)
                }
            }
            item(key = "summary") {
                val lookingUp by viewModel.lookingUpAddress.collectAsStateWithLifecycle()
                PlaceSummaryCard(h, modifier = Modifier.padding(horizontal = 16.dp), lookingUpAddress = lookingUp, onLookUpAddress = viewModel::lookUpAddress)
            }
            // この場所のメモ（名前・種別の編集とは別に置く。読み終えるまでは「書く」ボタンも出さない）
            placeNote?.let { loaded ->
                item(key = "note") {
                    PlaceNoteSection(
                        note = loaded.note,
                        onEdit = { viewModel.editNote() },
                        onAddTag = { viewModel.editNote(addTag = true) },
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
            }
            if (photos.isNotEmpty()) {
                item(key = "photos") {
                    Column {
                        StatsSectionHeader("この場所で撮った写真（${photos.size}枚）", modifier = Modifier.padding(horizontal = 16.dp))
                        androidx.compose.foundation.lazy.LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(photos.take(60), key = { it.uri }) { photo ->
                                com.harugon.trode.ui.components.AsyncPhoto(
                                    photo.uri,
                                    sizePx = 256,
                                    modifier = Modifier
                                        .size(96.dp)
                                        .clip(MaterialTheme.shapes.small)
                                        .clickable(onClickLabel = "写真を開く") { viewingPhoto = photo },
                                    contentDescription = "写真"
                                )
                            }
                        }
                    }
                }
            }
            if (h.visitCount > 0) {
                item(key = "monthly") {
                    Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatsSectionHeader("月ごとの訪問", subtitle = monthlyRangeText(h))
                        MonthlyVisitsCard(h)
                    }
                }
                if (h.visitCount >= TREND_MIN_VISITS) {
                    item(key = "trend") {
                        Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatsSectionHeader("訪れる傾向", subtitle = "これまでの${h.visitCount}回の訪問から")
                            VisitTrendCard(h)
                        }
                    }
                }
                item(key = "visits-title") {
                    StatsSectionHeader("訪問の記録", modifier = Modifier.padding(horizontal = 16.dp))
                }
                items(months, key = { "month-${it.month}" }) { group ->
                    VisitMonthCard(
                        group = group,
                        zone = zone,
                        onOpenVisit = { visit -> viewModel.openVisit(visit.startTime, visit.endTime, onOpenDay) },
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
            }
        }
    }
}

/** 場所の詳細に出す住所（正式な住所 > 短い住所。名前に住所を使っているときは出さない） */
internal fun placeAddressText(place: PlaceEntity): String? =
    (place.address ?: place.addressShort)?.takeIf { it.isNotBlank() && it != place.displayName }

/** 訪れる傾向（曜日・時間帯）を出す訪問の回数の下限（少ないと偏りに意味がない） */
internal const val TREND_MIN_VISITS = 3

/**
 * 場所のまとめ: 最後に来た日を大きく、訪問の回数・合計・平均の滞在を並べ、初めて来た日を添える
 *
 * @param onLookUpAddress 取り込んだ場所の住所を調べる（自動では調べないので、まだ住所がないときにボタンを出す）
 */
@Composable
internal fun PlaceSummaryCard(
    h: PlaceHistory,
    modifier: Modifier = Modifier,
    lookingUpAddress: Boolean = false,
    onLookUpAddress: (() -> Unit)? = null
) {
    val clock = LocalAppClock.current
    StatsHeroCard(modifier = modifier) {
        Column(modifier = Modifier.padding(20.dp)) {
            // 名前は省略せず、折り返してすべて出す（長い施設名も読み切れるように）
            Text(
                h.place.displayName,
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() }
            )
            // 場所の種類（施設の種類から。例: 飲食・カフェ）
            placeKindText(h.place)?.let { kind ->
                Spacer(modifier = Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = true) {}) {
                    Icon(placeIcon(h.place), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(kind, style = MaterialTheme.typography.labelLarge)
                }
            }
            // 住所（正式な住所がまだなければ、短い住所を出す。名前と同じなら重ねて出さない）
            placeAddressText(h.place)?.let {
                Spacer(modifier = Modifier.height(4.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium)
            }
            if (onLookUpAddress != null && h.place.importedAt != null && h.place.address == null) {
                Spacer(modifier = Modifier.height(4.dp))
                TextButton(
                    onClick = onLookUpAddress,
                    enabled = !lookingUpAddress,
                    // カードの色の上で読めるよう、ほかの文字と同じ色にする
                    colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current),
                    // アイコンの左端を、カードのほかの行にそろえる
                    contentPadding = PaddingValues(end = 12.dp)
                ) {
                    Icon(Icons.Default.LocationSearching, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Spacer(modifier = Modifier.width(ButtonDefaults.IconSpacing))
                    Text(if (lookingUpAddress) "調べています…" else "住所を調べる")
                }
                Text("取り込んだ場所です。押すと、座標を端末の住所検索へ送ります", style = MaterialTheme.typography.bodySmall)
            }
            Spacer(modifier = Modifier.height(16.dp))
            val last = h.lastVisitAt?.let { relativeDay(it, clock) }
            Column(
                modifier = Modifier.semantics(mergeDescendants = true) {
                    contentDescription = last?.let { "最後に来た日 $it" } ?: "訪問の記録はまだありません"
                }
            ) {
                StatLabel(icon = Icons.Default.History, label = "最後に来た日")
                Text(
                    text = last ?: "訪問の記録はまだありません",
                    style = if (last != null) MaterialTheme.typography.headlineMediumEmphasized else MaterialTheme.typography.titleMediumEmphasized
                )
            }
            if (h.visitCount > 0) {
                Spacer(modifier = Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatItem(value = "${h.visitCount}回", label = "訪問", icon = Icons.Default.Repeat, modifier = Modifier.weight(1f))
                    StatItem(value = UiFormats.duration(h.totalDurationMs), label = "合計", icon = Icons.Default.Schedule, modifier = Modifier.weight(1f))
                    StatItem(value = UiFormats.duration(h.averageDurationMs), label = "平均", spokenLabel = "平均の滞在", icon = Icons.Default.Timelapse, modifier = Modifier.weight(1f))
                }
                h.firstVisitAt?.let {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        "初めて来た日: ${visitDate.format(Instant.ofEpochMilli(it).atZone(clock.zone()))}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}

/** 月ごとの訪問の期間（例: 2025年11月〜2026年10月） */
internal fun monthlyRangeText(h: PlaceHistory): String? {
    val first = h.monthly.firstOrNull()?.first ?: return null
    val last = h.monthly.last().first
    return "${first.year}年${first.monthValue}月〜${last.year}年${last.monthValue}月"
}

/** 月ごとの訪問の読み上げ（訪問のあった月だけを読み、ほかは0回とまとめる） */
internal fun monthlyVisitsDescription(monthly: List<Pair<YearMonth, Int>>): String {
    val visited = monthly.filter { it.second > 0 }
    if (visited.isEmpty()) return "直近${monthly.size}か月の訪問はありません"
    val parts = visited.joinToString("、") { (month, count) -> "${month.year}年${month.monthValue}月 ${count}回" }
    return if (visited.size == monthly.size) "月ごとの訪問: $parts" else "月ごとの訪問: $parts（ほかの月は0回）"
}

/**
 * 月ごとの訪問回数（直近12か月の棒グラフ）
 *
 * いちばん多い月は強調の色にし、下の一言で何の色かを書く（期間の移動距離のグラフと同じ）。
 */
@Composable
internal fun MonthlyVisitsCard(h: PlaceHistory) {
    val max = h.monthly.maxOfOrNull { it.second }?.coerceAtLeast(1) ?: 1
    val best = h.monthly.maxByOrNull { it.second }?.takeIf { it.second > 0 }
    StatsCard {
        Column(modifier = Modifier.padding(16.dp)) {
            Column(modifier = Modifier.clearAndSetSemantics { contentDescription = monthlyVisitsDescription(h.monthly) }) {
                Row(
                    modifier = Modifier.fillMaxWidth().height(96.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    h.monthly.forEach { entry ->
                        val (_, count) = entry
                        Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .fillMaxHeight((count.toFloat() / max).coerceAtLeast(if (count > 0) 0.05f else 0.01f))
                                    .background(
                                        when {
                                            entry == best -> MaterialTheme.colorScheme.tertiary
                                            count > 0 -> MaterialTheme.colorScheme.primary
                                            else -> MaterialTheme.colorScheme.outlineVariant
                                        },
                                        // グラフの棒は形そのものが意味を持つ細い部品なので、角を直接書く（UI の基準の例外）
                                        RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)
                                    )
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    h.monthly.forEach { (month, count) ->
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("${month.monthValue}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                if (count > 0) "$count" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
            best?.let { (month, count) ->
                Spacer(modifier = Modifier.height(8.dp))
                LegendLine(color = MaterialTheme.colorScheme.tertiary, text = "いちばん多い月: ${month.monthValue}月（${count}回）")
            }
        }
    }
}

/** 色の印と一言（グラフで強調した色が何を示すか） */
@Composable
private fun LegendLine(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(8.dp).background(color, CircleShape))
        Spacer(modifier = Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 曜日の短い名前（月曜はじまり。[PlaceHistory.byWeekday] と同じ順） */
internal val WEEKDAY_LABELS = listOf("月", "火", "水", "木", "金", "土", "日")

/**
 * よく来る曜日の一言（例: 土曜日に来ることが多い）
 *
 * いちばん多い曜日が3つ以上並ぶときは、偏りがないので出さない。
 */
internal fun frequentWeekdaysText(byWeekday: List<Int>): String? {
    val max = byWeekday.maxOrNull()?.takeIf { it > 0 } ?: return null
    val top = byWeekday.indices.filter { byWeekday[it] == max }
    if (top.size > 2) return null
    return top.joinToString("・") { "${WEEKDAY_LABELS[it]}曜日" } + "に来ることが多い"
}

/** よく来る時間帯の一言（例: 夕方（15〜19時）に来ることが多い。いちばん多い時間帯が1つに決まらなければ出さない） */
internal fun frequentArrivalText(byArrival: List<Pair<ArrivalBand, Int>>): String? {
    val max = byArrival.maxOfOrNull { it.second }?.takeIf { it > 0 } ?: return null
    val top = byArrival.filter { it.second == max }
    if (top.size != 1) return null
    val band = top.single().first
    return "${band.label}（${band.rangeLabel}）に来ることが多い"
}

/**
 * 訪れる傾向: 曜日ごとの訪問の棒と、来た時間帯ごとの訪問の行
 */
@Composable
internal fun VisitTrendCard(h: PlaceHistory) {
    val visit = placeStyle(PlaceLook.of(h.place))
    StatsCard {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("曜日", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            val weekdayMax = h.byWeekday.maxOrNull()?.coerceAtLeast(1) ?: 1
            val topWeekday = h.byWeekday.maxOrNull() ?: 0
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clearAndSetSemantics {
                        contentDescription = "曜日ごとの訪問: " +
                            h.byWeekday.mapIndexed { i, count -> "${WEEKDAY_LABELS[i]}曜 ${count}回" }.joinToString("、")
                    },
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                h.byWeekday.forEachIndexed { i, count ->
                    Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(modifier = Modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.BottomCenter) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .fillMaxHeight((count.toFloat() / weekdayMax).coerceAtLeast(if (count > 0) 0.06f else 0.02f))
                                    .background(
                                        when {
                                            count > 0 && count == topWeekday -> MaterialTheme.colorScheme.tertiary
                                            count > 0 -> visit.color
                                            else -> MaterialTheme.colorScheme.outlineVariant
                                        },
                                        RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)
                                    )
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(WEEKDAY_LABELS[i], style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            frequentWeekdaysText(h.byWeekday)?.let { LegendLine(color = MaterialTheme.colorScheme.tertiary, text = it) }

            Spacer(modifier = Modifier.height(8.dp))
            Text("来た時間帯", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            val bandMax = h.byArrival.maxOfOrNull { it.second }?.coerceAtLeast(1) ?: 1
            h.byArrival.forEach { (band, count) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics(mergeDescendants = true) { contentDescription = "${band.label} ${band.rangeLabel} ${count}回" },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(band.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(40.dp))
                    Text(
                        band.rangeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(56.dp)
                    )
                    Box(modifier = Modifier.weight(1f)) {
                        ShareMeter(share = count.toFloat() / bandMax, color = visit.color, track = visit.containerColor())
                    }
                    Text(
                        "${count}回",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.End,
                        modifier = Modifier.width(48.dp)
                    )
                }
            }
            frequentArrivalText(h.byArrival)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * 1か月分の訪問（新しい順）
 *
 * @property totalMs その月の滞在の合計
 */
internal data class VisitMonth(val month: YearMonth, val visits: List<VisitEntity>) {
    val totalMs: Long get() = visits.sumOf { it.endTime - it.startTime }
}

/** 訪問を始まりの月ごとにまとめる（[visits] の順のまま。新しい順なら月も新しい順） */
internal fun visitsByMonth(visits: List<VisitEntity>, zone: ZoneId): List<VisitMonth> =
    visits.groupBy { YearMonth.from(Instant.ofEpochMilli(it.startTime).atZone(zone)) }
        .map { (month, list) -> VisitMonth(month, list) }

/** 訪問の時刻（例: 12:00〜13:00。日をまたぐときは終わりに日付を添える） */
internal fun visitTimeRange(visit: VisitEntity, zone: ZoneId): String {
    val start = Instant.ofEpochMilli(visit.startTime).atZone(zone)
    val end = Instant.ofEpochMilli(visit.endTime).atZone(zone)
    val endText = if (end.toLocalDate() == start.toLocalDate()) visitTime.format(end)
    else "${end.monthValue}/${end.dayOfMonth} ${visitTime.format(end)}"
    return "${visitTime.format(start)}〜$endText"
}

/**
 * 1か月分の訪問の記録: 月の見出し（回数・合計）と、日ごとの行（タップでその日のタイムラインを開く）
 */
@Composable
internal fun VisitMonthCard(
    group: VisitMonth,
    zone: ZoneId,
    onOpenVisit: (VisitEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.semantics(mergeDescendants = true) { heading() },
            verticalAlignment = Alignment.Bottom
        ) {
            Text(
                "${group.month.year}年${group.month.monthValue}月",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                "${group.visits.size}回・合計 ${UiFormats.duration(group.totalMs)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        StatsCard {
            group.visits.forEachIndexed { i, visit ->
                if (i > 0) HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                VisitRow(visit = visit, zone = zone, onClick = { onOpenVisit(visit) })
            }
        }
    }
}

/** 訪問の1行（日付・時刻・滞在時間。行全体で1つの項目として読む） */
@Composable
private fun VisitRow(visit: VisitEntity, zone: ZoneId, onClick: () -> Unit) {
    val date = visitDayFormat.format(Instant.ofEpochMilli(visit.startTime).atZone(zone))
    val range = visitTimeRange(visit, zone)
    val duration = UiFormats.duration(visit.endTime - visit.startTime)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "この日のタイムラインを開く", role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) { contentDescription = "$date、$range、$duration" },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(date, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(range, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(duration, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}
