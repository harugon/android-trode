package com.harugon.trode.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.harugon.trode.diagnostics.RecordingEvents
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import javax.inject.Inject

/**
 * 端末起動完了・アプリ更新完了を受け取るレシーバー
 *
 * 目的:
 * - 端末再起動後にトラッキングサービスを自動復旧する
 * - ユーザーが「記録中」状態で端末を再起動した場合、再起動後も追跡を継続する
 * - アプリ更新で終了したトラッキングサービスを自動復旧する
 *
 * 受信するIntents:
 * - ACTION_BOOT_COMPLETED: 通常起動（CE storage = SharedPreferences が利用可能）
 * - ACTION_MY_PACKAGE_REPLACED: アプリの更新完了
 * - QUICKBOOT_POWERON: 一部メーカー（HTC等）の独自クイックブート通知
 *
 * LOCKED_BOOT_COMPLETED を受信しない理由:
 * - LOCKED_BOOT_COMPLETED は CE storage（SharedPreferences）が使えないタイミング
 * - サービス有効フラグの読み取りに SharedPreferences を使っているため動作しない
 * - minSdk=35 では BOOT_COMPLETED で十分
 *
 * 注意:
 * - AndroidManifest に exported="true" + RECEIVE_BOOT_COMPLETED 権限が必要
 *   （Android 12以降、システムブロードキャストは exported=true が必須）
 */
@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "BootReceiver"
    }

    @Inject
    lateinit var serviceStateManager: ServiceStateManager

    @Inject
    lateinit var recordingEvents: RecordingEvents

    @Inject
    lateinit var recordingStatusUpdater: RecordingStatusUpdater

    @Inject
    lateinit var applicationScope: CoroutineScope

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null) return

        when (intent?.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                Log.d(TAG, "アプリ更新完了")
                handleBoot()
            }
            Intent.ACTION_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON",  // 一部メーカー（HTC等）の独自Action
            "com.htc.intent.action.QUICKBOOT_POWERON" -> {
                Log.d(TAG, "端末起動完了 (${intent.action})")
                // 電源が切れていた間の記録の途切れに、理由を添えるため
                recordingEvents.recordBootIfNew()
                handleBoot()
                // ホーム画面のウィジェットを、起動した後の状態にする（電源が切れていた間に日付が変わっていることもある）。
                // 記録を止めていればサービスは動かないので、更新が終わるまでプロセスを保つ
                runAsync(applicationScope, TAG) { recordingStatusUpdater.refreshNow("端末の起動") }
            }
            else -> return
        }
    }

    private fun handleBoot() {
        // 前回サービスが有効だった場合のみ復旧する
        // （ユーザーが意図的に停止した場合は復旧しない）
        val wasEnabled = serviceStateManager.isServiceEnabled.value
        Log.d(TAG, "起動時サービス状態: wasEnabled=$wasEnabled")

        if (wasEnabled) {
            Log.d(TAG, "サービスを自動復旧します")
            serviceStateManager.startService()
        } else {
            Log.d(TAG, "前回サービスは停止状態のため復旧しません")
        }
    }
}
