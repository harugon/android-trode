package com.harugon.trode.ui.screens

import com.harugon.trode.diagnostics.QualityKind
import com.harugon.trode.ui.theme.AppMotion
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.harugon.trode.service.WarningType
import android.annotation.SuppressLint
import android.location.Location
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.time.inZone
import kotlinx.coroutines.delay
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import com.harugon.trode.ui.components.AppPullToRefreshIndicator
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.harugon.trode.service.RecordingPermissions
import com.harugon.trode.ui.AdaptiveLayout
import com.harugon.trode.ui.DayReplay
import com.harugon.trode.ui.LocalWindowLayout
import com.harugon.trode.ui.WindowLayout
import com.harugon.trode.ui.MainViewModel
import com.harugon.trode.ui.TimelineDetail
import com.harugon.trode.ui.TimelineFocus
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.TimelineLoad
import com.harugon.trode.ui.components.MapCursor
import com.harugon.trode.ui.components.MapPaneScaffold
import com.harugon.trode.ui.components.MiniMapView
import com.harugon.trode.ui.components.ReplayMapSource
import com.harugon.trode.ui.replay.ReplayInsets
import com.harugon.trode.ui.replay.ReplayCinemaPlaces
import com.harugon.trode.ui.replay.ReplayCinemaPlacesFrame
import com.harugon.trode.ui.replay.ReplayNavigation
import com.harugon.trode.ui.replay.ReplaySmoothPath
import com.harugon.trode.ui.replay.ReplayViewMode
import com.harugon.trode.ui.screens.replay.ReplayMapContent
import androidx.activity.compose.LocalActivity
import com.harugon.trode.ui.components.RecordingWarningBanner
import com.harugon.trode.ui.components.ServiceRecoveryDialog
import com.harugon.trode.ui.theme.LocalActivityColors
import com.harugon.trode.timeline.MovementMode
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

