package com.harugon.trode.ui.navigation

import com.harugon.trode.timeline.RecordSource
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationItemColors
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.ShortNavigationBarItemDefaults
import androidx.compose.material3.WideNavigationRail
import androidx.compose.material3.WideNavigationRailItem
import androidx.compose.material3.WideNavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import com.harugon.trode.R
import com.harugon.trode.analytics.AnalyticsEvent
import com.harugon.trode.analytics.LocalAnalytics
import com.harugon.trode.i18n.txt
import com.harugon.trode.ui.LocalWindowLayout
import com.harugon.trode.ui.theme.AppNavTransitions
import com.harugon.trode.ui.WindowLayout
import com.harugon.trode.ui.AskViewModel
import com.harugon.trode.ui.HereViewModel
import com.harugon.trode.ui.MainViewModel
import com.harugon.trode.ui.PlaceDetailViewModel
import com.harugon.trode.ui.TimelineTarget
import com.harugon.trode.ui.screens.BackupScreen
import com.harugon.trode.ui.screens.AskScreen
import com.harugon.trode.ui.screens.HereScreen
import com.harugon.trode.ui.screens.ImportScreen
import com.harugon.trode.ui.screens.DiagnosticsScreen
import com.harugon.trode.ui.screens.QualityScreen
import com.harugon.trode.ui.screens.EditHistoryScreen
import com.harugon.trode.ui.screens.OnboardingScreen
import com.harugon.trode.ui.screens.PrivacyScreen
import com.harugon.trode.ui.screens.PlaceDetailScreen
import com.harugon.trode.ui.screens.PlacesScreen
import com.harugon.trode.ui.screens.SearchScreen
import com.harugon.trode.ui.screens.ExportRoute
import com.harugon.trode.ui.screens.MainScreen
import com.harugon.trode.ui.screens.settings.MapStyleScreen
import com.harugon.trode.ui.screens.settings.SettingsCategory
import com.harugon.trode.ui.screens.settings.SettingsScreen
import com.harugon.trode.ui.screens.settings.SettingsSection
import com.harugon.trode.ui.screens.settings.SettingsSubScreen
import com.harugon.trode.ui.screens.settings.DeleteSettingsScreen
import androidx.compose.runtime.remember
import com.harugon.trode.ui.screens.StatsScreen
import com.harugon.trode.ui.screens.YearRecapScreen
import com.harugon.trode.ui.YearRecapViewModel

/**
 * ナビゲーションルート定義
 */
sealed class Screen(
    val route: String,
    @param:StringRes private val titleRes: Int,
    val icon: ImageVector? = null
) {
    val title: String get() = txt(titleRes)

    data object Timeline : Screen(
        route = "timeline",
        titleRes = R.string.timeline,
        icon = Icons.Default.Timeline
    )

    data object Places : Screen(
        route = "places",
        titleRes = R.string.places,
        icon = Icons.Default.Place
    )

    data object Stats : Screen(
        route = "stats",
        titleRes = R.string.stats,
        icon = Icons.Default.BarChart
    )

    data object Settings : Screen(
        route = "settings",
        titleRes = R.string.settings,
        icon = Icons.Default.Settings
    )
}

/** ボトムバーのない画面のルート */
object Routes {
    const val EXPORT = "export"
    const val EDIT_HISTORY = "edit_history"
    const val SEARCH = "search"
    const val ASK = "ask?${AskViewModel.ARG_QUESTION}={${AskViewModel.ARG_QUESTION}}"

    /** 履歴に聞く（[question] を渡すと、開いてすぐに聞く） */
    fun ask(question: String = "") = "ask?${AskViewModel.ARG_QUESTION}=${android.net.Uri.encode(question)}"

    const val DAY = "day/{${MainViewModel.ARG_TARGET}}"

    /** ほかの画面から、その日のタイムラインを上に重ねて開く（戻ると、開いた元の画面の続きに戻る） */
    fun day(target: TimelineTarget) = "day/${android.net.Uri.encode(target.encode())}"

    const val PLACE = "place/{${PlaceDetailViewModel.ARG_PLACE_ID}}"
    const val BACKUP = "backup"
    const val IMPORT = "import"
    const val DIAGNOSTICS = "diagnostics"
    const val QUALITY = "quality/{qualityDate}"
    fun quality(day: Long? = null) = "quality/${day ?: "today"}"

