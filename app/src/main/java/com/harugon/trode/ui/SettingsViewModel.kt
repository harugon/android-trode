package com.harugon.trode.ui

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.Priority
import com.harugon.trode.map.MapLanguage
import com.harugon.trode.map.MapSettings
import com.harugon.trode.map.MapSettingsStore
import com.harugon.trode.map.MapStyle
import com.harugon.trode.map.MapboxToken
import com.harugon.trode.map.MapboxTokenCheck
import com.harugon.trode.service.LocationWarning
import com.harugon.trode.service.RecordingSnapshot
import com.harugon.trode.service.RecordingStatusUpdater
import com.harugon.trode.time.AppClock
import com.harugon.trode.widget.WidgetSettingsStore
import com.harugon.trode.service.ServiceStateManager
import com.harugon.trode.timeline.FrequentPlace
import com.harugon.trode.timeline.HomeWorkPlaces
import com.harugon.trode.timeline.FsqDataInfo
import com.harugon.trode.timeline.FsqImportResult
import com.harugon.trode.timeline.FsqPlacesStore
import com.harugon.trode.timeline.PoiSource
import com.harugon.trode.timeline.TimelineMaintenanceWorker
import com.harugon.trode.timeline.TimelineParams
import com.harugon.trode.timeline.TimelineRepository
import com.harugon.trode.timeline.TimelineSettingsStore
import com.harugon.trode.timeline.TripRouteNamer
import com.harugon.trode.tracker.StepCounterRecorder
import com.harugon.trode.tracker.StepSensorAvailability
import com.harugon.trode.tracker.StepSensorSettings
import com.harugon.trode.diagnostics.WifiTrialStore
import com.harugon.trode.tracker.WifiTrialSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import com.harugon.trode.photos.DevicePhotos
import com.harugon.trode.ui.theme.Appearance
import com.harugon.trode.ui.theme.AppearanceStore
import com.harugon.trode.ui.theme.ThemeMode
import com.harugon.trode.photos.PhotoSettingsStore
import javax.inject.Inject

