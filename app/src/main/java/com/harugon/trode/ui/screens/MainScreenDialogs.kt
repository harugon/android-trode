package com.harugon.trode.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import com.harugon.trode.analytics.AnalyticsEvent.Feature
import com.harugon.trode.analytics.AnalyticsEvent.FeatureUse
import com.harugon.trode.analytics.AnalyticsEvent.Method
import com.harugon.trode.analytics.AnalyticsEvent.UseResult
import com.harugon.trode.analytics.LocalAnalytics
import com.harugon.trode.ui.visitKey
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.photos.LinkedPhoto
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.NoteTags
import com.harugon.trode.timeline.RailCheck
import com.harugon.trode.ui.MainViewModel
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.components.ServiceRecoveryDialog

/**
 * タイムラインの画面で開いているダイアログ・シート（同時に開くのは1つだけ。開いていなければ null）
 *
 * 種類ごとに状態を分けず、1つの状態で持つ。別のダイアログへ移るときは次の値を入れるだけでよい
 * （前のダイアログは自然に閉じ、2つが重なって開くこともない）。
 */
internal sealed interface TimelineDialog {
    /** 日付を選ぶ（開くたびに表示中の日で作り直す） */
    data object PickDate : TimelineDialog


    /** 記録が止まったときの復旧 */
    data object RecoverService : TimelineDialog

    /** 場所の名前・種別の編集 */
    data class EditPlace(val item: TimelineItem) : TimelineDialog
    data class RestorePlace(val key: String) : TimelineDialog

    companion object {
        val placeSaver = Saver<TimelineDialog?, String>(
            save = { dialog ->
                when (dialog) {
                    is EditPlace -> dialog.item.visitKey
                    is RestorePlace -> dialog.key
                    else -> null
                }
            },
            restore = { RestorePlace(it) }
        )
    }

    /** 移動手段の修正 */
    data class EditTrip(val item: TimelineItem) : TimelineDialog

    /** 滞在の操作（シート） */
    data class VisitActions(val item: TimelineItem) : TimelineDialog

    /** 滞在の時刻を直す */
    data class RetimeVisit(val item: TimelineItem) : TimelineDialog

    /** 滞在をここで分ける */
    data class SplitVisit(val item: TimelineItem) : TimelineDialog

    /** 滞在の場所を選び直す（自動で決めた滞在先の「正しくない」からも、同じものを開く） */
    data class AssignPlace(val item: TimelineItem) : TimelineDialog

    /** 自動で決めた路線が正しくないとき・決めきれないとき、乗った路線を選ぶ */
    data class RailFix(val check: RailCheck) : TimelineDialog

    /** 2つの滞在をつなげる前の確認（[first] が古い方。押すとすぐ直すので、結果を先に見せる） */
    data class JoinVisits(val first: TimelineItem, val second: TimelineItem) : TimelineDialog

    /** 自動判定に戻す前の確認 */
    data class ResetVisit(val item: TimelineItem) : TimelineDialog

    /** 付け先がなくなったメモを付け直す */
    data class LooseNote(val note: NoteEntity) : TimelineDialog

    /** 写真を大きく見る */
    data class ViewPhoto(val photo: LinkedPhoto) : TimelineDialog
}

