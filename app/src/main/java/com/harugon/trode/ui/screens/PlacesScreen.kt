package com.harugon.trode.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.rememberUpdatedState
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.i18n.txtCount
import com.harugon.trode.ui.PlaceDetailViewModel
import com.harugon.trode.ui.TimelineTarget
import com.harugon.trode.ui.components.MapFocus
import com.harugon.trode.ui.components.MapPaneScaffold
import com.harugon.trode.ui.components.ReadableLazyColumn
import com.harugon.trode.ui.components.rememberAboveFold
import com.harugon.trode.ui.navigation.Routes
import com.harugon.trode.ui.theme.AppNavTransitions
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.LocationCity
import androidx.compose.ui.graphics.Brush
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.photos.CommonsImage
import com.harugon.trode.timeline.CityListing
import com.harugon.trode.ui.components.AsyncPhoto
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.EditLocationAlt
import androidx.compose.material.icons.filled.FilterAltOff
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.time.AppClock
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.PlaceFilter
import com.harugon.trode.timeline.PlaceListing
import com.harugon.trode.timeline.PlaceSort
import com.harugon.trode.timeline.PlacesPeriod
import com.harugon.trode.ui.AdaptiveLayout
import com.harugon.trode.ui.LocalWindowLayout
import com.harugon.trode.ui.PlacesMode
import com.harugon.trode.ui.PlacesUiState
import com.harugon.trode.ui.PlacesViewModel
import com.harugon.trode.ui.UiFormats
import com.harugon.trode.ui.components.AppLoadingIndicator
import com.harugon.trode.ui.components.MiniMapView
import com.harugon.trode.ui.icon
import com.harugon.trode.ui.look
import com.harugon.trode.ui.placeKindText
import com.harugon.trode.ui.theme.LocalActivityColors
import org.maplibre.android.geometry.LatLng

/** 場所タブの一覧の行のタグ（`places_row_12` の形） */
internal fun placesRowTag(placeId: Long) = "places_row_$placeId"

/** 右のパネルの一覧（ここから場所の詳細へ進む） */
private const val PLACES_LIST_ROUTE = "places_list"

/**
 * 右のパネルの行き来（一覧 ⇄ 場所の詳細）と、開いている場所
 *
 * 場所の詳細の ViewModel を場所ごとに持ち、戻ったら一覧のスクロールを元に戻すため、パネルの中だけの NavHost を使う。
 *
 * @property openPlaceId パネルで開いている場所（一覧を出しているときは null）。画面が狭くなっても開いたままにする
 */
@Stable
internal class PlacesPaneState(val nav: NavHostController, openPlace: MutableState<Long?>) {
    var openPlaceId: Long? by openPlace
        internal set

    fun open(placeId: Long) {
        if (placeId == openPlaceId) return
        nav.navigate(Routes.place(placeId)) {
            // 地図のマーカーから続けて開いても、戻る操作は1回で一覧に戻る
            popUpTo(PLACES_LIST_ROUTE)
        }
    }
}

@Composable
internal fun rememberPlacesPaneState(): PlacesPaneState {
    val nav = rememberNavController()
    val openPlace = rememberSaveable { mutableStateOf<Long?>(null) }
    return remember(nav) { PlacesPaneState(nav, openPlace) }
}

/**
 * 場所タブ（これまでに訪れた場所を、地図と一覧で見る）
 *
 * - 期間（30日・1年・全期間）の中で訪れた場所を、最近・回数・合計時間の順に並べる
 * - 「名前なし」で名前の分からない場所だけにでき、まとめて名前を付けて回れる。施設の種類でも絞り込める
 * - 「移動の線」（経路の重ね書き）・「鉄道」（乗った路線）・「市区町村」（訪れた市区町村の塗り分け）に切り替えられる
 * - 題名のバーは出さず（下のバー・左のレールで分かる）、切り替えと検索を1行にまとめる。横に広い画面では、地図と一覧を左右に並べ、
 *   切り替えと検索は右のパネルに置く。場所を選ぶと、地図を残したまま右のパネルに詳細を出す
 *
 * @param onOpenPlace 場所の詳細を別の画面で開く（狭い画面）
 * @param onOpenDay 詳細から訪問した日を開く（この画面の上に、その日を重ねる）
 * @param onOpenHere 地図を長押しした地点に、いつ来たかを調べる
 */