/** 写真を読む権限 */
enum class PhotoAccess { NONE, PARTIAL, FULL }

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    sensorCollector: com.harugon.trode.tracker.SensorCollector,
    trackerController: com.harugon.trode.tracker.TrackerController,
    private val serviceStateManager: ServiceStateManager,
    private val timelineRepository: TimelineRepository,
    private val fusedLocationClient: FusedLocationProviderClient,
    private val timelineSettingsStore: TimelineSettingsStore,
    private val mapSettingsStore: MapSettingsStore,
    private val photoSettingsStore: PhotoSettingsStore,
    private val devicePhotos: DevicePhotos,
    private val appearanceStore: AppearanceStore,
    private val stepSensorSettings: StepSensorSettings,
    private val wifiTrialSettings: WifiTrialSettings,
    private val wifiTrialStore: WifiTrialStore,
    private val stepCounterRecorder: StepCounterRecorder,
    private val widgetSettingsStore: WidgetSettingsStore,
    private val recordingStatusUpdater: RecordingStatusUpdater,
    private val tripRouteNamer: TripRouteNamer,
    private val fsqPlacesStore: FsqPlacesStore,
    private val clock: AppClock
) : ViewModel() {

    /** ホーム画面のウィジェットに場所の名前を出すか */
    val showWidgetPlaceNames: StateFlow<Boolean> = widgetSettingsStore.showPlaceNames

    fun setShowWidgetPlaceNames(show: Boolean) {
        widgetSettingsStore.setShowPlaceNames(show)
        // 置いてあるウィジェットにすぐ反映する
        recordingStatusUpdater.onStatusChecked(force = true, reason = "ウィジェットの設定")
    }


    /** 表示の設定（テーマ・壁紙の色・地図の暗さ） */
    val appearance: StateFlow<Appearance> = appearanceStore.appearance

    fun setThemeMode(mode: ThemeMode) = appearanceStore.setThemeMode(mode)
    fun setDynamicColor(enabled: Boolean) = appearanceStore.setDynamicColor(enabled)
    fun setDarkMap(enabled: Boolean) = appearanceStore.setDarkMap(enabled)


    /** 写真をタイムラインに出すか */
    val photosEnabled: StateFlow<Boolean> = photoSettingsStore.enabled

    /** 写真を読む権限（すべて・選んだものだけ）。画面に戻るたびに読み直す */
    fun photoAccess(): PhotoAccess = when {
        !devicePhotos.hasAccess() -> PhotoAccess.NONE
        devicePhotos.isPartialAccess() -> PhotoAccess.PARTIAL
        else -> PhotoAccess.FULL
    }

    /** 写真を出す（権限を求めた後に呼ぶ。読めなければオンにしない） */
    fun setPhotosEnabled(enabled: Boolean) {
        photoSettingsStore.setEnabled(enabled && devicePhotos.hasAccess())
    }

    /** 端末本体の歩数センサーの値を記録するか（初期値はオン。移動の詳細に出す。移動手段の判定の補助にも使う） */
    val stepSensorEnabled: StateFlow<Boolean> = stepSensorSettings.enabled

    /** 滞在中の Wi-Fi を残し、判定に使う設定か */
    val wifiTrialEnabled: StateFlow<Boolean> = wifiTrialSettings.enabled

    fun setWifiTrialEnabled(enabled: Boolean) = wifiTrialSettings.setEnabled(enabled)

    /** これまでに残した Wi-Fi の記録をすべて消す */
    fun deleteWifiRecords() {
        viewModelScope.launch { _messages.emit(if (runCatching { wifiTrialStore.deleteAll() }.isSuccess) "Wi-Fi の記録を消しました" else "Wi-Fi の記録を消せませんでした") }
    }

    /** 歩数センサーを使えるか（権限は設定アプリで変えられるので、画面に戻るたびに読み直す） */
    fun stepSensorAvailability(): StepSensorAvailability = stepCounterRecorder.status().availability

    /** 歩数センサーを記録する（使えない端末ではオンにしない） */
    fun setStepSensorEnabled(enabled: Boolean) {
        stepSensorSettings.setEnabled(enabled && stepSensorAvailability() == StepSensorAvailability.AVAILABLE)
    }


    companion object {
        private const val TAG = "SettingsViewModel"

        /** 自宅・職場の候補に出す「よく行く場所」の期間 */
        private const val CANDIDATE_WINDOW_MS = 90L * 24 * 60 * 60 * 1000L

        /** 現在地取得のタイムアウト */
        private const val CURRENT_LOCATION_TIMEOUT_MS = 15_000L
    }

    /** タイムライン判定の設定 */
    val timelineParams: StateFlow<TimelineParams> = timelineSettingsStore.params

    fun setMaxAccuracy(meters: Int) = timelineSettingsStore.setMaxAccuracyM(meters)

    fun setStayMinMinutes(minutes: Int) = timelineSettingsStore.setStayMinMinutes(minutes)

    fun setSmoothing(enabled: Boolean) = timelineSettingsStore.setSmoothing(enabled)

    /**
     * 確定した日を今の判定の設定で作り直す（「過去の日にも適用」）
     *
     * 判定の設定を変えても、確定した日は変更前の判定のまま保存されている。作り直しは裏で少しずつ行う。
     */
    fun applyParamsToFinalizedDays() {
        viewModelScope.launch {
            timelineRepository.rebuildFinalizedDays()
            TimelineMaintenanceWorker.runSoon(context)
            _messages.tryEmit("確定した日を今の設定で作り直しています。日数が多いと時間がかかります")
        }
    }

    /** 周辺施設の名前を自動取得するか */
    val poiLookupEnabled: StateFlow<Boolean> = timelineSettingsStore.poiLookupEnabled

    fun setPoiLookupEnabled(enabled: Boolean) = timelineSettingsStore.setPoiLookupEnabled(enabled)

    /** 「車/電車」の移動を地図と照らし合わせ、電車か車か・経由した道を調べるか */
    val routeLookupEnabled: StateFlow<Boolean> = timelineSettingsStore.routeLookupEnabled

    fun setRouteLookupEnabled(enabled: Boolean) = timelineSettingsStore.setRouteLookupEnabled(enabled)

    /** 調べた電車か車か・経由をすべて消す（移動の記録は消さない） */
    fun clearTripRoutes() {
        viewModelScope.launch {
            tripRouteNamer.clearAll()
            _messages.tryEmit("調べた電車か車かと経由を消しました")
        }
    }

    /** 周辺施設の名前を調べる検索先 */
    val poiSource: StateFlow<PoiSource> = timelineSettingsStore.poiSource

    fun setPoiSource(source: PoiSource) = timelineSettingsStore.setPoiSource(source)

    /** 同梱または取り込んだ FSQ OS Places のデータ（どちらもなければ null） */
    val fsqData: StateFlow<FsqDataInfo?> = fsqPlacesStore.info

    private val _isImportingFsq = MutableStateFlow(false)

    /** FSQ OS Places のデータを取り込み中か */
    val isImportingFsq: StateFlow<Boolean> = _isImportingFsq.asStateFlow()

    /** 選んだファイルを FSQ OS Places のデータとして取り込む（前のデータと入れ替える） */
    fun importFsqData(uri: Uri) {
        if (_isImportingFsq.value) return
        _isImportingFsq.value = true
        viewModelScope.launch {
            try {
                when (val result = fsqPlacesStore.import(uri)) {
                    is FsqImportResult.Imported -> {
                        // 取り込む前に見つからなかった場所を、FSQ OS Places を選んでいれば調べ直す
                        if (timelineSettingsStore.poiSource.value == PoiSource.FSQ_OS_PLACES) {
                            timelineSettingsStore.markPoiSourceChanged()
                        }
                        _messages.tryEmit("FSQ OS Places のデータを取り込みました（${result.info.rowCount}件）")
                    }
                    is FsqImportResult.Invalid -> _messages.tryEmit("取り込めませんでした: ${result.reason}")
                }
            } finally {
                _isImportingFsq.value = false
            }
        }
    }

    /** 取り込んだ FSQ OS Places のデータを消す */
    fun deleteFsqData() {
        viewModelScope.launch {
            fsqPlacesStore.delete()
            _messages.tryEmit("FSQ OS Places のデータを削除しました")
        }
    }

    /** 地図のスタイルと Mapbox のアクセストークン */
    val mapSettings: StateFlow<MapSettings> = mapSettingsStore.settings

    fun setMapStyle(style: MapStyle) = mapSettingsStore.setStyle(style)

    fun setMapLanguage(language: MapLanguage) = mapSettingsStore.setLanguage(language)

    private val _mapboxTokenEdit = MutableStateFlow<MapboxTokenEdit>(MapboxTokenEdit.Idle)

    /** トークンの入力ダイアログの状態 */
    val mapboxTokenEdit: StateFlow<MapboxTokenEdit> = _mapboxTokenEdit.asStateFlow()

    /**
     * トークンを確かめてから保存する（無効なら保存しない。通信できなければ保存して知らせる）
     */
    fun saveMapboxToken(token: String) {
        if (_mapboxTokenEdit.value == MapboxTokenEdit.Checking) return
        _mapboxTokenEdit.value = MapboxTokenEdit.Checking
        viewModelScope.launch {
            _mapboxTokenEdit.value = when (val check = MapboxToken.verify(token)) {
                is MapboxTokenCheck.Rejected -> MapboxTokenEdit.Error(check.reason)
                MapboxTokenCheck.Valid -> {
                    mapSettingsStore.setMapboxToken(token)
                    _messages.tryEmit("Mapbox のアクセストークンを保存しました")
                    MapboxTokenEdit.Saved
                }
                MapboxTokenCheck.Unreachable -> {
                    mapSettingsStore.setMapboxToken(token)
                    _messages.tryEmit("トークンを保存しました（通信できず、使えるかは確かめられませんでした）")
                    MapboxTokenEdit.Saved
                }
            }
        }
    }

    /** トークンを消す（Mapbox の地図を選んでいた場合は国土地理院で表示する） */
    fun clearMapboxToken() {
        mapSettingsStore.setMapboxToken(null)
        _mapboxTokenEdit.value = MapboxTokenEdit.Saved
        _messages.tryEmit("Mapbox のアクセストークンを削除しました")
    }

    /** ダイアログを開き直したときに前の結果を残さない */
    fun resetMapboxTokenEdit() {
        _mapboxTokenEdit.value = MapboxTokenEdit.Idle
    }

    /** 現在の自宅・職場 */
    val homeWork: StateFlow<HomeWorkPlaces> = timelineRepository.observeHomeWork()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HomeWorkPlaces())

    /** 自宅・職場の候補（直近90日の滞在時間順） */
    val placeCandidates: StateFlow<List<FrequentPlace>> = timelineRepository
        .observeFrequentPlaces(CANDIDATE_WINDOW_MS)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 現在地を取得中か */
    private val _isLocating = MutableStateFlow(false)
    val isLocating: StateFlow<Boolean> = _isLocating.asStateFlow()

    /** 画面に一時表示するメッセージ */
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    val isServiceEnabled: StateFlow<Boolean> = serviceStateManager.isServiceEnabled
    /** 記録の状態（ウィジェット・通知と同じ判定） */
    val recordingStatus: StateFlow<RecordingSnapshot> = serviceStateManager.recordingStatus
    val locationWarning: StateFlow<LocationWarning?> = serviceStateManager.locationWarning
    val retryingLocation = sensorCollector.isRetrying
    val trackerState = trackerController.state
    val lastLocationTime: StateFlow<Long> = serviceStateManager.lastLocationTime

    init {
        // 状態を確認
        serviceStateManager.checkServiceRunning()
        serviceStateManager.checkLocationStatus()
    }

    fun setServiceEnabled(enabled: Boolean) {
        if (enabled) {
            serviceStateManager.startService()
        } else {
            serviceStateManager.stopService()
        }
    }

    fun tryRecoverService() {
        serviceStateManager.tryRecoverService()
    }

    fun clearWarning() {
        serviceStateManager.clearLocationWarning()
    }

    /**
     * 既存の場所を自宅・職場に設定
     */
    fun setPlaceCategory(placeId: Long, category: String) {
        viewModelScope.launch {
            timelineRepository.setPlaceCategory(placeId, category)
        }
    }

    /**
     * 手動設定を解除して自動推定に戻す
     */
    fun clearManualCategory(category: String) {
        viewModelScope.launch {
            timelineRepository.clearManualCategory(category)
        }
    }

    /**
     * 現在地を自宅・職場に設定
     */
    @SuppressLint("MissingPermission")
    fun setCategoryAtCurrentLocation(category: String, label: String) {
        if (_isLocating.value) return
        viewModelScope.launch {
            _isLocating.value = true
            try {
                val location = withTimeoutOrNull(CURRENT_LOCATION_TIMEOUT_MS) {
                    fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null).await()
                }
                if (location == null) {
                    _messages.tryEmit("現在地を取得できませんでした。屋外や窓際で再度お試しください")
                    return@launch
                }
                timelineRepository.setCategoryAtLocation(location.latitude, location.longitude, category)
                val accuracy = if (location.hasAccuracy()) "（精度 約${location.accuracy.toInt()}m）" else ""
                _messages.tryEmit("現在地を${label}に設定しました$accuracy")
            } catch (e: SecurityException) {
                _messages.tryEmit("位置情報の権限がないため現在地を取得できません")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "現在地の取得に失敗: ${e.message}")
                _messages.tryEmit("現在地を取得できませんでした")
            } finally {
                _isLocating.value = false
            }
        }
    }

    enum class Deletion { IDLE, RUNNING, COMPLETE, FAILED }
    private val _deletion = MutableStateFlow(Deletion.IDLE)
    val deletion = _deletion.asStateFlow()

    fun deleteAllData() {
        if (_deletion.value == Deletion.RUNNING) return
        _deletion.value = Deletion.RUNNING
        viewModelScope.launch {
            _deletion.value = try {
                timelineRepository.deleteAllRecords()
                Deletion.COMPLETE
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Deletion.FAILED
            }
        }
    }

    /** 削除の結果を見終えた（次に開いたときは出さない。削除している間は変えない） */
    fun clearDeletionResult() {
        _deletion.update { if (it == Deletion.RUNNING) it else Deletion.IDLE }
    }
}

/**
 * Mapbox のアクセストークンの入力ダイアログの状態
 */
sealed interface MapboxTokenEdit {
    data object Idle : MapboxTokenEdit

    /** 確かめている */
    data object Checking : MapboxTokenEdit

    /** 保存しなかった（理由を表示する） */
    data class Error(val message: String) : MapboxTokenEdit

    /** 保存・削除した（ダイアログを閉じる） */
    data object Saved : MapboxTokenEdit
}