@SuppressLint("MissingPermission")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel = hiltViewModel(),
    // ほかの画面から開いた日のときの、その画面へ戻る操作（タブのタイムラインなら null）
    onBack: (() -> Unit)? = null,
    onOpenPlace: (placeId: Long) -> Unit = {},
    onOpenSearch: () -> Unit = {},
    onOpenHere: (latitude: Double, longitude: Double) -> Unit = { _, _ -> },
    onOpenQuality: (java.time.LocalDate) -> Unit = {},
    onOpenEditHistory: () -> Unit = {},
    // リプレイの再生専用画面を出しているか（出している間は、下のナビゲーションを隠す）
    onReplayFullscreenChanged: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val timelineItems by viewModel.timelineItems.collectAsStateWithLifecycle()
    val filteredMapLocations by viewModel.filteredMapLocations.collectAsStateWithLifecycle()
    val shownDate by viewModel.shownDate.collectAsStateWithLifecycle()
    val timelineItemsDate by viewModel.timelineItemsDate.collectAsStateWithLifecycle()
    val isShowingToday by viewModel.isShowingToday.collectAsStateWithLifecycle()
    val isServiceEnabled by viewModel.isServiceEnabled.collectAsStateWithLifecycle()
    val locationWarning by viewModel.locationWarning.collectAsStateWithLifecycle()
    val recordingStatus by viewModel.recordingStatus.collectAsStateWithLifecycle()
    val daySummary by viewModel.daySummary.collectAsStateWithLifecycle()
    val qualityCounts by viewModel.qualityCounts.collectAsStateWithLifecycle()
    val itemChecks by viewModel.itemChecks.collectAsStateWithLifecycle()
    val showWifiNotice by viewModel.showWifiNotice.collectAsStateWithLifecycle()
    val qualityTime by viewModel.qualityTime.collectAsStateWithLifecycle()
    val dayNote by viewModel.dayNote.collectAsStateWithLifecycle()
    val looseNotes by viewModel.looseNotes.collectAsStateWithLifecycle()
    val detailPlaceNote by viewModel.detailPlaceNote.collectAsStateWithLifecycle()
    val detailPlaceCheck by viewModel.detailPlaceCheck.collectAsStateWithLifecycle()
    val detailPressure by viewModel.detailPressure.collectAsStateWithLifecycle()
    // 区間の詳細（開いていなければ Hidden。一覧の代わりに出し、地図はその区間に寄せる）
    val detailQuestion by viewModel.detailQuestion.collectAsStateWithLifecycle()
    val detail by viewModel.detail.collectAsStateWithLifecycle()
    // ほかの画面から開いた詳細のままなら、閉じるときは一覧を出さずに元の画面へ戻る
    val isEntryDetail by viewModel.isEntryDetail.collectAsStateWithLifecycle()
    val leave = onBack?.takeIf { isEntryDetail }
    val detailItem = (detail as? TimelineDetail.Shown)?.item

    // 地図用の色分け経路・滞在マーカー
    val activityColors = LocalActivityColors.current
    val mapRoutes = remember(timelineItems, activityColors) { buildMapRoutes(timelineItems, activityColors) }
    val mapMarkers = remember(timelineItems, activityColors) { buildMapMarkers(timelineItems, activityColors) }

    // 開いているダイアログ・シート（同時に開くのは1つだけ。中身は MainScreenDialogs）
    var dialog by rememberSaveable(stateSaver = TimelineDialog.visitSaver) { mutableStateOf<TimelineDialog?>(null) }

    // 一覧と詳細の編集アイコン（滞在は編集メニュー、移動は移動手段。手段が決まっていない移動も選んで直せる）
    val edit = { item: TimelineItem -> dialog = if (item.isVisit) TimelineDialog.EditVisit(VisitScreen.MENU, item) else TimelineDialog.EditTrip(item) }

    // 「記録の確認」の「修正する」から来たら、読めた滞在の確認まで続けて開く
    val opensReview by viewModel.opensReview.collectAsStateWithLifecycle()
    LaunchedEffect(opensReview, detailItem) {
        if (!opensReview || detailItem?.isVisit != true) return@LaunchedEffect
        viewModel.reviewOpened()
        dialog = TimelineDialog.EditVisit(VisitScreen.REVIEW, detailItem)
    }

    // 自動で決めた場所・路線の「合っている」「修正する」
    val verdicts = remember(viewModel) {
        VerdictActions(
            onPlaceCorrect = viewModel::markPlaceCorrect,
            onPlaceWrong = { dialog = TimelineDialog.EditVisit(VisitScreen.PLACE, it) },
            onStayWrong = { dialog = TimelineDialog.EditVisit(VisitScreen.REVIEW, it) },
            onPlaceRestore = viewModel::restorePlace,
            onRailCorrect = viewModel::markRailCorrect,
            onRailFix = { dialog = TimelineDialog.RailFix(it) },
            onRailReset = viewModel::resetRail,
            onQuestionCorrect = viewModel::markQuestionCorrect,
            onTripWrong = { dialog = TimelineDialog.EditTrip(it) },
            onVehicle = { item, kind -> viewModel.correctTripMode(item, TripModeChoice(MovementMode.VEHICLE, kind)) },
            onHold = viewModel::holdQuestion
        )
    }
    // 編集のお知らせ（「元に戻す」付き）
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(viewModel) {
        viewModel.notices.collect { notice ->
            val result = snackbarHostState.showSnackbar(
                message = notice.message,
                actionLabel = notice.actionLabel,
                withDismissAction = notice.editId == null,
                duration = SnackbarDuration.Long
            )
            if (result == SnackbarResult.ActionPerformed) notice.perform(viewModel::undo)
        }
    }

    // プル更新（読み直した結果が届くまで更新中を出す）
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val timelineLoad by viewModel.timelineLoad.collectAsStateWithLifecycle()
    val pullToRefreshState = rememberPullToRefreshState()

    // 画面が見えるようになったときと、見えている間は30秒ごとに更新（進行中の滞在の終了時刻を現在に追従させる）。
    // 画面が隠れている間は回さない（記録のたびに1日分を計算し直すので、見ていないときに電池を使わない）
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                viewModel.refreshData()
                delay(30_000L)
            }
        }
    }

    // 権限は記録の処理と同じ判定で見る（おおよその位置だけでも記録できる）。
    // 画面に戻るたび（端末の設定で変えて戻ったときを含む）と、許可を求めた結果で確かめ直す
    var permissionCheck by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { permissionCheck++ }
    val hasLocationPermission = remember(permissionCheck) { RecordingPermissions.hasLocation(context) }
    val hasActivityPermission = remember(permissionCheck) { RecordingPermissions.hasActivityRecognition(context) }
    val isApproximateLocation = remember(permissionCheck) { RecordingPermissions.isApproximateOnly(context) }

    // 地図とタイムラインの分け方（画面を回しても保つ）と、その前の段階（境界のタップと戻る操作で戻す先）
    var mapSplit by rememberSaveable { mutableStateOf(MapSplit.STANDARD) }
    var previousSplit by rememberSaveable { mutableStateOf<MapSplit?>(null) }
    // 詳細を開いている間は、地図にその区間（移動の経路・滞在の地点）だけを描いて寄せる。
    // 描くものがない区間（点が足りない移動など）はその日の全部を描く（地図の描き方を切り替えないため）
    val focusedRoutes = remember(detailItem, activityColors) {
        detailItem?.takeIf { it.kind == TimelineItem.Kind.TRIP }?.let { buildMapRoutes(listOf(it), activityColors) }.orEmpty()
    }
    val focusedMarkers = remember(detailItem, activityColors) {
        detailItem?.takeIf { it.isVisit }?.let { buildMapMarkers(listOf(it), activityColors) }.orEmpty()
    }
    val isMapFocused = focusedRoutes.isNotEmpty() || focusedMarkers.isNotEmpty()
    val shownRoutes = if (isMapFocused) focusedRoutes else mapRoutes
    val shownMarkers = if (isMapFocused) focusedMarkers else mapMarkers
    // 詳細を開いた・閉じた・日を変えたら、描くものの全体に寄せ直す
    val mapFitKey = Triple(shownDate, (detail as? TimelineDetail.Shown)?.focus, isMapFocused)
    // 移動の詳細のグラフで選んだ時刻（区間を開き直したら選び直す）と、その時刻にいた地点の地図の印。
    // 時刻はなぞるたびに変わるので、ここでは読まず、グラフと地図の中で読む（この画面全体を組み立て直さない）
    val tripCursor = remember(detail.focus) { TripCursor() }
    // 1日のリプレイ。再生している時刻は毎フレーム変わるので、ここでは読まず、操作バーと地図の中で読む。
    // 画面を回しても続けられるよう、状態は ViewModel が持つ
    val replayState = viewModel.replay
    // ナビでは、点の間を曲線でつないだ写しの上を進み、曲がり角でゆっくりにする（ほかの見せ方は記録のまま）。
    // 印・カメラ・経路はどれも、この DayReplay の区間から作る。時刻は実際の時刻で持つので、見せ方を変えても同じ瞬間から続く
    val replayNavigating = replayState.active && replayState.viewMode == ReplayViewMode.NAVIGATION
    val replayItems = remember(timelineItems, replayNavigating) { if (replayNavigating) ReplaySmoothPath.of(timelineItems) else timelineItems }
    val replay = remember(replayItems, replayState.speed) { DayReplay.of(replayItems, replayState.speed, paced = replayNavigating) }
    DayReplayTicker(replayState, replay)
    val mapCursor: () -> MapCursor? = remember(detailItem, tripCursor, activityColors, replay, replayState) {
        {
            if (replayState.active) {
                // シネマは鑑賞を優先し、乗り物のアイコンを出さず光る点だけにする（手段は再生の操作カードで分かる）
                val frame = replayState.frame(replay)
                buildReplayCursor(frame, activityColors)?.let { c ->
                    when (replayState.viewMode) {
                        ReplayViewMode.CINEMATIC -> c.copy(icon = null, bearing = null, heading = null)
                        // ナビの矢印は、カメラと同じ測り方の向きにする
                        ReplayViewMode.NAVIGATION ->
                            if (replay != null && frame != null) c.copy(heading = ReplayNavigation.arrowHeading(replay, frame)) else c
                        else -> c
                    }
                }
            }
            else buildMapCursor(detailItem, tripCursor.time, activityColors)
        }
    }
    // 再生している日と違う日を出した・再生するものがなくなった・区間の詳細を開いたら、リプレイをやめる
    // （画面を回しただけではやめない）
    LaunchedEffect(shownDate, replayState.active) {
        val date = replayState.sessionDate
        if (replayState.active && date != null && date != shownDate) replayState.stop()
    }
    LaunchedEffect(replay == null) { if (replay == null) replayState.stop() }
    LaunchedEffect(detail.focus) { if (detail.focus != null) replayState.stop() }
    // 日を変えた直後は、一覧と地図がまだ前の日の記録なので、新しい日の記録が届くまで再生を始めない
    val canStartReplay = replay != null && timelineItemsDate == shownDate
    fun startReplay() {
        if (!canStartReplay) return
        val r = replay ?: return
        if (detail != TimelineDetail.Hidden) viewModel.closeDetail()
        replayState.start(r, shownDate)
    }
    // リプレイしている間は、地図を全画面にして再生専用画面にする
    val replayFullscreen = replayState.active && replay != null
    val currentOnReplayFullscreenChanged by rememberUpdatedState(onReplayFullscreenChanged)
    LaunchedEffect(replayFullscreen) { currentOnReplayFullscreenChanged(replayFullscreen) }
    // ほかの画面へ移ったらリプレイをやめる（画面を回して作り直すときは続ける）
    val activity = LocalActivity.current
    DisposableEffect(replayState) {
        onDispose {
            if (activity?.isChangingConfigurations != true) replayState.stop()
            currentOnReplayFullscreenChanged(false)
        }
    }
    // 再生専用画面で地図が隠れる高さ（見出しと操作カード）。カメラは隠れていない部分に印を置く
    var replayTopInset by remember { mutableStateOf(0.dp) }
    var replayBottomInset by remember { mutableStateOf(0.dp) }
    val currentReplay by rememberUpdatedState(replay)
    // 今の時刻で分けた経路（これから進む先を明るく / 通った経路を描いていく）。経路は1日の記録が変わったときだけ作り直す
    val replayRoutes = remember(replay, activityColors) { replay?.let { ReplayRoutes(it.items, activityColors) } }
    val currentReplayRoutes by rememberUpdatedState(replayRoutes)
    // シネマで出す滞在地点（訪れた場所の小さな点と、今いる場所の名前）
    val replayPlaces = remember(replay) { replay?.let { ReplayCinemaPlaces(it.items) } }
    val currentReplayPlaces by rememberUpdatedState(replayPlaces)
    val replaySource = remember(replayState) {
        object : ReplayMapSource {
            override fun isActive(): Boolean = replayState.active && currentReplay != null
            override fun cameraInput() = replayState.cameraInput(currentReplay)
            override fun insets() = ReplayInsets(top = replayTopInset.value.toDouble(), bottom = replayBottomInset.value.toDouble())
            override fun onUserPan() = replayState.onUserPan()
            override fun onUserZoom() = replayState.onUserZoom()
            override fun routeProgress() = currentReplayRoutes?.at(replayState.time)
            override fun routeStyle() = replayState.routeStyle
            override fun cinemaPlaces(): ReplayCinemaPlacesFrame? {
                if (replayState.viewMode != ReplayViewMode.CINEMATIC) return null
                val time = replayState.time ?: return null
                return currentReplayPlaces?.at(time)
            }
        }
    }

    // 一覧のスクロール位置（詳細を開いている間も保ち、戻ったら同じ位置から）
    val listState = rememberLazyListState()
    // 詳細から戻った区間（一覧でその区間が見えるようにし、少しの間目立たせる）
    var returnedFrom by remember { mutableStateOf<TimelineFocus?>(null) }
    var highlightedKey by remember { mutableStateOf<String?>(null) }
    fun closeDetail() {
        returnedFrom = detail.focus
        viewModel.closeDetail()
    }
    // 戻る操作で詳細を閉じる（全画面の地図を閉じる方を先にするため、地図の戻る操作より先に登録する）
    BackHandler(enabled = detail != TimelineDetail.Hidden && leave == null) { closeDetail() }
    BackHandler(enabled = replayState.active) { replayState.stop() }
    val scope = rememberCoroutineScope()
    var showMoreMenu by remember { mutableStateOf(false) }
    var currentLocation by remember { mutableStateOf<Location?>(null) }

    // 現在地取得
    val fusedLocationClient = remember { LocationServices.getFusedLocationProviderClient(context) }

    // 初回および権限変更時に現在地を取得
    LaunchedEffect(hasLocationPermission) {
        if (hasLocationPermission) {
            fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                .addOnSuccessListener { location ->
                    currentLocation = location
                }
        }
    }

    // 権限の許可だけでは記録を開始しない。拒否後は設定画面から変更できるようにする。
    var permissionDenied by rememberSaveable { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissionCheck++
        permissionDenied = !RecordingPermissions.allGranted(context)
    }
    // おおよその位置から正確な位置に変えてもらう（記録はすでに動いているので、結果を確かめ直すだけ）
    val preciseLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionCheck++
    }

    MainScreenDialogs(
        dialog = dialog,
        onDialog = { dialog = it },
        viewModel = viewModel,
        timelineItems = timelineItems,
        onOpenEditHistory = onOpenEditHistory
    )

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { paddingValues ->
        // 地図プレビュー用のデータ（ViewModel側でフィルタ済み）
        val hasLocations = filteredMapLocations.isNotEmpty() || mapMarkers.isNotEmpty()
        val hasCurrentLocation = currentLocation != null

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val topPadding = paddingValues.calculateTopPadding()
            val showMap = hasLocations || hasCurrentLocation
            // 横向き・タブレットでは、地図とタイムラインを左右に並べる（境界のつまみは使わない）
            // 並べ方はレールの幅を引く前のウィンドウの幅で決める（レールを引いた残りで決めると、縦向きの 900dp の
            // タブレットが 840dp を切って上下に分かれる）。タイムラインの幅は、この画面の幅から決める
            val window = LocalWindowLayout.current ?: WindowLayout(maxWidth.value, maxHeight.value)
            val twoPane = window.useTwoPane
            // 横向きなど高さが足りないときは、1日のサマリーを1行にする（立てて置いているときは、折り目より下の高さで決める）
            val compactSummary = AdaptiveLayout.useCompactSummary(maxHeight.value - (window.tabletopFoldDp ?: 0f))
            // 地図がない日はリプレイの再生専用画面を出せない（記録の点がなくなったときなど）
            LaunchedEffect(showMap, replayFullscreen) { if (replayFullscreen && !showMap) replayState.stop() }

            // 1日のタイムライン（日付の切り替えと一覧）
            @Composable
            fun TimelineDayContent() {
                // 詳細から戻ったら、その区間が見えるようにして少しの間目立たせる（見つからなかったときは近い時刻の区間）
                LaunchedEffect(returnedFrom) {
                    val focus = returnedFrom ?: return@LaunchedEffect
                    try {
                        val items = snapshotFlow { timelineItems }.first()
                        val target = focus.matchIn(items) ?: focus.nearestIn(items) ?: return@LaunchedEffect
                        val index = items.indexOf(target)
                        // 一覧の先頭には警告・サマリーなどが入るので、その数を足した位置になる
                        val total = snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it >= items.size }
                        val position = total - items.size + index
                        if (listState.layoutInfo.visibleItemsInfo.none { it.index == position }) listState.scrollToItem(position)
                        highlightedKey = timelineKey(target)
                        delay(1_500L)
                    } finally {
                        highlightedKey = null
                        returnedFrom = null
                    }
                }
                // 品質チェックの途切れ・測位の問題は、詳細を開かず該当時刻に送る。
                LaunchedEffect(qualityTime) {
                    val time = qualityTime ?: return@LaunchedEffect
                    try {
                        withFrameNanos { }
                        val index = timelineItems.indexOfFirst { time in it.startTime..it.endTime }
                        if (index < 0) {
                            listState.scrollToItem(0)
                        } else {
                            val total = snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it >= timelineItems.size }
                            listState.scrollToItem(total - timelineItems.size + index)
                            highlightedKey = timelineKey(timelineItems[index])
                            delay(1_500L)
                        }
                    } finally {
                        highlightedKey = null
                        viewModel.finishQualityScroll()
                    }
                }
                // 日付セレクターバー
                ModernDateSelector(
                    selectedDate = shownDate,
                    isToday = isShowingToday,
                    onBack = onBack,
                    onPreviousDay = { viewModel.goToPreviousDay() },
                    onNextDay = { viewModel.goToNextDay() },
                    onOpenDatePicker = { dialog = TimelineDialog.PickDate },
                    onToday = { viewModel.goToToday() },
                    showMoreMenu = showMoreMenu,
                    onMoreMenuToggle = { showMoreMenu = !showMoreMenu },
                    onSearch = onOpenSearch,
                    // ふだんは地図の再生ボタンから始める。地図を隠している（タイムラインのみ）ときだけメニューに出す
                    onReplay = if (canStartReplay && !twoPane && mapSplit == MapSplit.TIMELINE_ONLY) {
                        {
                            showMoreMenu = false
                            startReplay()
                        }
                    } else null,
                    onDayNote = { viewModel.editDayNote() },
                    onReview = { onOpenQuality(shownDate) },
                    onEditHistory = onOpenEditHistory
                )

                // リプレイ中は、今の区間を一覧で目立たせ、見えていなければそこまで送る
                val replayKey by remember(replay) {
                    derivedStateOf { replayState.frame(replay)?.item?.let(::timelineKey) }
                }
                LaunchedEffect(replayKey) {
                    val key = replayKey ?: return@LaunchedEffect
                    val index = timelineItems.indexOfFirst { timelineKey(it) == key }
                    if (index < 0) return@LaunchedEffect
                    // 一覧の先頭には警告・サマリーなどが入るので、その数を足した位置になる
                    val position = listState.layoutInfo.totalItemsCount - timelineItems.size + index
                    if (position >= 0 && listState.layoutInfo.visibleItemsInfo.none { it.index == position }) {
                        listState.animateScrollToItem(position)
                    }
                }

                // 警告・権限の案内・1日のサマリーは一覧の先頭に置き、スクロールすると一覧と一緒に隠れる
                // 日を移ったら、一覧も上の日付と同じ向きに入れ替える
                val daySwitch = rememberDaySwitchMotion(shownDate, timelineItemsDate)
                TimelineList(
                    items = timelineItems,
                    switchingDay = daySwitch.switching,
                    modifier = Modifier.daySwitch(daySwitch),
                    onOpenDetail = viewModel::openDetail,
                    onPhotoClick = { photo -> dialog = TimelineDialog.ViewPhoto(photo, timelineItems.firstOrNull { photo in it.photos }) },
                    onNoteClick = viewModel::editItemNote,
                    onEdit = edit,
                    checks = itemChecks,
                    onCheck = { item, kind ->
                        dialog = when {
                            item.isVisit -> TimelineDialog.EditVisit(if (kind == QualityKind.VISIT) VisitScreen.REVIEW else VisitScreen.PLACE, item)
                            kind == QualityKind.RAIL -> item.rail?.let { TimelineDialog.RailFix(it) } ?: TimelineDialog.EditTrip(item)
                            else -> TimelineDialog.EditTrip(item)
                        }
                    },
                    locationIsCurrent = recordingStatus.status.locationIsCurrent,
                    state = listState,
                    highlightedKey = replayKey ?: highlightedKey
                ) {
                    // 位置取得警告バナー
                    locationWarning?.takeIf { isServiceEnabled }?.let { warning ->
                        item(key = "header:warning") {
                            RecordingWarningBanner(
                                warning = warning,
                                onRecoveryClick = { dialog = TimelineDialog.RecoverService },
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                        }
                    }

                    // パーミッション・サービス状態
                    if (!hasLocationPermission || !hasActivityPermission || !isServiceEnabled) {
                        item(key = "header:permission") {
                            PermissionCard(
                                hasLocationPermission = hasLocationPermission,
                                hasActivityPermission = hasActivityPermission,
                                isServiceRunning = isServiceEnabled,
                                onRequestPermission = {
                                    if (permissionDenied) {
                                        context.startActivity(Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.fromParts("package", context.packageName, null)
                                        ))
                                    } else {
                                        permissionLauncher.launch(RecordingPermissions.requestForMissing(context))
                                    }
                                },
                                openSettings = permissionDenied,
                                failure = locationWarning?.takeIf {
                                    !isServiceEnabled && it.type == WarningType.SERVICE_START_FAILED
                                }?.message,
                                onStartService = viewModel::startService
                            )
                        }
                    } else if (isApproximateLocation) {
                        item(key = "header:precise") {
                            PreciseLocationHint(onRequestPrecise = {
                                preciseLauncher.launch(
                                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                                )
                            })
                        }
                    }

                    // この日のメモ（一覧と日付がそろうまでは、前の日のメモを新しい日に出さない）
                    dayNote?.takeIf { timelineItemsDate == shownDate }?.let { note ->
                        item(key = "header:note") {
                            NoteCard(
                                title = "この日のメモ",
                                note = note,
                                onEdit = { viewModel.editDayNote() },
                                onAddTag = { viewModel.editDayNote(addTag = true) },
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                        }
                    }

                    if (showWifiNotice) {
                        item(key = "header:wifi") {
                            WifiNoticeCard(viewModel::dismissWifiNotice, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                        }
                    }

                    // 1日のサマリー。高さが足りないときは1行にする
                    item(key = "header:summary") {
                        DaySummaryCard(
                            summary = daySummary.takeIf { timelineItems.isNotEmpty() },
                            compact = compactSummary,
                            items = timelineItems
                        )
                    }

                    // 自動の判定のうち、確かめてほしいもの（記録の途切れは、一覧のその時刻に理由つきで出る）
                    val quality = qualityCounts?.takeIf { it.first == shownDate }?.second.orEmpty()
                    if (quality.isNotEmpty()) {
                        item(key = "header:quality") {
                            QualitySummaryRow(quality, onClick = { onOpenQuality(shownDate) })
                        }
                    }

                    if (looseNotes.isNotEmpty() && timelineItemsDate == shownDate) {
                        item(key = "header:looseNotes") {
                            LooseNotesCard(
                                looseNotes,
                                onOpen = { dialog = TimelineDialog.LooseNote(it) },
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                        }
                    }

                    // 読み込み中・読めなかった・記録なしを見分ける
                    if (timelineItems.isEmpty()) {
                        item(key = "header:state") {
                            Box(
                                modifier = Modifier
                                    .fillParentMaxWidth()
                                    .fillParentMaxHeight(0.6f)
                            ) {
                                when (timelineLoad) {
                                    TimelineLoad.LOADING -> TimelineLoading()
                                    TimelineLoad.FAILED -> TimelineLoadFailed(isRefreshing, viewModel::pullToRefresh)
                                    TimelineLoad.READY -> EmptyTimeline(isToday = isShowingToday, isRecording = isServiceEnabled)
                                }
                            }
                        }
                    }
                }
            }

            // タイムラインの中身（上下に分けるときも、左右に並べるときも同じ）。
            // 区間の詳細を開いている間は、一覧の代わりに詳細を出す（地図はそのまま共有する）
            @Composable
            fun TimelineColumnContent() {
                AnimatedContent(
                    targetState = detail,
                    // 詳細の中の変化（読み込み中 → 表示）では入れ替えない
                    contentKey = { it == TimelineDetail.Hidden },
                    transitionSpec = { timelineDetailTransform() },
                    label = "timelineDetail"
                ) { shown ->
                    if (shown == TimelineDetail.Hidden) {
                        Column(modifier = Modifier.fillMaxSize()) { TimelineDayContent() }
                    } else {
                        TimelineItemDetail(
                            detail = shown,
                            onBack = leave ?: { closeDetail() },
                            onShowDay = if (leave != null) { { closeDetail() } } else null,
                            // 移動手段が決まっていない移動も、ダイアログで手段を選んで直せる
                            onEdit = edit,
                            onRetry = viewModel::pullToRefresh,
                            onNamePlace = { dialog = TimelineDialog.EditVisit(VisitScreen.PLACE_DETAILS, it) },
                            onOpenPlace = onOpenPlace,
                            onPhotoClick = { photo -> dialog = TimelineDialog.ViewPhoto(photo, (shown as? TimelineDetail.Shown)?.item) },
                            locationIsCurrent = recordingStatus.status.locationIsCurrent,
                            tripCursor = tripCursor,
                            pressure = detailPressure,
                            onEditNote = viewModel::editItemNote,
                            placeNote = detailPlaceNote,
                            onEditPlaceNote = viewModel::editPlaceNote,
                            placeCheck = detailPlaceCheck,
                            question = detailQuestion,
                            verdicts = verdicts
                        )
                    }
                }
            }

            // 地図（左右に並べるときも、上下に分けるときも同じ）。「この日を再生」のボタンと、ステータスバーの塗りを重ねる
            @Composable
            fun DayMap(
                bottomInset: androidx.compose.ui.unit.Dp,
                showLabels: Boolean,
                modifier: Modifier,
                visible: Boolean,
                isFullscreen: Boolean,
                onFullscreenClick: (() -> Unit)?,
                overlays: @Composable BoxScope.() -> Unit
            ) {
                Box(modifier = modifier) {
                    MiniMapView(
                        locations = filteredMapLocations,
                        modifier = Modifier.fillMaxSize(),
                        showLoadButton = false,
                        defaultLatitude = currentLocation?.latitude,
                        defaultLongitude = currentLocation?.longitude,
                        routes = shownRoutes,
                        markers = shownMarkers,
                        // 再生専用画面では全画面ボタンを出さない（閉じるのは見出しの「×」）
                        onFullscreenClick = if (replayFullscreen) null else onFullscreenClick,
                        isFullscreen = isFullscreen,
                        // 「全体表示」ボタンは地図の上端（ステータスバーの下）に置く
                        topInset = topPadding,
                        // 再生専用画面では、ロゴと出典を操作カードの上に置く
                        bottomInset = if (replayFullscreen) replayBottomInset else bottomInset,
                        showLabels = replayFullscreen || showLabels,
                        // 滞在のマーカーをタップしたら、タイムラインで滞在をタップしたときと同じく詳細を開く（再生中は開かない）
                        onMarkerClick = if (replayFullscreen) null else { id -> timelineItems.firstOrNull { timelineKey(it) == id }?.let(viewModel::openDetail) },
                        // 長押しした地点に、いつ来たかを調べる
                        onLongPress = if (replayFullscreen) null else { point -> onOpenHere(point.latitude, point.longitude) },
                        visible = visible || replayFullscreen,
                        // 日を変えた・詳細を開いた閉じたら、描くものの全体に寄せ直す（同じ日の記録が増えても、動かした範囲は保つ）
                        fitKey = mapFitKey,
                        // 移動のグラフで選んだ時刻・リプレイで再生している時刻にいた地点
                        cursor = mapCursor,
                        replay = replaySource
                    )
                    // 「この日を再生」（全画面の地図では、上の詳細を閉じる印と重ならないよう、詳細を開いていないときだけ）
                    if (canStartReplay && !replayState.active && detailItem == null) {
                        DayReplayMapButton(
                            onClick = ::startReplay,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(top = topPadding)
                        )
                    }
                    if (replayFullscreen && replay != null) {
                        StatusBarScrim(height = topPadding, modifier = Modifier.align(Alignment.TopCenter))
                        ReplayMapContent(
                            state = replayState,
                            replay = replay,
                            date = replayState.sessionDate ?: shownDate,
                            topPadding = topPadding,
                            bottomPadding = paddingValues.calculateBottomPadding(),
                            onClose = replayState::stop,
                            onSelectMode = viewModel::selectReplayViewMode,
                            onAutoZoomChange = viewModel::setReplayAutoZoom,
                            onSpeedChange = viewModel::setReplaySpeed,
                            onRouteStyleChange = viewModel::setReplayRouteStyle,
                            onInsetsChanged = { top, bottom ->
                                replayTopInset = top
                                replayBottomInset = bottom
                            }
                        )
                    } else {
                        overlays()
                        StatusBarScrim(height = topPadding, modifier = Modifier.align(Alignment.TopCenter))
                    }
                }
            }

            if (twoPane) {
                // 地図はステータスバーの裏まで伸ばす（上端の塗りは地図の側で重ねる）。
                // 地図がない日（記録も現在地もない）は、タイムラインだけを全幅に出す
                MapPaneScaffold(
                    showMap = showMap,
                    // 再生専用画面では、地図だけを全幅に出す（地図は作り直さない）
                    showPane = !(replayFullscreen && showMap),
                    map = { mapModifier ->
                        DayMap(
                            bottomInset = paddingValues.calculateBottomPadding(),
                            showLabels = true,
                            modifier = mapModifier,
                            visible = true,
                            isFullscreen = false,
                            onFullscreenClick = null,
                            overlays = {}
                        )
                    },
                    pane = { timelineModifier ->
                        PullToRefreshBox(
                            isRefreshing = isRefreshing,
                            onRefresh = viewModel::pullToRefresh,
                            state = pullToRefreshState,
                            indicator = {
                                AppPullToRefreshIndicator(
                                    state = pullToRefreshState,
                                    isRefreshing = isRefreshing,
                                    modifier = Modifier.align(Alignment.TopCenter)
                                )
                            },
                            modifier = timelineModifier
                        ) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                TimelineColumnContent()
                            }
                        }
                    }
                )
                return@BoxWithConstraints
            }

            // 地図とタイムラインの境界（ドラッグで4段階に切り替える。地図は作り直さず高さだけ変える）
            val availableDp = (maxHeight - topPadding - paddingValues.calculateBottomPadding()).value
            // 半分に折って立てているときの「標準」は、折り目の上に地図、下にタイムラインが収まる高さにする
            val standardDp = window.tabletopFoldDp?.let { it - topPadding.value + MapSplitLayout.OVERLAP_DP }
                ?: MapSplitLayout.standardDp(availableDp, wide = window.useNavigationRail)
            val splitState = rememberMapSplitState(mapSplit, availableDp, standardDp) { settled ->
                if (settled != mapSplit) {
                    previousSplit = mapSplit
                    mapSplit = settled
                }
            }
            fun moveSplit(target: MapSplit) {
                scope.launch { splitState.animateTo(target) }
            }
            // 全画面を閉じるときは、全画面にする前の段階へ戻す
            fun closeFullMap() = moveSplit(previousSplit?.takeIf { it != MapSplit.MAP_FULL } ?: MapSplit.STANDARD)
            // 再生専用画面では、戻る操作でリプレイを閉じる（地図の全画面は閉じない）
            BackHandler(enabled = showMap && mapSplit == MapSplit.MAP_FULL && !replayFullscreen) { closeFullMap() }
            // 地図を隠しきったら描画を止める（高さが0になったときだけ組み立て直す）
            val mapHidden by remember { derivedStateOf { splitState.heightDp < 0.5f } }

            // 地図はステータスバーの裏まで伸ばす
            if (showMap) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .layoutHeightClipped(MIN_MAP_RENDER_HEIGHT) {
                            // 再生専用画面では画面の全部を地図にする（分け方の段階は変えず、閉じたら元に戻る）
                            if (replayFullscreen) maxHeight else MapSplitLayout.mapFrameDp(splitState.heightDp, topPadding.value).dp
                        }
                        .align(Alignment.TopCenter)
                ) {
                    DayMap(
                        // 地図の下端はタイムラインが重なって隠れるので、ロゴ・出典・全画面ボタンはそのすぐ上に置く
                        // （Mapbox のロゴと出典は地図が見えている間は隠せないため、見えている下端に付いて動かす。
                        // グラデーションの高さぶん上げると、見えている下端から浮いて中途半端な位置になる）
                        bottomInset = MapSplitLayout.OVERLAP_DP.dp,
                        showLabels = mapSplit.showsLabels,
                        modifier = Modifier.fillMaxSize(),
                        visible = !mapHidden,
                        isFullscreen = mapSplit == MapSplit.MAP_FULL,
                        onFullscreenClick = {
                            if (mapSplit == MapSplit.MAP_FULL) closeFullMap() else moveSplit(MapSplit.MAP_FULL)
                        }
                    ) {
                        // 全画面の地図では詳細が隠れるので、何を描いているかを示す（「×」で詳細を閉じる）
                        detailItem?.takeIf { isMapFocused && mapSplit == MapSplit.MAP_FULL }?.let { item ->
                            FocusedItemChip(
                                item = item,
                                onClear = { closeDetail() },
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(top = topPadding, start = 8.dp)
                            )
                        }
                    }
                }
            }

            // 再生専用画面では、タイムラインを出さない（地図だけにする）
            if (replayFullscreen && showMap) return@BoxWithConstraints

            // メインコンテンツ（プルリフレッシュ対応）
            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = viewModel::pullToRefresh,
                state = pullToRefreshState,
                indicator = {
                    AppPullToRefreshIndicator(
                        state = pullToRefreshState,
                        isRefreshing = isRefreshing,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                },
                modifier = Modifier
                    .fillMaxSize()
                    .layoutTopInset {
                        if (showMap) MapSplitLayout.timelineTopDp(splitState.heightDp, topPadding.value).dp else topPadding
                    }
            ) {
                // 地図があるときは、タイムラインを上の角の丸いシートにして地図の下端に重ねる
                // （分割の段階とドラッグはこれまでどおり。影で地図との境目を見せる）
                val sheetShape = MaterialTheme.shapes.extraLarge.copy(
                    bottomStart = CornerSize(0.dp),
                    bottomEnd = CornerSize(0.dp)
                )
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (showMap) {
                                Modifier
                                    .shadow(elevation = SHEET_ELEVATION, shape = sheetShape)
                                    .background(MaterialTheme.colorScheme.background, sheetShape)
                            } else Modifier
                        )
                        // 下のバーがないとき（ほかの画面から開いた日）も、シートは画面の下端まで伸ばす
                        .padding(bottom = paddingValues.calculateBottomPadding())
                ) {
                    // 地図とタイムラインの境界のつまみ（シートの上端に置く）
                    if (showMap) {
                        MapSplitHandle(state = splitState, current = mapSplit, tapTarget = mapSplit.toggled(previousSplit))
                    }
                    TimelineColumnContent()
                }
            }
        }
    }
}

