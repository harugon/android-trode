package com.harugon.trode.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.ui.navigation.AppDestination
import com.harugon.trode.ui.navigation.AppLinks

/**
 * 記録中の常駐通知に出す内容（android.* に依存しない。JVM ユニットテストで確かめられる）
 *
 * @property title 見出し（記録の状態）
 * @property text 本文
 * @property lastFixAt 最終測位の時刻を通知の時刻として出すなら、その時刻（出さなければ 0）
 */
data class TrackingNotificationContent(
    val status: RecordingStatus,
    val title: String,
    val text: String,
    val lastFixAt: Long
)

/**
 * 常駐通知の内容の決め方
 *
 * 通知を作り直すのは内容が変わったときだけにする（位置が届くたびには更新しない）。そのため:
 * - 記録中は時刻を出さない（出すと1分ごとに更新することになる）
 * - 位置が遅れている・古いときは、最終測位の時刻を出す。位置が届いていない間はこの時刻は変わらないので、
 *   状態が変わるまで更新は起きない（経過時間は OS が通知の時刻の横に出す）
 * - 場所の名前は出さない（ロック画面や画面の共有で見られることがあるため）
 */
object TrackingNotificationTexts {

    fun of(snapshot: RecordingSnapshot): TrackingNotificationContent {
        val status = snapshot.status
        val showFix = (status == RecordingStatus.LOCATION_DELAYED || status == RecordingStatus.LOCATION_STALE) &&
                snapshot.lastFixAt > 0L
        val text = when (status) {
            RecordingStatus.RECORDING -> txt(R.string.recording_your_location_and_activity_in)
            RecordingStatus.WAITING_FIRST_FIX -> txt(R.string.recording_started_waiting_for_a_location)
            RecordingStatus.LOCATION_DELAYED ->
                if (showFix) txt(R.string.the_time_of_the_last_location_it_may_be)
                else txt(R.string.no_location_is_being_received_it_may_be)
            RecordingStatus.LOCATION_STALE ->
                if (showFix) txt(R.string.no_location_since_this_time_tap_to_check)
                else txt(R.string.no_location_is_being_received_tap_to)
            RecordingStatus.SAVE_FAILED -> txt(R.string.check_the_free_space_on_your_device_2)
            RecordingStatus.LOCATION_OFF -> txt(R.string.turn_on_device_location_to_continue)
            RecordingStatus.NO_PERMISSION -> txt(R.string.allow_the_permissions_needed_for)
            RecordingStatus.NEEDS_RECOVERY -> txt(R.string.tap_to_check_the_recording_status)
            RecordingStatus.STOPPED -> txt(R.string.recording_is_off)
        }
        return TrackingNotificationContent(
            status = status,
            title = if (status == RecordingStatus.RECORDING) txt(R.string.trode_is_recording) else status.label,
            text = text,
            lastFixAt = if (showFix) snapshot.lastFixAt else 0L
        )
    }
}

/**
 * 記録中の常駐通知（フォアグラウンドサービスの通知）
 *
 * OS が描く標準の通知（NotificationCompat）にし、独自のレイアウトは使わない。
 * チャンネル・通知ID・重要度（低）は変えない（ユーザーが OS の設定で変えた内容を保つため）。
 */
object TrackingNotification {

    const val CHANNEL_ID = "tracking_channel"
    const val NOTIFICATION_ID = 1

    // PendingIntent の requestCode（警告の通知 RecordingHealthMonitor とも重ならない値）
    private const val REQUEST_OPEN = 100
    private const val REQUEST_TIMELINE = 101
    private const val REQUEST_RECORDING_SETTINGS = 102

    /** 記録中の通知のチャンネル（警告の通知とは分け、ユーザーが別々にオン・オフできるようにする） */
    fun createChannel(context: Context) {
        val channel = NotificationChannel(CHANNEL_ID, txt(R.string.location_recording), NotificationManager.IMPORTANCE_LOW).apply {
            description = txt(R.string.recording_location_and_activity_in_the)
        }
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    fun build(context: Context, content: TrackingNotificationContent): Notification {
        val problem = content.status.isProblem
        // 本文をタップしたとき: 問題があれば記録の設定（状態と復旧）、なければタイムライン
        val open = AppLinks.pendingIntent(
            context,
            if (problem) AppDestination.RECORDING_SETTINGS else AppDestination.TIMELINE,
            REQUEST_OPEN
        )
        // ロック画面では、状態の見出しだけを出す（本文・ボタンは出さない）
        val publicVersion = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_trode)
            .setContentTitle(if (problem) content.title else txt(R.string.recording_location))
            .build()
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle(content.title)
            .setContentText(content.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content.text))
            .setSmallIcon(
                if (content.status.tone == RecordingStatus.Tone.ERROR) android.R.drawable.stat_sys_warning
                else R.drawable.ic_stat_trode
            )
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(open)
            .addAction(
                android.R.drawable.ic_menu_agenda,
                txt(R.string.timeline),
                AppLinks.pendingIntent(context, AppDestination.TIMELINE, REQUEST_TIMELINE)
            )
            .addAction(
                android.R.drawable.ic_menu_preferences,
                txt(R.string.recording_settings),
                AppLinks.pendingIntent(context, AppDestination.RECORDING_SETTINGS, REQUEST_RECORDING_SETTINGS)
            )
            .setShowWhen(content.lastFixAt > 0L)
            .setWhen(if (content.lastFixAt > 0L) content.lastFixAt else 0L)
            .setSubText(if (content.lastFixAt > 0L) txt(R.string.last_fix) else null)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            // 内容が変わっても音・振動を鳴らし直さない
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build()
    }
}