@Composable
fun PlacesScreen(
    onOpenPlace: (Long) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenDay: (TimelineTarget) -> Unit,
    onOpenHere: (latitude: Double, longitude: Double) -> Unit = { _, _ -> },
    viewModel: PlacesViewModel = hiltViewModel()
) {
    val visited by viewModel.visited.collectAsStateWithLifecycle()
    val modes = remember(visited) { PlacesMode.available(visited) }
    val chosen by viewModel.mode.collectAsStateWithLifecycle()
    val mode = chosen.takeIf { it in modes } ?: PlacesMode.PLACES
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    BackHandler(fullscreen) { fullscreen = false }
    val twoPane = LocalWindowLayout.current?.useTwoPane == true
    val pane = rememberPlacesPaneState()

    @Composable
    fun ModeButtons(modifier: Modifier) {
        ChoiceButtons(modes.map { it.label(visited) }, modes.indexOf(mode), { viewModel.setMode(modes[it]) }, modifier)
    }

    @Composable
    fun Body(header: @Composable () -> Unit) {
        when (mode) {
            PlacesMode.LINES -> {
                val heat by viewModel.heat.collectAsStateWithLifecycle()
                HeatContent(heat, viewModel::setPeriod, viewModel::selectHeatFilter,
                    viewModel::retryHeat, fullscreen, { fullscreen = !fullscreen }, header = header, onOpenHere = onOpenHere)
            }
            PlacesMode.RAILWAYS -> RailwaysScreen(onOpenDay, onOpenHere, header)
            PlacesMode.MUNICIPALITIES -> MunicipalitiesScreen(onOpenDay, header)
            PlacesMode.PLACES -> {
                val state by viewModel.uiState.collectAsStateWithLifecycle()
                PlacesContent(
                    state = state,
                    onPeriodChange = viewModel::setPeriod,
                    onSortChange = viewModel::setSort,
                    onFilterChange = viewModel::setFilter,
                    onOpenPlace = onOpenPlace,
                    pane = pane,
                    header = header,
                    detail = { onBack -> PlaceDetailScreen(onBack = onBack, onOpenDay = onOpenDay, onOpenHere = onOpenHere, besideMap = twoPane) },
                    map = { places, selected, onClick, m -> PlacesMap(places, selected, onClick, onOpenHere, m) }
                )
            }
        }
    }

    if (twoPane) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Body { PlacesPaneHeader(onOpenSearch) { ModeButtons(it) } }
        }
        return
    }
    // 広い画面で開いた詳細は、狭くなっても（折りたたむ・回す）閉じずに画面いっぱいに出す
    val detailOnly = mode == PlacesMode.PLACES && pane.openPlaceId != null
    if (detailOnly) {
        Body {}
        return
    }
    // 題名は出さず（下のバーで分かる）、切り替えと検索を1行にまとめて、高さを地図と一覧に使う
    Scaffold(
        topBar = {
            if (!fullscreen) Surface(color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.statusBarsPadding().padding(bottom = 4.dp)) { PlacesPaneHeader(onOpenSearch) { ModeButtons(it) } }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) { Body {} }
    }
}

/** 画面（左右に並べるときは右のパネル）の上端の、見るものの切り替えと検索 */
@Composable
internal fun PlacesPaneHeader(onOpenSearch: () -> Unit, modeButtons: @Composable (Modifier) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        modeButtons(Modifier.weight(1f))
        IconButton(onClick = onOpenSearch) {
            Icon(Icons.Default.Search, contentDescription = txt(R.string.search_places))
        }
    }
}

/**
 * 場所タブの中身（テストでは地図を [map]、詳細を [detail] で差し替える。Robolectric では地図を描けないため）
 *
 * @param onOpenPlace 場所を別の画面で開く（地図と一覧を上下に置いているとき）
 * @param header 左右に並べるとき、右のパネルの一覧の上に置くもの
 * @param detail 右のパネルに出す場所の詳細（場所は ViewModel が行き先の引数から読む。戻る操作を受け取る）
 * @param map 地図（出す場所・詳細を開いている場所・タップしたとき・修飾）
 */
