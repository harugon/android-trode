package com.harugon.trode.tracker

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEventListener2
import android.hardware.SensorManager
import android.util.Log
import com.harugon.trode.data.local.PressureSampleEntity
import com.harugon.trode.diagnostics.PressureSampleStore
import com.harugon.trode.time.AppClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import android.hardware.SensorEvent as AndroidSensorEvent

/**
 * 気圧センサーの状態（技術診断に出す）
 *
 * @property sensorName センサーの名前とメーカー（この端末に気圧センサーがなければ null）
 * @property recording いま記録しているか
 */
data class PressureSensorStatus(
    val sensorName: String?,
    val recording: Boolean
)

/**
 * PressureRecorder: 端末本体の気圧センサー（TYPE_PRESSURE）の値を記録する
 *
 * 設計原則:
 * - 位置の記録中（SensorCollector が動いている間）だけ登録する。気圧センサーのない端末では何もしない
 * - 1秒ごとに測り、端末側にまとめて溜めてから届けてもらう（[MAX_REPORT_LATENCY_US]。起こす回数を減らす）。
 *   起こす種類のセンサー（wake-up）は使わないので、端末が眠っている間に起こすことはない
 * - 10秒ごとに平均し、変わったときと5分ごとにだけ残す（PressureSampleThrottle）
 * - 新しい権限は要らない。判定では地下鉄の推定の証拠（PressureEvidence）にだけ使う
 * - 解除する前に、溜まった値を届けてもらう（flush）。届き終わりが来ない端末でも [STOP_FLUSH_TIMEOUT_MS] で解除する。
 *   待つ間に届いた値のうち、止めたあとに測ったものは残さない（SensorStopGate。センサーが測った時刻で比べる）
 * - 保存は受け取った順に1つずつ行い、記録の削除と重なったときは PressureSampleStore が消した値を戻さない
 *   （平均した最初と最後の通知の時刻も渡し、消す前に測った通知を含む平均も残さない）。次の登録は、前の登録の
 *   最後の値を保存の列に入れてから始める（PressureSampleStore が消した範囲を忘れる時を決める）
 *
 * スレッド:
 * - 可変状態はメインスレッドだけで読み書きする（start/stop は SensorCollector からメインスレッドで、
 *   センサーの通知もメインスレッドに届く）
 */
