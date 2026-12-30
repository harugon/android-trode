package com.harugon.trode.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.R
import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.data.local.PhotoOverrideEntity
import com.harugon.trode.i18n.txt
import com.harugon.trode.photos.DevicePhotos
import com.harugon.trode.photos.LinkedPhoto
import com.harugon.trode.photos.PlaceImageFetcher
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.EditHistory
import com.harugon.trode.timeline.PlaceGeocoder
import com.harugon.trode.timeline.NoteRepository
import com.harugon.trode.timeline.PlaceHistory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import com.harugon.trode.timeline.TimelineRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 場所の詳細画面（訪問履歴）の ViewModel
 *
 * 「最後に来た日」「訪問○回」「月ごとの訪問」と訪問の一覧を出し、訪問をタップするとその日のタイムラインを開く。
 */
@HiltViewModel
class PlaceDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val timelineRepository: TimelineRepository,
    private val devicePhotos: DevicePhotos,
    private val placeImageFetcher: PlaceImageFetcher,
    private val placeGeocoder: PlaceGeocoder,
    private val clock: AppClock,
    private val noteRepository: NoteRepository
) : ViewModel() {

    val placeId: Long = checkNotNull(savedStateHandle.get<Long>(ARG_PLACE_ID))

    /** 訪問履歴（null なら読み込み中、または場所が削除された） */
    val history: StateFlow<PlaceHistory?> = timelineRepository.observePlaceHistory(placeId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /**
     * この場所で撮った写真（新しい順。写真の設定がオンのとき）
     *
     * 訪問の時間帯が変わったとき（時刻の修正を含む）と、写真を外す・戻す・写真の設定・端末の写真の変化で読み直す。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val photos: StateFlow<List<LinkedPhoto>> = history
        .filterNotNull()
        .map { h -> h.place.placeId to h.visits.map { it.startTime to it.endTime } }
        .distinctUntilChanged()
        .flatMapLatest { (id, visits) -> devicePhotos.observeForPlace(id, visits) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        // 有名な施設なら写真を、チェーン店ならロゴを Wikimedia Commons から探す（位置は送らない。1回だけ）
        viewModelScope.launch {
            val place = history.filterNotNull().first().place
            // 住所がまだ取れていなければ取り直す（取れたら履歴の監視で画面に出る。取り込んだ場所は、頼まれるまで問い合わせない）
            placeGeocoder.ensureAddresses(listOf(place), PlaceGeocoder.ON_DEMAND_RETRY_INTERVAL_MS)
            placeImageFetcher.ensureImage(place)
        }
    }

    private val _lookingUpAddress = MutableStateFlow(false)

    /** 頼まれた住所を調べている */
    val lookingUpAddress: StateFlow<Boolean> = _lookingUpAddress.asStateFlow()

    /** 取り込んだ場所の住所を調べる（座標を端末の住所検索へ送る。見つかれば履歴の監視で画面に出る） */
    fun lookUpAddress() {
        val place = history.value?.place ?: return
        if (!_lookingUpAddress.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                if (!placeGeocoder.lookUpAddress(place)) _notices.emit(EditNotice(txt(R.string.no_address_was_found), retry = ::lookUpAddress))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("PlaceDetailViewModel", "住所を調べられませんでした", e)
                _notices.emit(EditNotice("住所を調べられませんでした", retry = ::lookUpAddress))
            } finally {
                _lookingUpAddress.value = false
            }
        }
    }

    /** この場所のメモ（まだなければ note が null。読み終えるまでは全体が null） */
    val placeNote: StateFlow<PlaceNote?> = noteRepository.observeForPlace(placeId)
        .map { PlaceNote(it) }
        .catch { android.util.Log.w("PlaceDetailViewModel", "メモを読めませんでした", it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    data class PlaceNote(val note: NoteEntity?)

    /** メモを書くシート */
    val noteEditor = NoteEditor(savedStateHandle)

    /** タグの候補のもと */
    val allNotes: StateFlow<List<NoteEntity>> = noteRepository.observeAll()
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun editNote(addTag: Boolean = false) {
        val place = history.value?.place ?: return
        val loaded = placeNote.value ?: return
        noteEditor.open(NoteDraft.place(place, loaded.note).copy(addingTag = addTag))
    }

    fun saveNote(draft: NoteDraft) = writeNote(if (draft.clears) txt(R.string.note_deleted) else txt(R.string.note_saved), draft) {
        noteRepository.save(draft.toEntity())
    }

    fun deleteNote(draft: NoteDraft) = writeNote(txt(R.string.note_deleted), draft) { noteRepository.delete(draft.toEntity()) }

    private fun writeNote(message: String, draft: NoteDraft, block: suspend () -> Long?) {
        noteEditor.close()
        viewModelScope.launch {
            _notices.guardEdit(retry = { writeNote(message, draft, block) }) {
                block()?.let { _notices.emit(EditNotice(message, it)) }
            }
        }
    }

    /** 写真を外す（自動で付いた写真は外した印を付け、追加した写真は追加をやめる） */
    fun removePhoto(photo: LinkedPhoto) {
        viewModelScope.launch {
            _notices.guardEdit(retry = { removePhoto(photo) }) {
                val editId = timelineRepository.editPhotos(
                    listOf(photo.uri),
                    if (photo.attached) emptyList() else listOf(
                        PhotoOverrideEntity(uri = photo.uri, kind = PhotoOverrideEntity.KIND_EXCLUDE, takenAt = photo.takenAt, createdAt = 0)
                    ),
                    txt(
                        R.string.photo_shown,
                        EditHistory.timeRangeLabel(photo.takenAt, photo.takenAt, clock.zone()).substringBefore(txt(R.string.time_range_separator)),
                        if (photo.attached) txt(R.string.not_added) else txt(R.string.hidden),
                    )
                )
                _notices.emit(EditNotice(txt(R.string.removed_the_photo), editId))
            }
        }
    }

    private val _notices = MutableSharedFlow<EditNotice>(extraBufferCapacity = 4)
    val notices: SharedFlow<EditNotice> = _notices.asSharedFlow()

    /**
     * タイムラインでこの訪問の日を開き、その訪問の詳細を出す
     *
     * タイムラインは記録が直されると区間の境目がずれるので、時間帯と場所で探し直す（TimelineFocus）。
     * 開く日は、訪問の始まりを含む日（別のタイムゾーンで保存した日は、今のタイムゾーンでの日付と違うことがある）。
     *
     * 続けて押しても、開くのは1回だけ。
     */
    fun openVisit(start: Long, end: Long, onOpened: (TimelineTarget) -> Unit) {
        if (opening) return
        opening = true
        viewModelScope.launch {
            try {
                val date = timelineRepository.dateContaining(start, clock.zone())
                onOpened(TimelineTarget(date, TimelineFocus(TimelineItem.Kind.VISIT, start, end, placeId)))
            } finally {
                opening = false
            }
        }
    }

    /** 訪問の日を開いている途中か（[openVisit] を続けて押したときに、2回戻らない） */
    private var opening = false

    fun undo(editId: Long) {
        viewModelScope.launch {
            val result = _notices.guardEdit(retry = { undo(editId) }) { timelineRepository.undo(editId) }.getOrNull() ?: return@launch
            _notices.emit(
                when (val r = result) {
                    is com.harugon.trode.timeline.UndoResult.Done -> EditNotice(txt(R.string.undone))
                    is com.harugon.trode.timeline.UndoResult.Blocked -> EditNotice(r.reason)
                }
            )
        }
    }

    /** この場所にいた時間の記録と場所を削除する（取り消せない） */
    fun deletePlaceRecords(onDone: () -> Unit) {
        val id = history.value?.place?.placeId ?: placeId
        viewModelScope.launch {
            _notices.guardEdit(retry = { deletePlaceRecords(onDone) }) { timelineRepository.deletePlaceRecords(id) }
                .onSuccess { onDone() }
        }
    }

    companion object {
        const val ARG_PLACE_ID = "placeId"
    }
}