/**
 * [dialog] のダイアログ・シートを出す
 *
 * ダイアログだけで使う状態（近くの施設・場所の候補・写真の設定など）は、ここで ViewModel から読む
 * （画面の本体で読むと、ダイアログを開いていないときも画面全体の組み立て直しのきっかけになる）。
 *
 * @param onDialog 開くダイアログを変える（閉じるときは null）
 * @param timelineItems 表示中の日の区間（滞在の前後を探すのに使う）
 * @param onOpenPlace 場所の詳細（訪問履歴）を開く
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MainScreenDialogs(
    dialog: TimelineDialog?,
    onDialog: (TimelineDialog?) -> Unit,
    viewModel: MainViewModel,
    timelineItems: List<TimelineItem>,
    onOpenPlace: (placeId: Long) -> Unit
) {
    val close = { onDialog(null) }
    val track = LocalAnalytics.current

    // 写真を追加する滞在（写真の選択から戻るまで覚えておく。選択の画面はダイアログではないので別に持つ）
    var attachingTo by rememberSaveable { mutableStateOf<String?>(null) }
    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        viewModel.attachPickedPhotos(attachingTo, uris)
        attachingTo = null
    }

    // メモを書くシート（書きかけの文は ViewModel が持つので、開いているダイアログとは別に出す）
    val noteDraft = viewModel.noteEditor.draft
    if (noteDraft != null) {
        val notes by viewModel.allNotes.collectAsStateWithLifecycle()
        NoteSheet(
            editor = viewModel.noteEditor,
            suggestions = remember(notes, noteDraft.tags) { NoteTags.suggest(notes, noteDraft.tags) },
            onSave = viewModel::saveNote,
            onDelete = viewModel::deleteNote
        )
    }

    when (dialog) {
        null -> Unit

        TimelineDialog.PickDate -> {
            val shownDate by viewModel.shownDate.collectAsStateWithLifecycle()
            val today by viewModel.todayDate.collectAsStateWithLifecycle()
            val firstRecordedDate by viewModel.firstRecordedDate.collectAsStateWithLifecycle()
            DayCalendarDialog(
                selectedDate = shownDate,
                today = today,
                firstRecordedDate = firstRecordedDate,
                observeRecords = viewModel::observeDayRecords,
                onSelect = viewModel::selectDay,
                onDismiss = close
            )
        }

        TimelineDialog.RecoverService -> {
            val locationWarning by viewModel.locationWarning.collectAsStateWithLifecycle()
            ServiceRecoveryDialog(
                warning = locationWarning,
                onRecover = {
                    viewModel.tryRecoverService()
                    close()
                },
                onLater = {
                    viewModel.clearWarning()
                    close()
                },
                onDismiss = close
            )
        }

        is TimelineDialog.RestorePlace -> LaunchedEffect(dialog.key) {
            onDialog(viewModel.resolveVisit(dialog.key)?.let { TimelineDialog.EditPlace(it) })
        }

        is TimelineDialog.EditPlace -> {
            val item = dialog.item
            val nearbyPoi by viewModel.nearbyPoi.collectAsStateWithLifecycle()
            val openPlaces by viewModel.openPlaces.collectAsStateWithLifecycle()
            val poiLookupEnabled by viewModel.poiLookupEnabled.collectAsStateWithLifecycle()
            PlaceEditDialog(
                item = item,
                nearbyPoi = nearbyPoi,
                searchOnOpen = poiLookupEnabled,
                onSearchNearby = { query -> item.placeId?.let { viewModel.searchNearbyPoi(it, query) } },
                defaultNearbyQuery = remember(item.placeId) { viewModel.defaultNearbyPoiQuery() },
                onDismiss = {
                    viewModel.clearNearbyPoi()
                    close()
                },
                onSave = { name, category, external, autoPoiDismissed ->
                    item.placeId?.let {
                        viewModel.renamePlace(item, name, category, external, autoPoiDismissed)
                        track(FeatureUse(Feature.CORRECT_PLACE, UseResult.OK))
                    }
                    viewModel.clearNearbyPoi()
                    close()
                },
                openPlaces = openPlaces.takeIf { viewModel.openPlacesAvailable && item.placeId != null },
                onOpenOpenPlaces = { item.placeId?.let(viewModel::openOpenPlaces) },
                onSearchOpenPlaces = { category -> item.placeId?.let { viewModel.searchOpenPlaces(it, category) } }
            )
        }

        is TimelineDialog.EditTrip -> {
            val item = dialog.item
            TripModeDialog(
                item = item,
                onDismiss = close,
                onSelect = { choice ->
                    viewModel.correctTripMode(item, choice)
                    // どの種類の移動の判定が直されているか（自動判定に戻したときは数えない）
                    if (choice != null) track(FeatureUse(Feature.CORRECT_TRIP, UseResult.OK, item.mode?.let(::methodOf)))
                    close()
                },
                onMakeStay = {
                    viewModel.tripToStay(item)
                    close()
                },
                onRelookup = if (viewModel.canRelookup(item)) {
                    {
                        viewModel.relookupTrip(item)
                        close()
                    }
                } else {
                    null
                }
            )
        }

        is TimelineDialog.VisitActions -> {
            val item = dialog.item
            val photosEnabled by viewModel.photosEnabled.collectAsStateWithLifecycle()
            VisitActionsSheet(
                item = item,
                neighbors = remember(item, timelineItems) { viewModel.neighborsOf(item) },
                onDismiss = close,
                onEditPlace = { onDialog(TimelineDialog.EditPlace(item)) },
                onOpenPlace = {
                    close()
                    item.placeId?.let(onOpenPlace)
                },
                onAssignPlace = {
                    viewModel.loadPlaceChoices(item)
                    onDialog(TimelineDialog.AssignPlace(item))
                },
                onRetime = { onDialog(TimelineDialog.RetimeVisit(item)) },
                onSplit = { onDialog(TimelineDialog.SplitVisit(item)) },
                // 前（次）の滞在がなければ何も開かない
                onJoinPrevious = { onDialog(viewModel.neighborsOf(item).previous?.let { TimelineDialog.JoinVisits(it, item) }) },
                onJoinNext = { onDialog(viewModel.neighborsOf(item).next?.let { TimelineDialog.JoinVisits(item, it) }) },
                onReset = { onDialog(TimelineDialog.ResetVisit(item)) },
                onAddPhotos = if (photosEnabled) {
                    {
                        close()
                        attachingTo = item.visitKey
                        pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                } else null,
                onRestorePhotos = if (photosEnabled) {
                    {
                        close()
                        viewModel.restoreExcludedPhotos(item)
                    }
                } else null,
                onEditNote = {
                    close()
                    viewModel.editItemNote(item, item.notes.firstOrNull())
                }
            )
        }

        is TimelineDialog.LooseNote -> {
            val dayNote by viewModel.dayNote.collectAsStateWithLifecycle()
            fun act(action: () -> Unit): () -> Unit = {
                close()
                action()
            }
            LooseNoteSheet(
                note = dialog.note,
                items = remember(timelineItems) { timelineItems.filterNot { it.isGap } },
                onDismiss = close,
                onAttach = { item -> act { viewModel.attachNote(dialog.note, item) }() },
                onMoveToDay = if (dayNote == null) act { viewModel.moveNoteToDay(dialog.note) } else null,
                onEdit = act { viewModel.editLooseNote(dialog.note) },
                onDelete = act { viewModel.deleteNote(dialog.note) }
            )
        }

        is TimelineDialog.RetimeVisit -> VisitTimeDialog(
            item = dialog.item,
            onDismiss = close,
            onSave = { start, end ->
                viewModel.retimeVisit(dialog.item, start, end)
                close()
            }
        )

        is TimelineDialog.SplitVisit -> SplitVisitDialog(
            item = dialog.item,
            onDismiss = close,
            onSplit = { at ->
                viewModel.splitVisit(dialog.item, at)
                close()
            }
        )

        is TimelineDialog.AssignPlace -> {
            val placeChoices by viewModel.placeChoices.collectAsStateWithLifecycle()
            val facilities by viewModel.facilityChoices.collectAsStateWithLifecycle()
            AssignPlaceDialog(
                item = dialog.item,
                candidates = placeChoices,
                onDismiss = close,
                onPick = { placeId ->
                    viewModel.assignPlace(dialog.item, placeId)
                    close()
                },
                facilities = facilities,
                onPickFacility = {
                    viewModel.assignFacility(dialog.item, it)
                    close()
                },
                // 自動で決めた場所だけは、「ここではない」とだけ答えられる（自分で選んだ場所は、選び直すか自動判定に戻す）
                onUnknown = if (dialog.item.placeId == null || dialog.item.isPlaceChosen) null else {
                    { viewModel.markPlaceWrong(dialog.item); close() }
                }
            )
        }

        is TimelineDialog.RailFix -> RailFixDialog(
            current = dialog.check.current,
            choices = dialog.check.choices.map { it.first },
            onPick = { viewModel.markRailWrong(dialog.check, it); close() },
            onUnknown = { viewModel.markRailWrong(dialog.check, null); close() },
            onNotRail = { viewModel.markNotRail(dialog.check); close() },
            onDismiss = close
        )

        is TimelineDialog.JoinVisits -> JoinVisitsDialog(
            first = dialog.first,
            second = dialog.second,
            onDismiss = close,
            onJoin = {
                viewModel.joinVisits(dialog.first, dialog.second)
                close()
            }
        )

        is TimelineDialog.ResetVisit -> ResetVisitDialog(
            item = dialog.item,
            onDismiss = close,
            onReset = {
                viewModel.resetVisit(dialog.item)
                close()
            }
        )

        is TimelineDialog.ViewPhoto -> PhotoViewerDialog(
            photo = dialog.photo,
            onDismiss = close,
            onRemove = {
                viewModel.removePhoto(dialog.photo)
                close()
            }
        )
    }
}

/** 計測で使う、直す前の移動手段の種類 */
private fun methodOf(mode: MovementMode): Method = when (mode) {
    MovementMode.WALKING -> Method.WALKING
    MovementMode.RUNNING -> Method.RUNNING
    MovementMode.BICYCLE -> Method.BICYCLE
    MovementMode.VEHICLE -> Method.VEHICLE
}
