package com.harugon.trode.tracker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.util.Log
import com.harugon.trode.diagnostics.RecordingEventType
import com.harugon.trode.time.AppClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 車の移動を1秒ごとに測ってよいか（純粋な判定。android.* の値の意味だけを使い、JVM のテストで確かめる）
 *
 * Android Auto につなぎ、有線（USB・AC）で給電していて、端末が熱くないときだけ。
 * - 条件が欠けたら、すぐやめる
 * - 始めるのは、条件が [TrackingConfig.FAST_FIX_HOLD_MS] 続いてから。熱くなったあとは [TrackingConfig.FAST_FIX_COOL_MS] 待つ
 *
 * Android Auto が有線か無線かは端末から分からないので、給電の種類で見分ける。無線の Android Auto でも、ケーブルで給電していれば
 * 電池の心配はないので1秒にする。ワイヤレス充電は、端末が熱くなりやすく、置き直しで途切れるので含めない。
 */
internal class FastFixGate {

    /** 今の判定。[reason] は、しない理由（してよければ null） */
    data class Decision(val enabled: Boolean, val reason: String?, val recheckAfterMs: Long? = null)

    private var readySince: Long? = null
    private var lastHotAt: Long? = null

    /**
     * @param plugged BatteryManager.EXTRA_PLUGGED の値（分からなければ 0 = 給電なし）
     * @param thermalStatus PowerManager の熱の段階
     */
    fun update(linked: Boolean, plugged: Int, thermalStatus: Int, nowElapsedMs: Long): Decision {
        val hot = thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
        if (hot) lastHotAt = nowElapsedMs
        val reason = when {
            !linked -> "Android Auto につながっていない"
            plugged == 0 -> "給電なし"
            plugged and WIRED == 0 -> "有線の給電ではない"
            hot -> "端末が熱い"
            else -> null
        }
        if (reason != null) {
            readySince = null
            return Decision(false, reason)
        }
        val since = readySince ?: nowElapsedMs.also { readySince = it }
        val readyAt = maxOf(since + TrackingConfig.FAST_FIX_HOLD_MS, lastHotAt?.plus(TrackingConfig.FAST_FIX_COOL_MS) ?: 0L)
        return if (nowElapsedMs >= readyAt) Decision(true, null) else Decision(false, "様子を見ている", readyAt - nowElapsedMs)
    }

    private companion object {
        const val WIRED = BatteryManager.BATTERY_PLUGGED_AC or BatteryManager.BATTERY_PLUGGED_USB
    }
}

/**
 * FastFixMonitor: Android Auto につながっている間だけ給電と端末の熱を見て、1秒ごとの測位を切り替える
 *
 * 設計原則:
 * - 見るのは Android Auto につながっている間だけ（[onLink] は CarLinkRecorder から）。新しい権限は要らない
 * - 切り替わり・しない理由を、給電の種類・熱の段階・電池の温度と一緒に記録制御のログに残す（車の端子がどう見えるかは車によって違うため）
 *
 * スレッド: すべてメインスレッド（知らせもメインスレッドに届く）。
 */
@Singleton
class FastFixMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val trackerController: TrackerController,
    private val trackerTrace: TrackerTrace,
    private val applicationScope: CoroutineScope,
    private val clock: AppClock
) {
    private companion object {
        const val TAG = "FastFixMonitor"
    }

    private val powerManager by lazy { context.getSystemService(PowerManager::class.java) }
    private val gate = FastFixGate()
    private var linked = false
    private var plugged = 0
    private var batteryTenthsC: Int? = null
    private var thermalStatus = PowerManager.THERMAL_STATUS_NONE
    private var last: FastFixGate.Decision? = null
    private var recheckJob: Job? = null

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_BATTERY_CHANGED) onBattery(intent)
        }
    }

    private val thermalListener = PowerManager.OnThermalStatusChangedListener { status ->
        thermalStatus = status
        evaluate()
    }

    /** Android Auto につながった・切れた（記録を止めたときも、切れたとして呼ぶ） */
    fun onLink(isLinked: Boolean) {
        if (isLinked == linked) return
        linked = isLinked
        if (isLinked) {
            try {
                // 直前の状態がすぐ返るので、給電の種類はこの時点で分かる
                context.registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let(::readBattery)
                thermalStatus = powerManager?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
                // メインスレッドに届く
                powerManager?.addThermalStatusListener(thermalListener)
            } catch (e: RuntimeException) {
                // 見られなければ3秒のまま記録を続ける
                Log.w(TAG, "給電・端末の熱を見られませんでした: ${e.message}")
            }
        } else {
            runCatching { context.unregisterReceiver(batteryReceiver) }
            runCatching { powerManager?.removeThermalStatusListener(thermalListener) }
            plugged = 0
        }
        evaluate()
    }

    private fun onBattery(intent: Intent) {
        readBattery(intent)
        evaluate()
    }

    private fun readBattery(intent: Intent) {
        plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        batteryTenthsC = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE }
    }

    private fun evaluate() {
        val previous = last
        val decision = gate.update(linked, plugged, thermalStatus, clock.elapsedRealtime())
        last = decision
        recheckJob?.cancel()
        recheckJob = decision.recheckAfterMs?.let { wait ->
            applicationScope.launch(Dispatchers.Main) {
                delay(wait)
                evaluate()
            }
        }
        if (previous?.enabled == decision.enabled && previous.reason == decision.reason) return
        trackerController.onSensorEvent(SensorEvent.FastFixes(decision.enabled))
        // 様子を見ている間は、まだ決まっていないので残さない
        if (decision.recheckAfterMs != null) return
        trackerTrace.post(RecordingEventType.FAST_FIXES, (if (decision.enabled) "1秒ごとにする" else "1秒ごとにしない: ${decision.reason}") + "（${describe()}）")
    }

    private fun describe(): String {
        val power = when {
            plugged and BatteryManager.BATTERY_PLUGGED_AC != 0 -> "AC"
            plugged and BatteryManager.BATTERY_PLUGGED_USB != 0 -> "USB"
            plugged and BatteryManager.BATTERY_PLUGGED_WIRELESS != 0 -> "ワイヤレス"
            plugged != 0 -> "その他$plugged"
            else -> "なし"
        }
        val temperature = batteryTenthsC?.let { String.format(Locale.US, "・電池 %.1f℃", it / 10.0) }.orEmpty()
        return "給電 $power・熱の段階 $thermalStatus$temperature"
    }
}
