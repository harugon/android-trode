package com.harugon.trode.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.data.local.ActivityDao
import com.harugon.trode.data.local.DiagnosticsDao
import com.harugon.trode.data.local.LocationDao
import com.harugon.trode.data.local.PressureSampleDao
import com.harugon.trode.data.local.RecordingEventEntity
import com.harugon.trode.data.local.VehicleKindCorrectionDao
import com.harugon.trode.diagnostics.AltitudeDiagnostics
import com.harugon.trode.diagnostics.AnswerCheckReader
import com.harugon.trode.diagnostics.AnswerCheckReport
import com.harugon.trode.diagnostics.BatterySampler
import com.harugon.trode.diagnostics.BatteryStats
import com.harugon.trode.diagnostics.CrashStore
import com.harugon.trode.diagnostics.DailyBattery
import com.harugon.trode.diagnostics.DiagnosticsSettings
import com.harugon.trode.diagnostics.GnssDiagnostics
import com.harugon.trode.diagnostics.PowerState
import com.harugon.trode.diagnostics.PowerStateReader
import com.harugon.trode.diagnostics.RecordingEventType
import com.harugon.trode.diagnostics.SpeedAccuracyReport
import com.harugon.trode.diagnostics.StepComparison
import com.harugon.trode.diagnostics.StepComparisonRow
import com.harugon.trode.diagnostics.StepCounts
import com.harugon.trode.diagnostics.StepIntervalRepository
import com.harugon.trode.diagnostics.StepSampleStore
import com.harugon.trode.diagnostics.StepSummary
import com.harugon.trode.diagnostics.VehicleSignals
import com.harugon.trode.time.AppClock
import com.harugon.trode.time.today
import com.harugon.trode.timeline.TimelineDay
import com.harugon.trode.timeline.TimelineRepository
import com.harugon.trode.tracker.PressureRecorder
import com.harugon.trode.tracker.PressureSensorStatus
import com.harugon.trode.tracker.WifiTrialSettings
import com.harugon.trode.diagnostics.WifiTrialReader
import com.harugon.trode.diagnostics.WifiTrialReport
import com.harugon.trode.tracker.StepCounterRecorder
import com.harugon.trode.tracker.StepSensorSettings
import com.harugon.trode.tracker.StepSensorStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import javax.inject.Inject

/**
 * 歩数センサーの診断（1日分）
 *
 * @property rows その日のタイムラインの各区間と歩数（今の判定と見比べる。判定は変えない）
 * @property total その日の歩数
 * @property failed タイムラインか歩数を読めなかった
 */
data class StepDiagnostics(
    val date: LocalDate,
    val status: StepSensorStatus,
    val rows: List<StepComparisonRow>,
    val total: StepSummary,
    val failed: Boolean = false
)

/**
 * 速度の精度の診断（1日分）
 *
 * @property report 判定の比べと、却下した点も含めた分析（読めなかったら null）
 */
data class SpeedDiagnostics(
    val date: LocalDate,
    val report: SpeedAccuracyReport?
)

/** 答え合わせの状態 */
sealed interface AnswerCheckState {
    data object Idle : AnswerCheckState

    /** @property done 終わった日の数（全部で [total] 日） */
    data class Running(val done: Int, val total: Int) : AnswerCheckState
    data class Done(val report: AnswerCheckReport) : AnswerCheckState
    data object Failed : AnswerCheckState
}

/**
 * 今の電池まわりの状態
 *
 * @property idle 端末がスリープ（Doze）しているか（画面を見ている間はふつう false）
 */
data class PowerNow(val state: PowerState, val idle: Boolean)

/**
 * 診断情報の画面の ViewModel（クラッシュログ・アプリの終了の理由・電池の減り方・歩数センサー・外部へのクラッシュ送信）
 */
