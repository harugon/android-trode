package com.harugon.updater

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** 更新に関する通知（14.4）。通知が許可されていなければ何もしない（次回起動時に案内する）。 */
internal class UpdateNotifier(private val context: Context, private val config: UpdaterConfig) {

    fun canNotify(): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun notifyAvailable(info: UpdateInfo) {
        post(
            ID_STATUS,
            context.getString(R.string.updater_notification_available_title),
            context.getString(R.string.updater_notification_available_text, info.versionName),
            launchIntent(),
        )
    }

    /** OS の確認画面を開く通知。タップ（ユーザー操作）を起点に確認画面を出す。 */
    fun notifyUserAction(info: UpdateInfo?, confirm: Intent?) {
        val pi = confirm?.let {
            PendingIntent.getActivity(context, ID_ACTION, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        } ?: launchIntent()
        post(
            ID_ACTION,
            context.getString(R.string.updater_notification_action_title),
            context.getString(R.string.updater_notification_action_text, info?.versionName ?: ""),
            pi,
        )
    }

    fun notifyUpdated(versionName: String) {
        cancel(ID_ACTION)
        post(ID_STATUS, context.getString(R.string.updater_notification_updated_title), context.getString(R.string.updater_notification_updated_text, versionName), launchIntent())
    }

    fun notifyFailed(info: UpdateInfo?) {
        post(ID_STATUS, context.getString(R.string.updater_notification_failed_title), context.getString(R.string.updater_notification_failed_text, info?.versionName ?: ""), launchIntent())
    }

    fun cancelAll() {
        cancel(ID_ACTION)
        cancel(ID_STATUS)
    }

    private fun cancel(id: Int) = NotificationManagerCompat.from(context).cancel(id)

    private fun launchIntent(): PendingIntent? {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
        return PendingIntent.getActivity(context, ID_STATUS, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun post(id: Int, title: String, text: String, contentIntent: PendingIntent?) {
        if (!canNotify()) return
        ensureChannel()
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(config.notificationIcon)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(contentIntent)
            .build()
        NotificationManagerCompat.from(context).notify(id, n)
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.updater_channel_name), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.updater_channel_description)
            },
        )
    }

    private companion object {
        const val CHANNEL_ID = "harugon_updater"
        const val ID_STATUS = 0x5550
        const val ID_ACTION = 0x5551
    }
}