@Composable
internal fun PlacesContent(
    state: PlacesUiState,
    onPeriodChange: (PlacesPeriod) -> Unit,
    onSortChange: (PlaceSort) -> Unit,
    onFilterChange: (PlaceFilter) -> Unit,
    onOpenPlace: (Long) -> Unit,
    modifier: Modifier = Modifier,
    pane: PlacesPaneState = rememberPlacesPaneState(),
    header: @Composable () -> Unit = {},
    detail: @Composable (onBack: () -> Unit) -> Unit = {},
    map: @Composable (List<PlaceListing>, PlaceEntity?, (Long) -> Unit, Modifier) -> Unit =
        { places, selected, onClick, m -> PlacesMap(places, selected, onClick, { _, _ -> }, m) }
) {
    // 地図と一覧を左右に並べるかと一覧の幅は、タイムラインと同じ決め方にする（ウィンドウの幅で決める）
    val window = LocalWindowLayout.current
    val twoPane = window?.useTwoPane ?: false
    val showMap = state.shown.isNotEmpty()
    // 高さの足りない画面（横向きのスマートフォン）では、期間と都市も絞り込みの行にまとめて、場所の行を多く見せる
    val dense = twoPane && AdaptiveLayout.useCompactSummary(window.heightDp)

    @Composable
    fun List(onOpen: (Long) -> Unit, modifier: Modifier) =
        PlacesList(state, onPeriodChange, onSortChange, onFilterChange, onOpen, dense, modifier)

    if (twoPane) {
        val selected = pane.openPlaceId?.let { id -> state.listings?.firstOrNull { it.place.placeId == id }?.place }
        MapPaneScaffold(
            // 詳細を開いている間は、一覧が読み直しになっても地図を消さない
            showMap = showMap || selected != null,
            showPane = true,
            modifier = modifier,
            map = { m -> map(state.shown, selected, pane::open, m) },
            pane = { m ->
                PlacesPane(pane, m, detail) {
                    Column(Modifier.fillMaxSize()) {
                        header()
                        List(pane::open, Modifier.weight(1f))
                    }
                }
            }
        )
    } else if (pane.openPlaceId != null) {
        PlacesPane(pane, modifier.fillMaxSize(), detail) {}
    } else {
        val fold = rememberAboveFold()
        BoxWithConstraints(modifier.fillMaxSize().then(fold.modifier)) {
            // 幅の広い画面では、タイムラインの標準の地図と同じく高さに合わせて広げる。立てて置いているときは折り目まで
            val mapHeight = fold.height
                ?: if (window?.useNavigationRail == true) MapSplitLayout.standardDp(maxHeight.value, wide = true).dp
                else minOf(PLACES_MAP_HEIGHT, maxHeight * 0.45f)
            Column {
                if (showMap && mapHeight >= 96.dp) {
                    map(state.shown, null, onOpenPlace, Modifier.fillMaxWidth().height(mapHeight))
                }
                List(onOpenPlace, Modifier.weight(1f))
            }
        }
    }
}

/** 右のパネル（一覧と場所の詳細を行き来する。戻る操作は、詳細を開いている間だけここで受ける） */
@Composable
private fun PlacesPane(
    pane: PlacesPaneState,
    modifier: Modifier,
    detail: @Composable (onBack: () -> Unit) -> Unit,
    list: @Composable () -> Unit
) {
    val transitions = remember { AppNavTransitions(emptySet()) }
    NavHost(
        navController = pane.nav,
        startDestination = PLACES_LIST_ROUTE,
        modifier = modifier,
        enterTransition = transitions.enter,
        exitTransition = transitions.exit,
        popEnterTransition = transitions.popEnter,
        popExitTransition = transitions.popExit
    ) {
        composable(PLACES_LIST_ROUTE) { list() }
        composable(
            Routes.PLACE,
            arguments = listOf(navArgument(PlaceDetailViewModel.ARG_PLACE_ID) { type = NavType.LongType })
        ) { detail { pane.nav.popBackStack(PLACES_LIST_ROUTE, inclusive = false) } }
    }
    val entry by pane.nav.currentBackStackEntryAsState()
    LaunchedEffect(entry) {
        // 組み立て直した直後は行き先がまだ決まっていないので、前の場所を保つ
        val shown = entry ?: return@LaunchedEffect
        pane.openPlaceId = if (shown.destination.route == Routes.PLACE) shown.arguments?.getLong(PlaceDetailViewModel.ARG_PLACE_ID) else null
    }
}

