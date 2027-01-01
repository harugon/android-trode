package com.harugon.trode.ui

import com.harugon.trode.R
import com.harugon.trode.diagnostics.QualityKind
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.data.local.ImportedSegmentEntity
import com.harugon.trode.data.local.ConfirmationEntity
import com.harugon.trode.data.local.ExternalPlaceRef
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.PressureSampleEntity
import com.harugon.trode.data.local.TripRouteEntity
import com.harugon.trode.i18n.txt
import com.harugon.trode.i18n.txtCount
import com.harugon.trode.service.LocationWarning
import com.harugon.trode.service.RecordingSnapshot
import com.harugon.trode.service.ServiceStateManager
import com.harugon.trode.time.AppClock
import com.harugon.trode.time.today
import com.harugon.trode.timeline.ContinuedStays
import com.harugon.trode.timeline.DayRecord
import com.harugon.trode.timeline.DayRecords
import com.harugon.trode.timeline.DaySummaries
import com.harugon.trode.timeline.ImportedTimeline
import com.harugon.trode.timeline.ImportedTripTypes
import com.harugon.trode.timeline.DaySummary
import com.harugon.trode.timeline.FlightPaths
import com.harugon.trode.timeline.GapSegment
import com.harugon.trode.timeline.LocalSpan
import com.harugon.trode.timeline.LocalZones
import com.harugon.trode.timeline.TripInference
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.NoteRepository
import com.harugon.trode.timeline.Notes
import com.harugon.trode.timeline.OpenPlace
import com.harugon.trode.timeline.OpenPlacesCategory
import com.harugon.trode.timeline.OpenPlacesError
import com.harugon.trode.timeline.OpenPlacesResult
import com.harugon.trode.timeline.PlaceDirectory
import com.harugon.trode.timeline.PlaceKinds
import com.harugon.trode.timeline.PoiCandidate
import com.harugon.trode.timeline.PlacePoiNamer
import com.harugon.trode.timeline.PoiSearchResult
import com.harugon.trode.timeline.PoiSource
import com.harugon.trode.timeline.TimelineDay
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TimelineRepository
import com.harugon.trode.timeline.TimelineSettingsStore
import com.harugon.trode.timeline.TimeRange
import com.harugon.trode.timeline.VisitEdit
import com.harugon.trode.timeline.VisitEdits
import com.harugon.trode.timeline.TripRouteNamer
import com.harugon.trode.ui.screens.TripModeChoice
import com.harugon.trode.ui.screens.looseNoteTitle
import com.harugon.trode.ui.screens.retimeProblemText
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import com.harugon.trode.timeline.PlaceRejection
import com.harugon.trode.timeline.RailCheck
import com.harugon.trode.timeline.RailNetwork
import com.harugon.trode.timeline.RailOption
import com.harugon.trode.timeline.RailPaths
import com.harugon.trode.timeline.RailRepository
import com.harugon.trode.timeline.PlaceLookup
import com.harugon.trode.timeline.RailRides
import com.harugon.trode.timeline.RailVerdict
import com.harugon.trode.timeline.VehicleKinds
import com.harugon.trode.tracker.WifiTrialSettings
import com.harugon.trode.timeline.RouteEvidence
import com.harugon.trode.timeline.CarLinks
import com.harugon.trode.timeline.SectionEstimate
import com.harugon.trode.timeline.SectionKindRepository
import com.harugon.trode.timeline.SectionKinds
import com.harugon.trode.timeline.TripRoutes
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.UndoResult
import com.harugon.trode.timeline.VisitSegment
import com.harugon.trode.data.local.VisitCorrectionEntity
import com.harugon.trode.diagnostics.RecordingGap
import com.harugon.trode.diagnostics.RecordingGapRepository
import com.harugon.trode.diagnostics.Confirmations
import com.harugon.trode.diagnostics.QualityRepository
import com.harugon.trode.diagnostics.RecordingQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import com.harugon.trode.diagnostics.DaySteps
import com.harugon.trode.diagnostics.PressureSampleStore
import com.harugon.trode.diagnostics.StepIntervalRepository
import com.harugon.trode.diagnostics.TripSteps
import com.harugon.trode.data.local.PhotoOverrideEntity
import com.harugon.trode.photos.DevicePhotos
import com.harugon.trode.photos.LinkedPhoto
import com.harugon.trode.photos.PhotoLinks
import com.harugon.trode.photos.PhotoSettingsStore
import com.harugon.trode.photos.PlaceImageFetcher
import com.harugon.trode.photos.image
import com.harugon.trode.photos.wantsImage
import android.net.Uri
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flowOf
import com.harugon.trode.timeline.EditHistory
import dagger.hilt.android.lifecycle.HiltViewModel
import com.harugon.trode.map.ReplayPreferencesStore
import com.harugon.trode.ui.replay.DayReplayState
import com.harugon.trode.ui.replay.ReplayRouteStyle
import com.harugon.trode.ui.replay.ReplayViewMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/**
 * 場所の編集ダイアログの「近くの施設」で選んだ検索先と検索半径
 *
 * 編集画面だけの一時的な切り替えで、自動取得の検索先の設定は変えない。
 */
data class NearbyPoiQuery(val source: PoiSource, val radiusM: Int)

/**
 * 場所の編集ダイアログに出す「近くの施設」の状態
 */
sealed interface NearbyPoiState {
    /** まだ探していない */
    data object Idle : NearbyPoiState

    data class Loading(val placeId: Long, val query: NearbyPoiQuery) : NearbyPoiState

    /** 探し終えた（空なら見つからなかった。query.source は出典の表示に使う） */
    data class Loaded(val placeId: Long, val candidates: List<PoiCandidate>, val query: NearbyPoiQuery) : NearbyPoiState {
        val source: PoiSource get() = query.source
    }

    /** 座標を外へ送る検索先なので、使う前に同意がいる */
    data class NeedsConsent(val placeId: Long, val query: NearbyPoiQuery) : NearbyPoiState

    /** サーバーが混雑している */
    data class Busy(val placeId: Long, val query: NearbyPoiQuery) : NearbyPoiState

    data class Failed(val placeId: Long, val query: NearbyPoiQuery) : NearbyPoiState
}

/**
 * 場所の編集画面の「Open Placesで検索」の状態
 *
 * @property categories 選べる大カテゴリ（読み込むまでは空）
 */
data class OpenPlacesState(
    val placeId: Long? = null,
    val categories: List<OpenPlacesCategory> = emptyList(),
    val search: OpenPlacesSearch = OpenPlacesSearch.Idle
)

sealed interface OpenPlacesSearch {
    data object Idle : OpenPlacesSearch
    data class Loading(val category: String) : OpenPlacesSearch
    data class Loaded(val category: String, val places: List<OpenPlace>) : OpenPlacesSearch
    data class Failed(val category: String, val error: OpenPlacesError) : OpenPlacesSearch
}

/**
 * 編集のお知らせ（スナックバー）
 *
 * @property editId 取り消せる編集の ID（null なら取り消しボタンを出さない）
 * @property retry 保存できなかった編集をもう一度行う（同じ内容で。null ならボタンを出さない）
 * @property revert 編集の記録に残さないもの（「合っている」「現在の候補ではない」）を元に戻す（null ならボタンを出さない）
 */
data class EditNotice(val message: String, val editId: Long? = null, val retry: (() -> Unit)? = null, val revert: (() -> Unit)? = null) {
    /** スナックバーのボタンの文字（取り消す・やり直す。どちらもなければ null） */
    val actionLabel: String?
        get() = when {
            editId != null || revert != null -> txt(R.string.undo)
            retry != null -> txt(R.string.retry)
            else -> null
        }

    /** スナックバーのボタンを押したとき（取り消せるなら [undo] に渡し、そうでなければやり直す） */
    fun perform(undo: (Long) -> Unit) {
        editId?.let(undo) ?: (revert ?: retry)?.invoke()
    }
}

/**
 * 編集を行い、DB に書けなかったとき（容量不足・I/O の障害など）は落とさずにお知らせにする
 *
 * キャンセル（画面を閉じたなど）は失敗として知らせない。
 *
 * @return 編集の結果（失敗したら null）
 */
internal suspend fun <T> MutableSharedFlow<EditNotice>.guardEdit(retry: (() -> Unit)?, block: suspend () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w("Edit", "編集を保存できませんでした", e)
        emit(EditNotice("保存できませんでした（${e.message ?: e.javaClass.simpleName}）", retry = retry))
        Result.failure(e)
    }

/**
 * 表示中の日のタイムラインを読めたか（読み込み中・記録なし・読めなかったを見分ける）
 */
enum class TimelineLoad { LOADING, READY, FAILED }

/**
 * 滞在の前後（滞在を結合するときの相手）
 */
data class VisitNeighbors(val previous: TimelineItem?, val next: TimelineItem?)

/**
 * メイン画面のViewModel
 *
 * 機能:
 * - TimelineRepository で1日のタイムライン（滞在・移動・記録なし）を読む
 *   （位置の記録がない日は空。行動認識だけでは滞在の場所が分からないため、推測で埋めない）
 * - 日付選択機能
 * - 場所の名前・種別の編集、移動手段の修正
 * - 滞在の分割・結合・時刻の変更・滞在先の変更（取り消せる。結果はスナックバーで知らせる）
 * - タイムラインアイテムの削除機能
 */
