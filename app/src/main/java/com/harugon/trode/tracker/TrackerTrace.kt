package com.harugon.trode.tracker

import android.util.Log
import com.harugon.trode.data.local.DiagnosticsDao
import com.harugon.trode.data.local.RecordingEventEntity
import com.harugon.trode.diagnostics.RecordingEventType
import com.harugon.trode.time.AppClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 記録制御のログ（recording_events に残す。端末の中にだけ残し、外へは送らない）
 *
 * 出発直後の経路が欠けたとき、行動認識が届いていたか・プローブが動いたか・
 * 何の理由で抑制されたか・実際にどの間隔で位置を頼んでいたかを後から確かめるためのもの。
 * 診断情報の画面の「記録制御のログ」に出る。
 */
@Singleton
class TrackerTrace @Inject constructor(
    private val diagnosticsDao: DiagnosticsDao,
    private val applicationScope: CoroutineScope,
    private val clock: AppClock
) {
    companion object {
        private const val TAG = "TrackerTrace"
    }

    /** 残す（記録の処理と同じ順で残したいときに使う） */
    suspend fun record(type: RecordingEventType, detail: String, time: Long = clock.millis()) {
        Log.d(TAG, "${type.name}: $detail")
        try {
            diagnosticsDao.insertEvent(RecordingEventEntity(time = time, type = type.name, detail = detail))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // ログが残せなくても記録は続ける
            Log.w(TAG, "記録制御のログを残せませんでした: ${e.message}")
        }
    }

    /** 残す（コールバックなど、suspend できないところから） */
    fun post(type: RecordingEventType, detail: String) {
        val time = clock.millis()
        applicationScope.launch { record(type, detail, time) }
    }
}

/** 位置の取得の依頼を人が読める形にする（「5秒・高精度」など） */
internal fun describeRequest(intervalMs: Long, priority: Int): String {
    val priorityLabel = when (priority) {
        TrackingConfig.PRIORITY_HIGH -> "高精度"
        TrackingConfig.PRIORITY_BALANCED -> "バランス"
        TrackingConfig.PRIORITY_LOW -> "低電力"
        else -> "優先度$priority"
    }
    return "${intervalMs / 1000}秒・$priorityLabel"
}
