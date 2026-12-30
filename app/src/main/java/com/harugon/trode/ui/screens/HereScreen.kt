package com.harugon.trode.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.LocationSearching
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.R
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.monthText
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.time.today
import com.harugon.trode.timeline.HereDay
import com.harugon.trode.timeline.PassNames
import com.harugon.trode.timeline.VisitsHere
import com.harugon.trode.ui.HereRadius
import com.harugon.trode.ui.HereRow
import com.harugon.trode.ui.HereUiState
import com.harugon.trode.ui.HereViewModel
import com.harugon.trode.ui.LocalWindowLayout
import com.harugon.trode.ui.PlaceLook
import com.harugon.trode.ui.TimelineTarget
import com.harugon.trode.ui.UiFormats
import com.harugon.trode.ui.components.AppLoadingIndicator
import com.harugon.trode.ui.components.MAP_CONTROL_HEIGHT
import com.harugon.trode.ui.components.MapArea
import com.harugon.trode.ui.components.MapPaneScaffold
import com.harugon.trode.ui.components.MapRoute
import com.harugon.trode.ui.components.MiniMapView
import com.harugon.trode.ui.components.ReadableLazyColumn
import com.harugon.trode.ui.components.TintedIcon
import com.harugon.trode.ui.components.mapControlContainerColor
import com.harugon.trode.ui.components.mapControlFabElevation
import com.harugon.trode.ui.components.tintedContainer
import com.harugon.trode.ui.theme.LocalActivityColors
import org.maplibre.android.geometry.LatLng
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * ここにいつ来た？（地図を長押しした円の中に来た日を、新しい順に並べる）
 *
 * 上に円を描いた地図、下に引き上げられるシート（来た回数・円の大きさ・日ごとの行）。横に広い画面では左右に並べる。
 * この画面の地図を長押しすると、円の中心を移せる。
 *
 * @param onOpenDay 行をタップした日を開いた（この画面の上に、その日を重ねる）
 */
@Composable
fun HereScreen(onBack: () -> Unit, onOpenDay: (TimelineTarget) -> Unit, viewModel: HereViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.returned() }
    HereContent(
        state = state,
        onBack = onBack,
        onRadius = viewModel::setRadius,
        onStaysOnly = viewModel::setStaysOnly,
        onRetry = viewModel::loadPaths,
        onOpenDay = { viewModel.openDay(it, onOpenDay) },
        map = { bottomInset, modifier -> HereMap(state, viewModel::moveTo, bottomInset, modifier) }
    )
}

/**
 * 画面の中身（テストでは地図を [map] で差し替える。Robolectric では地図を描けないため）
 *
 * @param map 地図（下端がシートに隠れる高さ・修飾）
 */
@Composable
internal fun HereContent(
    state: HereUiState,
    onBack: () -> Unit,
    onRadius: (HereRadius) -> Unit,
    onStaysOnly: (Boolean) -> Unit,
    onRetry: () -> Unit,
    onOpenDay: (HereDay) -> Unit,
    map: @Composable (Dp, Modifier) -> Unit
) {
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    @Composable
    fun MapPanel(bottomInset: Dp, modifier: Modifier) = Box(modifier) {
        map(bottomInset, Modifier.fillMaxSize())
        StatusBarScrim(height = statusBar, modifier = Modifier.align(Alignment.TopCenter))
        SmallFloatingActionButton(
            onClick = onBack,
            shape = CircleShape,
            containerColor = mapControlContainerColor(),
            contentColor = MaterialTheme.colorScheme.onSurface,
            elevation = mapControlFabElevation(),
            modifier = Modifier.align(Alignment.TopStart).padding(top = statusBar).padding(8.dp).size(MAP_CONTROL_HEIGHT)
        ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = txt(R.string.back)) }
    }

    if (LocalWindowLayout.current?.useTwoPane == true) {
        MapPaneScaffold(
            showMap = true,
            showPane = true,
            map = { MapPanel(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(), it) },
            pane = { modifier ->
                Surface(modifier, color = MaterialTheme.colorScheme.surface) {
                    HereList(state, onRadius, onStaysOnly, onRetry, onOpenDay, Modifier.fillMaxSize().padding(top = 16.dp))
                }
            }
        )
        return
    }
    MapSheetScaffold(
        topGap = statusBar,
        map = { MapPanel(it, Modifier.fillMaxSize()) },
        sheet = { HereList(state, onRadius, onStaysOnly, onRetry, onOpenDay, it) }
    )
}