@HiltViewModel
class DiagnosticsViewModel @Inject constructor(
    private val crashStore: CrashStore,
    private val diagnosticsDao: DiagnosticsDao,
    private val diagnosticsSettings: DiagnosticsSettings,
    private val batterySampler: BatterySampler,
    private val timelineRepository: TimelineRepository,
    private val stepCounterRecorder: StepCounterRecorder,
    private val stepSampleStore: StepSampleStore,
    private val powerStateReader: PowerStateReader,
    private val locationDao: LocationDao,
    private val activityDao: ActivityDao,
    private val vehicleKindDao: VehicleKindCorrectionDao,
    private val pressureSampleDao: PressureSampleDao,
    private val pressureRecorder: PressureRecorder,
    private val wifiTrialReader: WifiTrialReader,
    private val answerCheckReader: AnswerCheckReader,
    wifiTrialSettings: WifiTrialSettings,
    stepSensorSettings: StepSensorSettings,
    private val clock: AppClock
) : ViewModel() {

    companion object {
        private const val TAG = "DiagnosticsViewModel"
        private const val BATTERY_DAYS = 14
        private const val EVENT_LIMIT = 100
        /** 続いた分はまとめて出すので、多めに読む（EventLog） */
        private const val TRACE_LIMIT = 500
    }

    private val _crashes = MutableStateFlow<List<CrashStore.CrashLog>>(emptyList())
    val crashes: StateFlow<List<CrashStore.CrashLog>> = _crashes.asStateFlow()

    private val _battery = MutableStateFlow<List<DailyBattery>>(emptyList())

    /** 日ごとの電池の減り（新しい順） */
    val battery: StateFlow<List<DailyBattery>> = _battery.asStateFlow()

    private val _power = MutableStateFlow<PowerNow?>(null)

    /** 今の電池まわりの状態（アプリの制限の段階・省電力モード・省電力時の位置情報・スリープ。読み込み中は null） */
    val power: StateFlow<PowerNow?> = _power.asStateFlow()

    /** 記録に関わる出来事（新しい順。記録制御のログは数が多いので除く） */
    val events: StateFlow<List<RecordingEventEntity>> =
        diagnosticsDao.observeRecentEventsExcept(RecordingEventType.TRACE_NAMES, EVENT_LIMIT)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 記録制御のログ（行動認識の受信・プローブ・位置の取得の依頼など。新しい順） */
    val traceEvents: StateFlow<List<RecordingEventEntity>> =
        diagnosticsDao.observeRecentEventsOfTypes(RecordingEventType.TRACE_NAMES, TRACE_LIMIT)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 歩数センサーを記録する設定か */
    val stepSensorEnabled: StateFlow<Boolean> = stepSensorSettings.enabled

    val wifiTrialEnabled: StateFlow<Boolean> = wifiTrialSettings.enabled

    private val _wifiTrial = MutableStateFlow<WifiTrialReport?>(null)

    /** 滞在中の Wi-Fi の記録の集計（直近 90日。読み込み中は null） */
    val wifiTrial: StateFlow<WifiTrialReport?> = _wifiTrial.asStateFlow()

    private val _answerCheck = MutableStateFlow<AnswerCheckState>(AnswerCheckState.Idle)

    /** 答え合わせ（押したときだけ計算する。何日分も判定し直すので、開いただけでは始めない） */
    val answerCheck: StateFlow<AnswerCheckState> = _answerCheck.asStateFlow()

    private val _steps = MutableStateFlow<StepDiagnostics?>(null)

    /** 歩数センサーの診断（読み込み中は null） */
    val steps: StateFlow<StepDiagnostics?> = _steps.asStateFlow()

    private val _speed = MutableStateFlow<SpeedDiagnostics?>(null)

    /** 速度の精度の診断（読み込み中は null） */
    val speed: StateFlow<SpeedDiagnostics?> = _speed.asStateFlow()

    private val _gnss = MutableStateFlow<GnssDiagnostics?>(null)

    /** 衛星の受信の診断（読み込み中は null） */
    val gnss: StateFlow<GnssDiagnostics?> = _gnss.asStateFlow()

    private var gnssJob: Job? = null

    private val _vehicles = MutableStateFlow<VehicleSignals?>(null)

    /** 車か電車かの手がかりの診断（読み込み中は null） */
    val vehicles: StateFlow<VehicleSignals?> = _vehicles.asStateFlow()

    private var vehiclesJob: Job? = null

    private val _altitude = MutableStateFlow<AltitudeDiagnostics?>(null)

    /** 高さと気圧の診断（読み込み中は null） */
    val altitude: StateFlow<AltitudeDiagnostics?> = _altitude.asStateFlow()

    private var altitudeJob: Job? = null

    /** この端末の気圧センサー（なければ名前が null）と、いま記録しているか（記録の開始・停止で変わる） */
    val pressureSensor: StateFlow<PressureSensorStatus> = pressureRecorder.status

    private val _date = MutableStateFlow(clock.today())

    /** 歩数・速度の精度を見比べる日 */
    val date: StateFlow<LocalDate> = _date.asStateFlow()

    private var stepJob: Job? = null
    private var speedJob: Job? = null

    val remoteEnabled: StateFlow<Boolean> = diagnosticsSettings.remoteEnabled
    val remoteAvailable: Boolean get() = diagnosticsSettings.remoteAvailable
    val remoteServiceName: String get() = diagnosticsSettings.remoteServiceName
    val recordingDiagnostics: StateFlow<Boolean> = diagnosticsSettings.recordingDiagnostics

    fun refresh() {
        viewModelScope.launch {
            _crashes.value = withContext(Dispatchers.IO) { crashStore.list() }
            _power.value = try {
                PowerNow(powerStateReader.read(), powerStateReader.isDeviceIdle())
            } catch (e: Exception) {
                Log.w(TAG, "電池まわりの状態を読めませんでした: ${e.message}")
                null
            }
            batterySampler.sample()
            val since = clock.millis() - BATTERY_DAYS * 24L * 60 * 60 * 1000
            _battery.value = BatteryStats.daily(diagnosticsDao.getBatterySamplesSince(since), clock.zone()).reversed()
        }
    }

    /** 歩数・速度の精度を見比べる日を選ぶ */
    fun selectDate(date: LocalDate) {
        _date.value = date
        loadSteps(date)
        loadSpeed(date)
        loadGnss(date)
        loadAltitude(date)
        loadVehicles(date)
    }

    /** [date] の Android Auto の接続と、行動認識の乗り物の細かい種類を数える */
    private fun loadVehicles(date: LocalDate) {
        vehiclesJob?.cancel()
        _vehicles.value = null
        vehiclesJob = viewModelScope.launch {
            _vehicles.value = try {
                val day = TimelineDay.of(date, clock.zone())
                val activities = activityDao.getActivitiesBetween(day.start, day.end)
                val links = vehicleKindDao.getCarLinks(day.start, day.end)
                withContext(Dispatchers.Default) { VehicleSignals.of(date, day, activities, links) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "車か電車かの手がかりを読めませんでした: ${e.message}")
                VehicleSignals.failed(date)
            }
        }
    }

    /** [date] の位置の高さと、気圧の値を集計する */
    private fun loadAltitude(date: LocalDate) {
        altitudeJob?.cancel()
        _altitude.value = null
        altitudeJob = viewModelScope.launch {
            _altitude.value = try {
                val day = TimelineDay.of(date, clock.zone())
                val points = locationDao.getAllLocationsBetween(day.start, day.end)
                val pressures = pressureSampleDao.getBetween(day.start, day.end)
                withContext(Dispatchers.Default) { AltitudeDiagnostics.of(date, points, pressures) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "高さと気圧の診断を読めませんでした: ${e.message}")
                AltitudeDiagnostics.failed(date)
            }
        }
    }

    /** [date] の位置（却下した点も含む）を、衛星の受信の強さで分けて集計する */
    private fun loadGnss(date: LocalDate) {
        gnssJob?.cancel()
        _gnss.value = null
        gnssJob = viewModelScope.launch {
            _gnss.value = try {
                val day = TimelineDay.of(date, clock.zone())
                val points = locationDao.getAllLocationsBetween(day.start, day.end)
                withContext(Dispatchers.Default) { GnssDiagnostics.of(date, points) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "衛星の受信の診断を読めませんでした: ${e.message}")
                GnssDiagnostics.failed(date)
            }
        }
    }

    /** [date] の速度の精度を読み、条件ごとに速度を外した判定と比べる */
    private fun loadSpeed(date: LocalDate) {
        speedJob?.cancel()
        _speed.value = null
        speedJob = viewModelScope.launch {
            _speed.value = try {
                val day = TimelineDay.of(date, clock.zone())
                SpeedDiagnostics(date, timelineRepository.speedAccuracyReport(day.start, day.end))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "速度の精度の診断を読めませんでした: ${e.message}")
                SpeedDiagnostics(date, null)
            }
        }
    }

    /** [date] の歩数を、その日のタイムラインの区間ごとに読む */
    private fun loadSteps(date: LocalDate) {
        stepJob?.cancel()
        stepJob = viewModelScope.launch {
            val status = stepCounterRecorder.status()
            _steps.value = try {
                val zone = clock.zone()
                val day = TimelineDay.of(date, zone)
                val entries = timelineRepository.observeDay(date, zone).first()
                val samples = listOfNotNull(diagnosticsDao.getLastStepSampleBefore(day.start)) +
                        diagnosticsDao.getStepSamplesBetween(day.start, day.end + StepIntervalRepository.LOOKAHEAD_MS)
                val intervals = StepCounts.intervals(samples)
                StepDiagnostics(
                    date = date,
                    status = status,
                    rows = StepComparison.rows(entries, intervals),
                    total = StepCounts.summarize(intervals, day.start, day.end)
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "歩数の診断を読めませんでした: ${e.message}")
                StepDiagnostics(date, status, emptyList(), StepSummary(0.0, 0, 0), failed = true)
            }
        }
    }

    /** 手直しと「合っている」の答えで、判定のしかたごとの合い方を数える */
    fun checkAnswers() {
        if (_answerCheck.value is AnswerCheckState.Running) return
        _answerCheck.value = AnswerCheckState.Running(0, AnswerCheckReader.DAYS)
        viewModelScope.launch {
            _answerCheck.value = try {
                AnswerCheckState.Done(answerCheckReader.check { _answerCheck.value = AnswerCheckState.Running(it, AnswerCheckReader.DAYS) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "答え合わせができませんでした: ${e.message}")
                AnswerCheckState.Failed
            }
        }
    }

    fun loadWifiTrial() {
        viewModelScope.launch {
            try {
                _wifiTrial.value = withContext(Dispatchers.Default) { wifiTrialReader.load() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Wi-Fi の記録を読めませんでした: ${e.message}")
            }
        }
    }

    /** 記録した歩数をすべて消す */
    fun deleteStepSamples() {
        viewModelScope.launch {
            stepSampleStore.deleteAll()
            loadSteps(_date.value)
        }
    }

    suspend fun crashText(log: CrashStore.CrashLog): String = withContext(Dispatchers.IO) { crashStore.read(log) }

    fun deleteCrashLogs() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { crashStore.deleteAll() }
            _crashes.value = emptyList()
        }
    }

    fun setRemoteEnabled(enabled: Boolean) {
        diagnosticsSettings.setRemoteEnabled(enabled)
    }

    fun setRecordingDiagnostics(enabled: Boolean) {
        diagnosticsSettings.setRecordingDiagnostics(enabled)
    }
}
