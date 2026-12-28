package com.harugon.trode.tracker

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.os.Looper
import android.util.Log
import com.google.android.gms.location.*
import com.harugon.trode.diagnostics.RecordingEventType
import com.harugon.trode.time.AppClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * SensorCollector: 入力収集（薄いラッパー）
 *
 * 設計原則:
 * - ActivityRecognition / FusedLocationProvider のイベント受信のみ
 * - 受信したらTrackerControllerに流す（Channel/Flow経由ではなく直接呼び出し）
 * - 軽量。状態判断もしない。DBも触らない。
 *
 * 責務:
 * - OSコールバックを受信
 * - モーションセンサー（Significant Motion）で動き出しの兆候を検知
 * - 歩数センサーの記録（StepCounterRecorder。設定でオフにしていなければ。移動手段の判定の補助）を記録中だけ動かす
 * - 衛星の受信の状態（GnssStatusMonitor）を記録中だけ受け取り、位置に添える
 * - TrackerControllerにSensorEventを送信
 * - 気圧センサーの記録（PressureRecorder。気圧センサーのある端末だけ。判定では地下鉄の推定の証拠にだけ使う）を記録中だけ動かす
 * - 滞在中の Wi-Fi の記録（WifiStayRecorder。設定がオンのときだけ）を記録中だけ動かす
 * - Android Auto で車につながっている時間の記録（CarLinkRecorder）を記録中だけ動かす
 * - TrackingCommandを受け取ってLocationClientを操作
 *
 * スレッド:
 * - 以下の可変状態（currentIntervalMs など）はメインスレッドだけで読み書きする。
 *   start/stopListening はサービスの onStartCommand / onDestroy（メインスレッド）から呼ばれ、
 *   コマンドの処理・モーションセンサーの再登録もメインスレッドで行う。
 */
