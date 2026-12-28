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
import androidx.compose.runtime.remember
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

/** 滞在の編集画面の種類 */
internal enum class VisitScreen {
    /** 滞在を編集（何を変えるかを選ぶ） */
    MENU,

    /** 滞在先を変更 */
    PLACE,

    /** 時刻を変更 */
    TIME,

    /** 滞在を結合 */
    JOIN,

    /** 滞在を分割 */
    SPLIT,

    /** 場所の名前・種別（同じ場所への訪問すべて） */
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
 */
@Composable
internal fun VisitEditor(
    dialog: TimelineDialog.EditVisit,
    onDialog: (TimelineDialog?) -> Unit,
    viewModel: MainViewModel,
    timelineItems: List<TimelineItem>,
    links: VisitEditorLinks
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
                val forward = if (targetState.screen == VisitScreen.MENU) -1 else 1
                (fadeIn(tween(AppMotion.ENTER_MS, easing = AppMotion.EaseOut)) +
                        slideInHorizontally(tween(AppMotion.ENTER_MS, easing = AppMotion.EaseOut)) { forward * it / AppMotion.SLIDE_FRACTION }) togetherWith
                        fadeOut(tween(AppMotion.EXIT_MS, easing = AppMotion.EaseOut))
            },
            label = "visitEditor"
        ) { shown ->
            val item = shown.item
            val items = remember(timelineItems) { timelineItems.sortedBy { it.startTime } }
            val preview = remember(item) { viewModel.visitPreview() }
            val open = { screen: VisitScreen -> leave(TimelineDialog.EditVisit(screen, item, nested = true)) }
            val close = { leave(if (shown.nested) TimelineDialog.EditVisit(VisitScreen.MENU, item) else null) }
            val reload = { leave(viewModel.reloadVisit(item)?.let { shown.copy(item = it) }) }
            when (shown.screen) {
                VisitScreen.MENU -> VisitMenuScreen(
                    item = item, neighbors = remember(item, timelineItems) { viewModel.neighborsOf(item) },
                    actions = VisitMenuActions(
                        assignPlace = { open(VisitScreen.PLACE) },
                        retime = { open(VisitScreen.TIME) },
                        join = { open(VisitScreen.JOIN) },
                        split = { open(VisitScreen.SPLIT) },
                        reset = { viewModel.resetVisit(item) },
                        note = { leave(null); links.note(item) },
                        photos = links.photos?.let { { leave(null); it(item) } },
                        restorePhotos = links.restorePhotos?.let { { leave(null); it(item) } },
                        editPlace = { open(VisitScreen.PLACE_DETAILS) },
                        history = { leave(null); links.history() }
                    ),
                    onClose = close, save = save, onReload = reload
                )

                VisitScreen.PLACE -> {
                    LaunchedEffect(item.startTime, item.placeId) { viewModel.loadPlaceChoices(item) }
                    val candidates by viewModel.placeChoices.collectAsStateWithLifecycle()
                    val facilities by viewModel.facilityChoices.collectAsStateWithLifecycle()
                    AssignPlaceScreen(
                        item = item, candidates = candidates, facilities = facilities, onClose = close,
                        onAnswer = { answer ->
                            when (answer) {
                                is PlaceAnswer.Known -> viewModel.assignPlace(item, answer.placeId)
                                is PlaceAnswer.Facility -> viewModel.assignFacility(item, answer.poi)
                                PlaceAnswer.New -> viewModel.assignPlace(item, null)
                                PlaceAnswer.Correct -> viewModel.confirmPlace(item)
                                PlaceAnswer.NotHere -> viewModel.markPlaceWrong(item)
                                PlaceAnswer.Hold -> viewModel.holdPlace(item)
                            }
                        },
                        // 自動で決めた場所だけは、「ここではない」とだけ答えられる（自分で選んだ場所は、選び直すか自動判定に戻す）
                        allowNotHere = item.placeId != null && !item.isPlaceChosen,
                        asking = remember(item) { viewModel.isPlaceAsked(item) },
                        save = save, onReload = reload, nested = shown.nested
                    )
                }

                VisitScreen.TIME -> RetimeVisitScreen(
                    item = item, items = items, allowed = remember(item) { viewModel.retimeRange() }, preview = preview, onClose = close,
                    onSave = { start, end -> viewModel.retimeVisit(item, start, end) }, save = save, onReload = reload, nested = shown.nested
                )

                VisitScreen.JOIN -> {
                    val (previous, next) = remember(item) { viewModel.joinableParts(item) }
                    JoinVisitsScreen(
                        item = item, previous = previous, next = next, onClose = close, onJoin = viewModel::joinVisits,
                        save = save, onReload = reload, nested = shown.nested
                    )
                }

                VisitScreen.SPLIT -> SplitVisitScreen(
                    item = item, items = items, preview = preview, onClose = close,
                    onSplit = { at, chooseSecond -> viewModel.splitVisit(item, at, chooseSecond) }, save = save, onReload = reload, nested = shown.nested
                )

                VisitScreen.PLACE_DETAILS -> {
                    val nearbyPoi by viewModel.nearbyPoi.collectAsStateWithLifecycle()
                    val openPlaces by viewModel.openPlaces.collectAsStateWithLifecycle()
                    val poiLookupEnabled by viewModel.poiLookupEnabled.collectAsStateWithLifecycle()
                    PlaceEditScreen(
                        item = item, nearbyPoi = nearbyPoi, searchOnOpen = poiLookupEnabled,
                        onSearchNearby = { query -> item.placeId?.let { viewModel.searchNearbyPoi(it, query) } },
                        onClose = close,
                        onSave = { name, category, external, autoPoiDismissed ->
                            viewModel.renamePlace(item, name, category, external, autoPoiDismissed)
                            track(FeatureUse(Feature.CORRECT_PLACE, UseResult.OK))
                        },
                        onAssignPlace = { leave(shown.copy(screen = VisitScreen.PLACE)) },
                        openPlaces = openPlaces.takeIf { viewModel.openPlacesAvailable && item.placeId != null },
                        onOpenOpenPlaces = { item.placeId?.let(viewModel::openOpenPlaces) },
                        onSearchOpenPlaces = { category -> item.placeId?.let { viewModel.searchOpenPlaces(it, category) } },
                        defaultNearbyQuery = remember(item.placeId) { viewModel.defaultNearbyPoiQuery() },
                        save = save, nested = shown.nested
                    )
                }
            }
        }
    }
}