    /** 記録の途切れ・測位の問題 */
    const val RECORD_PROBLEMS = "record_problems/{qualityDate}/{qualityPeriod}"
    fun recordProblems(day: Long? = null, days: Int = 7) = "record_problems/${day ?: "today"}/$days"
    const val PRIVACY = "privacy"
    const val ONBOARDING = "onboarding"
    const val MOVIE = "movie"
    const val YEAR_RECAP = "recap/{${YearRecapViewModel.ARG_YEAR}}?${YearRecapViewModel.ARG_SOURCE}={${YearRecapViewModel.ARG_SOURCE}}"

    const val HERE = "here/{${HereViewModel.ARG_LATITUDE}}/{${HereViewModel.ARG_LONGITUDE}}"

    /** ここにいつ来た（地図を長押しした地点。座標は約1m まで） */
    fun here(latitude: Double, longitude: Double) = "here/${coordinate(latitude)}/${coordinate(longitude)}"

    // 端末の言語によって小数点が「,」になると、読み直せない
    private fun coordinate(value: Double) = String.format(java.util.Locale.ROOT, "%.5f", value)

    fun place(placeId: Long) = "place/$placeId"
    fun yearRecap(year: Int, source: RecordSource) = "recap/$year?${YearRecapViewModel.ARG_SOURCE}=${source.name}"
}

val bottomNavItems = listOf(
    Screen.Timeline,
    Screen.Places,
    Screen.Stats,
    Screen.Settings
)

/**
 * メインのナビゲーション構成
 *
 * @param destination 通知・ウィジェットから開くよう頼まれた画面（なければ null）
 * @param onDestinationOpened 頼まれた画面を開いた
 */
@Composable
fun AppNavigation(
    destination: AppDestination? = null,
    onDestinationOpened: () -> Unit = {}
) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    // どの画面が使われているか（同意した人だけ。場所の番号・座標などの引数は渡さない）
    val track = LocalAnalytics.current
    LaunchedEffect(navBackStackEntry?.id) { screenOf(currentDestination?.route)?.let { track(AnalyticsEvent.ScreenView(it)) } }

    // タイムラインでリプレイの再生専用画面を出しているか（画面を回しても保つ）
    var replayFullscreen by rememberSaveable { mutableStateOf(false) }
    // ボトムバー（広い画面ではレール）を表示するかどうか
    val showBottomBar = shouldShowNavigation(currentDestination?.route, replayFullscreen)

    // 設定のカテゴリと、設定から開いた個別の画面（広い画面では、一覧とレールを残して右側に出す）
    val inSettings = remember(navBackStackEntry) {
        val route = currentDestination?.route
        (SettingsCategory.fromRoute(route) != null || route in settingsSubScreens) && navController.settingsEntry() != null
    }
    fun isSelected(screen: Screen) = (inSettings && screen == Screen.Settings) ||
        (currentDestination?.route == Routes.HERE && screen == Screen.Places) ||
        currentDestination?.hierarchy?.any { it.route == screen.route } == true

    // 通知・ウィジェットから開く
    LaunchedEffect(destination) {
        if (destination == null) return@LaunchedEffect
        navController.openRequested(destination)
        onDestinationOpened()
    }

    AdaptiveAppScaffold(
        showNavigation = showBottomBar,
        settingsDetail = inSettings,
        items = bottomNavItems,
        isSelected = ::isSelected,
        onSelect = navController::openTab
    ) { modifier ->
        AppNavHost(
            navController = navController,
            modifier = modifier,
            onReplayFullscreenChanged = { replayFullscreen = it }
        )
    }
}

/**
 * 通知・ウィジェットから頼まれた画面を開く
 *
 * 前に開いていた画面は閉じる（保存していた画面の重なりも戻さない）。
 * 記録の復旧・停止は設定トップで行うため、警告から直接ここを開く。
 */
internal fun NavHostController.openRequested(destination: AppDestination) {
    popBackStack(Screen.Timeline.route, inclusive = false)
    if (destination == AppDestination.TIMELINE) return
    navigate(Screen.Settings.route) {
        // 下のバー（openTab）と同じ形で重ねる。ただ重ねると、次にタイムラインのタブを押したときに、
        // 閉じた設定がタイムラインの続きとして保存・復元され、タイムラインに戻れない
        popUpTo(Screen.Timeline.route) { saveState = true }
        launchSingleTop = true
    }
    // 「戻る」で設定トップに戻れるよう、設定トップに重ねて開く
    if (destination == AppDestination.BACKUP) navigate(Routes.BACKUP) { launchSingleTop = true }
}