private val PLACES_MAP_HEIGHT = 220.dp

/**
 * 場所の地図（マーカーをタップすると場所の詳細を開く。絞り込みを変えたら全体が収まるよう寄せ直す）
 *
 * @param selected 詳細を開いている場所。開いたらそこへ寄せ、閉じたら全体に戻す
 */
@Composable
private fun PlacesMap(places: List<PlaceListing>, selected: PlaceEntity?, onOpenPlace: (Long) -> Unit, onOpenHere: (Double, Double) -> Unit, modifier: Modifier) {
    val colors = LocalActivityColors.current
    val markers = remember(places, colors) {
        places.map { placeMarker(it.place, colors, id = it.place.placeId.toString(), label = it.place.displayName) }
    }
    var focus by remember { mutableStateOf<MapFocus?>(null) }
    val currentPlaces by rememberUpdatedState(places)
    LaunchedEffect(selected?.placeId, selected?.latitude, selected?.longitude) {
        focus = when {
            selected != null -> MapFocus(listOf(LatLng(selected.latitude, selected.longitude)))
            focus != null -> MapFocus(currentPlaces.map { LatLng(it.place.latitude, it.place.longitude) })
            else -> null
        }
    }
    val twoPane = LocalWindowLayout.current?.useTwoPane == true
    val statusBar = if (twoPane) WindowInsets.statusBars.asPaddingValues().calculateTopPadding() else 0.dp
    Box(modifier) {
        MiniMapView(
            locations = emptyList(),
            markers = markers,
            modifier = Modifier.fillMaxSize(),
            showByDefault = true,
            showLoadButton = false,
            showLabels = true,
            topInset = statusBar,
            bottomInset = if (twoPane) WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else 0.dp,
            onMarkerClick = { id -> id.toLongOrNull()?.let(onOpenPlace) },
            onLongPress = { onOpenHere(it.latitude, it.longitude) },
            focus = focus,
            fitKey = places.map { it.place.placeId }.toSet()
        )
        if (twoPane) StatusBarScrim(height = statusBar, modifier = Modifier.align(Alignment.TopCenter))
    }
}

/**
 * @param dense 期間と都市を絞り込みの行にまとめるか（高さの足りない画面）
 */
