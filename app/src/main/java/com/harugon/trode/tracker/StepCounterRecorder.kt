package com.harugon.trode.tracker

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEventListener2
import android.hardware.SensorManager
import android.util.Log
import com.harugon.trode.data.local.StepSampleEntity
import com.harugon.trode.diagnostics.RecordingEventType
import com.harugon.trode.diagnostics.StepSampleStore
import com.harugon.trode.service.RecordingPermissions
import com.harugon.trode.time.AppClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import android.hardware.SensorEvent as AndroidSensorEvent

/**
 * 歩数センサーの状態（設定・診断情報の画面に出す）
 *
 * @property sensorName センサーの名前とメーカー（端末本体のものかをユーザーが確かめる手がかり）
 * @property recording いま記録しているか（位置の記録中で、設定がオンで、使えるとき）
 */
data class StepSensorStatus(
    val availability: StepSensorAvailability,
    val sensorName: String?,
    val recording: Boolean
)

/**
 * StepCounterRecorder: 端末本体の歩数センサー（TYPE_STEP_COUNTER）の値を記録する
 *
 * 設計原則:
 * - 位置の記録中（SensorCollector が動いている間）で、設定でオフにしていなければセンサーを登録する（初期値はオン）
 * - 端末本体の歩数センサーだけを使う。接続したウォッチ・歩数計の歩数や、Health Connect / Google Fit などに
 *   保存された歩数は読まない（新しい権限も要らない。「身体活動」の権限は行動認識と同じもの）
 * - 値は step_samples に残し、移動の詳細に歩数を出す（TripSteps）。タイムラインの判定には、乗り物に挟まった歩数のない短い徒歩を見直す補助にだけ使う（StepEvidence。診断情報の画面で滞在・移動とも比べる）
 * - 歩いている間の通知は間引いて保存する（StepSampleThrottle）
 * - センサーは値を端末側にまとめて溜めてから届けるので、解除する前に溜まった値を届けてもらう（flush）。
 *   すぐ解除すると、記録を止める直前の歩数が次の登録で「時刻の分からない歩数」になる
 * - 保存は受け取った順に1つずつ行い、記録の削除と重なったときは StepSampleStore が消した歩数を戻さない
 * - 登録をやめたら、やめた印（StepSampleEntity.sessionEnd）を残す。そのあと次に登録するまでは数えていないことが分かる
 *
 * スレッド:
 * - 可変状態はメインスレッドだけで読み書きする（start/stop は SensorCollector からメインスレッドで、
 *   センサーの通知もメインスレッドに届く）
 */