/** 下のバー・レールの [screen] へ移る */
internal fun NavHostController.openTab(screen: Screen) {
    // 「ここにいつ来た」は下のバーを出したまま重ねるので、別のタブへ移るときに、その下に重ねた画面（開いた日など）と一緒に閉じる
    // （残すと、そのタブへ戻ったときにまたその画面が出て、タブの中身に戻れない）
    if (currentDestination?.route == Routes.HERE) {
        val tabs = bottomNavItems.map { it.route }
        while (currentDestination?.route !in tabs && popBackStack()) Unit
        if (currentDestination?.route == screen.route) return
    }
    navigate(screen.route) {
        popUpTo(graph.findStartDestination().id) {
            saveState = true
        }
        launchSingleTop = true
        restoreState = true
    }
}

/** 計測で使う画面の名前（ルートの引数には座標や番号があるので、ルートの文字は使わない） */
internal fun screenOf(route: String?): AnalyticsEvent.Screen? = when {
    route == null -> null
    route == Screen.Timeline.route || route == Routes.DAY -> AnalyticsEvent.Screen.TIMELINE
    route == Screen.Places.route -> AnalyticsEvent.Screen.PLACES
    route == Screen.Stats.route -> AnalyticsEvent.Screen.STATS
    route == Routes.SEARCH -> AnalyticsEvent.Screen.SEARCH
    route == Routes.ASK -> AnalyticsEvent.Screen.ASK
    route == Routes.PLACE -> AnalyticsEvent.Screen.PLACE_DETAIL
    route == Routes.HERE -> AnalyticsEvent.Screen.HERE
    route == Routes.YEAR_RECAP -> AnalyticsEvent.Screen.YEAR_RECAP
    route == Routes.QUALITY -> AnalyticsEvent.Screen.QUALITY
    route == Routes.DIAGNOSTICS -> AnalyticsEvent.Screen.DIAGNOSTICS
    route == Routes.BACKUP -> AnalyticsEvent.Screen.BACKUP
    route == Routes.IMPORT -> AnalyticsEvent.Screen.IMPORT
    route == Routes.EXPORT -> AnalyticsEvent.Screen.EXPORT
    route == Routes.EDIT_HISTORY -> AnalyticsEvent.Screen.EDIT_HISTORY
    route == Routes.PRIVACY -> AnalyticsEvent.Screen.PRIVACY
    route == SettingsCategory.MAP_STYLE_ROUTE -> AnalyticsEvent.Screen.MAP_STYLE
    isSettingsRoute(route) -> AnalyticsEvent.Screen.SETTINGS
    else -> null
}

/**
 * 下のバー（広い画面ではレール）を出すか
 *
 * タイムライン・場所・統計・設定のトップと「ここにいつ来た」だけで出す。タイムラインでリプレイの再生専用画面を出している間は隠す
 * （地図を画面いっぱいに使い、ほかの画面へ移ってリプレイが途切れないようにする）。
 */
internal fun shouldShowNavigation(route: String?, replayFullscreen: Boolean): Boolean {
    if (route != Routes.HERE && route !in bottomNavItems.map { it.route }) return false
    return !(replayFullscreen && route == Screen.Timeline.route)
}

/**
 * 画面の切り替え（下のバー／左のレール）と、その中の画面の枠
 *
 * - 幅が 600dp 以上なら、下のバーの代わりに左のレールで切り替える
 * - ウィンドウ（アプリの表示領域）の大きさを [LocalWindowLayout] で中の画面に配る。地図とタイムラインを左右に並べるかは、
 *   レールの幅を引く前のウィンドウの幅で決める（縦向きの 900dp のタブレットで、レールを引くと 840dp を切って上下に分かれないように）
 *
 * @param showNavigation 下のバー・レールを出す画面か（タイムライン・場所・統計・設定のトップだけ）
 * @param settingsDetail 設定のカテゴリか個別の画面か（一覧と詳細を左右に並べる広さならレールを残す）
 * @param posture 端末の折り方（折り目に合わせて並べ方を変える）
 * @param content 中の画面（下のバーの余白を空けた [Modifier] を受け取る）
 */