@Singleton
class PressureRecorder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val pressureSampleStore: PressureSampleStore,
    private val applicationScope: CoroutineScope,
    private val clock: AppClock
) {
    companion object {
        private const val TAG = "PressureRecorder"

        /** 測る間隔（1秒） */
        private const val SAMPLING_PERIOD_US = 1_000_000

        /** センサーがまとめて届けてよい遅れ（値にはセンサーの時刻が付くので、遅れて届いても測った時刻は分かる） */
        private const val MAX_REPORT_LATENCY_US = 30_000_000

        /** 解除する前に、溜まった値が届き終わるのを待つ上限 */
        private const val STOP_FLUSH_TIMEOUT_MS = 10_000L
    }

    private val sensorManager by lazy { context.getSystemService(SensorManager::class.java) }

    /** 登録中のセンサー（登録していなければ null） */
    private var registered: Sensor? = null
    private var sessionId = 0L
    private var throttle: PressureSampleThrottle? = null

    /** 溜まった値が届き終わるのを待つ間の状態と、記録していない間に測った値の除外 */
    private val stopGate = SensorStopGate()
    private var stopTimeoutJob: Job? = null

    /** 保存を待つ値と、平均した最初と最後の通知を測った時刻 */
    private class PendingSave(val sample: PressureSampleEntity, val measuredFrom: Long, val measuredTo: Long)

    /** 保存を待つ値（受け取った順に1つずつ保存する。PressureSampleStore が消した範囲を忘れる手がかりにもなる） */
    private val saves = Channel<PendingSave>(Channel.UNLIMITED)

    init {
        applicationScope.launch {
            for (pending in saves) {
                try {
                    pressureSampleStore.insert(pending.sample, pending.measuredFrom, pending.measuredTo)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 気圧が残せなくても位置の記録は続ける
                    Log.w(TAG, "気圧を保存できませんでした: ${e.message}")
                }
            }
        }
    }

    private val listener = object : SensorEventListener2 {
        override fun onSensorChanged(event: AndroidSensorEvent) {
            if (event.sensor.type != Sensor.TYPE_PRESSURE) return
            val current = throttle ?: return
            val reading = toReading(event)
            // 止めたあと（溜まった値を待つ間）・止めていた間に測った値は残さない（記録中だけ残す）
            if (!stopGate.accepts(reading.elapsedMs)) return
            current.offer(reading).forEach { save(it) }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

        /** flush を頼む前に溜まっていた値は、すべて届いた */
        override fun onFlushCompleted(sensor: Sensor) {
            // どの flush の分かは分からないので、頼んだ flush がすべて届き終わるまで待つ（止める → また記録 → 止める のとき）
            if (sensor.type == Sensor.TYPE_PRESSURE && stopGate.flushCompleted()) finishUnregister()
        }
    }

    /** 端末本体の気圧センサー（なければ null） */
    private fun sensor(): Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_PRESSURE)

    private val _status by lazy { MutableStateFlow(currentStatus()) }

    /** この端末に気圧センサーがあるか・いま記録しているか（記録の開始・停止で変わる。技術診断の画面が見る） */
    val status: StateFlow<PressureSensorStatus> by lazy { _status.asStateFlow() }

    private fun currentStatus(): PressureSensorStatus = PressureSensorStatus(
        sensorName = sensor()?.let { "${it.name}（${it.vendor}）" },
        recording = registered != null && !stopGate.stopping
    )

    /** 記録しているかが変わったら知らせる（start・stop・登録をやめたときに呼ぶ） */
    private fun publishStatus() {
        _status.value = currentStatus()
    }

    /** 位置の記録を始めたとき（メインスレッドから） */
    fun start() {
        if (stopGate.resume(clock.elapsedRealtime())) {
            // 解除を待つ間にまた記録することになった: 登録は外していないので、同じ登録で続ける
            stopTimeoutJob?.cancel()
            stopTimeoutJob = null
            publishStatus()
            return
        }
        if (registered != null) return
        val sensor = sensor()
        if (sensor == null) {
            Log.d(TAG, "この端末には気圧センサーがありません")
            return
        }
        sessionId = clock.millis()
        throttle = PressureSampleThrottle()
        stopGate.reset()
        val ok = sensorManager?.registerListener(listener, sensor, SAMPLING_PERIOD_US, MAX_REPORT_LATENCY_US) == true
        if (!ok) {
            throttle = null
            Log.w(TAG, "気圧センサーを登録できませんでした: ${sensor.name}")
            return
        }
        registered = sensor
        publishStatus()
        Log.d(TAG, "気圧の記録を開始: ${sensor.name}（${sensor.vendor}）")
    }

    /** 位置の記録を止めたとき（メインスレッドから）。溜まった値を届けてもらってから解除する */
    fun stop() {
        if (registered == null || stopGate.stopping) return
        // 止めた時刻より後に測った値は、溜まった値と一緒に届いても残さない
        stopGate.requestStop(clock.elapsedRealtime())
        publishStatus()
        if (sensorManager?.flush(listener) != true) {
            finishUnregister()
            return
        }
        stopGate.flushRequested()
        stopTimeoutJob = applicationScope.launch(Dispatchers.Main) {
            delay(STOP_FLUSH_TIMEOUT_MS)
            finishUnregister()
        }
    }

    private fun finishUnregister() {
        if (!stopGate.stopping) return
        stopGate.reset()
        stopTimeoutJob?.cancel()
        stopTimeoutJob = null
        sensorManager?.unregisterListener(listener)
        registered = null
        throttle?.flush()?.forEach { save(it) }
        throttle = null
        publishStatus()
        Log.d(TAG, "気圧の記録を終了")
    }

    /**
     * センサーの時刻（端末の起動からのナノ秒）を epoch ミリ秒に直す
     *
     * 届いた値の時刻がいまより後・起動前を指す端末では、受け取った時刻を使う。
     */
    private fun toReading(event: AndroidSensorEvent): PressureReading {
        val receivedAt = clock.millis()
        val nowElapsedMs = clock.elapsedRealtime()
        val eventElapsedMs = event.timestamp / 1_000_000
        val elapsedMs = if (eventElapsedMs in 1..nowElapsedMs) eventElapsedMs else nowElapsedMs
        return PressureReading(
            time = receivedAt - (nowElapsedMs - elapsedMs),
            elapsedMs = elapsedMs,
            receivedAt = receivedAt,
            hPa = event.values[0]
        )
    }

    private fun save(average: PressureAverage) {
        val sample = PressureSampleEntity(
            time = average.time,
            elapsedMs = average.elapsedMs,
            receivedAt = average.receivedAt,
            pressure = average.hPa,
            sampleCount = average.sampleCount,
            sessionId = sessionId
        )
        saves.trySend(PendingSave(sample, average.firstTime, average.lastTime))
    }
}
