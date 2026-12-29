package com.harugon.trode.ui.navigation

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.harugon.trode.MainActivity
import java.time.LocalDate

/**
 * 通知・ウィジェットから開くアプリの画面
 *
 * @property key Intent に入れる値（保存しても変わらないように、名前ではなく固定の文字列にする）
 */
enum class AppDestination(val key: String) {
    /** タイムライン（今日。過去の日を見ていても今日に戻す） */
    TIMELINE("timeline"),

    /** 設定トップ（記録の状態・復旧・権限の確認） */
    RECORDING_SETTINGS("recording_settings"),

    /** バックアップの設定（自動バックアップが何日もできていないとき） */
    BACKUP("backup");

    /**
     * 開くときにタイムラインで表示する日（変えなければ null）
     *
     * 開いている MainActivity を作り直さずに使うので、前に見ていた日のままにならないよう、タイムラインは今日にする。
     */
    fun dateToShow(today: LocalDate): LocalDate? = if (this == TIMELINE) today else null

    companion object {
        fun fromKey(key: String?): AppDestination? = entries.firstOrNull { it.key == key }
    }
}

/**
 * 通知・ウィジェットからアプリの画面を開く Intent
 *
 * - 開く画面ごとに action を変える（PendingIntent は extra の違いを区別せず、同じものとして上書きするため）
 * - SINGLE_TOP + CLEAR_TOP: 開いている MainActivity を作り直さず onNewIntent で受け取り、画面だけ切り替える
 * - PendingIntent は IMMUTABLE（送る側に中身を変えさせない）
 */
object AppLinks {

    const val EXTRA_DESTINATION = "com.harugon.trode.extra.DESTINATION"
    private const val ACTION_PREFIX = "com.harugon.trode.action.OPEN_"

    fun intent(context: Context, destination: AppDestination): Intent =
        Intent(context, MainActivity::class.java)
            .setAction(ACTION_PREFIX + destination.key)
            .putExtra(EXTRA_DESTINATION, destination.key)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    /**
     * @param requestCode 通知ごと・ボタンごとに別の値にする（同じ通知の中のボタンが互いに上書きしないように）
     */
    fun pendingIntent(context: Context, destination: AppDestination, requestCode: Int): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            intent(context, destination),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    /** 開くよう頼まれた画面（頼まれていなければ null） */
    fun destinationOf(intent: Intent?): AppDestination? =
        AppDestination.fromKey(intent?.getStringExtra(EXTRA_DESTINATION))
}
