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

    /**
     * 滞在の編集画面（全画面）
     *
     * @property from この画面を開いた画面（閉じるとそこへ戻る。null なら編集を終える）
     * @property via [from] を開いた画面（編集メニュー → ここはどこ？ → 呼び方、のように2つ進んだとき。[from] を閉じるとそこへ戻る）
     */
    data class EditVisit(
        val screen: VisitScreen, val item: TimelineItem, val from: VisitScreen? = null, val via: VisitScreen? = null
    ) : TimelineDialog

    /** 作り直された画面で、開いていた編集画面を開き直す（[key] は滞在の [visitKey]） */
    data class RestoreVisit(val screen: VisitScreen, val from: VisitScreen?, val key: String, val via: VisitScreen? = null) : TimelineDialog

    companion object {
        /** 滞在の編集画面だけを覚える（入力した内容は、それぞれの画面が覚える） */
        val visitSaver = Saver<TimelineDialog?, List<String>>(
            save = { dialog ->
                when (dialog) {
                    is EditVisit -> listOf(dialog.screen.name, dialog.from?.name.orEmpty(), dialog.item.visitKey, dialog.via?.name.orEmpty())
                    is RestoreVisit -> listOf(dialog.screen.name, dialog.from?.name.orEmpty(), dialog.key, dialog.via?.name.orEmpty())
                    else -> null
                }
            },
            restore = { (screen, from, key, via) ->
                fun named(name: String) = VisitScreen.entries.firstOrNull { it.name == name }
                RestoreVisit(VisitScreen.valueOf(screen), named(from), key, named(via))
            }
        )
    }

    /** 移動手段の修正 */
    data class EditTrip(val item: TimelineItem) : TimelineDialog

    /** 自動で決めた路線が違うとき・決めきれないとき、乗った路線を選ぶ */
    data class RailFix(val check: RailCheck) : TimelineDialog

    /** 付け先がなくなったメモを付け直す */
    data class LooseNote(val note: NoteEntity) : TimelineDialog

    /** 写真を大きく見る */
    /** 写真を大きく見る（[photos] は、めくって見られる同じ区間の写真） */
    data class ViewPhoto(val photo: LinkedPhoto, val photos: List<LinkedPhoto>, val title: String?) : TimelineDialog {
        constructor(photo: LinkedPhoto, item: TimelineItem?) : this(photo, item?.photos.orEmpty(), item?.let(::detailTitle))
    }
}

/**
 * [dialog] のダイアログ・シートを出す
 *
 * ダイアログだけで使う状態（近くの施設・場所の候補・写真の設定など）は、ここで ViewModel から読む
 * （画面の本体で読むと、ダイアログを開いていないときも画面全体の組み立て直しのきっかけになる）。
 *
 * @param onDialog 開くダイアログを変える（閉じるときは null）
 * @param timelineItems 表示中の日の区間（滞在の前後を探すのに使う）
 * @param onOpenEditHistory 編集の履歴を開く
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MainScreenDialogs(
    dialog: TimelineDialog?,
    onDialog: (TimelineDialog?) -> Unit,
    viewModel: MainViewModel,
    timelineItems: List<TimelineItem>,
    onOpenEditHistory: () -> Unit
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

        is TimelineDialog.RestoreVisit -> LaunchedEffect(dialog) {
            onDialog(viewModel.resolveVisit(dialog.key)?.let { TimelineDialog.EditVisit(dialog.screen, it, dialog.from, dialog.via) })
        }

        is TimelineDialog.EditVisit -> {
            val photosEnabled by viewModel.photosEnabled.collectAsStateWithLifecycle()
            // 時刻は一覧と同じ現地時間で出し、選んだ時刻も現地時間として読む
            ItemClock(dialog.item) {
                VisitEditor(
                    dialog = dialog,
                    onDialog = onDialog,
                    viewModel = viewModel,
                    timelineItems = timelineItems,
                    links = VisitEditorLinks(
                        history = onOpenEditHistory,
                        note = { viewModel.editItemNote(it, it.notes.firstOrNull()) },
                        photos = if (photosEnabled) {
                            {
                                attachingTo = it.visitKey
                                pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }
                        } else null,
                        restorePhotos = if (photosEnabled) viewModel::restoreExcludedPhotos else null
                    )
                )
            }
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
                onMakeStay = if (item.isGap) null else {
                    {
                        viewModel.tripToStay(item)
                        close()
                    }
                },
                onRestoreStay = if (item.hasFormerStay) {
                    {
                        viewModel.restoreStays(item)
                        close()
                    }
                } else {
                    null
                },
                onRelookup = if (viewModel.canRelookup(item)) {
                    {
                        viewModel.relookupTrip(item)
                        close()
                    }
                } else {
                    null
                },
                onCorrect = if (viewModel.isModeAsked(item)) {
                    {
                        viewModel.markModeCorrect(item)
                        close()
                    }
                } else {
                    null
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

        is TimelineDialog.RailFix -> RailFixDialog(
            current = dialog.check.current,
            choices = dialog.check.choices.map { it.first },
            onPick = { viewModel.markRailWrong(dialog.check, it); close() },
            onUnknown = { viewModel.markRailWrong(dialog.check, null); close() },
            onNotRail = { viewModel.markNotRail(dialog.check); close() },
            onDismiss = close
        )

        is TimelineDialog.ViewPhoto -> PhotoViewerDialog(
            photos = dialog.photos,
            start = dialog.photo,
            title = dialog.title,
            onDismiss = close,
            onRemove = {
                viewModel.removePhoto(it)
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
