package com.harugon.trode.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.analytics.AnalyticsEvent.Feature
import com.harugon.trode.analytics.AnalyticsEvent.FeatureUse
import com.harugon.trode.analytics.AnalyticsEvent.UseResult
import com.harugon.trode.analytics.LocalAnalytics
import com.harugon.trode.ui.MainViewModel
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.VisitSave
import com.harugon.trode.ui.theme.AppMotion
import com.harugon.trode.ui.visitKey
import kotlinx.coroutines.delay

/** 滞在の確認で、質問を調べ終えるのを待つ長さの上限（その日を読めなくなったときも、直し方は選べるように） */
private const val REVIEW_WAIT_MS = 10_000L

/** 滞在の編集画面の種類 */
internal enum class VisitScreen {
    /** 滞在を編集（何を変えるかを選ぶ） */
    MENU,

    /** 滞在の確認（ここに滞在していたか。違うところに合う編集画面へ進む） */
    REVIEW,

    /** ここはどこ？（場所を選び直す・新しく登録する。呼び方を変える画面へも進む） */
    PLACE,

    /** 時刻を変更 */
    TIME,

    /** 滞在を結合 */
    JOIN,

    /** 滞在を分割 */
    SPLIT,

    /** 移動の一部にする（滞在をやめて、前後の移動に含める） */
    TRIP,

    /** 呼び方・種別を変える（同じ場所なら、いつ来たときも同じ呼び方になる） */
    PLACE_DETAILS
}

/** 編集メニューから、タイムラインの画面が受け持つ操作 */
internal class VisitEditorLinks(
    val history: () -> Unit,
    val note: (TimelineItem) -> Unit,
    val photos: ((TimelineItem) -> Unit)?,
    val restorePhotos: ((TimelineItem) -> Unit)?
)

/**
 * 滞在の編集画面（[TimelineDialog.EditVisit]）を全画面で出す
 *
 * 編集メニューと、そこから開く画面を1つのウィンドウの中で入れ替える。保存できたら閉じ、「元に戻す」はタイムラインのお知らせで出す。
 *
 * @param timelineItems 表示中の日の区間
 * @param placeMap 「ここはどこ？」で候補の上に出す地図（null なら出さない）
 */
