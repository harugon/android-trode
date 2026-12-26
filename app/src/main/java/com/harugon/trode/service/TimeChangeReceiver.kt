package com.harugon.trode.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import javax.inject.Inject

/**
 * 端末の時刻・タイムゾーンが変わったとき、ホーム画面のウィジェットの「今日」を新しくする
 *
 * 日付が変わったこと自体は、記録中なら記録のサービスの確認（1分ごと）、止めていれば死活監視（15分ごと）で反映する。
 * 時刻の変更・タイムゾーンの変更は、マニフェストで受け取れるシステムの通知（暗黙のブロードキャストの例外）。
 */
@AndroidEntryPoint
class TimeChangeReceiver : BroadcastReceiver() {

    @Inject
    lateinit var recordingStatusUpdater: RecordingStatusUpdater

    @Inject
    lateinit var applicationScope: CoroutineScope

    override fun onReceive(context: Context?, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED ->
                // 記録を止めていてアプリも閉じているときは、更新が終わる前にプロセスが止められないよう待ってもらう
                runAsync(applicationScope, TAG) { recordingStatusUpdater.refreshNow("時刻の変更") }
        }
    }

    private companion object {
        const val TAG = "TimeChangeReceiver"
    }
}