@Singleton
class SensorCollector @Inject constructor(
    @ApplicationContext private val context: Context,
    private val locationClient: FusedLocationProviderClient,
    private val trackerController: TrackerController,
    private val trackerTrace: TrackerTrace,
    private val stepCounterRecorder: StepCounterRecorder,
    private val gnssStatusMonitor: GnssStatusMonitor,
    private val pressureRecorder: PressureRecorder,
    private val wifiStayRecorder: WifiStayRecorder,
    private val carLinkRecorder: CarLinkRecorder,
    private val applicationScope: CoroutineScope,
    private val clock: AppClock
) {
    companion object {
        private const val TAG = "SensorCollector"
        private const val HEALTH_CHECK_INTERVAL_MS = 60_000L
    }

    // 現在のLocationRequest設定（多重発火防止用。登録を依頼した時点で設定し、失敗したら戻す）
    private var currentIntervalMs: Long? = null
    private var currentPriority: Int? = null
    private var isListening = false
    private var requestId = 0L
    private val retrying = kotlinx.coroutines.flow.MutableStateFlow(false)
    val isRetrying: kotlinx.coroutines.flow.StateFlow<Boolean> = retrying

    // TrackingCommand の購読（停止時にキャンセルする）
    private var commandJob: Job? = null

    // 死活監視用
    private var healthCheckJob: Job? = null

    // ═══════════════════════════════════════════════════════════
    // 動き出し検知（Significant Motion）
    // ═══════════════════════════════════════════════════════════

    /**
     * Significant Motion センサー
     *
     * 歩き出し・車の発進などで一度だけ発火する低消費電力のウェイクアップセンサー。
     * 静止中の取得間隔（1分）やARの判定待ちの間に、動き出しを取りこぼさないために使う。
     * 搭載していない端末では null（位置のズレとARで代替する）。
     */
    private val sensorManager by lazy { context.getSystemService(SensorManager::class.java) }
    private val significantMotionSensor: Sensor? by lazy {
        sensorManager?.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
    }
    private var rearmJob: Job? = null

    private val motionTriggerListener = object : TriggerEventListener() {
        override fun onTrigger(event: TriggerEvent?) {
            trackerController.onSensorEvent(
                SensorEvent.MotionTrigger(
                    reason = "モーションセンサー",
                    elapsedMs = clock.elapsedRealtime()
                )
            )
            // ワンショットなので再登録する（移動中に連続発火しないよう少し待つ）
            rearmJob?.cancel()
            rearmJob = applicationScope.launch(Dispatchers.Main) {
                delay(TrackingConfig.MOTION_TRIGGER_REARM_DELAY_MS)
                if (isListening) armMotionTrigger()
            }
        }
    }

    /**
     * 軽量なLocationCallback
     * DBもGeocodeも触らない。TrackerControllerにサンプルを渡すだけ。
     */
    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val nowElapsed = clock.elapsedRealtime()
            val receivedAt = clock.millis()
            val eventIdSnapshot = trackerController.state.value.eventId

            for (location in result.locations) {
                // 軽量: TrackerControllerにサンプルを渡すだけ
                trackerController.onSensorEvent(
                    SensorEvent.LocationSample(
                        location = location,
                        receivedAt = receivedAt,
                        receivedElapsedMs = nowElapsed,
                        eventIdSnapshot = eventIdSnapshot,
                        gnss = gnssStatusMonitor.forFix(fixElapsedMs(location, nowElapsed))
                    )
                )
            }
        }
    }

    // ═══════════════════════════════════════════════════════════
    // Lifecycle
    // ═══════════════════════════════════════════════════════════

    /**
     * コマンドリスナーを開始
     */
    fun startListening() {
        if (isListening) return
        isListening = true

        // 位置の登録状態をメインスレッドに閉じ込めるため、コマンドもメインスレッドで処理する
        commandJob = applicationScope.launch(Dispatchers.Main) {
            trackerController.trackingCommands.collect { command ->
                try {
                    handleCommand(command)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 1件の失敗で購読が止まり、プロセスごと落ちないようにする
                    Log.e(TAG, "コマンド処理失敗: ${command::class.simpleName} ${e.message}", e)
                }
            }
        }

        startHealthCheck()
        armMotionTrigger()
        stepCounterRecorder.start()
        gnssStatusMonitor.start()
        pressureRecorder.start()
        wifiStayRecorder.start()
        carLinkRecorder.start()
        Log.d(TAG, "コマンドリスナー開始")
    }

    /**
     * 全てを停止
     *
     * 購読をやめた後に届く停止コマンドは処理されないため、ここで位置の登録を必ず解除する。
     */
    fun stopListening() {
        isListening = false
        commandJob?.cancel()
        commandJob = null
        healthCheckJob?.cancel()
        healthCheckJob = null
        disarmMotionTrigger()
        stepCounterRecorder.stop()
        gnssStatusMonitor.stop()
        pressureRecorder.stop()
        wifiStayRecorder.stop()
        carLinkRecorder.stop()
        stopLocationUpdatesInternal()
        Log.d(TAG, "コマンドリスナー停止")
    }

    // ═══════════════════════════════════════════════════════════
    // Command Handling
    // ═══════════════════════════════════════════════════════════

    private suspend fun handleCommand(command: TrackingCommand) {
        when (command) {
            is TrackingCommand.StartLocationUpdates -> {
                startLocationUpdatesInternal(command.intervalMs, command.priority)
            }
            is TrackingCommand.UpdateLocationRequest -> {
                updateLocationRequestInternal(command.intervalMs, command.priority)
            }
            is TrackingCommand.RetryLocationUpdates -> {
                val state = trackerController.state.value
                if (!isListening || !state.isTracking || state.session != command.session ||
                    state.lastGpsElapsedMs != command.lastFix) return
                val (interval, priority) = state.effectiveRequest(clock.elapsedRealtime())
                startLocationUpdatesInternal(interval, priority, retry = true)
            }
            is TrackingCommand.StopLocationUpdates -> {
                stopLocationUpdatesInternal()
            }
            is TrackingCommand.RequestSingleFix -> {
                requestSingleFixInternal(command.priority, command.eventId)
            }
        }
    }

    // ═══════════════════════════════════════════════════════════
    // Location Client Operations
    // ═══════════════════════════════════════════════════════════

    @SuppressLint("MissingPermission")
    private fun startLocationUpdatesInternal(intervalMs: Long, priority: Int, retry: Boolean = false) {
        // 既に同じ設定なら何もしない（多重発火防止）
        if (!retry && currentIntervalMs == intervalMs && currentPriority == priority) {
            Log.d(TAG, "同一設定のため再登録スキップ: interval=${intervalMs / 1000}秒")
            return
        }

        // 既存のリスナーを解除
        stopLocationUpdatesInternal()

        // - 最短間隔は5秒（取得間隔がそれより短い自転車・車は取得間隔）: 他アプリ（地図のナビ等）が
        //   測位していれば、追加の電池消費なしに高頻度の位置を受け取れる（静止中に急に動き出した場合の取りこぼし対策）
        // - バッチ配信（setMaxUpdateDelayMillis）は使わない: 位置がまとめて遅れて届くと
        //   出発の検知が最大で取得間隔の2倍遅れるため
        val locationRequest = LocationRequest.Builder(priority, intervalMs)
            .setMinUpdateIntervalMillis(minOf(intervalMs, TrackingConfig.FASTEST_INTERVAL_MS))
            .setWaitForAccurateLocation(false)
            .build()

        // 成功を待たずに設定を記録する（成功前に停止されても、停止後に「登録済み」と記録されない）
        currentIntervalMs = intervalMs
        currentPriority = priority
        val id = requestId
        val task = try {
            locationClient.requestLocationUpdates(locationRequest, locationCallback, Looper.getMainLooper())
        } catch (e: Exception) {
            currentIntervalMs = null
            currentPriority = null
            throw e
        }
        retrying.value = retry
        task.addOnCompleteListener { result ->
            if (id != requestId) return@addOnCompleteListener
            retrying.value = false
            if (!result.isSuccessful) {
                currentIntervalMs = null
                currentPriority = null
            }
        }.addOnSuccessListener {
            Log.d(TAG, "位置更新開始: interval=${intervalMs / 1000}秒")
            trackerTrace.post(RecordingEventType.LOCATION_REQUEST, describeRequest(intervalMs, priority))
        }.addOnFailureListener { e ->
            Log.e(TAG, "位置更新開始失敗: ${e.message}")
            trackerTrace.post(
                RecordingEventType.LOCATION_REQUEST,
                "${describeRequest(intervalMs, priority)}の登録に失敗: ${e.message.orEmpty()}"
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun updateLocationRequestInternal(intervalMs: Long, priority: Int) {
        // 同一設定なら何もしない
        if (currentIntervalMs == intervalMs && currentPriority == priority) {
            Log.d(TAG, "同一設定のため更新スキップ: interval=${intervalMs / 1000}秒")
            return
        }

        // 新しい設定で再登録
        startLocationUpdatesInternal(intervalMs, priority)
    }

    /**
     * 位置の登録を解除する
     *
     * 登録の成否が分からない（依頼中・失敗後）こともあるので、記録の有無に関わらず必ず解除する
     * （未登録のコールバックの解除は何もしない）。
     */
    private fun stopLocationUpdatesInternal() {
        requestId++
        retrying.value = false
        locationClient.removeLocationUpdates(locationCallback)
        currentIntervalMs = null
        currentPriority = null
        Log.d(TAG, "位置更新停止")
    }

    @SuppressLint("MissingPermission")
    private fun requestSingleFixInternal(priority: Int, eventId: String) {
        locationClient.getCurrentLocation(priority, null)
            .addOnSuccessListener { location ->
                if (location != null) {
                    val nowElapsed = clock.elapsedRealtime()
                    trackerController.onSensorEvent(
                        SensorEvent.LocationSample(
                            location = location,
                            receivedAt = clock.millis(),
                            receivedElapsedMs = nowElapsed,
                            eventIdSnapshot = eventId,
                            gnss = gnssStatusMonitor.forFix(fixElapsedMs(location, nowElapsed))
                        )
                    )
                }
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "単発位置取得失敗: ${e.message}")
            }
    }

    /** 測位の時刻（起動からの経過時間、ミリ秒）。取れなければ受け取った時刻 */
    private fun fixElapsedMs(location: android.location.Location, receivedElapsedMs: Long): Long =
        if (location.elapsedRealtimeNanos > 0) location.elapsedRealtimeNanos / 1_000_000 else receivedElapsedMs

    private fun armMotionTrigger() {
        val sensor = significantMotionSensor ?: return
        val armed = sensorManager?.requestTriggerSensor(motionTriggerListener, sensor) ?: false
        if (!armed) Log.w(TAG, "モーションセンサーの登録に失敗")
    }

    private fun disarmMotionTrigger() {
        rearmJob?.cancel()
        rearmJob = null
        val sensor = significantMotionSensor ?: return
        sensorManager?.cancelTriggerSensor(motionTriggerListener, sensor)
    }

    // ═══════════════════════════════════════════════════════════
    // Health Check
    // ═══════════════════════════════════════════════════════════

    private fun startHealthCheck() {
        healthCheckJob?.cancel()
        healthCheckJob = applicationScope.launch {
            while (isActive) {
                delay(HEALTH_CHECK_INTERVAL_MS)
                trackerController.onSensorEvent(
                    SensorEvent.HealthTick(clock.elapsedRealtime())
                )
            }
        }
    }

    // ═══════════════════════════════════════════════════════════
    // AR Event (Called from Receiver)
    // ═══════════════════════════════════════════════════════════

    /**
     * ARイベントを処理（ActivityRecognitionReceiverから呼ばれる）
     *
     * このメソッドは軽量。TrackerControllerにサンプルを渡すだけ。
     */
    fun onActivityRecognitionResult(
        eventId: String,
        type: String,
        confidence: Int,
        detectedAt: Long,
        receivedAt: Long,
        top3Json: String?,
        source: String
    ) {
        trackerController.onSensorEvent(
            SensorEvent.ActivitySample(
                eventId = eventId,
                type = type,
                confidence = confidence,
                detectedAt = detectedAt,
                receivedAt = receivedAt,
                receivedElapsedMs = clock.elapsedRealtime(),
                top3Json = top3Json,
                source = source
            )
        )
    }
}