@Composable
internal fun VisitEditor(
    dialog: TimelineDialog.EditVisit,
    onDialog: (TimelineDialog?) -> Unit,
    viewModel: MainViewModel,
    timelineItems: List<TimelineItem>,
    links: VisitEditorLinks,
    placeMap: PlaceMap? = CandidateMap
) {
    val save by viewModel.visitSave.collectAsStateWithLifecycle()
    val track = LocalAnalytics.current
    fun leave(next: TimelineDialog?) {
        viewModel.clearNearbyPoi()
        viewModel.leaveVisitEdit(finished = next == null)
        onDialog(next)
    }
    LaunchedEffect(save) {
        val saved = save as? VisitSave.Saved ?: return@LaunchedEffect
        // 分割の続き: 一覧に後半の滞在が出るのを待って、滞在先を選ぶ画面へ移る
        val next = saved.next?.let { viewModel.awaitVisitAt(it) }
        leave(next?.let { TimelineDialog.EditVisit(VisitScreen.PLACE, it) })
    }
    EditorDialog(onDismiss = { if (save == VisitSave.Idle) leave(null) }) {
        AnimatedContent(
            targetState = dialog,
            contentKey = { it.screen to it.item.visitKey },
            transitionSpec = {
                val forward = if (initialState.from == targetState.screen) -1 else 1
                (fadeIn(tween(AppMotion.ENTER_MS, easing = AppMotion.EaseOut)) +
                        slideInHorizontally(tween(AppMotion.ENTER_MS, easing = AppMotion.EaseOut)) { forward * it / AppMotion.SLIDE_FRACTION }) togetherWith
                        fadeOut(tween(AppMotion.EXIT_MS, easing = AppMotion.EaseOut))
            },
            label = "visitEditor"
        ) { shown ->
            val item = shown.item
            // 開いたときの一覧（変更前として見せるものと、保存するときに変わっていないか確かめるものを同じにする）
            // 読み直すと、直す滞在が同じでも前後の区間が変わっていることがあるので、読み直した回数でも作り直す
            var reloaded by remember(shown) { mutableIntStateOf(0) }
            val items = remember(shown, reloaded) { timelineItems.sortedBy { it.startTime } }
            val preview = remember(item, reloaded) { viewModel.visitPreview() }
            val open = { screen: VisitScreen -> leave(TimelineDialog.EditVisit(screen, item, from = shown.screen, via = shown.from)) }
            val close = { leave(shown.from?.let { TimelineDialog.EditVisit(it, item, from = shown.via) }) }
            val nested = shown.from != null
            val reload = {
                reloaded++
                leave(viewModel.reloadVisit(item)?.let { shown.copy(item = it) })
            }
            when (shown.screen) {
                VisitScreen.MENU -> VisitMenuScreen(
                    item = item, neighbors = remember(item, timelineItems) { viewModel.neighborsOf(item) },
                    actions = VisitMenuActions(
                        assignPlace = { open(VisitScreen.PLACE) },
                        retime = { open(VisitScreen.TIME) },
                        join = { open(VisitScreen.JOIN) },
                        split = { open(VisitScreen.SPLIT) },
                        makeTrip = { open(VisitScreen.TRIP) },
                        reset = { viewModel.resetVisit(item) },
                        note = { leave(null); links.note(item) },
                        photos = links.photos?.let { { leave(null); it(item) } },
                        restorePhotos = links.restorePhotos?.let { { leave(null); it(item) } },
                        history = { leave(null); links.history() }
                    ),
                    onClose = close, save = save, onReload = reload
                )

                VisitScreen.REVIEW -> {
                    // 記録の確認から来た直後は、まだ調べ終えていないことがある。選ぶ項目が途中で動くと押し間違えるので、調べ終えたとき
                    // （長くかかれば、質問なしで直し方だけ）にまとめて出し、答えて閉じるまで変えない
                    val found by viewModel.openIssues.collectAsStateWithLifecycle()
                    var settled by remember(item) { mutableStateOf(found != null) }
                    LaunchedEffect(item, found != null) {
                        if (found == null) delay(REVIEW_WAIT_MS)
                        settled = true
                    }
                    val issue = remember(item, settled) { viewModel.openPlaceIssue(item) }
                    VisitReviewScreen(
                        item = item, neighbors = remember(item, timelineItems) { viewModel.neighborsOf(item) }, issue = issue, loading = !settled,
                        actions = VisitReviewActions(
                            correct = { viewModel.confirmPlace(item) },
                            assignPlace = { open(VisitScreen.PLACE) },
                            retime = { open(VisitScreen.TIME) },
                            split = { open(VisitScreen.SPLIT) },
                            join = { open(VisitScreen.JOIN) },
                            makeTrip = { open(VisitScreen.TRIP) },
                            hold = { viewModel.holdPlace(item) }
                        ),
                        onClose = close, save = save, onReload = reload
                    )
                }

                VisitScreen.PLACE -> {
                    LaunchedEffect(item.startTime, item.placeId) { viewModel.loadPlaceChoices(item) }
                    val candidates by viewModel.placeChoices.collectAsStateWithLifecycle()
                    val facilities by viewModel.facilityChoices.collectAsStateWithLifecycle()
                    val otherVisits by produceState<Int?>(null, item) { value = viewModel.otherVisits(item) }
                    AssignPlaceScreen(
                        item = item, candidates = candidates, facilities = facilities, onClose = close, otherVisits = otherVisits,
                        onRename = if (item.placeId == null) null else {
                            { open(VisitScreen.PLACE_DETAILS) }
                        },
                        onAnswer = { answer, everyVisit ->
                            when (answer) {
                                is PlaceAnswer.Known -> viewModel.assignPlace(item, answer.placeId, everyVisit)
                                is PlaceAnswer.Facility -> viewModel.assignFacility(item, answer.poi, everyVisit)
                                is PlaceAnswer.New -> viewModel.assignNewPlace(item, answer.place, everyVisit)
                                PlaceAnswer.Correct -> viewModel.confirmPlace(item)
                                PlaceAnswer.NotHere -> viewModel.markPlaceWrong(item)
                                PlaceAnswer.Hold -> viewModel.holdPlace(item)
                            }
                        },
                        // 自動で決めた場所だけは、「ここではない」とだけ答えられる（自分で選んだ場所は、選び直すか自動判定に戻す）
                        allowNotHere = item.placeId != null && !item.isPlaceChosen,
                        asking = remember(item) { viewModel.isPlaceAsked(item) },
                        save = save, onReload = reload, nested = nested, map = placeMap
                    )
                }

                VisitScreen.TIME -> RetimeVisitScreen(
                    item = item, items = items, allowed = remember(item, reloaded) { viewModel.retimeRange() }, preview = preview, onClose = close,
                    onSave = { start, end -> viewModel.retimeVisit(item, start, end, items) }, save = save, onReload = reload, nested = nested
                )

                VisitScreen.JOIN -> {
                    val (previous, next) = remember(item, reloaded) { viewModel.joinableParts(item) }
                    JoinVisitsScreen(
                        item = item, previous = previous, next = next, onClose = close, onJoin = viewModel::joinVisits,
                        save = save, onReload = reload, nested = nested
                    )
                }

                VisitScreen.SPLIT -> SplitVisitScreen(
                    item = item, items = items, preview = preview, onClose = close,
                    onSplit = { at, chooseSecond -> viewModel.splitVisit(item, at, chooseSecond) }, save = save, onReload = reload, nested = nested,
                    movedOn = shown.from == VisitScreen.REVIEW
                )

                VisitScreen.TRIP -> VisitToTripScreen(
                    item = item, items = items, preview = preview, onClose = close,
                    onSave = { viewModel.visitToTrip(item, items) }, save = save, onReload = reload, nested = nested
                )

                VisitScreen.PLACE_DETAILS -> {
                    val nearbyPoi by viewModel.nearbyPoi.collectAsStateWithLifecycle()
                    val openPlaces by viewModel.openPlaces.collectAsStateWithLifecycle()
                    val poiLookupEnabled by viewModel.poiLookupEnabled.collectAsStateWithLifecycle()
                    // 場所のある国を調べ終えるまでは、初期値の検索先にしておく
                    val nearbyQuery by produceState(viewModel.initialNearbyPoiQuery, item.placeId) { value = viewModel.defaultNearbyPoiQuery(item.placeId) }
                    val otherVisits by produceState<Int?>(null, item) { value = viewModel.otherVisits(item) }
                    var openPlacesAllowed by remember { mutableStateOf(viewModel.openPlacesAllowed) }
                    PlaceEditScreen(
                        item = item, nearbyPoi = nearbyPoi, searchOnOpen = poiLookupEnabled,
                        onSearchNearby = { query -> item.placeId?.let { viewModel.searchNearbyPoi(it, query) } },
                        onClose = close,
                        onSave = { name, category, external, autoPoiDismissed ->
                            viewModel.renamePlace(item, name, category, external, autoPoiDismissed)
                            track(FeatureUse(Feature.CORRECT_PLACE, UseResult.OK))
                        },
                        otherVisits = otherVisits,
                        onOnlyThisTime = { viewModel.assignNewPlace(item, it, everyVisit = false) },
                        // 「ここはどこ？」から来たなら、戻れば選べる
                        onChoosePlace = if (shown.from == VisitScreen.PLACE) null else {
                            { leave(shown.copy(screen = VisitScreen.PLACE)) }
                        },
                        openPlaces = openPlaces.takeIf { viewModel.openPlacesAvailable && item.placeId != null },
                        onOpenOpenPlaces = { item.placeId?.let(viewModel::openOpenPlaces) },
                        onSearchOpenPlaces = { category -> item.placeId?.let { viewModel.searchOpenPlaces(it, category) } },
                        defaultNearbyQuery = nearbyQuery,
                        save = save, nested = nested,
                        onAllowNearby = { query -> item.placeId?.let { viewModel.allowNearbyPoi(it, query) } },
                        onDeclineNearby = viewModel::declineNearbyPoi,
                        openPlacesAllowed = openPlacesAllowed,
                        onAllowOpenPlaces = {
                            viewModel.allowOpenPlaces()
                            openPlacesAllowed = true
                        }
                    )
                }
            }
        }
    }
}