@HiltViewModel
class MainViewModel @Inject constructor(
    private val serviceStateManager: ServiceStateManager,
    private val timelineRepository: TimelineRepository,
    private val timelineSettingsStore: TimelineSettingsStore,
    private val timelineRequests: TimelineRequests,
    private val savedStateHandle: SavedStateHandle,
    private val recordingGapRepository: RecordingGapRepository,
    private val quality: QualityRepository,
    private val stepIntervalRepository: StepIntervalRepository,
    private val devicePhotos: DevicePhotos,
    photoSettingsStore: PhotoSettingsStore,
    private val tripRouteNamer: TripRouteNamer,
    private val sectionKindRepository: SectionKindRepository,
    private val clock: AppClock,
    private val replayPreferences: ReplayPreferencesStore,
    private val noteRepository: NoteRepository,
    private val placeImages: PlaceImageFetcher,
    private val rails: RailRepository,
    private val wifiSettings: WifiTrialSettings,
    private val pressureStore: PressureSampleStore,
    private val localZones: LocalZones
) : ViewModel() {
    private val stayFixes = StayFixes(timelineRepository, clock)

    /** Wi-Fi も判定に使うことを、まだ知らせていないか（[dismissWifiNotice] まで、タイムラインの上に出す） */
    val showWifiNotice: StateFlow<Boolean> = wifiSettings.isNoticePending

    /** Wi-Fi のお知らせを閉じる（[keep] が false なら、使わない設定にする） */
    fun dismissWifiNotice(keep: Boolean) = wifiSettings.setEnabled(keep)

    /**
     * 1日のリプレイ（画面を回しても続ける。見せ方と自動ズームは前に選んだもので始める）
     */
    val replay: DayReplayState = replayPreferences.preferences.value.let { prefs ->
        DayReplayState(initialMode = prefs.viewMode, initialAutoZoom = prefs.autoZoom, initialSpeed = prefs.speed, initialRouteStyle = prefs.routeStyle, initialNavigationSpeed = prefs.navigationSpeed)
    }

    /** リプレイの見せ方を変え、次に再生するときもこれで始める */
    fun selectReplayViewMode(mode: ReplayViewMode) {
        replay.selectMode(mode)
        replayPreferences.setViewMode(mode)
    }

    /** リプレイの自動ズームを切り替え、次に再生するときも使う */
    fun setReplayRouteStyle(style: ReplayRouteStyle) {
        replay.routeStyle = style
        replayPreferences.setRouteStyle(style)
    }

    fun setReplaySpeed(speed: ReplaySpeed) {
        replay.speed = speed
        replayPreferences.setSpeed(speed, replay.viewMode)
    }

    fun setReplayAutoZoom(enabled: Boolean) {
        replay.updateAutoZoom(enabled)
        replayPreferences.setAutoZoom(enabled)
    }

    /** ほかの画面から開いた日か（戻ると、開いた元の画面に戻る） */
    private val openedTarget: TimelineTarget? = TimelineTarget.decode(savedStateHandle[ARG_TARGET])

    init {
        // 開いたときの1回だけ移す（プロセスを作り直したあとは、そのとき見ていた日・区間のまま）
        if (openedTarget != null && KEY_DATE !in savedStateHandle) {
            savedStateHandle[KEY_DATE] = openedTarget.date.toEpochDay()
            savedStateHandle[KEY_FOCUS] = openedTarget.focus?.encode()
            savedStateHandle["qualityTime"] = openedTarget.scrollTime
            savedStateHandle[KEY_ENTRY] = openedTarget.focus != null
            savedStateHandle[KEY_REVIEW] = openedTarget.review
        }
    }

    /** ほかの画面から開いた詳細をそのまま見ているか（閉じると、この日の一覧ではなく、開いた元の画面に戻る） */
    val isEntryDetail: StateFlow<Boolean> = savedStateHandle.getStateFlow(KEY_ENTRY, false)

    /** 詳細を読めたら、続けて滞在の確認を開くか（「記録の確認」の「修正する」から来たとき。1回だけ） */
    val opensReview: StateFlow<Boolean> = savedStateHandle.getStateFlow(KEY_REVIEW, false)

    fun reviewOpened() { savedStateHandle[KEY_REVIEW] = false }

    // 選択中の日付（LocalDate の epochDay。null = 今日）。プロセスを作り直しても同じ日を出す
    // （0時の時刻で持つと、タイムゾーンが変わったときに前後の日にずれる）
    private val selectedEpochDay: StateFlow<Long?> = savedStateHandle.getStateFlow(KEY_DATE, null)

    /**
     * 今日（今の時刻を含む日）の日付
     *
     * ふつうは今のタイムゾーンでの今日。西へ移った直後は、今のタイムゾーンの今日がもう保存済みで、今の時刻が次の日の
     * 区切りに入っていることがあり、そのときは次の日になる（DayBoundaries）。日付・タイムゾーンが変わっても追従するよう、
     * 定期的に確かめ直す。
     */
    private val today: StateFlow<LocalDate> = flow {
        while (true) {
            val date = try {
                timelineRepository.today(zone())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 読めなかったら（DB の障害など）、今のタイムゾーンの今日にする
                clock.today()
            }
            emit(date)
            kotlinx.coroutines.delay(TODAY_CHECK_INTERVAL_MS)
        }
    }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, clock.today())

    /** 今日の日付（カレンダーで、今日より先を選べなくする） */
    val todayDate: StateFlow<LocalDate> get() = today

    /** 表示する日の日付（日付で持つので、タイムゾーンが変わってもずれない） */
    val shownDate: StateFlow<LocalDate> = combine(selectedEpochDay, today) { epochDay, today ->
        epochDay?.let(LocalDate::ofEpochDay) ?: today
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), savedStateHandle.get<Long>(KEY_DATE)?.let(LocalDate::ofEpochDay) ?: today.value)

    /** 今日を表示しているか */
    val isShowingToday: StateFlow<Boolean> = combine(shownDate, today) { shown, today -> shown == today }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), savedStateHandle.get<Long>(KEY_DATE) == null)

    /** 日を変える（詳細を開いていたら閉じる。別の日の区間の詳細は出さない。[epochDay] が null なら今日） */
    private fun showDay(epochDay: Long?) {
        savedStateHandle["qualityTime"] = null
        closeDetail()
        savedStateHandle[KEY_DATE] = epochDay
    }

    private fun epochDayOf(date: LocalDate): Long? =
        if (date == today.value) null else date.toEpochDay()

    /**
     * 記録を始めた日（カレンダーで、それより前の日を選べなくする。記録がなければ null）
     *
     * 記録を消した日にメモだけが残っていれば、その日も開けるようにする。
     */
    val firstRecordedDate: StateFlow<LocalDate?> = combine(
        today.map {
            try {
                timelineRepository.firstRecordedDate(zone())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        },
        noteRepository.observeFirstDate().catch { emit(null) }
    ) { recorded, noted -> listOfNotNull(recorded, noted).minOrNull() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /**
     * [first]〜[last] の日ごとの記録の量（カレンダーの濃淡）
     *
     * 今日より先の日は入れない。記録・確定・修正が変わったら読み直す（まだ確定していない今日の記録は
     * [DAY_RECORDS_LIVE_INTERVAL_MS] に1回まで）。読めなかったら空にする（濃淡がないだけで、日は選べる）。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeDayRecords(first: LocalDate, last: LocalDate): Flow<Map<LocalDate, DayRecord>> {
        val end = minOf(last, today.value)
        if (end.isBefore(first)) return flowOf(emptyMap())
        return timelineRepository.observeStatsChanges(first, end, DAY_RECORDS_LIVE_INTERVAL_MS)
            .mapLatest { DayRecords.of(timelineRepository.daysForStats(first, end)) }
            .catch { e ->
                if (e is CancellationException) throw e
                emit(emptyMap())
            }
    }

    // 手動・定期リフレッシュ用（進行中の滞在の終了時刻を現在時刻に追従させる）
    private val _refreshTick = MutableStateFlow(0)

    // サービス状態
    val isServiceEnabled: StateFlow<Boolean> = serviceStateManager.isServiceEnabled
    val locationWarning: StateFlow<LocationWarning?> = serviceStateManager.locationWarning

    /** 記録の状態（ウィジェット・通知と同じ判定。位置が新しいときだけ進行中の区間を「現在」と言い切る） */
    val recordingStatus: StateFlow<RecordingSnapshot> = serviceStateManager.recordingStatus

    init {
        serviceStateManager.checkLocationStatus()
        // 通知・ウィジェットから日を開く依頼（ほかの画面から重ねて開いた日は受け取らない。下にあるタイムラインが受け取る）
        if (openedTarget == null) viewModelScope.launch {
            timelineRequests.requested.collect { request ->
                if (request != null) {
                    showDay(epochDayOf(request.target.date))
                    savedStateHandle[KEY_FOCUS] = request.target.focus?.encode()
                    savedStateHandle["qualityTime"] = request.target.scrollTime
                    timelineRequests.consume(request)
                }
            }
        }
    }

    fun tryRecoverService() {
        serviceStateManager.tryRecoverService()
    }

    fun clearWarning() {
        serviceStateManager.clearLocationWarning()
    }

    fun startService() {
        serviceStateManager.startService()
    }

    fun stopService() {
        serviceStateManager.stopService()
    }

    /**
     * データを読み直す（画面を表示している間の定期の更新。プル更新の表示は出さない）
     */
    fun refreshData() {
        // 同じ日付の再代入では StateFlow が再発行されないため、専用のカウンタで再計算を促す
        _refreshTick.value++
        // サービスが動いているかも読み直す（画面を開いたままの間に止まったときに、記録中と出し続けないように）
        serviceStateManager.currentStatus()
        serviceStateManager.checkLocationStatus()
    }

    /** プル更新で読み直しを頼んだ回（読み直した結果が届くまで、更新中を出す。null なら頼んでいない） */
    private val _pullRefreshTick = MutableStateFlow<Int?>(null)

    /**
     * プル更新（読み直した結果が届く・読めなかったら更新中の表示を消す）
     */
    fun pullToRefresh() {
        refreshData()
        val tick = _refreshTick.value
        _pullRefreshTick.value = tick
        // 万一結果が届かなくても、更新中のまま止まらないようにする
        viewModelScope.launch {
            kotlinx.coroutines.delay(PULL_REFRESH_TIMEOUT_MS)
            _pullRefreshTick.compareAndSet(tick, null)
        }
    }

    /**
     * 表示中の日と、その日のタイムライン（[tick] は読み直しの回。[failed] なら読めなかった）
     *
     * [day] は保存した日に合わせた区切り（タイムゾーンが変わったときは、今の区切りと違うことがある）。
     * 選んだ日の結果かどうかは、区切りではなく、選んだ日付（[requested]。null なら今日）で見る。
     * 記録の途切れ・日の記録の削除・直した時刻の範囲も、この区切りを使う（タイムラインと同じ範囲にする）。
     */
    private data class DayTimeline(
        val requested: Long?,
        val day: TimelineDay,
        val entries: List<TimelineEntry>,
        val tick: Int,
        val failed: Boolean = false,
        /** 区間ごとの国とタイムゾーン（端末と同じ所だけにいた日は null） */
        val places: List<LocalSpan>? = null
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    private val dayTimeline: StateFlow<DayTimeline?> = combine(selectedEpochDay, _refreshTick, today) { date, tick, today -> Triple(date, tick, today) }
        .flatMapLatest { (epochDay, tick, today) ->
            val zone = zone()
            val date = epochDay?.let(LocalDate::ofEpochDay) ?: today
            val day = TimelineDay.of(date, zone)
            timelineRepository.observeDayWithRange(date, zone)
                // 国境と空港のデータを読むので、メインスレッドでは調べない
                .mapLatest { (range, entries) ->
                    DayTimeline(epochDay, range, entries, tick, places = withContext(Dispatchers.Default) { localZones.ofDay(entries, zone) })
                }
                // 読めなかったら（DB の障害など）、落とさずに読めなかったことを出す（プル更新で読み直せる）
                .catch { e ->
                    if (e is CancellationException) throw e
                    android.util.Log.w("MainViewModel", "タイムラインを読めませんでした", e)
                    emit(DayTimeline(epochDay, day, emptyList(), tick, failed = true))
                }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = null
        )

    /** プル更新の結果を待っているか */
    val isRefreshing: StateFlow<Boolean> = combine(_pullRefreshTick, dayTimeline) { pending, timeline ->
        pending != null && (timeline == null || timeline.tick < pending)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /** 表示中の日のタイムラインを読み終えたか（日を変えた直後は、前の日の結果が残っている間も読み込み中） */
    val timelineLoad: StateFlow<TimelineLoad> = combine(selectedEpochDay, dayTimeline) { date, timeline ->
        when {
            timeline == null || timeline.requested != date -> TimelineLoad.LOADING
            timeline.failed -> TimelineLoad.FAILED
            else -> TimelineLoad.READY
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TimelineLoad.LOADING)

    /** 表示中の日の記録の途切れ（理由つき。タイムラインと同じ、保存した日に合わせた区切りで調べる） */
    @OptIn(ExperimentalCoroutinesApi::class)
    val recordingGaps: StateFlow<List<RecordingGap>> = combine(dayTimeline.map { it?.day }.distinctUntilChanged(), _refreshTick) { day, _ -> day }
        .flatMapLatest { day ->
            if (day == null) flowOf(emptyList()) else recordingGapRepository.observeGaps(day.start, day.end)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    /** 写真をタイムラインに出すか */
    val photosEnabled: StateFlow<Boolean> = photoSettingsStore.enabled

    /** 区間（開始時刻）ごとの写真 */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val photoLinks: StateFlow<Map<Long, List<LinkedPhoto>>> = dayTimeline
        .map { timeline ->
            timeline?.let { t ->
                t.day to t.entries.map { it.segment }
                    .filter { it is VisitSegment || it is TripSegment }
                    .map { PhotoLinks.Slot(it.startTime, it.startTime, it.endTime) }
            }
        }
        .distinctUntilChanged()
        .flatMapLatest { input ->
            if (input == null) flowOf(emptyMap()) else devicePhotos.observeLinks(input.first.start, input.first.end, input.second)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /**
     * 読んだ日と、その日のタイムラインアイテム（日とアイテムを1度に出し、別の日のアイテムと取り違えないようにする）
     *
     * @property failed その日を読めなかった（アイテムが空でも、記録がないとは限らない）
     */
    private data class DayItems(
        val requested: Long?,
        val day: TimelineDay?,
        val items: List<TimelineItem>,
        val failed: Boolean = false,
        val dayNote: NoteEntity? = null,
        val looseNotes: List<NoteEntity> = emptyList()
    )

    /** 表示中の日のメモ（読めなくてもタイムラインは出す） */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val dayNotes: Flow<List<NoteEntity>> = dayTimeline.map { it?.day }
        .distinctUntilChanged()
        .flatMapLatest { day -> if (day == null) flowOf(emptyList()) else noteRepository.observeDay(day) }
        .catch { e ->
            if (e is CancellationException) throw e
            android.util.Log.w("MainViewModel", "メモを読めませんでした", e)
            emit(emptyList())
        }

    /**
     * 表示中の日の歩数（移動の詳細に歩数を出す。歩数が記録されるたびに読み直す）
     *
     * 歩数を読めなくてもタイムラインは出す（移動の詳細に歩数が出ないだけ）。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val daySteps: StateFlow<DaySteps> = dayTimeline
        .map { it?.day }
        .distinctUntilChanged()
        .flatMapLatest { day ->
            if (day == null) flowOf(DaySteps.NONE) else stepIntervalRepository.observeDay(day.start, day.end)
        }
        .catch { e ->
            if (e is CancellationException) throw e
            android.util.Log.w("MainViewModel", "歩数を読めませんでした", e)
            emit(DaySteps.NONE)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DaySteps.NONE)

    /**
     * 同じ区間のほかの移動から電車か車かを推定する根拠（自動判別がオフか、読めなければ null。読み終えるまでは何も流さない）
     *
     * 画面を離れて監視をやめたら控えも捨て、戻ったときは読み直したものだけを流す（離れている間に設定や根拠が変わっていても、
     * 前の根拠で問い合わせを決めない）。
     */
    private val sectionEvidence: SharedFlow<SectionKinds?> = sectionKindRepository.observe()
        .catch { e ->
            if (e is CancellationException) throw e
            android.util.Log.w("MainViewModel", "同じ区間の移動を読めませんでした", e)
            emit(null)
        }
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5000, replayExpirationMillis = 0), replay = 1)

    /** 推定の表示に使う根拠（読み直している間は、前の根拠で出し続ける。画面に戻るたびに推定が消えて見えないように） */
    private val sectionKinds: StateFlow<SectionKinds> = sectionEvidence.map { it ?: SectionKinds.NONE }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SectionKinds.NONE)

    /**
     * 表示中の日の「車/電車」の移動のうち、まだ調べていないものを、裏で地図と照らし合わせてもらう
     * （何も流さない。[tripRoutes] と一緒に集めて、画面を開いている間だけ動かす。結果は DB の更新として届く）
     *
     * 同じ区間のほかの移動から十分に分かっている移動は問い合わせない（毎日の通勤の経路を、何度も外へ送らない。
     * 移動手段のダイアログの「調べ直す」では調べられる）。根拠を読み終えるまでと、読めなかったときも問い合わせない
     * （送らなくてよい経路かどうかが分からないため）。
     */
    private val routeLookup: Flow<Nothing> =
        combine(dayTimeline, timelineSettingsStore.routeLookupEnabled, sectionEvidence, ::Triple)
            .transform { (timeline, enabled, sections) ->
                if (!enabled || timeline == null || sections == null) return@transform
                val withheld = sections.withheld(timeline.entries, isOver = timeline.day.isFinal(clock.millis()))
                tripRouteNamer.ensureRoutes(timeline.entries.mapNotNull { it.segment as? TripSegment }.filter { it.startTime !in withheld })
            }

    /**
     * 表示中の日の「車/電車」の移動を地図と照らし合わせた結果（電車か車か・経由した道）
     *
     * まだ調べていない移動は、[routeLookup] が裏で調べてもらう。
     * 設定でオフにしている間は、保存済みの結果も出さない（「車/電車」のまま、経由も出さない。オンに戻せばまた出す）。
     * 読めなくてもタイムラインは出す（「車/電車」のまま、経由が出ないだけ）。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val tripRoutes: StateFlow<List<TripRouteEntity>> = merge(
        combine(dayTimeline, timelineSettingsStore.routeLookupEnabled) { timeline, enabled -> timeline?.day?.takeIf { enabled } }
            .distinctUntilChanged()
            .flatMapLatest { day ->
                if (day == null) flowOf(emptyList()) else tripRouteNamer.observe(day.start, day.end)
            },
        routeLookup
    )
        .catch { e ->
            if (e is CancellationException) throw e
            android.util.Log.w("MainViewModel", "経路の照合結果を読めませんでした", e)
            emit(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * 表示中の日の、乗り物（電車・車）の手直し
     *
     * ユーザーが自分で決めたことなので、地図との照合の設定がオフでも出す。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val vehicleKindCorrections: StateFlow<List<VehicleKindCorrectionEntity>> =
        dayTimeline.map { it?.day }
            .distinctUntilChanged()
            .flatMapLatest { day ->
                if (day == null) flowOf(emptyList()) else tripRouteNamer.observeCorrections(day.start, day.end)
            }
            .catch { e ->
                if (e is CancellationException) throw e
                android.util.Log.w("MainViewModel", "乗り物の手直しを読めませんでした", e)
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 表示中の日の、Android Auto につながっていた時間（車だったと決める。読めなくてもタイムラインは出す） */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val carLinks: StateFlow<CarLinks> =
        dayTimeline.map { it?.day }
            .distinctUntilChanged()
            .flatMapLatest { day -> if (day == null) flowOf(CarLinks.NONE) else tripRouteNamer.observeCarLinks(day.start, day.end) }
            .catch { e ->
                if (e is CancellationException) throw e
                android.util.Log.w("MainViewModel", "Android Auto の接続を読めませんでした", e)
                emit(CarLinks.NONE)
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), CarLinks.NONE)

    /** 表示中の日の、取り込んだ区間（移動の細かい種類と、取り込んだ記録の印に使う） */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val importedSegments: StateFlow<List<ImportedSegmentEntity>> =
        dayTimeline.map { it?.day }
            .distinctUntilChanged()
            .flatMapLatest { day ->
                if (day == null) flowOf(emptyList()) else timelineRepository.observeImportedSegments(day.start, day.end)
            }
            .catch { e ->
                if (e is CancellationException) throw e
                android.util.Log.w("MainViewModel", "取り込んだ区間を読めませんでした", e)
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 表示中の日は読み込み済みの経路・途切れ・歩数を再利用する。
    @OptIn(ExperimentalCoroutinesApi::class)
    private val fixIssues = dayTimeline.map { it?.day }.distinctUntilChanged().flatMapLatest { day ->
        if (day == null) flowOf(emptyList()) else quality.observeFixIssues(day).catch { emit(emptyList()) }
    }

    /** 表示中の日の、「合っている」「今回は保留する」とした印 */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val confirmations = dayTimeline.map { it?.day }.distinctUntilChanged().flatMapLatest { day ->
        if (day == null) flowOf(emptyList()) else quality.observeConfirmations(day.start, day.end).catch { emit(emptyList()) }
    }

    private val recordIssues = combine(dayTimeline, recordingGaps, daySteps, fixIssues, vehicleKindCorrections) { timeline, gaps, steps, fixes, corrected ->
        if (timeline == null || timeline.failed) null else {
            val day = timeline.day
            timeline to RecordingQuality.check(
                timeline.entries, gaps.filter { it.start in day.start..day.end },
                steps, fixes.filter { it.start in day.start..day.end }, corrected
            )
        }
    }

    /**
     * 表示中の日の移動の路線（移動の始まりの時刻ごと）
     *
     * 同梱の線路と端末の中で照らし合わせる（何も送らない）。場所タブの「鉄道」と同じ選び方で、ユーザーの答えも反映する。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val railChecks: StateFlow<Map<Long, RailCheck>> = combine(
        dayTimeline.map { it?.entries.orEmpty() }.distinctUntilChanged(), tripRoutes, combine(vehicleKindCorrections, carLinks, ::Pair), importedSegments, rails.observeDecisions().distinctUntilChanged()
    ) { entries, routes, (corrections, links), imported, decisions -> Triple(entries, VehicleKinds(routes, corrections, imported, links), decisions) }
        .mapLatest { (entries, kinds, decisions) -> rails.checks(entries, kinds, decisions) }
        .catch { e ->
            if (e is CancellationException) throw e
            android.util.Log.w("MainViewModel", "鉄道の路線を調べられませんでした", e)
            emit(emptyMap())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /** 記録の候補に、場所・電車か車か・路線の候補を足したもの（調べられなければ、記録の候補だけ） */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val qualityIssues = combine(recordIssues, tripRoutes, railChecks, sectionKinds) { found, _, _, sections -> found to sections }
        .mapLatest { (found, sections) ->
            found?.let { (timeline, issues) ->
                timeline.day.date to try {
                    quality.withJudgements(issues, timeline.day, timeline.entries, clock.zone(), sections)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("MainViewModel", "判定の候補を調べられませんでした", e)
                    issues
                }
            }
        }
        // 件数と、詳細での質問の両方で使う（調べるのは1回だけ）
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** 表示中の日の、まだ答えていない確認（「合っている」「今回は保留する」と答えたもの・途切れや測位の問題は除く。読めていなければ null） */
    internal val openIssues = combine(qualityIssues, confirmations) { found, marks ->
        found?.let { (date, issues) -> date to Confirmations.inOrder(issues, marks).filter { it.kind.isJudgement && Confirmations.isOpen(it, marks) } }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** 表示中の日の、種類ごとの確認候補の件数（記録の途切れは一覧に、測位の問題は「記録の問題」に出す） */
    val qualityCounts = openIssues.map { found -> found?.let { (date, issues) -> date to issues.groupingBy { it.kind }.eachCount() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** 一覧の区間ごとの、まだ答えていない確認（区間の種類と始まりの時刻で引く） */
    val itemChecks: StateFlow<Map<Pair<TimelineItem.Kind, Long>, QualityKind>> = openIssues.map { found ->
        found?.second.orEmpty().groupBy({ (if (it.mode == null) TimelineItem.Kind.VISIT else TimelineItem.Kind.TRIP) to it.start }, { it.kind })
            .mapValues { (_, kinds) -> kinds.first() }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /** [item] の、まだ答えていない滞在の確認（滞在していたか・滞在先） */
    internal fun openPlaceIssue(item: TimelineItem) =
        openIssues.value?.second?.firstOrNull { it.mode == null && it.start == item.startTime }

    /** [item] の滞在先を、まだ確かめていないか */
    fun isPlaceAsked(item: TimelineItem): Boolean = openPlaceIssue(item) != null

    /** [item] の移動手段を、まだ確かめていないか */
    fun isModeAsked(item: TimelineItem): Boolean =
        openIssues.value?.second?.any { it.kind == QualityKind.MODE && it.start == item.startTime } == true

    /** 移動に重ねる、地図との照合結果・乗り物の手直し・Android Auto の接続・同じ区間の移動からの推定の根拠 */
    private val routeOverlay: StateFlow<RouteOverlay> =
        combine(tripRoutes, combine(vehicleKindCorrections, carLinks, ::Pair), importedSegments, sectionKinds, railChecks) { routes, (corrections, links), imported, sections, rails ->
            RouteOverlay(routes, corrections, imported, sections, rails, links)
        }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), RouteOverlay(emptyList(), emptyList(), emptyList(), SectionKinds.NONE, emptyMap(), CarLinks.NONE))

    private data class RouteOverlay(
        val routes: List<TripRouteEntity>,
        val corrections: List<VehicleKindCorrectionEntity>,
        val imported: List<ImportedSegmentEntity>,
        val sections: SectionKinds,
        val rails: Map<Long, RailCheck>,
        val carLinks: CarLinks
    )

    /** 前の日から・次の日へ続く滞在の続き（滞在の始まりの時刻ごと。読めなくてもタイムラインは出す） */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val continuedStays = dayTimeline
        .map { timeline -> timeline?.let { it.day to ContinuedStays.edges(it.day, it.entries) } }
        .distinctUntilChanged()
        .flatMapLatest { input ->
            if (input == null) flowOf(emptyMap())
            else timelineRepository.observeContinuedStays(input.first, input.second)
        }
        .catch { e ->
            if (e is CancellationException) throw e
            android.util.Log.w("MainViewModel", "滞在の続きを読めませんでした", e)
            emit(emptyMap())
        }

    // 日付に基づいたタイムラインアイテム（新しい順）。記録なしの区間には途切れの理由を、滞在・移動には写真を、
    // 滞在には前後の日への続きを、移動には歩数と経路を添える
    private val dayItems: StateFlow<DayItems> = combine(
        dayTimeline, recordingGaps, photoLinks, daySteps, combine(routeOverlay, continuedStays, dayNotes, ::Triple)
    ) { timeline, gaps, photos, steps, (routes, stays, notes) ->
        val entries = timeline?.entries.orEmpty()
        // 日を移った直後は、前の日のメモがまだ残っていることがあるので、この日に始まるものだけを見る
        val attached = Notes.attach(
            timeline?.day?.let { day ->
                notes.filter { if (it.target == NoteEntity.DAY) it.localDate == day.date.toEpochDay() else it.startTime in day.start..day.end }
            }.orEmpty(),
            entries.map { it.toNoteSegment() }
        )
        // 取り込んだ日の移動は、乗り物を取り込み元が決めている（飛行機・船などを電車や車と推定しない）
        val estimates = if (routes.imported.isEmpty()) routes.sections.estimates(entries) else emptyMap()
        DayItems(
            timeline?.requested,
            timeline?.day,
            entries.mapIndexed { index, entry ->
                val item = entry.toTimelineItem().withGapReason(gaps).withSteps(steps).withRoute(routes, estimates).withImported(routes).withRail(routes.rails)
                    .let { if (it.isVisit) it.copy(continued = stays[it.startTime]) else it }
                val span = timeline?.places?.getOrNull(index)
                item.copy(
                    photos = photos[item.startTime].orEmpty(), notes = attached.attached[index].orEmpty(),
                    startPlace = span?.start, endPlace = span?.end
                ).withFlightPath()
            }.reversed(),
            failed = timeline?.failed == true,
            dayNote = attached.day,
            // 読めなかった日は区間が空になるだけなので、付け先がなくなったとは言わない
            looseNotes = if (timeline?.failed == true) emptyList() else attached.loose
        )
    }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = DayItems(null, null, emptyList())
        )

    /**
     * 表示中の日に訪れた場所の画像を探す（何も流さない。[timelineItems] と一緒に集めて、画面を開いている間だけ動かす）
     *
     * 送るのは Wikidata の ID だけで、位置は送らない。見つかれば場所に保存され、区間の読み直しで画面に出る。
     * 自宅・職場は探さない（PlaceImageFetcher）。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val placeImageLookup: Flow<List<TimelineItem>> = dayTimeline
        .map { timeline -> timeline?.entries.orEmpty().mapNotNull { it.place }.filter { it.wantsImage }.distinctBy { it.placeId } }
        .distinctUntilChangedBy { places -> places.map { it.placeId } }
        .transformLatest { places -> places.forEach { placeImages.ensureImage(it) } }

    val timelineItems: StateFlow<List<TimelineItem>> = merge(dayItems.map { it.items }, placeImageLookup)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** この日のメモ（なければ null） */
    val dayNote: StateFlow<NoteEntity?> = dayItems
        .map { it.dayNote }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** 付け先の訪問・移動が見つからない、この日のメモ */
    val looseNotes: StateFlow<List<NoteEntity>> = dayItems
        .map { it.looseNotes }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** [timelineItems] がどの日の区間か（まだ読んでいなければ null）。日を移ったときの一覧の入れ替えに使う */
    val timelineItemsDate: StateFlow<LocalDate?> = dayItems
        .map { it.day?.date }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val qualityTime = combine(savedStateHandle.getStateFlow<Long?>("qualityTime", null), dayItems) { time, loaded ->
        time?.takeIf { loaded.day != null && it in loaded.day.start..loaded.day.end && !loaded.failed }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun finishQualityScroll() { savedStateHandle["qualityTime"] = null }

    /** 詳細を開いている区間（null なら一覧）。プロセスを作り直しても開いたままにする */
    private val focus: StateFlow<String?> = savedStateHandle.getStateFlow(KEY_FOCUS, null)

    /**
     * 区間の詳細の表示
     *
     * 記録が増えたり直されたりしてタイムラインが作り直されても、時間の重なりから同じ区間を探し直して出し続ける。
     * 見つからなくなったら（直された・削除された）、そう伝える。読めなかったときは、見つからないとは言わずに読み直してもらう。
     */
    val detail: StateFlow<TimelineDetail> = combine(focus, selectedEpochDay, dayItems) { focus, date, loaded ->
        val ready = loaded.day != null && loaded.requested == date
        TimelineDetail.resolve(TimelineFocus.decode(focus), if (ready) loaded.items else emptyList(), ready, failed = ready && loaded.failed)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        TimelineDetail.resolve(TimelineFocus.decode(savedStateHandle[KEY_FOCUS]), emptyList(), ready = false)
    )

    /** 区間の詳細を開く（記録なしの区間は開かない） */
    fun openDetail(item: TimelineItem) {
        savedStateHandle[KEY_FOCUS] = TimelineFocus.of(item)?.encode() ?: return
        savedStateHandle[KEY_ENTRY] = false
        reviewOpened()
    }

    /** 区間の詳細を閉じて一覧に戻る */
    fun closeDetail() {
        savedStateHandle[KEY_FOCUS] = null
        savedStateHandle[KEY_ENTRY] = false
        reviewOpened()
    }

    /** 詳細を開いている滞在の、場所のメモ（同じ場所のすべての訪問に共通。なければ null） */
    @OptIn(ExperimentalCoroutinesApi::class)
    val detailPlaceNote: StateFlow<NoteEntity?> = detail
        .map { (it as? TimelineDetail.Shown)?.item?.takeIf { item -> item.isVisit }?.placeId }
        .distinctUntilChanged()
        .flatMapLatest { placeId -> if (placeId == null) flowOf(null) else noteRepository.observeForPlace(placeId) }
        .catch { e ->
            if (e is CancellationException) throw e
            emit(null)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /**
     * 詳細を開いている移動の間の気圧（高度のグラフをならす。移動を開いていない・読めなければ空で、GPS の高さだけを出す）
     *
     * 気圧は位置より遅れて保存されるので、詳細を開いたままでも、届いた・消した気圧を反映する。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val detailPressure: StateFlow<List<PressureSampleEntity>> = detail
        .map { (it as? TimelineDetail.Shown)?.item?.takeIf { item -> item.kind == TimelineItem.Kind.TRIP }?.let { item -> item.startTime to item.endTime } }
        .distinctUntilChanged()
        .flatMapLatest { trip ->
            if (trip == null) return@flatMapLatest flowOf(emptyList())
            // 読めなかったときも、次に開いた移動ではまた読む
            pressureStore.observeBetween(trip.first - PRESSURE_MARGIN_MS, trip.second + PRESSURE_MARGIN_MS).catch { e ->
                if (e is CancellationException) throw e
                android.util.Log.w("MainViewModel", "気圧を読めませんでした", e)
                emit(emptyList())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val detailVisit: Flow<TimelineItem?> =
        detail.map { (it as? TimelineDetail.Shown)?.item?.takeIf { item -> item.isVisit } }.distinctUntilChanged()

    /** 詳細を開いている滞在の場所の名前が分からないとき、その場所と、施設名の調べ具合 */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val detailPlaceLookup: Flow<Pair<Long, PlaceLookup?>?> = combine(
        detailVisit.map { item -> item?.placeId?.takeIf { item.isPlaceUnknown } }, dayTimeline
    ) { placeId, day -> placeId?.let { it to (it in PlacePoiNamer.leftPlaceIds(day?.entries.orEmpty())) } }
        .distinctUntilChanged()
        .flatMapLatest { target ->
            target?.let { (placeId, hasLeft) -> timelineRepository.observePlaceLookup(placeId, hasLeft).map { placeId to it } } ?: flowOf(null)
        }

    /** 詳細を開いている滞在の場所に付けた「合っている」「現在の候補ではない」（滞在を開いていなければ null） */
    @OptIn(ExperimentalCoroutinesApi::class)
    val detailPlaceCheck: StateFlow<PlaceCheck?> = combine(detailVisit, confirmations, detailPlaceLookup) { item, marks, lookup -> Triple(item, marks, lookup) }
        .mapLatest { (item, marks, lookup) ->
            item?.let {
                val named = it.placeId != null && it.isPlaceNamed && timelineRepository.isNamedVisit(it.placeId, it.startTime, it.endTime)
                val reasons = dayTimeline.value?.let { day -> quality.placeReasons(day.day, day.entries, it.startTime, clock.zone()) }.orEmpty()
                PlaceCheck.of(it, marks, named, reasons) { id -> timelineRepository.getPlace(id)?.displayName }
                    .copy(lookup = lookup?.takeIf { (placeId, _) -> placeId == it.placeId }?.second)
            }
        }
        .catch { e ->
            if (e is CancellationException) throw e
            emit(null)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** 詳細を開いている区間の、確かめてほしいこと（「記録の確認」の候補と同じもの。なければ null） */
    val detailQuestion: StateFlow<DetailQuestion?> = combine(
        detail.map { (it as? TimelineDetail.Shown)?.item }.distinctUntilChanged(), qualityIssues, confirmations
    ) { item, found, marks -> item?.let { DetailQuestion.of(it, found?.second.orEmpty(), marks) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    // メインMAP用の位置情報（移動区間の経路 + 滞在中心）
    val filteredMapLocations: StateFlow<List<LocationEntity>> = timelineItems
        .map { items ->
            items.sortedBy { it.startTime }.flatMap { item ->
                if (item.isVisit) item.locations.take(1) else item.locations
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // 1日のサマリー（統計画面・Webhook と同じ集計）
    val daySummary: StateFlow<DaySummary> = dayTimeline
        .map { timeline -> timeline?.let { DaySummaries.of(it.entries, it.day.nextDayStart) } ?: DaySummary() }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = DaySummary()
        )

    private val _notices = MutableSharedFlow<EditNotice>(extraBufferCapacity = 4)

    /** 編集のお知らせ（取り消しボタン付きのスナックバー） */
    val notices: SharedFlow<EditNotice> = _notices.asSharedFlow()

    /**
     * 編集を行い、取り消せるお知らせを出す（保存できなければ、同じ内容でやり直せるお知らせを出す）
     */
    private fun edit(message: String, block: suspend () -> Long?) {
        viewModelScope.launch {
            val editId = _notices.guardEdit(retry = { edit(message, block) }) { block() }.getOrNull()
            if (editId != null) _notices.emit(EditNotice(message, editId))
        }
    }

    /**
     * 編集を取り消す（スナックバーの「元に戻す」）
     */
    fun undo(editId: Long) {
        viewModelScope.launch {
            val result = _notices.guardEdit(retry = { undo(editId) }) { timelineRepository.undo(editId) }.getOrNull() ?: return@launch
            _notices.emit(
                when (result) {
                    is UndoResult.Done -> EditNotice(txt(R.string.undone))
                    is UndoResult.Blocked -> EditNotice(result.reason)
                }
            )
        }
    }

    /**
     * 場所の名前・種別を設定（[external] は名前を候補から選んだ施設の出どころ。自由入力なら null。
     * [autoPoiDismissed] は自動取得の施設名を使わないか）
     */
    fun renamePlace(item: TimelineItem, name: String?, category: String, external: ExternalPlaceRef?, autoPoiDismissed: Boolean) {
        val placeId = item.placeId ?: return
        // 滞在の範囲は変えないので、開いている間に滞在の終わりが変わっていても保存する
        saveVisit(emptyList()) {
            val editId = timelineRepository.renamePlace(placeId, name, category, external, autoPoiDismissed) ?: return@saveVisit null
            // この滞在で名前（店）を選んだのだから、滞在先も合っている（自動で決めた場所として聞き直さない）
            val mark = if (name == null || item.isPlaceChosen) null else {
                timelineRepository.confirm(shownDateNow(), Confirmations.Target(ConfirmationEntity.VISIT, item.startTime, item.endTime, placeId = placeId))
            }
            revertible(txt(R.string.place_changes_saved)) {
                if (undoQuietly(editId)) {
                    mark?.let { timelineRepository.clearConfirmations(listOf(it)) }
                    _notices.emit(EditNotice(txt(R.string.undone)))
                }
            }
        }
    }

    /**
     * 移動手段を修正する（[mode] が null なら自動判定に戻す）
     */
    /**
     * 移動手段を直す（[choice] が null なら、手段も乗り物も自動判定に戻す）
     *
     * 「電車」「車」を選んだときは、乗り物の手直しも同じ編集として残す（「元に戻す」でどちらも戻る）。
     * もともと「車/電車」だった移動で乗り物だけを選んだときは、移動手段は直さない。
     * 推定した移動（「乗り物（推定）」）は、移動手段も直して推定を外す（推定のままでは乗り物を出さないため）。
     */
    fun correctTripMode(item: TimelineItem, choice: TripModeChoice?) {
        val correction = TripModeChoice.correctionFor(item, choice) ?: return
        val message = when {
            choice == null -> txt(R.string.back_to_the_apps_result)
            choice.vehicle != null -> txt(R.string.changed_to, choice.label)
            else -> txt(R.string.travel_mode_changed)
        }
        edit(message) { timelineRepository.correctTrip(item.startTime, item.endTime, correction, item.tripTitle) }
    }

    private val routeLookupEnabled: StateFlow<Boolean> = timelineSettingsStore.routeLookupEnabled

    /** 地図で調べ直せる移動か（設定がオンで、調べる移動のとき） */
    fun canRelookup(item: TimelineItem): Boolean =
        routeLookupEnabled.value && item.mode == MovementMode.VEHICLE && tripSegmentOf(item)?.let(TripRouteNamer::isEligible) == true

    /** 電車か車かと経由を地図で調べ直す */
    fun relookupTrip(item: TimelineItem) {
        val trip = tripSegmentOf(item) ?: return
        val message = when (tripRouteNamer.relookup(trip)) {
            TripRouteNamer.RelookupResult.STARTED -> txt(R.string.checking_again_on_the_map)
            TripRouteNamer.RelookupResult.ALREADY_RUNNING -> txt(R.string.this_trip_is_being_checked_now)
            TripRouteNamer.RelookupResult.DISABLED -> txt(R.string.automatic_train_or_car_detection_is_off)
            TripRouteNamer.RelookupResult.NOT_ELIGIBLE -> txt(R.string.this_trip_cant_be_checked)
            TripRouteNamer.RelookupResult.RESTING -> txt(R.string.the_map_server_is_busy_try_again_in_a)
            TripRouteNamer.RelookupResult.LIMIT_REACHED -> txt(R.string.no_more_checks_today_daily_limit)
        }
        viewModelScope.launch { _notices.emit(EditNotice(message)) }
    }

    /** 表示中の日の、[item] に当たる移動 */
    private fun tripSegmentOf(item: TimelineItem): TripSegment? =
        dayTimeline.value?.entries?.firstNotNullOfOrNull { entry ->
            (entry.segment as? TripSegment)?.takeIf { it.startTime == item.startTime && it.endTime == item.endTime }
        }

    // ============================================================
    // 滞在の修正
    // ============================================================

    /** 表示中の日の区間（古い順） */
    private fun chronologicalItems(): List<TimelineItem> = timelineItems.value.sortedBy { it.startTime }

    /** 滞在の前後の滞在（間に移動・記録なしを挟んでよい） */
    fun neighborsOf(item: TimelineItem): VisitNeighbors {
        val items = chronologicalItems()
        val index = items.indexOfFirst { it.kind == item.kind && it.startTime == item.startTime }
        if (index < 0) return VisitNeighbors(null, null)
        return VisitNeighbors(
            previous = items.subList(0, index).lastOrNull { it.isVisit },
            next = items.subList(index + 1, items.size).firstOrNull { it.isVisit }
        )
    }

    /** 表示中の日の区切り（読み終えていれば、タイムラインと同じ保存した日に合わせた区切り） */
    private fun selectedDay(): TimelineDay {
        val epochDay = selectedEpochDay.value
        return dayTimeline.value?.takeIf { it.requested == epochDay }?.day
            ?: TimelineDay.of(shownDateNow(), zone())
    }

    /** 表示する日の日付（選んだ日。null なら今日） */
    private fun shownDateNow(): LocalDate = selectedEpochDay.value?.let(LocalDate::ofEpochDay) ?: today.value

    private fun label(item: TimelineItem) = item.placeName ?: PlaceEntity.UNKNOWN_PLACE_NAME

    private fun range(start: Long, end: Long) = EditHistory.timeRangeLabel(start, end, clock.zone())

    private val _visitSave = MutableStateFlow<VisitSave>(VisitSave.Idle)

    /** 滞在・場所の編集画面の、保存の状態 */
    val visitSave: StateFlow<VisitSave> = _visitSave.asStateFlow()

    /** 続きの画面を閉じるまで出さずにおくお知らせ（編集画面に隠れて「元に戻す」を見落とさないように） */
    private var heldNotice: EditNotice? = null

    /** 編集画面を閉じた・別の編集画面へ移った（前の編集の結果を残さない。[finished] なら、待たせていたお知らせを出す） */
    fun leaveVisitEdit(finished: Boolean) {
        if (_visitSave.value != VisitSave.Saving) _visitSave.value = VisitSave.Idle
        if (!finished) return
        heldNotice?.let { notice -> viewModelScope.launch { _notices.emit(notice) } }
        heldNotice = null
    }

    /**
     * 編集画面の内容を保存する（結果は [visitSave] に流し、保存できたら「元に戻す」付きのお知らせを出す）
     *
     * 開いている間に [targets] が変わっていたら（記録が増えた・別の画面で直した）、保存せずに読み直してもらう。
     *
     * @param next 保存したあと、続けて滞在先を選ぶ滞在の始まり
     * @param check 保存する直前に、今の一覧での [targets] で編集の内容を確かめ直す（保存できなければ、そのわけを返す）
     * @param save 今の一覧での [targets] を受け取って保存し、お知らせを返す（場所が消されていれば null）
     */
    private fun saveVisit(
        targets: List<TimelineItem>,
        next: Long? = null,
        check: (List<TimelineItem>) -> VisitSave? = { null },
        save: suspend (List<TimelineItem>) -> EditNotice?
    ) {
        if (_visitSave.value.isBusy) return
        _visitSave.value = VisitSave.Saving
        viewModelScope.launch {
            _visitSave.value = try {
                val current = unchanged(targets, chronologicalItems())
                val refused = if (current == null) VisitSave.Stale else check(current)
                val notice = if (current == null || refused != null) null else save(current)
                when {
                    refused != null -> refused
                    notice == null -> VisitSave.Failed(txt(R.string.the_place_wasnt_found_choose_again))
                    else -> {
                        // 続けて別の編集をするときは、最後の編集のお知らせだけを出す（前の編集は、編集の履歴から取り消せる）
                        heldNotice = notice.takeIf { next != null }
                        if (next == null) _notices.emit(notice)
                        VisitSave.Saved(next)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("MainViewModel", "編集を保存できませんでした", e)
                VisitSave.Failed("保存できませんでした（${e.message ?: e.javaClass.simpleName}）。入力した内容は残っています")
            }
        }
    }

    /**
     * 滞在の編集を保存せずに当ててみて、その日の区間（時刻順）を返す
     *
     * 記録を読むのは初めに使うときの1回だけ。計算できなければ null を返す（画面では、保存した後に決まることを伝える）。
     */
    fun visitPreview(): suspend (VisitEdit) -> List<TimelineItem>? {
        val date = shownDateNow()
        val previewer = viewModelScope.async(start = CoroutineStart.LAZY) { previewing { timelineRepository.visitPreviewer(date, zone()) } }
        return { edit -> previewing { previewer.await()?.preview(edit)?.map { it.toTimelineItem() } } }
    }

    private suspend fun <T> previewing(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w("MainViewModel", "編集の見通しを計算できませんでした", e)
        null
    }

    /** 到着・出発を置ける範囲（表示中の日の中で、今まで） */
    fun retimeRange(): TimeRange = VisitEdits.retimeRange(selectedDay().let { TimeRange(it.start, it.end) }, clock.millis())

    /** 前の滞在から [item] までと、[item] から次の滞在までの区間（時刻順。相手がいなければ空） */
    fun joinableParts(item: TimelineItem): Pair<List<TimelineItem>, List<TimelineItem>> {
        val items = chronologicalItems()
        val (previous, next) = neighborsOf(item)
        fun between(from: TimelineItem, to: TimelineItem) = items.filter { it.startTime >= from.startTime && it.startTime <= to.startTime }
        return previous?.let { between(it, item) }.orEmpty() to next?.let { between(item, it) }.orEmpty()
    }

    /**
     * 滞在を [at] で2つに分割する（前半はいまの場所のまま、後半は位置から場所を当てはめ直す）
     *
     * @param chooseSecond 分割したあと、続けて後半の滞在先を選ぶか
     */
    fun splitVisit(item: TimelineItem, at: Long, chooseSecond: Boolean = false) = saveVisit(
        listOf(item), next = at.takeIf { chooseSecond },
        check = { (current) ->
            val range = VisitEdits.splitRange(current.span)
            if (range != null && at in range.start..range.end) null else VisitSave.Failed(txt(R.string.choose_another_time_to_split_each_part))
        }
    ) { (current) ->
        val editId = timelineRepository.correctVisits(
            VisitEdits.split(current.span, at), txt(R.string.stay_at_1_2, range(at, at).substringBefore(txt(R.string.time_range_separator)), label(current))
        )
        EditNotice(txt(R.string.split_the_stay_into_two), editId)
    }

    /**
     * 滞在の時刻を直す（場所はいまの場所のまま）
     *
     * 直せない時刻は画面が先に止めるが、保存する直前にも同じ決まりで確かめ直す。時刻を動かすと隣の区間も置き換わるので、
     * 変わる範囲の全体が、画面を開いたときの一覧 [seen] と同じことも確かめる。
     */
    fun retimeVisit(item: TimelineItem, start: Long, end: Long, seen: List<TimelineItem>) = saveVisit(
        listOf(item),
        check = { (current) ->
            val allowed = retimeRange()
            val problem = VisitEdits.retimeProblem(current.span, start, if (current.isOngoing) current.endTime else end, allowed)
            val edit = VisitEdits.retime(current.span, start, end)
            when {
                problem != null -> VisitSave.Failed(retimeProblemText(problem, current.isOngoing, allowed, zone()))
                edit == null -> VisitSave.Failed(txt(R.string.the_time_hasnt_changed))
                !sameWithin(edit.range, seen, chronologicalItems()) -> VisitSave.Stale
                else -> null
            }
        }
    ) { (current) ->
        val edit = checkNotNull(VisitEdits.retime(current.span, start, end))
        val saved = edit.corrections.single()
        val editId = timelineRepository.correctVisits(
            edit, txt(R.string.time_change, range(current.startTime, current.endTime), range(saved.startTime, saved.endTime), label(current))
        )
        EditNotice(txt(R.string.changed_the_time_of_the_stay), editId)
    }

    /**
     * 続いた区間 [parts]（初めと終わりが滞在）を、1つの滞在に結合する（間の移動・記録なしも滞在になる。位置の記録は消さない）
     *
     * @param keep 場所を残す滞在（初めか終わりのどちらか）
     */
    fun joinVisits(parts: List<TimelineItem>, keep: TimelineItem) = saveVisit(parts) { current ->
        val kept = if (keep.startTime == parts.first().startTime) current.first() else current.last()
        EditNotice(txt(R.string.joined_the_stays), saveJoin(current.first(), current.last(), kept))
    }

    private suspend fun saveJoin(first: TimelineItem, second: TimelineItem, keep: TimelineItem): Long = timelineRepository.correctVisits(
        VisitEdits.join(first.span, second.span, keep.placeId), txt(R.string.n2_stays_1, range(first.startTime, second.endTime), label(keep))
    )

    /**
     * 移動をなかったことにする（前後の滞在と結合して1つの滞在にする。場所は長い方のもの）
     */
    fun tripToStay(trip: TimelineItem) {
        val items = chronologicalItems()
        val index = items.indexOfFirst { it.kind == trip.kind && it.startTime == trip.startTime }
        val previous = items.getOrNull(index - 1)?.takeIf { it.isVisit }
        val next = items.getOrNull(index + 1)?.takeIf { it.isVisit }
        when {
            previous != null && next != null -> edit(txt(R.string.joined_the_stays)) {
                saveJoin(previous, next, if (VisitEdits.longer(previous.span, next.span) == previous.span) previous else next)
            }
            // 片側だけに滞在があれば、その滞在を移動の時間まで広げる
            previous != null -> edit(txt(R.string.turned_the_trip_into_a_stay)) {
                timelineRepository.correctVisits(
                    VisitEdits.join(previous.span, trip.span, previous.placeId), txt(R.string.trip_stay, range(trip.startTime, trip.endTime), label(previous))
                )
            }
            next != null -> edit(txt(R.string.turned_the_trip_into_a_stay)) {
                timelineRepository.correctVisits(
                    VisitEdits.join(trip.span, next.span, next.placeId), txt(R.string.trip_stay, range(trip.startTime, trip.endTime), label(next))
                )
            }
        }
    }

    /** [item] と同じ場所へ、ほかに来た回数 */
    suspend fun otherVisits(item: TimelineItem): Int = stayFixes.otherVisits(item)

    /** 前に行った場所 [placeId] にする（[everyVisit] は、同じ場所へのほかの訪問も変えるか。[StayFixes] を参照） */
    fun assignPlace(item: TimelineItem, placeId: Long, everyVisit: Boolean? = null) = fixPlace(item) { stayFixes.assignPlace(it, placeId, everyVisit) }

    /** 近くの施設 [facility] にする */
    fun assignFacility(item: TimelineItem, facility: PoiCandidate, everyVisit: Boolean? = null) =
        fixPlace(item) { stayFixes.assignFacility(it, facility, everyVisit, shownDateNow()) }

    /** 新しい場所 [place] にする */
    fun assignNewPlace(item: TimelineItem, place: NewPlace, everyVisit: Boolean? = null) =
        fixPlace(item) { stayFixes.assignNew(it, place, everyVisit, shownDateNow()) }

    private fun fixPlace(item: TimelineItem, fix: suspend (TimelineItem) -> PlaceFix?) = saveVisit(listOf(item)) { (current) ->
        fix(current)?.let { done ->
            revertible(txt(R.string.changed_the_place_of_the_stay)) {
                _notices.emit(EditNotice(stayFixes.revert(done)?.reason ?: txt(R.string.undone)))
            }
        }
    }

    /** 編集を取り消す（取り消せないときだけ、理由を知らせる。取り消せたか） */
    private suspend fun undoQuietly(editId: Long): Boolean {
        val blocked = timelineRepository.undo(editId) as? UndoResult.Blocked ?: return true
        _notices.emit(EditNotice(blocked.reason))
        return false
    }

    /** 印を付けて、元に戻せるお知らせを出す（編集の記録には残さない） */
    private fun <T : Any> judge(message: String, revert: suspend (T) -> Unit, block: suspend () -> T?) {
        viewModelScope.launch {
            val done = _notices.guardEdit(retry = { judge(message, revert, block) }) { block() }.getOrNull() ?: return@launch
            _notices.emit(revertible(message) { revert(done) })
        }
    }

    /** 編集の記録ではなく [revert] で元に戻すお知らせ */
    private fun revertible(message: String, revert: suspend () -> Unit) =
        EditNotice(message, revert = { viewModelScope.launch { _notices.guardEdit(retry = null) { revert() } } })

    private fun correctMessage(item: TimelineItem) = if (item.isPlaceUnknown) KEPT_UNKNOWN_PLACE else txt(R.string.confirmed_as_correct, label(item))

    private fun placeTarget(item: TimelineItem) =
        Confirmations.Target(ConfirmationEntity.VISIT, item.startTime, item.endTime, placeId = item.placeId)

    /** 自動で当てはめた滞在先で合っている、と記録する（次からの場所の選び方にも生かす） */
    fun markPlaceCorrect(item: TimelineItem) {
        if (item.placeId == null) return
        judge(correctMessage(item), { id: Long -> timelineRepository.clearConfirmations(listOf(id)) }) {
            timelineRepository.confirm(shownDateNow(), placeTarget(item))
        }
    }

    /** 詳細で聞いた判定（移動手段・場所を決めていない滞在など）で合っている、と記録する */
    fun markQuestionCorrect(question: DetailQuestion) =
        answer(question.issue.title?.let { txt(R.string.confirmed_as_correct, it) } ?: txt(R.string.confirmed_this_stay_as_correct), Confirmations.of(question.issue))

    /** 詳細で聞いたことに今回は答えない（記録の確認の「保留」に移す） */
    fun holdQuestion(question: DetailQuestion) = answer(txt(R.string.put_off_for_later), Confirmations.skipOf(question.issue))

    private fun answer(message: String, target: Confirmations.Target) =
        judge(message, { id: Long -> timelineRepository.clearConfirmations(listOf(id)) }) { timelineRepository.confirm(shownDateNow(), target) }

    /** [markPlaceCorrect] と同じことを、「滞在先を変更」の画面から行う（画面は [visitSave] で閉じる） */
    fun confirmPlace(item: TimelineItem) = saveVisit(listOf(item)) { (current) ->
        val id = timelineRepository.confirm(shownDateNow(), placeTarget(current))
        id?.let { revertible(correctMessage(current)) { timelineRepository.clearConfirmations(listOf(it)) } }
    }

    /** 自動で判定した移動手段で合っている、と記録する */
    fun markModeCorrect(item: TimelineItem) =
        judge(txt(R.string.confirmed_as_correct, item.mode?.label), { id: Long -> timelineRepository.clearConfirmations(listOf(id)) }) {
            timelineRepository.confirm(shownDateNow(), Confirmations.Target(ConfirmationEntity.TRIP, item.startTime, item.endTime, mode = item.mode?.name))
        }

    /** 滞在先を決めずに、記録の確認の「保留」に移す（記録は変えない） */
    fun holdPlace(item: TimelineItem) = saveVisit(listOf(item)) { (current) ->
        val id = openPlaceIssue(current)?.let { timelineRepository.confirm(shownDateNow(), Confirmations.skipOf(it)) }
        id?.let { revertible(txt(R.string.put_off_for_later)) { timelineRepository.clearConfirmations(listOf(it)) } }
    }

    /** 自動で当てはめた滞在先ではない（どこかは決めない）、と記録して選び直す */
    fun markPlaceWrong(item: TimelineItem) = saveVisit(listOf(item)) { (current) ->
        val rejection = current.placeId?.let { timelineRepository.rejectPlace(shownDateNow(), TimeRange(current.startTime, current.endTime), it) }
        rejection?.let { revertible(txt(R.string.noted_that_it_wasnt, label(current))) { timelineRepository.undoRejection(it) } }
    }

    /** 滞在先の「この場所ではない」を取り消す */
    fun restorePlace(item: TimelineItem, denied: PlaceCheck.Denied) {
        viewModelScope.launch {
            _notices.guardEdit(retry = { restorePlace(item, denied) }) {
                timelineRepository.undoRejection(PlaceRejection(TimeRange(item.startTime, item.endTime), denied.markIds))
            }
        }
    }

    /** 自動で決めた路線で合っている、と決める（次からの路線の選び方にも生かす） */
    fun markRailCorrect(check: RailCheck) = decideRail(check, txt(R.string.confirmed_the_rail_line_as_correct)) { RailRides.correct(it, RailOption(check.ride.legs)) }

    /** 今の路線ではない、と決める（[instead] は [RailCheck.choices] の番号。分からなければ null） */
    fun markRailWrong(check: RailCheck, instead: Int?) {
        val choice = instead?.let { check.choices.getOrNull(it) ?: return }
        val message = if (choice == null) txt(R.string.noted_that_it_wasnt_this_line) else txt(R.string.remembered_as, choice.first)
        decideRail(check, message) {
            when {
                check.current != null -> RailRides.wrong(it, RailOption(check.ride.legs), choice?.second)
                choice != null -> RailRides.correct(it, choice.second)
                else -> emptyList()
            }
        }
    }

    /** この移動は鉄道ではない、と決める */
    fun markNotRail(check: RailCheck) = decideRail(check, txt(R.string.removed_the_rail_line)) { RailRides.NOT_RAIL }

    private fun decideRail(check: RailCheck, message: String, verdicts: (RailNetwork) -> List<RailVerdict>) {
        judge(message, { ids: List<Long> -> timelineRepository.clearRailDecisions(ids) }) {
            timelineRepository.decideRail(check.ride.start, check.ride.end, verdicts(rails.network()))
        }
    }

    /** 路線に付けた答えを消して、自動の判定に戻す */
    fun resetRail(check: RailCheck) {
        viewModelScope.launch { _notices.guardEdit(retry = { resetRail(check) }) { timelineRepository.clearRailDecisions(check.clearIds) } }
    }

    /**
     * 滞在 [item] をやめて、前後の移動の一部にする（この日のこの時間だけ。位置の記録は消さない）
     *
     * どの移動に含まれるかは前後の区間で決まるので、前後も画面を開いたときの一覧 [seen] と同じことを確かめる。
     */
    fun visitToTrip(item: TimelineItem, seen: List<TimelineItem>) = saveVisit(
        listOf(item),
        check = { (current) ->
            val around = aroundVisit(item, seen).let { TimeRange(it.first().startTime, it.last().endTime) }
            when {
                current.isOngoing -> VisitSave.Failed(txt(R.string.cant_be_changed_during_the_stay_choose))
                !sameWithin(around, seen, chronologicalItems()) -> VisitSave.Stale
                else -> null
            }
        }
    ) { (current) ->
        val editId = timelineRepository.correctVisits(
            tripEdit(current, chronologicalItems()), txt(R.string.stay_part_of_the_trip, range(current.startTime, current.endTime), label(current))
        )
        EditNotice(txt(R.string.made_it_part_of_the_trip), editId)
    }

    /** 移動 [trip] の一部にした滞在を、滞在に戻す */
    fun restoreStays(trip: TimelineItem) = edit(txt(R.string.turned_it_back_into_a_stay)) {
        timelineRepository.restoreStays(TimeRange(trip.startTime, trip.endTime), txt(R.string.stay_merged_into_a_trip_stay, range(trip.startTime, trip.endTime)))
    }

    /**
     * 滞在の修正を消して自動判定に戻す
     */
    fun resetVisit(item: TimelineItem) = saveVisit(listOf(item)) { (current) ->
        val editId = timelineRepository.correctVisits(
            TimeRange(current.startTime, current.endTime), emptyList(), txt(R.string.manual_choice_automatic, range(current.startTime, current.endTime), label(current))
        )
        EditNotice(txt(R.string.back_to_the_apps_result), editId)
    }

    // ============================================================
    // 写真
    // ============================================================

    /**
     * 写真を区間から外す（自動で付いた写真は外した印を付け、追加した写真は追加をやめる）
     */
    fun removePhoto(photo: LinkedPhoto) {
        edit(if (photo.attached) txt(R.string.stopped_adding_photos) else txt(R.string.removed_the_photo)) {
            timelineRepository.editPhotos(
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
        }
    }

    /** メモを書くシート（書きかけの文は、画面を回してもプロセスを作り直しても残す） */
    val noteEditor = NoteEditor(savedStateHandle)

    /** タグの候補（付けているタグを除くのは画面の側） */
    val allNotes: StateFlow<List<NoteEntity>> = noteRepository.observeAll()
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** この日のメモを書く・直す（[addTag] ならタグの欄から始める） */
    fun editDayNote(addTag: Boolean = false) {
        // メモがまだ届いていない日で開くと、あるはずのメモが空で出て、保存すると上書きになる
        val loaded = dayItems.value.takeIf { it.requested == selectedEpochDay.value && it.day != null } ?: return
        noteEditor.open(NoteDraft.day(loaded.day!!, loaded.dayNote).copy(addingTag = addTag))
    }

    /** 訪問・移動のメモを書く・直す（[note] が null なら新しく書く） */
    fun editItemNote(item: TimelineItem, note: NoteEntity?) {
        if (item.isGap) return
        noteEditor.open(NoteDraft.item(item, selectedDay().date, zone(), note))
    }

    /** 詳細を開いている滞在の、場所のメモを直す */
    fun editPlaceNote(note: NoteEntity) {
        viewModelScope.launch {
            note.placeId?.let { timelineRepository.getPlace(it) }?.let { noteEditor.open(NoteDraft.place(it, note)) }
        }
    }

    /** 付け先がなくなったメモの中身を直す */
    fun editLooseNote(note: NoteEntity) = noteEditor.open(NoteDraft.loose(note, looseNoteTitle(note, zone())))

    /** シートの内容を保存して閉じる */
    fun saveNote(draft: NoteDraft) {
        noteEditor.close()
        edit(if (draft.clears) txt(R.string.note_deleted) else txt(R.string.note_saved)) { noteRepository.save(draft.toEntity()) }
    }

    fun deleteNote(draft: NoteDraft) {
        noteEditor.close()
        edit(txt(R.string.note_deleted)) { noteRepository.delete(draft.toEntity()) }
    }

    fun deleteNote(note: NoteEntity) = edit(txt(R.string.note_deleted)) { noteRepository.delete(note) }

    /** 付け先がなくなったメモを、選んだ訪問・移動に付け直す */
    fun attachNote(note: NoteEntity, item: TimelineItem) {
        val target = NoteDraft.item(item, selectedDay().date, zone(), null)
        edit(txt(R.string.note_reassigned)) {
            noteRepository.save(
                note.copy(
                    target = target.target, localDate = target.localDate, startTime = target.startTime, endTime = target.endTime,
                    placeId = target.placeId, label = target.label
                )
            )
        }
    }

    /** 付け先がなくなったメモを、この日のメモにする（この日のメモがまだないときだけ） */
    fun moveNoteToDay(note: NoteEntity) {
        val day = selectedDay()
        edit(txt(R.string.made_it_the_note_for_this_day)) {
            noteRepository.save(
                note.copy(
                    target = NoteEntity.DAY, localDate = day.date.toEpochDay(), startTime = day.start, endTime = day.end,
                    placeId = null, label = null
                )
            )
        }
    }

    /** 画面を作り直した直後は、その日の読み込みを待ってから同じ滞在か確かめる。 */
    internal suspend fun resolveVisit(key: String): TimelineItem? {
        val loaded = combine(selectedEpochDay, dayItems) { requested, loaded ->
            loaded.takeIf { it.requested == requested && (it.day != null || it.failed) }
        }.first { it != null } ?: return null
        val item = if (loaded.failed) null else loaded.items.findVisit(key)
        if (item == null) {
            _notices.emit(EditNotice(if (loaded.failed) txt(R.string.load_the_records_again_then_retry) else txt(R.string.the_stay_wasnt_found_choose_the_stay)))
        }
        return item
    }

    /** 編集画面を開いている間に変わった滞在を、今の一覧から探し直す（時間がいちばん重なる滞在。なければ null） */
    internal fun reloadVisit(item: TimelineItem): TimelineItem? {
        val visits = timelineItems.value.filter { it.isVisit }
        val found = visits.findVisit(item.visitKey)
            ?: visits.filter { it.startTime < item.endTime && it.endTime > item.startTime }
                .maxByOrNull { minOf(it.endTime, item.endTime) - maxOf(it.startTime, item.startTime) }
        if (found == null) _notices.tryEmit(EditNotice(txt(R.string.the_stay_wasnt_found_choose_the_stay)))
        return found
    }

    /** 保存した編集が一覧に出るのを待って、[start] に始まる滞在を返す（出てこなければ null） */
    internal suspend fun awaitVisitAt(start: Long): TimelineItem? = withTimeoutOrNull(EDIT_RESULT_TIMEOUT_MS) {
        timelineItems.map { items -> items.firstOrNull { it.isVisit && it.startTime == start } }.first { it != null }
    }

    /** 写真選択で選んだ写真を滞在に付ける（撮影時刻に関係なく）。 */
    internal fun attachPickedPhotos(key: String?, uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            if (key == null) _notices.emit(EditNotice(txt(R.string.choose_the_stay_to_add_photos_to_again)))
            else resolveVisit(key)?.let { attachPhotos(it, uris) }
        }
    }

    private fun attachPhotos(item: TimelineItem, uris: List<Uri>) {
        if (uris.isEmpty()) return
        edit(txtCount(R.plurals.added_photos, uris.size, uris.size)) {
            val overrides = uris.map { uri ->
                PhotoOverrideEntity(
                    uri = uri.toString(),
                    kind = PhotoOverrideEntity.KIND_ATTACH,
                    takenAt = devicePhotos.adoptPicked(uri),
                    startTime = item.startTime,
                    endTime = item.endTime,
                    placeId = item.placeId,
                    createdAt = 0
                )
            }
            timelineRepository.editPhotos(
                overrides.map { it.uri },
                overrides,
                txt(R.string.photos_unassigned, EditHistory.timeRangeLabel(item.startTime, item.endTime, clock.zone()), uris.size, label(item))
            )
        }
    }

    /**
     * 滞在の時間に撮った写真のうち、外した写真を戻す
     */
    fun restoreExcludedPhotos(item: TimelineItem) {
        viewModelScope.launch {
            _notices.guardEdit(retry = { restoreExcludedPhotos(item) }) {
                val uris = devicePhotos.excludedBetween(item.startTime, item.endTime)
                if (uris.isEmpty()) {
                    _notices.emit(EditNotice(txt(R.string.no_photos_were_removed_from_this_stay)))
                    return@guardEdit
                }
                val editId = timelineRepository.editPhotos(
                    uris, emptyList(),
                    txt(R.string.photos_hidden_shown, EditHistory.timeRangeLabel(item.startTime, item.endTime, clock.zone()), uris.size, label(item))
                )
                _notices.emit(EditNotice(txtCount(R.plurals.restored_removed_photos, uris.size, uris.size), editId))
            }
        }
    }

    private val _placeChoices = MutableStateFlow<List<Pair<PlaceEntity, Double>>?>(null)

    /** 滞在先に選べる場所（近い順に、場所と距離。null なら読み込み中） */
    val placeChoices: StateFlow<List<Pair<PlaceEntity, Double>>?> = _placeChoices.asStateFlow()

    private val _facilityChoices = MutableStateFlow<List<PoiCandidate>>(emptyList())

    /** 滞在先に選べる、近くの施設（自動で決められなかったときの候補と、端末内のデータから。なければ空） */
    val facilityChoices: StateFlow<List<PoiCandidate>> = _facilityChoices.asStateFlow()

    /** 候補を調べている滞在の始まり（先に開いた滞在の結果が、あとから届いても出さない） */
    private var choicesFor: Long? = null

    fun loadPlaceChoices(item: TimelineItem) {
        _placeChoices.value = null
        _facilityChoices.value = emptyList()
        choicesFor = item.startTime
        viewModelScope.launch {
            val found = stayFixes.facilities(item)
            if (choicesFor == item.startTime) _facilityChoices.value = found
        }
        viewModelScope.launch {
            val found = stayFixes.places(item)
            if (choicesFor == item.startTime) _placeChoices.value = found
        }
    }

    /** 施設名の自動取得が有効か（有効なら編集ダイアログを開いたときに近くの施設を探す） */
    val poiLookupEnabled: StateFlow<Boolean> = timelineSettingsStore.poiLookupEnabled

    /** 自動取得の設定どおりの検索先と、いちばん狭い半径 */
    val initialNearbyPoiQuery: NearbyPoiQuery
        get() = NearbyPoiQuery(timelineSettingsStore.poiSource.value, PlacePoiNamer.NEARBY_RADII_M.first())

    /** 編集画面の「近くの施設」で最初に使う検索先と半径（自動取得で、その場所を調べる検索先から始める） */
    suspend fun defaultNearbyPoiQuery(placeId: Long?): NearbyPoiQuery =
        placeId?.let { timelineRepository.poiSourceFor(it) }?.let { initialNearbyPoiQuery.copy(source = it) } ?: initialNearbyPoiQuery

    private val _nearbyPoi = MutableStateFlow<NearbyPoiState>(NearbyPoiState.Idle)
    val nearbyPoi: StateFlow<NearbyPoiState> = _nearbyPoi.asStateFlow()

    private var nearbyPoiJob: Job? = null

    /** 探し終えた候補（同じ場所のダイアログを開き直しても、検索先と半径が同じなら問い合わせない） */
    private val nearbyPoiCache = mutableMapOf<Pair<Long, NearbyPoiQuery>, List<PoiCandidate>>()

    /**
     * 場所の近くの施設を探す（名前を候補から選び直すとき用。検索先・半径を切り替えたら探し直す）
     *
     * 前の検索を待たずに切り替えられる（応答の遅い検索先を待っている間も、ほかの検索先の結果を出せる）。
     */
    fun searchNearbyPoi(placeId: Long, query: NearbyPoiQuery) {
        nearbyPoiJob?.cancel()
        if (!timelineSettingsStore.isAllowed(query.source)) {
            _nearbyPoi.value = NearbyPoiState.NeedsConsent(placeId, query)
            return
        }
        nearbyPoiCache[placeId to query]?.let {
            _nearbyPoi.value = NearbyPoiState.Loaded(placeId, it, query)
            return
        }
        _nearbyPoi.value = NearbyPoiState.Loading(placeId, query)
        nearbyPoiJob = viewModelScope.launch {
            _nearbyPoi.value = when (val result = timelineRepository.searchNearbyPoi(placeId, query.source, query.radiusM)) {
                is PoiSearchResult.Found -> {
                    nearbyPoiCache[placeId to query] = result.candidates
                    NearbyPoiState.Loaded(placeId, result.candidates, query)
                }
                PoiSearchResult.Busy -> NearbyPoiState.Busy(placeId, query)
                PoiSearchResult.Failed -> NearbyPoiState.Failed(placeId, query)
            }
        }
    }

    /** 座標を送ることに同意して、[query] の検索先で探す */
    fun allowNearbyPoi(placeId: Long, query: NearbyPoiQuery) {
        timelineSettingsStore.allow(query.source)
        searchNearbyPoi(placeId, query)
    }

    /** 座標を送ることに同意しなかった（探す前に戻す） */
    fun declineNearbyPoi() {
        _nearbyPoi.value = NearbyPoiState.Idle
    }

    /**
     * 編集ダイアログを閉じたときに検索をやめる
     */
    fun clearNearbyPoi() {
        nearbyPoiJob?.cancel()
        _nearbyPoi.value = NearbyPoiState.Idle
        openPlacesJob?.cancel()
        _openPlaces.value = OpenPlacesState()
    }

    /** Open Places API の手動検索が使えるか（APIキーが設定されているか） */
    val openPlacesAvailable: Boolean get() = timelineRepository.isOpenPlacesAvailable

    /** Open Places へ座標を送ることに同意しているか */
    val openPlacesAllowed: Boolean get() = timelineSettingsStore.isAllowed(ExternalPlaceRef.SOURCE_OPEN_PLACES)

    fun allowOpenPlaces() = timelineSettingsStore.allow(ExternalPlaceRef.SOURCE_OPEN_PLACES)

    private val _openPlaces = MutableStateFlow(OpenPlacesState())
    val openPlaces: StateFlow<OpenPlacesState> = _openPlaces.asStateFlow()

    private var openPlacesJob: Job? = null

    /**
     * 「Open Placesで検索」を開いた: 大カテゴリを読み込む（位置は送らない）
     */
    fun openOpenPlaces(placeId: Long) {
        if (_openPlaces.value.placeId == placeId && _openPlaces.value.categories.isNotEmpty()) return
        _openPlaces.value = OpenPlacesState(placeId = placeId)
        viewModelScope.launch {
            val categories = timelineRepository.openPlacesCategories()
            _openPlaces.update { if (it.placeId == placeId) it.copy(categories = categories) else it }
        }
    }

    /**
     * 選んだ大カテゴリで、場所の中心から100m以内の施設を探す（検索ボタン）
     *
     * 検索中に押し直しても、同じ検索を重ねて送らない（同じ場所・カテゴリの結果はしばらく使い回す）。
     */
    fun searchOpenPlaces(placeId: Long, category: String) {
        val current = _openPlaces.value.search
        if (current is OpenPlacesSearch.Loading && current.category == category && openPlacesJob?.isActive == true) return
        openPlacesJob?.cancel()
        _openPlaces.update { it.copy(placeId = placeId, search = OpenPlacesSearch.Loading(category)) }
        openPlacesJob = viewModelScope.launch {
            val search = when (val result = timelineRepository.searchOpenPlaces(placeId, category)) {
                is OpenPlacesResult.Found -> OpenPlacesSearch.Loaded(category, result.places)
                is OpenPlacesResult.Error -> OpenPlacesSearch.Failed(category, result.error)
            }
            _openPlaces.update { if (it.placeId == placeId) it.copy(search = search) else it }
        }
    }

    /** カレンダーで選んだ日を表示する（翌日ボタンと同じく、今日より先は開かない） */
    fun selectDay(date: LocalDate) {
        if (date.isAfter(today.value)) return
        showDay(epochDayOf(date))
    }

    /**
     * 前日に移動
     */
    fun goToPreviousDay() {
        showDay(shownDateNow().minusDays(1).toEpochDay())
    }

    /**
     * 翌日に移動（今日より先には進まない）
     */
    fun goToNextDay() {
        val next = shownDateNow().plusDays(1)
        if (next.isAfter(today.value)) return
        showDay(epochDayOf(next))
    }

    /**
     * 今日に移動
     */
    fun goToToday() {
        showDay(null)
    }

    private fun zone(): ZoneId = clock.zone()

    companion object {
        /** 移動の気圧を、前後にこれだけ広げて読む（端の点の高さを求めるのに、その前後の値が要る） */
        private const val PRESSURE_MARGIN_MS = 5 * 60_000L

        /** 画面の引数: ほかの画面から開いた日と区間（TimelineTarget.encode） */
        const val ARG_TARGET = "target"

        /** 画面の状態に保存する、ほかの画面から開いた詳細のままか */
        private const val KEY_ENTRY = "timeline_entry"
        private const val KEY_REVIEW = "timeline_review"

        /** 画面の状態に保存する、表示中の日（LocalDate の epochDay。null なら今日） */
        private const val KEY_DATE = "timeline_epoch_day"

        /** 画面の状態に保存する、詳細を開いている区間（TimelineFocus.encode） */
        private const val KEY_FOCUS = "timeline_focus"

        /** 保存した編集が一覧に出るのを待つ時間 */
        private const val EDIT_RESULT_TIMEOUT_MS = 10_000L

        /** プル更新の表示を、結果が届かなくても消すまでの時間 */
        private const val PULL_REFRESH_TIMEOUT_MS = 15_000L

        /** 今日（今の時刻を含む日）を確かめ直す間隔（日付・タイムゾーンが変わったことに気づく） */
        private const val TODAY_CHECK_INTERVAL_MS = 60_000L

        /** 記録中に、カレンダーの今日の距離を計算し直す最短の間隔 */
        private const val DAY_RECORDS_LIVE_INTERVAL_MS = 30_000L
    }

    /** 記録なしの区間に、最も重なる途切れの理由を添える */
    private fun TimelineItem.withGapReason(gaps: List<RecordingGap>): TimelineItem {
        if (!isGap) return this
        val gap = gaps.maxByOrNull { minOf(it.end, endTime) - maxOf(it.start, startTime) }
            ?.takeIf { minOf(it.end, endTime) > maxOf(it.start, startTime) }
            ?: return this
        return copy(gapReason = listOfNotNull(gap.reason.label, gap.detail).joinToString(txt(R.string.open_parenthesis)) + if (gap.detail != null) txt(R.string.close_parenthesis) else "")
    }

    /** 移動に、その間に歩いた歩数を添える */
    private fun TimelineItem.withSteps(steps: DaySteps): TimelineItem {
        if (kind != TimelineItem.Kind.TRIP) return this
        return copy(steps = TripSteps.of(steps, startTime, endTime))
    }

    /**
     * 「車/電車」の移動に、乗り物（手で直したもの > Android Auto の接続 > 地図と照らし合わせて見分けたもの > 同じ区間の移動からの推定）と経由した道を添える
     *
     * 手で直した・Android Auto で分かった乗り物が、地図で見分けたものと違うときは、経由も出さない（車の道の名前を電車の経由として出さない）。
     * 乗り物が電車で、点を線路に乗せた経路があれば、地図の線・リプレイはその経路で描く（測った点は recordedLocations に残す）。
     */
    private fun TimelineItem.withRoute(overlay: RouteOverlay, estimates: Map<Long, SectionEstimate>): TimelineItem {
        if (kind != TimelineItem.Kind.TRIP || mode != MovementMode.VEHICLE) return this
        val chosen = TripRoutes.correctedVehicle(overlay.corrections, startTime, endTime)
        val corrected = chosen?.kind
        if (carrier != null) {
            // 飛行機・船は地図と照らし合わせない（前に調べた結果も使わない）。手で直した乗り物だけを優先する
            return if (corrected == null) this else copy(
                vehicleKind = corrected, tripDetail = chosen.detail, isVehicleKindCorrected = true, isFlightInferred = false, isShipInferred = false, inferenceLabel = null, inferenceDescription = null
            )
        }
        if (inferenceLabel != null) return this
        val linked = if (corrected == null) overlay.carLinks.kindOf(startTime, endTime) else null
        val sure = corrected ?: linked
        val record = TripRoutes.findRecord(overlay.routes, startTime, endTime)
        val route = record?.let(TripRoutes::routeOf)
        val estimate = estimates[startTime]?.takeIf { sure == null && route?.kind == null }
        if (sure == null && route == null && estimate == null) return this
        val vehicle = sure ?: route?.kind ?: estimate?.kind
        val onRails = record?.path?.takeIf { vehicle == VehicleKind.TRAIN }
            ?.let(RailPaths::decode)
            ?.let { RailPaths.apply(locations, it) }
            ?.takeIf { it !== locations }
        return copy(
            vehicleKind = vehicle,
            tripDetail = chosen?.detail,
            isVehicleKindCorrected = corrected != null,
            isCarLinked = linked != null,
            vehicleEstimate = estimate,
            routeVia = route?.takeIf { it.kind == vehicle }?.viaLabel,
            routeUndecidedReason = if (vehicle == null) RouteEvidence.decode(record?.evidence)?.undecidedReason() else null,
            locations = onRails ?: locations,
            recordedLocations = if (onRails != null) locations else null
        )
    }

    /** 飛行機の途切れた区間を、地球の丸みに沿った弧でつなぐ（測った点は recordedLocations に残す） */
    private fun TimelineItem.withFlightPath(): TimelineItem {
        if (!isFlight) return this
        val path = FlightPaths.arc(locations)
        return if (path === locations) this else copy(locations = path, recordedLocations = recordedLocations ?: locations)
    }

    /**
     * 移動に、乗った鉄道の路線を添える
     *
     * 経由の表示は、移動全体で路線どうしを比べて選んだほうにそろえる（[RailCheck.via]）。
     */
    private fun TimelineItem.withRail(checks: Map<Long, RailCheck>): TimelineItem {
        if (kind != TimelineItem.Kind.TRIP || mode != MovementMode.VEHICLE) return this
        val check = checks[startTime]?.takeIf { it.ride.end == endTime } ?: return this
        if (!check.confirmed && carrier != null) return this
        if (!check.confirmed && vehicleKind == VehicleKind.ROAD_VEHICLE) return this
        val isTrain = check.confirmed || vehicleKind == VehicleKind.TRAIN
        return copy(
            rail = check,
            routeVia = if (isTrain) check.via(routeVia) else routeVia,
            // 乗っている間は、通り過ぎた駅を降りた駅のように見せない
            railSpan = check.span.takeIf { isTrain && !isOngoing }
        )
    }

    /**
     * 取り込んだ区間に印を付け、移動には取り込み元の細かい種類（飛行機・バスなど）と乗り物を添える
     *
     * 手で直した移動手段・乗り物があれば取り込み元の種類は出さない（「バス」を「車」に直したら「車」にする）。
     * 地図と照らし合わせて見分けた乗り物と食い違うときも出さない。
     */
    private fun TimelineItem.withImported(overlay: RouteOverlay): TimelineItem {
        if (isGap) return this
        val source = ImportedTimeline.source(overlay.imported, startTime, endTime, isVisit)
            ?: return if (overlay.imported.isEmpty()) this else copy(isImported = true)
        val type = ImportedTripTypes.of(source.sourceType)?.takeIf { kind == TimelineItem.Kind.TRIP }
        val usable = type != null && !isModeCorrected && !isVehicleKindCorrected && (vehicleKind == null || vehicleKind == type.vehicleKind)
        return copy(
            isImported = true,
            tripDetail = if (isVehicleKindCorrected) tripDetail else type?.detail?.takeIf { usable },
            vehicleKind = vehicleKind ?: type?.vehicleKind?.takeIf { usable && mode == MovementMode.VEHICLE },
            // 取り込み元で乗り物が分かっているなら、決めきれなかったわけは出さない
            routeUndecidedReason = routeUndecidedReason?.takeIf { type?.vehicleKind == null }
        )
    }

    /**
     * エンジンの出力を表示用モデルへ変換
     */
    /** メモの付け先としての区間（記録なしには付けないので、どのメモとも合わない種類にする） */
    private fun TimelineEntry.toNoteSegment(): Notes.Segment = when (val s = segment) {
        is VisitSegment -> Notes.Segment(NoteEntity.VISIT, s.startTime, s.endTime, place?.placeId)
        is TripSegment -> Notes.Segment(NoteEntity.TRIP, s.startTime, s.endTime, null)
        is GapSegment -> Notes.Segment("GAP", s.startTime, s.endTime, null)
    }

    private fun TimelineEntry.toTimelineItem(): TimelineItem {
        return when (val segment = segment) {
            is VisitSegment -> TimelineItem(
                kind = TimelineItem.Kind.VISIT,
                startTime = segment.startTime,
                endTime = segment.endTime,
                locations = segment.points,
                address = place?.address,
                addressShort = place?.addressShort,
                placeId = place?.placeId,
                placeName = place?.displayName,
                placeCategory = place?.effectiveCategory,
                placeUserCategory = place?.category,
                placeKind = place?.let(PlaceKinds::of),
                placeLabel = place?.let(::placeLabel),
                placeImage = place?.image,
                isPlaceUnknown = place?.isIdentified == false,
                isPlaceNamed = place != null &&
                        (place.name != null || place.category != PlaceEntity.CATEGORY_NONE),
                needsPlaceName = place != null && PlaceDirectory.isUnnamed(place),
                hasPoiName = place?.poiName != null,
                placeExternal = place?.externalPlace,
                autoPoiName = place?.poiName,
                autoFacility = place?.let(PlaceKinds::autoFacility),
                isAutoPoiDismissed = place?.poiDismissedAt != null,
                isOngoing = segment.isOngoing,
                centerLatitude = segment.latitude.takeUnless { it.isNaN() } ?: place?.latitude,
                centerLongitude = segment.longitude.takeUnless { it.isNaN() } ?: place?.longitude,
                isPlaceChosen = segment.placeId != null,
                isVisitCorrected = segment.isCorrected
            )
            is TripSegment -> TimelineItem(
                kind = TimelineItem.Kind.TRIP,
                startTime = segment.startTime,
                endTime = segment.endTime,
                locations = segment.points,
                isOngoing = segment.isOngoing,
                distanceMeters = segment.distanceMeters,
                averageSpeedKmh = segment.averageSpeedKmh,
                inferenceLabel = segment.inference?.label,
                inferenceDescription = segment.inference?.description,
                isFlightInferred = segment.inference == TripInference.FLIGHT,
                isShipInferred = segment.inference == TripInference.SHIP,
                inferredMs = segment.inferredSpans.sumOf { (a, b) -> b.fixTime - a.fixTime },
                mode = segment.mode,
                isModeCorrected = segment.isCorrected,
                hasFormerStay = segment.hasFormerStay
            )
            is GapSegment -> TimelineItem(
                kind = TimelineItem.Kind.GAP,
                startTime = segment.startTime,
                endTime = segment.endTime
            )
        }
    }
}