/**
 * ステータスバーの文字が地図に埋もれないよう、地図の上端を少し塗る
 *
 * 色は背景（surface）の半透明で、ライト・ダーク・壁紙の色に合わせて変わる（UI の基準の例外「地図に重ねるもの」）
 */
@Composable
internal fun StatusBarScrim(height: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(
                Brush.verticalGradient(listOf(MaterialTheme.colorScheme.background.copy(alpha = 0.7f), Color.Transparent))
            )
    )
}

/**
 * 全画面の地図に、詳細を開いている区間だけを描いているときの印（「×」で詳細を閉じ、その日の全部に戻す）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FocusedItemChip(item: TimelineItem, onClear: () -> Unit, modifier: Modifier = Modifier) {
    val time = java.text.SimpleDateFormat("H:mm", java.util.Locale.JAPANESE).inZone(LocalAppClock.current.zone())
    InputChip(
        selected = true,
        onClick = onClear,
        label = {
            Text(
                "${detailTitle(item)} ${time.format(java.util.Date(item.startTime))}〜${time.format(java.util.Date(item.endTime))} を表示中",
                maxLines = 1
            )
        },
        trailingIcon = { Icon(Icons.Default.Close, contentDescription = "詳細を閉じて全部を表示", modifier = Modifier.size(18.dp)) },
        modifier = modifier.padding(8.dp)
    )
}

/** 地図に重ねたタイムラインのシートの影 */
private val SHEET_ELEVATION = 6.dp

/** 地図をほとんど隠しても描く最小の高さ（描画面を大きさ0にしない） */
private val MIN_MAP_RENDER_HEIGHT = 48.dp

/**
 * 一覧と区間の詳細の入れ替え
 *
 * 詳細は一覧の奥の画面なので、開くときは右から、戻るときは左から少しだけ滑らせる（画面の行き来と同じ動き）。
 * 地図は同時に区間へ寄り始める（地図が先に動き、文字は短い時間で入れ替わる）
 */
internal fun AnimatedContentTransitionScope<TimelineDetail>.timelineDetailTransform(): ContentTransform {
    val shift = if (targetState != TimelineDetail.Hidden) 1 else -1
    return (fadeIn(tween(AppMotion.ENTER_MS, easing = AppMotion.EaseOut)) +
        slideInHorizontally(tween(AppMotion.ENTER_MS, easing = AppMotion.EaseOut)) { shift * it / AppMotion.SLIDE_FRACTION }) togetherWith
        fadeOut(tween(AppMotion.EXIT_MS, easing = AppMotion.EaseOut))
}