@Composable
private fun HereMap(state: HereUiState, onMove: (Double, Double) -> Unit, bottomInset: Dp, modifier: Modifier) {
    val colors = LocalActivityColors.current
    val area = state.area
    val areaHex = colors.visitOnMap.toHex()
    val routes = remember(state.rows, area, colors) {
        state.rows.orEmpty().asSequence().flatMap { it.day.passes.zip(it.passNames) }.take(MAX_PASSES_ON_MAP).flatMap { (pass, name) ->
            // 一覧の行と同じ色と形（車か電車かも、分かっていれば分ける）
            val hex = vehicleStyle(name.mode, name.vehicleKind, name.detail, colors).color.toHex()
            val track = trackShape(name.mode, name.vehicleKind, name.detail)
            pass.paths.flatMap { VisitsHere.around(it, area) }.map { path ->
                MapRoute(List(path.size) { LatLng(path.latitude(it), path.longitude(it)) }, hex, track = track)
            }
        }.toList()
    }
    MiniMapView(
        locations = emptyList(),
        routes = routes,
        area = remember(area, areaHex) { MapArea(LatLng(area.latitude, area.longitude), area.radiusMeters, areaHex) },
        modifier = modifier,
        showByDefault = true,
        showLoadButton = false,
        topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
        bottomInset = bottomInset,
        onLongPress = { onMove(it.latitude, it.longitude) },
        // 円を変えたら、動かしたあとでも円が収まるように寄せ直す
        fitKey = area
    )
}

/** 地図に線を描く通過の数（新しい順。毎日通る道では何百本も同じ線が重なるだけなので絞る） */
private const val MAX_PASSES_ON_MAP = 80

@Composable
private fun HereList(
    state: HereUiState,
    onRadius: (HereRadius) -> Unit,
    onStaysOnly: (Boolean) -> Unit,
    onRetry: () -> Unit,
    onOpenDay: (HereDay) -> Unit,
    modifier: Modifier
) {
    val rows = state.rows
    if (rows == null) {
        Box(modifier, contentAlignment = Alignment.TopCenter) { AppLoadingIndicator(Modifier.padding(top = 48.dp)) }
        return
    }
    val today = LocalAppClock.current.today()
    ReadableLazyColumn(modifier, contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "header") {
            Column {
                Text(
                    txt(R.string.times_here, rows.size),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() }
                )
                summary(state, today)?.let {
                    Text(
                        it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
                // 1行に収め、文字を大きくしているときは横に送る
                Row(
                    modifier = Modifier.padding(top = 4.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HereRadius.entries.forEach { radius ->
                        FilterChip(
                            selected = radius == state.radius,
                            onClick = { onRadius(radius) },
                            label = { Text(radius.label) },
                            modifier = Modifier.semantics { role = Role.RadioButton }
                        )
                    }
                    FilterChip(
                        selected = state.staysOnly,
                        onClick = { onStaysOnly(!state.staysOnly) },
                        label = { Text(txt(R.string.stays_only)) },
                        leadingIcon = { Icon(Icons.Default.FilterList, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }
                    )
                }
            }
        }
        if (state.progress != null || state.failed) item(key = "progress") {
            PassProgress(state.progress, state.failed, txt(R.string.couldnt_check_the_days_you_passed), onRetry)
        }
        if (rows.isEmpty() && state.progress == null) item(key = "empty") {
            StatsEmpty(Icons.Default.LocationSearching, txt(R.string.you_havent_been_inside_this_circle_make))
        }
        items(rows, key = { it.day.date.toString() }) { row ->
            HereDayRow(row, onOpenDay)
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHighest)
        }
    }
}

/** 見出しの下の補足（例: 鎌倉駅のまわり・はじめては2021年・うち通過2回） */
private fun summary(state: HereUiState, today: LocalDate): String? {
    val first = state.rows?.lastOrNull()?.day?.date
    return listOfNotNull(
        state.label,
        first?.let { if (it.year == today.year) txt(R.string.first_time, monthText(it.monthValue), it.dayOfMonth) else txt(R.string.first_time_2, it.year) },
        state.passCount.takeIf { it > 0 }?.let { txt(R.string.of_them_passing_by, it) }
    ).joinToString(txt(R.string.dot_separator)).ifEmpty { null }
}

private val hereDate by localized { DateTimeFormatter.ofPattern(txt(R.string.eee_mmm_d_yyyy), textLocale()) }

@Composable
private fun HereDayRow(row: HereRow, onOpen: (HereDay) -> Unit) {
    val colors = LocalActivityColors.current
    val day = row.day
    val style = if (day.isStay) placeStyle(PlaceLook.of(day.places.first()), colors) else row.passNames.first().let { vehicleStyle(it.mode, it.vehicleKind, it.detail, colors) }
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClickLabel = txt(R.string.open_this_day)) { onOpen(day) }
            .heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TintedIcon(style.icon, tint = style.color)
        Column(Modifier.weight(1f)) {
            Text(day.date.format(hereDate), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                if (day.isStay) day.places.let { it.first().displayName + if (it.size > 1) txt(R.string.more, it.size - 1) else "" }
                else PassNames.summary(row.passNames),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        TintedLabel(if (day.isStay) UiFormats.duration(day.stayMs) else txt(R.string.passed_by_2), style.color, style.contentColor())
    }
}

/** 淡い地に置いた短い言葉（いた時間・通過） */
@Composable
internal fun TintedLabel(text: String, tint: Color, contentColor: Color) {
    Surface(shape = CircleShape, color = tintedContainer(tint), contentColor = contentColor) {
        Text(text, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp))
    }
}
