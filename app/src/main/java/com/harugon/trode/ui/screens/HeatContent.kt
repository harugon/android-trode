package com.harugon.trode.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.i18n.txtCount
import com.harugon.trode.timeline.HeatFilter
import com.harugon.trode.timeline.PlacesPeriod
import com.harugon.trode.ui.HeatState
import com.harugon.trode.ui.LocalWindowLayout
import com.harugon.trode.ui.components.AppLoadingIndicator
import com.harugon.trode.ui.components.LocalMapSettings
import com.harugon.trode.ui.components.MOVEMENT_LINE_DARK
import com.harugon.trode.ui.components.MOVEMENT_LINE_LIGHT
import com.harugon.trode.ui.components.MapPaneScaffold
import com.harugon.trode.ui.components.MiniMapView
import com.harugon.trode.ui.components.rememberAboveFold
import com.harugon.trode.ui.components.MovementOverlay

@Composable
internal fun HeatContent(
    state: HeatState,
    onPeriod: (PlacesPeriod) -> Unit,
    onFilter: (HeatFilter) -> Unit,
    onRetry: () -> Unit,
    fullscreen: Boolean,
    onFullscreen: () -> Unit,
    // 左右に並べるとき、右のパネルの操作の上に置くもの
    header: @Composable () -> Unit = {},
    // 地図を長押しした地点に、いつ来たかを調べる
    onOpenHere: (latitude: Double, longitude: Double) -> Unit = { _, _ -> },
    map: @Composable (MovementOverlay) -> Unit = { overlay ->
        MiniMapView(
            locations = emptyList(), overlay = overlay, showByDefault = true,
            modifier = Modifier.fillMaxSize(), fitKey = state.period to state.filter,
            // 左右に並べるときの地図は、ステータスバーの裏まで伸びている
            topInset = if (LocalWindowLayout.current?.useTwoPane == true) WindowInsets.statusBars.asPaddingValues().calculateTopPadding() else 0.dp,
            bottomInset = if (LocalWindowLayout.current?.useTwoPane == true) WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else 0.dp,
            isFullscreen = fullscreen, onFullscreenClick = onFullscreen,
            onLongPress = { onOpenHere(it.latitude, it.longitude) }
        )
    }
) {
    val overlay = state.overlay

    @Composable
    fun Controls() {
        PlacesPeriodSelector(state.period, onPeriod, Modifier.padding(horizontal = 16.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(HeatFilter.entries) { filter ->
                FilterChip(selected = filter == state.filter, onClick = { onFilter(filter) }, label = { Text(filter.label) })
            }
        }
    }

    @Composable
    fun MapPanel(modifier: Modifier) {
        Box(modifier, contentAlignment = Alignment.Center) {
            when {
                state.failed -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(txt(R.string.couldnt_load_the_routes))
                    TextButton(onClick = onRetry) { Text(txt(R.string.try_again)) }
                }
                state.progress != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    AppLoadingIndicator()
                    Text(state.progress)
                }
                overlay == null -> StatsEmpty(Icons.Default.Route, txt(R.string.no_measured_routes_for_this_period_and))
                else -> map(overlay)
            }
        }
    }

    val fold = rememberAboveFold()
    val foldHeight = fold.height
    if (LocalWindowLayout.current?.useTwoPane == true) {
        MapPaneScaffold(
            showMap = true,
            showPane = !fullscreen,
            map = { MapPanel(it) },
            pane = { modifier ->
                Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    header()
                    Controls()
                    overlay?.let { Legend(it.days) }
                }
            }
        )
    } else if (foldHeight != null && !fullscreen) {
        // 半分に折って立てているときは、折り目の上に地図、下に操作を置く
        Column(Modifier.fillMaxSize().then(fold.modifier)) {
            MapPanel(Modifier.height(foldHeight).fillMaxWidth())
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Controls()
                overlay?.let { Legend(it.days) }
            }
        }
    } else {
        Column(Modifier.fillMaxSize().then(fold.modifier)) {
            if (!fullscreen) Controls()
            MapPanel(Modifier.weight(1f).fillMaxWidth())
            if (!fullscreen && overlay != null) Legend(overlay.days)
        }
    }
}

@Composable
private fun Legend(days: Int) {
    val color = Color(if (LocalMapSettings.current.effective.isDark) MOVEMENT_LINE_DARK else MOVEMENT_LINE_LIGHT)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = txtCount(R.plurals.routes_from_days_roads_you_use_often, days, days)
            },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(txtCount(R.plurals.days_3, days, days), style = MaterialTheme.typography.labelLarge)
        Text(txt(R.string.once), style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.weight(1f).height(4.dp).background(
            Brush.horizontalGradient(listOf(color.copy(alpha = 0.2f), color)), MaterialTheme.shapes.small
        ))
        Text(txt(R.string.often_used), style = MaterialTheme.typography.labelMedium)
    }
}