@Composable
private fun PlacesList(
    state: PlacesUiState,
    onPeriodChange: (PlacesPeriod) -> Unit,
    onSortChange: (PlaceSort) -> Unit,
    onFilterChange: (PlaceFilter) -> Unit,
    onOpenPlace: (Long) -> Unit,
    dense: Boolean,
    modifier: Modifier
) {
    val clock = LocalAppClock.current
    ReadableLazyColumn(modifier = modifier, contentPadding = PaddingValues(bottom = 24.dp)) {
        if (!dense) item(key = "period") {
            PlacesPeriodSelector(
                selected = state.period,
                onSelect = onPeriodChange,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
        val listings = state.listings
        if (dense || !listings.isNullOrEmpty()) {
            item(key = "filters") { PlacesFilterRow(state, onFilterChange, onPeriodChange.takeIf { dense }) }
        }
        if (!state.filter.isAll) {
            // 選んだ都市や種類が新しい期間の候補から消えても、条件と解除手段を残す。
            item(key = "active-filter") {
                val label = state.filter.city ?: state.filter.kind?.label ?: txt(R.string.no_name)
                TextButton(onClick = { onFilterChange(PlaceFilter()) }, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Icon(Icons.Default.FilterAltOff, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(label + txt(R.string.clear_filter_2))
                }
            }
        }
        when {
            listings == null -> item(key = "loading") {
                Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    AppLoadingIndicator()
                }
            }
            listings.isEmpty() -> item(key = "empty") {
                StatsEmpty(icon = Icons.Default.Place, text = txt(R.string.no_places_visited, state.period.emptyLabel))
            }
            else -> {
                if (state.cities.size >= 2 && !dense) {
                    item(key = "cities") { PlacesCityRow(state, onFilterChange) }
                }
                item(key = "header") { PlacesHeader(state, onSortChange) }
                if (state.shown.isEmpty()) {
                    item(key = "filtered-empty") {
                        StatsEmpty(icon = Icons.Default.FilterAltOff, text = txt(R.string.no_places_match))
                    }
                }
                items(state.shown, key = { "place-${it.place.placeId}" }) { listing ->
                    PlaceListingRow(listing, clock, onClick = { onOpenPlace(listing.place.placeId) })
                }
            }
        }
    }
}

/** 期間の名前を文の頭に置く形（例: 直近30日に） */
private val PlacesPeriod.emptyLabel: String
    get() = when (this) {
        PlacesPeriod.MONTH -> txt(R.string.in_the_last_30_days)
        PlacesPeriod.YEAR -> txt(R.string.in_the_last_year)
        PlacesPeriod.ALL -> txt(R.string.so_far)
    }

/** 期間の切り替え（統計の日・週・月・年と同じ、つながったボタンの組） */
@Composable
internal fun PlacesPeriodSelector(selected: PlacesPeriod, onSelect: (PlacesPeriod) -> Unit, modifier: Modifier) {
    ChoiceButtons(PlacesPeriod.entries.map { it.label }, selected.ordinal, { onSelect(PlacesPeriod.entries[it]) }, modifier)
}

/** 切り替えのボタンの、文字の左右に最低でも空ける幅 */
private val MIN_CHOICE_PADDING = 4.dp

/** 1つを選ぶ、つながったボタンの組 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ChoiceButtons(labels: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val style = MaterialTheme.typography.labelLarge
    val measurer = rememberTextMeasurer()
    val widest = remember(labels, style, LocalDensity.current) { labels.maxOf { measurer.measure(it, style, maxLines = 1).size.width } }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val gap = ButtonGroupDefaults.ConnectedSpaceBetween
        // 等しい幅に分けて、余った分だけ文字の左右を空ける。文字が収まらないとき（大きい文字）は、縮めずに横へ送る
        val space = (maxWidth - gap * (labels.size - 1)) / labels.size - with(LocalDensity.current) { widest.toDp() } - 1.dp
        val scroll = space < MIN_CHOICE_PADDING * 2
        Row(
            modifier = Modifier.fillMaxWidth().then(if (scroll) Modifier.horizontalScroll(rememberScrollState()) else Modifier).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(gap)
        ) {
            labels.forEachIndexed { index, label ->
                ToggleButton(
                    checked = index == selected,
                    onCheckedChange = { onSelect(index) },
                    modifier = (if (scroll) Modifier else Modifier.weight(1f)).semantics { role = Role.RadioButton },
                    shapes = when (index) {
                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                        labels.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                    },
                    contentPadding = PaddingValues(horizontal = if (scroll) 12.dp else (space / 2).coerceAtMost(16.dp))
                ) { Text(label, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

/** 期間の切り替えを1つのボタンにまとめたもの（高さの足りない画面で、絞り込みの行の先頭に置く） */
@Composable
private fun PlacesPeriodChip(selected: PlacesPeriod, onSelect: (PlacesPeriod) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Box {
        AssistChip(
            onClick = { expanded = true },
            label = { Text(selected.label) },
            trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize)) },
            modifier = Modifier.semantics { contentDescription = txt(R.string.period_2, selected.label) }
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            PlacesPeriod.entries.forEach { period ->
                DropdownMenuItem(
                    text = { Text(period.label) },
                    onClick = {
                        onSelect(period)
                        expanded = false
                    },
                    leadingIcon = if (period == selected) {
                        { Icon(Icons.Default.Check, contentDescription = txt(R.string.selected_text)) }
                    } else null
                )
            }
        }
    }
}

/**
 * 絞り込み（すべて・名前なし・施設の種類。数は期間の中の場所の数）
 *
 * @param onPeriodChange null でなければ、期間と都市もこの行に入れる（高さの足りない画面）
 */