@Composable
internal fun AdaptiveAppScaffold(
    showNavigation: Boolean,
    items: List<Screen>,
    isSelected: (Screen) -> Boolean,
    onSelect: (Screen) -> Unit,
    settingsDetail: Boolean = false,
    posture: Posture = currentWindowAdaptiveInfoV2().windowPosture,
    content: @Composable (Modifier) -> Unit
) {
    val density = LocalDensity.current.density
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val window = WindowLayout.of(maxWidth.value, maxHeight.value, posture, density)
        val showRail = window.useNavigationRail && (showNavigation || (settingsDetail && window.useListDetail))
        CompositionLocalProvider(LocalWindowLayout provides window) {
            Row(modifier = Modifier.fillMaxSize()) {
                if (showRail) {
                    // レールは上下と左の端末の余白を自分で空ける
                    // Expressive のレール（畳んだ状態）。項目は縦の中央に寄せる
                    WideNavigationRail(
                        modifier = Modifier.testTag(NAVIGATION_RAIL_TAG),
                        arrangement = Arrangement.Center
                    ) {
                        items.forEach { screen ->
                            WideNavigationRailItem(
                                railExpanded = false,
                                // ラベルがあるのでアイコンは読み上げない（二重に読まない）
                                icon = { screen.icon?.let { Icon(imageVector = it, contentDescription = null) } },
                                label = { Text(screen.title) },
                                selected = isSelected(screen),
                                onClick = { onSelect(screen) },
                                colors = selectedInTape(WideNavigationRailItemDefaults.colors())
                            )
                        }
                    }
                }

                // 上のステータスバーは各画面が扱う（地図をステータスバーの裏まで伸ばし、上のバーに二重に余白を付けない）。
                // 下はボトムバーがあればその高さを空け、その分の余白を各画面に使い済みとして伝える。
                // レールがあるときは、左の端末の余白をレールが使ったものとして各画面に伝える
                Scaffold(
                    modifier = Modifier
                        .weight(1f)
                        .then(
                            if (showRail) Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
                            else Modifier
                        ),
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    bottomBar = {
                        if (showNavigation && !window.useNavigationRail) {
                            // Expressive の低い下のバー（選んだ項目の印がばねで伸び縮みする）
                            ShortNavigationBar(modifier = Modifier.testTag(NAVIGATION_BAR_TAG)) {
                                items.forEach { screen ->
                                    ShortNavigationBarItem(
                                        // ラベルがあるのでアイコンは読み上げない（二重に読まない）
                                        icon = { screen.icon?.let { Icon(imageVector = it, contentDescription = null) } },
                                        label = {
                                            val compact = LocalDensity.current.fontScale >= 1.3f
                                            Text(if (compact && screen == Screen.Timeline) txt(R.string.history) else screen.title)
                                        },
                                        selected = isSelected(screen),
                                        onClick = { onSelect(screen) },
                                        colors = selectedInTape(ShortNavigationBarItemDefaults.colors())
                                    )
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    content(
                        Modifier
                            .padding(innerPadding)
                            .consumeWindowInsets(innerPadding)
                    )
                }
            }
        }
    }
}

/** UI テストで下のバーとレールを見分ける印 */
internal const val NAVIGATION_RAIL_TAG = "navigation_rail"
internal const val NAVIGATION_BAR_TAG = "navigation_bar"

/**
 * 画面の行き先（タイムライン・場所・統計・設定と、下のバーのない画面）
 */
@Composable
private fun AppNavHost(
    navController: NavHostController,
    modifier: Modifier,
    onReplayFullscreenChanged: (Boolean) -> Unit
) {
    // 画面の行き来は短く（既定の 700ms のフェードは、何度も行き来すると重い）。下のバーの行き先どうしはフェードだけ
    // 広い画面の設定では、右側の詳細だけを入れ替える
    val settingsInPane by rememberUpdatedState(LocalWindowLayout.current?.useListDetail == true)
    val transitions = remember {
        AppNavTransitions(bottomNavItems.map { it.route }.toSet()) { from, to ->
            settingsInPane && isSettingsRoute(from) && isSettingsRoute(to)
        }
    }
    val back: () -> Unit = { navController.popBackStack() }
    val openHere: (Double, Double) -> Unit = { latitude, longitude -> navController.navigate(Routes.here(latitude, longitude)) }
    NavHost(
        navController = navController,
        startDestination = Screen.Timeline.route,
        modifier = modifier,
        enterTransition = transitions.enter,
        exitTransition = transitions.exit,
        popEnterTransition = transitions.popEnter,
        popExitTransition = transitions.popExit
    ) {
        // どの画面から開いた日も、その画面の上に重ねる
        val openDay: (TimelineTarget) -> Unit = { navController.navigate(Routes.day(it)) { launchSingleTop = true } }
        fun timeline(route: String, onBack: (() -> Unit)?) = composable(route) {
            MainScreen(
                onBack = onBack,
                onOpenQuality = { navController.navigate(Routes.quality(it.toEpochDay())) },
                onOpenEditHistory = { navController.navigate(Routes.EDIT_HISTORY) },
                onOpenPlace = { navController.navigate(Routes.place(it)) },
                onOpenSearch = { navController.navigate(Routes.SEARCH) },
                onOpenHere = openHere,
                onReplayFullscreenChanged = onReplayFullscreenChanged
            )
        }
        timeline(Screen.Timeline.route, onBack = null)
        timeline(Routes.DAY, onBack = back)
        composable(Routes.SEARCH) {
            SearchScreen(
                onBack = { navController.popBackStack() },
                onOpenPlace = { navController.navigate(Routes.place(it)) },
                onAsk = { navController.navigate(Routes.ask(it)) }
            )
        }
        composable(
            Routes.ASK,
            arguments = listOf(navArgument(AskViewModel.ARG_QUESTION) { type = NavType.StringType; defaultValue = "" })
        ) {
            AskScreen(
                onBack = back,
                onOpenDay = openDay,
                onOpenPlace = { navController.navigate(Routes.place(it)) }
            )
        }
        composable(
            Routes.PLACE,
            arguments = listOf(navArgument(PlaceDetailViewModel.ARG_PLACE_ID) { type = NavType.LongType })
        ) {
            PlaceDetailScreen(
                onBack = { navController.popBackStack() },
                onOpenDay = openDay,
                onOpenHere = openHere
            )
        }
        composable(
            Routes.HERE,
            arguments = listOf(
                navArgument(HereViewModel.ARG_LATITUDE) { type = NavType.StringType },
                navArgument(HereViewModel.ARG_LONGITUDE) { type = NavType.StringType }
            )
        ) {
            HereScreen(
                onBack = back,
                onOpenDay = openDay
            )
        }
        settingsSubScreen(navController, Routes.EDIT_HISTORY) { EditHistoryScreen(onBack = back) }
        settingsSubScreen(navController, Routes.PRIVACY) { PrivacyScreen(onBack = back) }
        composable(Routes.ONBOARDING) {
            OnboardingScreen(onFinish = { navController.popBackStack() })
        }
        settingsSubScreen(navController, Routes.BACKUP) { BackupScreen(onBack = back) }
        settingsSubScreen(navController, Routes.IMPORT) { ImportScreen(onBack = back) }
        settingsSubScreen(navController, Routes.DIAGNOSTICS) { DiagnosticsScreen(onBack = back) }
        settingsSubScreen(navController, Routes.QUALITY) {
            QualityScreen(onBack = back, onOpenDay = openDay, onOpenProblems = { day, days -> navController.navigate(Routes.recordProblems(day?.toEpochDay(), days)) })
        }
        settingsSubScreen(navController, Routes.RECORD_PROBLEMS) {
            QualityScreen(onBack = back, onOpenDay = openDay, problems = true, onOpenSettings = { navController.navigate(it.route) })
        }
        composable(Screen.Places.route) {
            PlacesScreen(
                onOpenPlace = { navController.navigate(Routes.place(it)) },
                onOpenSearch = { navController.navigate(Routes.SEARCH) },
                onOpenHere = openHere,
                onOpenDay = openDay
            )
        }
        composable(Routes.MOVIE) { com.harugon.trode.ui.movie.MovieScreen(onBack = back) }
        composable(Screen.Stats.route) {
            StatsScreen(
                onOpenMovie = { navController.navigate(Routes.MOVIE) },
                onOpenTrip = openDay,
                onOpenPlace = { navController.navigate(Routes.place(it)) },
                onOpenYearRecap = { year, source -> navController.navigate(Routes.yearRecap(year, source)) }
            )
        }
        composable(
            Routes.YEAR_RECAP,
            arguments = listOf(
                navArgument(YearRecapViewModel.ARG_YEAR) { type = NavType.IntType },
                navArgument(YearRecapViewModel.ARG_SOURCE) { defaultValue = RecordSource.TRODE.name }
            )
        ) {
            YearRecapScreen(
                onBack = { navController.popBackStack() },
                onOpenPlace = { navController.navigate(Routes.place(it)) }
            )
        }
        val navigate: (String) -> Unit = { navController.navigate(it) }
        settingsDestinations(navController) { home, category, section ->
            SettingsScreen(home, category, section, back, navigate, navController::selectSetting, paneMotion())
        }
        settingsSubScreen(navController, SettingsCategory.MAP_STYLE_ROUTE) { MapStyleScreen(onBack = back) }
        settingsSubScreen(navController, SettingsCategory.DELETE_ROUTE) { home ->
            // 設定に戻ってからもう一度開いても、削除の進行・結果を失わない（設定のトップと同じ ViewModel を使う）
            DeleteSettingsScreen(
                viewModel = if (home != null) hiltViewModel(home, key = "settingsMenu") else hiltViewModel(),
                onBack = back
            )
        }
        // エクスポート画面で「戻る」が押されたら、前の画面（設定 → バックアップとデータ）に戻る
        settingsSubScreen(navController, Routes.EXPORT) { ExportRoute(onBackClick = back) }
    }
}

/**
 * 設定のカテゴリから開く個別の画面と、開いている間に一覧で選んだままにするカテゴリ
 *
 * 記録の確認だけは、タイムラインからも開く。
 */
internal val settingsSubScreens: Map<String, SettingsCategory> = mapOf(
    SettingsCategory.MAP_STYLE_ROUTE to SettingsCategory.DISPLAY,
    SettingsCategory.DELETE_ROUTE to SettingsCategory.DATA,
    Routes.EXPORT to SettingsCategory.DATA,
    Routes.BACKUP to SettingsCategory.DATA,
    Routes.IMPORT to SettingsCategory.DATA,
    Routes.EDIT_HISTORY to SettingsCategory.DATA,
    Routes.PRIVACY to SettingsCategory.PRIVACY,
    Routes.QUALITY to SettingsCategory.QUALITY,
    Routes.RECORD_PROBLEMS to SettingsCategory.QUALITY,
    Routes.DIAGNOSTICS to SettingsCategory.ADVANCED
)

/** 設定のトップ・カテゴリ・個別の画面か */
internal fun isSettingsRoute(route: String?): Boolean =
    route == Screen.Settings.route || SettingsCategory.fromRoute(route) != null || route in settingsSubScreens

/** 開いている設定のトップ（設定から開いたのでなければ null） */
private fun NavHostController.settingsEntry(): NavBackStackEntry? = try {
    getBackStackEntry(Screen.Settings.route)
} catch (_: IllegalArgumentException) {
    null
}

/** 左右に並べた設定の、右の詳細だけに付ける動き */
@Composable
private fun AnimatedContentScope.paneMotion(): Modifier =
    Modifier.animateEnterExit(enter = AppNavTransitions.paneEnter, exit = AppNavTransitions.paneExit)

/** @param content 個別の画面（引数は開いている設定のトップ。設定から開いたのでなければ null） */
private fun NavGraphBuilder.settingsSubScreen(
    controller: NavHostController,
    route: String,
    content: @Composable (NavBackStackEntry?) -> Unit
) {
    composable(route) { entry ->
        val home = remember(entry) { controller.settingsEntry() }
        SettingsSubScreen(home, settingsSubScreens.getValue(route), controller::selectSetting, paneMotion()) { content(home) }
    }
}

/** 一覧から選んだカテゴリは入れ替え、個別の設定から開く画面には通常の戻る履歴を残す。 */
internal fun NavHostController.selectSetting(route: String) {
    navigate(route) {
        if (SettingsCategory.fromRoute(route) != null) popUpTo(Screen.Settings.route)
        launchSingleTop = true
    }
}

/**
 * 既存のカテゴリはルートを変えず、検索で直接開ける項目だけ別のルートを持つ。
 *
 * @param content 設定の画面（引数は開いている設定のトップ。タイムラインから開いた「記録の問題」などから、
 *   設定のトップを通らずにカテゴリを開いたときは null）
 */
internal fun NavGraphBuilder.settingsDestinations(
    controller: NavHostController,
    content: @Composable AnimatedContentScope.(NavBackStackEntry?, SettingsCategory?, SettingsSection?) -> Unit
) {
    composable(Screen.Settings.route) { home -> content(home, null, null) }
    fun register(route: String, category: SettingsCategory, section: SettingsSection?) {
        composable(route) { entry ->
            val home = remember(entry) { controller.settingsEntry() }
            content(home, category, section)
        }
    }
    SettingsCategory.entries.forEach { register(it.route, it, null) }
    SettingsSection.entries.forEach { register(it.route, it.category, it) }
}

/** 選んでいる項目の印を、道しるべのテープのピンク（primaryContainer）にする */
@Composable
private fun selectedInTape(colors: NavigationItemColors): NavigationItemColors = colors.copy(
    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
    selectedIndicatorColor = MaterialTheme.colorScheme.primaryContainer
)