@Singleton
class StepCounterRecorder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: StepSensorSettings,
    private val stepSampleStore: StepSampleStore,
    private val trackerTrace: TrackerTrace,
    private val applicationScope: CoroutineScope,
    private val clock: AppClock
) {
    companion object {
        private const val TAG = "StepCounterRecorder"

        /**
         * センサーがまとめて届けてよい遅れ（まとめて届けると端末を起こす回数が減る。
         * 値にはセンサーの時刻が付くので、遅れて届いても歩いた時刻は分かる）
         */
        private const val MAX_REPORT_LATENCY_US = 30_000_000

        /** 歩き終わりの値を保存するまでの待ち（次の値が来なければ保存する） */
        private const val FLUSH_DELAY_MS = StepSampleThrottle.DEFAULT_QUIET_MS + 2_000L

        /** 解除する前に、溜まった値が届き終わるのを待つ上限（届き終わりが来ない端末でも解除する） */
        private const val STOP_FLUSH_TIMEOUT_MS = 10_000L
    }

    private val sensorManager by lazy { context.getSystemService(SensorManager::class.java) }

    /** 位置の記録中か（start〜stop） */
    private var listening = false
    private var settingsJob: Job? = null

    /** 登録中のセンサー（登録していなければ null） */
    private var registered: Sensor? = null
    private var sessionId = 0L
    private var throttle: StepSampleThrottle? = null
    private var flushJob: Job? = null

    /** 溜まった値が届き終わるのを待って解除するときの理由（待っていなければ null） */
    private var stopReason: String? = null

    /** 届き終わりを待っている flush の数 */
    private var pendingFlushes = 0
    private var stopTimeoutJob: Job? = null

    /** 保存を待つ値（受け取った順に1つずつ保存する） */
    private val saves = Channel<StepSampleEntity>(Channel.UNLIMITED)

    init {
        applicationScope.launch {
            for (sample in saves) {
                try {
                    stepSampleStore.insert(sample)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 歩数が残せなくても位置の記録は続ける
                    Log.w(TAG, "歩数を保存できませんでした: ${e.message}")
                }
            }
        }
    }

    private val listener = object : SensorEventListener2 {
        override fun onSensorChanged(event: AndroidSensorEvent) {
            if (event.sensor.type != Sensor.TYPE_STEP_COUNTER) return
            val current = throttle ?: return
            current.offer(toReading(event)).forEach { save(it) }
            scheduleFlush()
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

        /** flush を頼む前に溜まっていた値は、すべて届いた */
        override fun onFlushCompleted(sensor: Sensor) {
            if (sensor.type != Sensor.TYPE_STEP_COUNTER || pendingFlushes == 0) return
            pendingFlushes--
            if (stopReason != null && pendingFlushes == 0) finishUnregister()
        }
    }

    /** 端末本体の歩数センサー（なければ null） */
    private fun sensor(): Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)

    /** 今の端末で使えるか・いま記録しているか */
    fun status(): StepSensorStatus {
        val sensor = sensor()
        return StepSensorStatus(
            availability = availability(sensor),
            sensorName = sensor?.let { "${it.name}（${it.vendor}）" },
            recording = registered != null && stopReason == null
        )
    }

    private fun availability(sensor: Sensor?): StepSensorAvailability = StepSensorAvailability.of(
        hasSensor = sensor != null,
        isDynamicSensor = sensor?.isDynamicSensor == true,
        hasPermission = RecordingPermissions.hasActivityRecognition(context)
    )

    /** 位置の記録を始めたとき（メインスレッドから）。設定がオンの間だけセンサーを登録する */
    fun start() {
        if (listening) return
        listening = true
        settingsJob = applicationScope.launch(Dispatchers.Main) {
            settings.enabled.collect { enabled -> if (enabled) register() else unregister("設定でオフにした") }
        }
    }

    /** 位置の記録を止めたとき（メインスレッドから） */
    fun stop() {
        if (!listening) return
        listening = false
        settingsJob?.cancel()
        settingsJob = null
        unregister("位置の記録を止めた")
    }

    private fun register() {
        if (!listening) return
        if (stopReason != null) {
            // 解除を待つ間にまた記録することになった: 登録は外していないので、同じ登録で続ける
            stopReason = null
            stopTimeoutJob?.cancel()
            stopTimeoutJob = null
            return
        }
        if (registered != null) return
        val sensor = sensor()
        val availability = availability(sensor)
        if (sensor == null || availability != StepSensorAvailability.AVAILABLE) {
            trackerTrace.post(RecordingEventType.STEP_SENSOR, "使いません: ${availability.label}")
            return
        }
        sessionId = clock.millis()
        throttle = StepSampleThrottle()
        val ok = sensorManager?.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL, MAX_REPORT_LATENCY_US) == true
        if (!ok) {
            throttle = null
            trackerTrace.post(RecordingEventType.STEP_SENSOR, "登録に失敗: ${sensor.name}")
            return
        }
        registered = sensor
        trackerTrace.post(RecordingEventType.STEP_SENSOR, "記録を開始: ${sensor.name}（${sensor.vendor}）")
    }

    /** 端末側に溜まった値を届けてもらってから解除する（頼めない端末では、すぐ解除する） */
    private fun unregister(reason: String) {
        if (registered == null || stopReason != null) return
        stopReason = reason
        if (sensorManager?.flush(listener) != true) {
            finishUnregister()
            return
        }
        pendingFlushes++
        stopTimeoutJob = applicationScope.launch(Dispatchers.Main) {
            delay(STOP_FLUSH_TIMEOUT_MS)
            finishUnregister()
        }
    }

    private fun finishUnregister() {
        val reason = stopReason ?: return
        stopReason = null
        stopTimeoutJob?.cancel()
        stopTimeoutJob = null
        sensorManager?.unregisterListener(listener)
        registered = null
        pendingFlushes = 0
        flushJob?.cancel()
        flushJob = null
        throttle?.flush()?.let { save(it) }
        throttle?.latest?.let { saveSessionEnd(it) }
        throttle = null
        trackerTrace.post(RecordingEventType.STEP_SENSOR, "記録を終了: $reason")
    }

    /**
     * 登録をやめた印を残す（歩数は最後に受け取った値のまま。何も受け取っていなければ残さない）
     *
     * 移動の途中で記録をやめたとき、そのあと歩いた分を数えていないことが分かるようにする（StepCounts.uncounted）。
     * 時刻はやめた時刻で、起動からの時刻も合わせて残す（再起動をまたいだかの判別に使う）。
     */
    private fun saveSessionEnd(last: StepReading) {
        val now = clock.millis()
        saves.trySend(
            StepSampleEntity.sessionEnd(
                sessionId = sessionId,
                time = now,
                elapsedMs = clock.elapsedRealtime(),
                steps = last.steps,
                now = now
            )
        )
    }

    /**
     * センサーの時刻（端末の起動からのナノ秒）を epoch ミリ秒に直す
     *
     * 届いた値の時刻がいまより後・起動前を指す端末では、受け取った時刻を使う。
     */
    private fun toReading(event: AndroidSensorEvent): StepReading {
        val receivedAt = clock.millis()
        val nowElapsedMs = clock.elapsedRealtime()
        val eventElapsedMs = event.timestamp / 1_000_000
        val elapsedMs = if (eventElapsedMs in 1..nowElapsedMs) eventElapsedMs else nowElapsedMs
        return StepReading(
            time = receivedAt - (nowElapsedMs - elapsedMs),
            elapsedMs = elapsedMs,
            receivedAt = receivedAt,
            steps = event.values[0].toLong()
        )
    }

    /** 歩き終わりの値を、しばらく次の値が来なければ保存する */
    private fun scheduleFlush() {
        flushJob?.cancel()
        if (throttle?.hasPending != true) return
        flushJob = applicationScope.launch(Dispatchers.Main) {
            delay(FLUSH_DELAY_MS)
            throttle?.flush()?.let { save(it) }
        }
    }

    private fun save(reading: StepReading) {
        val sample = StepSampleEntity(
            time = reading.time,
            elapsedMs = reading.elapsedMs,
            receivedAt = reading.receivedAt,
            steps = reading.steps,
            sessionId = sessionId
        )
        saves.trySend(sample)
    }
}
