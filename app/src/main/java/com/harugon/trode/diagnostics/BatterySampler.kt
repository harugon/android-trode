package com.harugon.trode.diagnostics

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.util.Log
import com.harugon.trode.data.local.BatterySampleEntity
import com.harugon.trode.data.local.DiagnosticsDao
import com.harugon.trode.service.ServiceStateManager
import com.harugon.trode.time.AppClock
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 電池残量を記録する（死活監視の15分ごとと、アプリを開いたとき）
 *
 * 記録しているときの電池の減り方を診断情報の画面で見るため。端末の中にだけ残す。
 */
@Singleton
class BatterySampler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val diagnosticsDao: DiagnosticsDao,
    private val serviceStateManager: ServiceStateManager,
    private val clock: AppClock
) {
    companion object {
        private const val TAG = "BatterySampler"

        /** 残す期間 */
        private const val KEEP_MS = 60L * 24 * 60 * 60 * 1000

        /** これより短い間隔では記録しない（アプリを何度も開いたとき） */
        private const val MIN_INTERVAL_MS = 5 * 60 * 1000L
    }

    suspend fun sample(now: Long = clock.millis()) {
        try {
            val last = diagnosticsDao.getLatestBatterySample()
            if (last != null && now - last.time in 0 until MIN_INTERVAL_MS) return
            // 電池の状態は sticky broadcast で、受け取り手を登録しなくても読める
            val status = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
            val level = status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = status.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level < 0 || scale <= 0) return
            val plugged = status.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            diagnosticsDao.insertBatterySample(
                BatterySampleEntity(
                    time = now,
                    level = level * 100 / scale,
                    charging = plugged,
                    recording = serviceStateManager.isServiceEnabled.value
                )
            )
            diagnosticsDao.deleteBatterySamplesBefore(now - KEEP_MS)
        } catch (e: Exception) {
            Log.w(TAG, "電池残量を記録できませんでした: ${e.message}")
        }
    }
}
