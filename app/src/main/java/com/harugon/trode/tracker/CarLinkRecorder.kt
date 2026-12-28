package com.harugon.trode.tracker

import android.content.Context
import android.util.Log
import androidx.car.app.connection.CarConnection
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import com.harugon.trode.data.local.CarLinkEntity
import com.harugon.trode.data.local.VehicleKindCorrectionDao
import com.harugon.trode.time.AppClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * CarLinkRecorder: Android Auto で車につながっている時間を記録する
 *
 * 設計原則:
 * - 位置の記録中（SensorCollector が動いている間）だけ見る。状態が変わったときに知らせが来るだけなので、電池はほとんど使わない
 * - 新しい権限は要らない。どの車かは分からない。Android Auto のない端末では「つながっていない」のまま、何も残さない
 * - つながっている間は [EXTEND_INTERVAL_MS] ごとに終わりの時刻を延ばす（アプリが途中で終わっても、そこまでの時間が残る）
 * - つながっている間は、有線で給電していれば車の移動を1秒ごとに測る（[FastFixMonitor]）
 * - つながった・切れた瞬間は、乗り降りの経路を取りこぼさないよう、動き出しの兆候として TrackerController に知らせる
 *
 * スレッド: start/stop と状態の知らせはメインスレッド。保存は [applicationScope] で行う。
 */
@Singleton
class CarLinkRecorder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: VehicleKindCorrectionDao,
    private val trackerController: TrackerController,
    private val fastFixMonitor: FastFixMonitor,
    private val applicationScope: CoroutineScope,
    private val clock: AppClock
) {
    private companion object {
        const val TAG = "CarLinkRecorder"
        const val EXTEND_INTERVAL_MS = 60_000L
    }

    private var connection: LiveData<Int>? = null

    /** つながっている間だけ動く保存の仕事（つながっていなければ null） */
    private var linkJob: Job? = null

    private val observer = Observer<Int> { type -> onChanged(type == CarConnection.CONNECTION_TYPE_PROJECTION) }

    /** 位置の記録を始めたとき（メインスレッドから） */
    fun start() {
        if (connection != null) return
        try {
            connection = CarConnection(context).type.also { it.observeForever(observer) }
        } catch (e: RuntimeException) {
            // 見られなくても位置の記録は続ける
            Log.w(TAG, "Android Auto の接続を見られませんでした: ${e.message}")
        }
    }

    /** 位置の記録を止めたとき（メインスレッドから） */
    fun stop() {
        connection?.removeObserver(observer)
        connection = null
        linkJob?.cancel()
        linkJob = null
        fastFixMonitor.onLink(false)
    }

    private fun onChanged(linked: Boolean) {
        if (linked == (linkJob != null)) return
        if (linked) {
            linkJob = applicationScope.launch { record(clock.millis()) }
        } else {
            linkJob?.cancel()
            linkJob = null
        }
        fastFixMonitor.onLink(linked)
        trackerController.onSensorEvent(
            SensorEvent.MotionTrigger(
                reason = if (linked) "Android Auto の接続" else "Android Auto の切断",
                elapsedMs = clock.elapsedRealtime(),
                // つながるのは車に乗ったときだけなので、直前のプローブが空振りでも抑制しない
                ignoresCooldown = linked
            )
        )
    }

    private suspend fun record(startedAt: Long) {
        var linkId: Long? = null
        suspend fun extend() {
            val now = clock.millis()
            try {
                val id = linkId
                if (id == null) linkId = dao.insertCarLink(CarLinkEntity(startTime = startedAt, endTime = now))
                // つながっている間に記録を消された: 消した時間は戻さず、いまから残し直す
                else if (dao.extendCarLink(id, now) == 0) linkId = dao.insertCarLink(CarLinkEntity(startTime = now, endTime = now))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Android Auto の接続を保存できませんでした: ${e.message}")
            }
        }
        try {
            while (true) {
                withContext(NonCancellable) { extend() }
                delay(EXTEND_INTERVAL_MS)
            }
        } finally {
            withContext(NonCancellable) { extend() }
        }
    }
}
