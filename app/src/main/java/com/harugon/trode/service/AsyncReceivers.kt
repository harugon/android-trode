package com.harugon.trode.service

import android.content.BroadcastReceiver
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** レシーバーで待ってよい時間（システムが待つのは約10秒。余裕を持たせる） */
private const val RECEIVER_TIMEOUT_MS = 8_000L

/**
 * レシーバーの中で時間のかかる処理（ウィジェットの更新など）を、終わるまでプロセスを保ったまま行う
 *
 * onReceive が戻るとプロセスを終わらせてよいとみなされる。記録を止めていてアプリも閉じているときに
 * 非同期で始めただけでは、終わる前にプロセスが止められることがある。goAsync で終わりを知らせるまで待ってもらう。
 */
fun BroadcastReceiver.runAsync(scope: CoroutineScope, tag: String, block: suspend () -> Unit) {
    val pending = goAsync()
    scope.launch {
        try {
            if (withTimeoutOrNull(RECEIVER_TIMEOUT_MS) { block() } == null) {
                Log.w(tag, "時間内に終わりませんでした（次の更新で反映します）")
            }
        } catch (e: Exception) {
            Log.w(tag, "処理に失敗しました: ${e.message}")
        } finally {
            pending.finish()
        }
    }
}