@Composable
private fun PlacesFilterRow(
    state: PlacesUiState,
    onFilterChange: (PlaceFilter) -> Unit,
    onPeriodChange: ((PlacesPeriod) -> Unit)? = null
) {
    val all = state.listings.orEmpty().size
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (onPeriodChange != null) item(key = "period") { PlacesPeriodChip(state.period, onPeriodChange) }
        if (all == 0) return@LazyRow
        item(key = "all") {
            FilterChip(
                selected = state.filter.isAll,
                onClick = { onFilterChange(PlaceFilter()) },
                label = { Text(txt(R.string.all_3, all)) }
            )
        }
        if (state.unnamedCount > 0) {
            item(key = "unnamed") {
                FilterChip(
                    selected = state.filter.unnamedOnly,
                    onClick = { onFilterChange(if (state.filter.unnamedOnly) PlaceFilter() else PlaceFilter(unnamedOnly = true)) },
                    label = { Text(txt(R.string.no_name_2, state.unnamedCount)) },
                    leadingIcon = { Icon(Icons.Default.EditLocationAlt, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }
                )
            }
        }
        items(state.kinds, key = { "kind-${it.first.name}" }) { (kind, count) ->
            val selected = state.filter.kind == kind
            FilterChip(
                selected = selected,
                onClick = { onFilterChange(if (selected) PlaceFilter() else PlaceFilter(kind = kind)) },
                label = { Text("${kind.label} $count") },
                leadingIcon = {
                    // 選んでいないときは種類の色（一覧と同じ）。選ぶと、選択中の地に合う色にする
                    Icon(
                        kind.icon,
                        contentDescription = null,
                        tint = if (selected) LocalContentColor.current else placeStyle(kind.look).color,
                        modifier = Modifier.size(FilterChipDefaults.IconSize)
                    )
                }
            )
        }
        if (onPeriodChange != null && state.cities.size >= 2) {
            items(state.cities.take(PlacesUiState.MAX_CITIES), key = { "city-${it.city.key}" }) { listing ->
                val selected = state.filter.city == listing.city.key
                FilterChip(
                    selected = selected,
                    onClick = { onFilterChange(if (selected) PlaceFilter() else PlaceFilter(city = listing.city.key)) },
                    label = { Text("${listing.city.name} ${listing.placeCount}") },
                    leadingIcon = { Icon(Icons.Default.LocationCity, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }
                )
            }
        }
    }
}

/**
 * 訪れた都市（市区町村ごとの画像と場所の数。タップでその市区町村の場所だけにする）
 *
 * 画像は日本語版 Wikipedia の記事の代表画像（Wikimedia Commons にあるもの）。なければ街のアイコンを出す。
 * 選んだ都市の画像の出典は、並びの下に出す。
 */
@Composable
private fun PlacesCityRow(state: PlacesUiState, onFilterChange: (PlaceFilter) -> Unit) {
    val cities = state.cities.take(PlacesUiState.MAX_CITIES)
    Column(modifier = Modifier.padding(top = 8.dp)) {
        StatsSectionHeader(txt(R.string.cities), modifier = Modifier.padding(horizontal = 16.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(cities, key = { "city-${it.city.key}" }) { listing ->
                val selected = state.filter.city == listing.city.key
                CityCard(
                    listing = listing,
                    image = state.cityImages[listing.city.key],
                    selected = selected,
                    onClick = { onFilterChange(if (selected) PlaceFilter() else PlaceFilter(city = listing.city.key)) }
                )
            }
        }
        state.filter.city?.let { state.cityImages[it] }?.let { image ->
            Text(
                txt(R.string.image, image.attribution),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
    }
}

/** 都市の1枚（画像・名前・場所の数と回数） */
@Composable
private fun CityCard(listing: CityListing, image: CommonsImage?, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val summary = txt(R.string.places_visits, listing.placeCount, listing.visitCount)
    Column(
        modifier = Modifier
            .width(CITY_CARD_WIDTH)
            .clip(shape)
            .selectable(selected = selected, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = txt(R.string.name_and_summary, listing.city.name, summary)
            }
            .testTag(placesCityTag(listing.city.key))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(CITY_IMAGE_HEIGHT)
                .clip(shape)
                .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
        ) {
            val placeholder: @Composable () -> Unit = {
                val scheme = MaterialTheme.colorScheme
                Box(
                    // 写真のないカードが並んでも単調にならないよう、同じ色合いの濃淡をなだらかにつなぐ
                    modifier = Modifier.matchParentSize().background(Brush.verticalGradient(listOf(scheme.secondaryContainer, scheme.primaryContainer))),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.LocationCity,
                        contentDescription = null,
                        tint = scheme.onPrimaryContainer,
                        modifier = Modifier.size(36.dp)
                    )
                }
            }
            if (image == null) placeholder()
            else AsyncPhoto(image.url, sizePx = 480, modifier = Modifier.matchParentSize(), placeholder = placeholder)
            if (selected) {
                Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .background(MaterialTheme.colorScheme.surface, CircleShape)
                        .size(22.dp)
                )
            }
        }
        Text(
            listing.city.name,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp)
        )
        Text(
            summary,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

private val CITY_CARD_WIDTH = 132.dp
private val CITY_IMAGE_HEIGHT = 88.dp

/** 場所タブの都市のタグ（`places_city_岐阜県岐阜市` の形） */
internal fun placesCityTag(key: String) = "places_city_$key"

/** 見出し（場所の数と並べ方） */
@Composable
private fun PlacesHeader(state: PlacesUiState, onSortChange: (PlaceSort) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StatsSectionHeader(
            title = txtCount(R.plurals.places_2, state.shown.size, state.shown.size),
            subtitle = when {
                state.filter.unnamedOnly -> txt(R.string.tap_to_give_it_a_name)
                state.filter.city != null -> state.cities.firstOrNull { it.city.key == state.filter.city }?.city?.name?.let { txt(R.string.places_in, it) }
                state.shown.isNotEmpty() -> txt(R.string.press_and_hold_the_map_to_see_when_you)
                else -> null
            },
            modifier = Modifier.weight(1f)
        )
        Box {
            TextButton(
                onClick = { expanded = true },
                modifier = Modifier.semantics { contentDescription = txt(R.string.sort, state.sort.label) }
            ) {
                Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(state.sort.label)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                PlaceSort.entries.forEach { sort ->
                    DropdownMenuItem(
                        text = { Text(sort.label + txt(R.string.first)) },
                        onClick = {
                            onSortChange(sort)
                            expanded = false
                        },
                        leadingIcon = if (sort == state.sort) {
                            { Icon(Icons.Default.Check, contentDescription = txt(R.string.selected_text)) }
                        } else null
                    )
                }
            }
        }
    }
}

/** 一覧の行の補足（例: 12回・合計 8時間30分・最後に来た日 昨日） */
internal fun placeListingSupporting(listing: PlaceListing, clock: AppClock): String =
    txtCount(R.plurals.visits_in_total_last_visit, listing.visitCount, listing.visitCount, UiFormats.duration(listing.totalDurationMs), relativeDay(listing.lastVisitAt, clock))

/** 一覧の行の2行目（種類。名前の分からない場所は「名前なし」と住所） */
internal fun placeListingDetail(listing: PlaceListing): String? = when {
    listing.unnamed -> listOfNotNull(txt(R.string.no_name), listing.place.addressShort?.takeIf { it != listing.place.displayName }).joinToString(txt(R.string.dot_separator))
    else -> placeKindText(listing.place)
}

/** 場所の1行（アイコン・名前・回数と合計と最後に来た日・種類）。行全体で1つの項目として読む */
@Composable
private fun PlaceListingRow(listing: PlaceListing, clock: AppClock, onClick: () -> Unit) {
    val place = listing.place
    val supporting = placeListingSupporting(listing, clock)
    val detail = placeListingDetail(listing)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                onClickLabel = if (listing.unnamed) txt(R.string.open_place_details_to_give_it_a_name) else txt(R.string.open_place_details),
                role = Role.Button,
                onClick = onClick
            )
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = listOfNotNull(place.displayName, supporting, detail).joinToString(txt(R.string.list_separator))
            }
            .testTag(placesRowTag(place.placeId)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PlaceThumbnail(place)
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            // 長い施設名も読めるよう2行まで（それでも入らなければ省略する）
            Text(
                place.displayName,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                supporting,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            detail?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.labelMedium,
                    // 名前なしは目立たせる（色だけでなく「名前なし」の言葉でも伝える）
                    color = if (listing.unnamed) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}
