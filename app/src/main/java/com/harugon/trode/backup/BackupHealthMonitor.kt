package com.harugon.trode.backup

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.harugon.trode.R
import com.harugon.trode.cloud.DropboxSettingsStore
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
import com.harugon.trode.i18n.txtCount
import com.harugon.trode.time.AppClock
import com.harugon.trode.ui.navigation.AppDestination
import com.harugon.trode.ui.navigation.AppLinks
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 自動バックアップ（フォルダ・Dropbox）が長くできていないとき、通知で知らせる
 *
 * 結果は設定の画面にも出しているが、画面を開かないと気づけないため。
 * 死活監視（ServiceWatchdogWorker）から15分ごとに確かめる。判定は [BackupHealthPolicy]。
 */
@Singleton
class BackupHealthMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val backupSettings: BackupSettingsStore,
    private val dropboxSettings: DropboxSettingsStore,
    private val clock: AppClock
) {
    companion object {
        private const val PREFS_NAME = "backup_health_prefs"
        private const val KEY_CHECKED_AT = "checked_at"

        const val CHANNEL_ID = "backup_health_channel"
        const val NOTIFICATION_ID = 3

        /** 通知をタップしたときの PendingIntent（ほかの通知のものと重ならない値） */
        private const val REQUEST_OPEN = 300

        private val dayFormat by localized { DateTimeFormatter.ofPattern(txt(R.string.mmm_d), textLocale()) }
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * 確かめて、必要なら知らせる。直っていれば、出したままの通知を消す
     *
     * @param appVisible アプリの画面を表示中か（表示中は通知しない）
     */
    fun check(appVisible: Boolean) {
        val now = clock.millis()
        val states = states()
        val lastCheckedAt = prefs.getLong(KEY_CHECKED_AT, 0L)
        val problems = states.mapNotNull { state ->
            val baseline = BackupHealthPolicy.baseline(state, savedBaseline(state.target), lastCheckedAt, now)
            saveBaseline(state.target, baseline)
            BackupHealthPolicy.problem(state, baseline, now)
        }
        prefs.edit {
            putLong(KEY_CHECKED_AT, now)
            // 直った・やめた行き先は、次に困ったときにすぐ知らせる
            BackupTarget.entries.filter { target -> problems.none { it.target == target } }.forEach { remove(notifiedKey(it)) }
        }
        if (problems.isEmpty()) {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
            return
        }
        val notifiedAt = BackupTarget.entries.mapNotNull { target ->
            prefs.getLong(notifiedKey(target), 0L).takeIf { it > 0 }?.let { target to it }
        }.toMap()
        if (appVisible || !BackupHealthPolicy.shouldNotify(problems, notifiedAt, now) || !notify(problems)) return
        prefs.edit { problems.forEach { putLong(notifiedKey(it.target), now) } }
    }

    private fun states(): List<BackupTargetState> = buildList {
        val folder = backupSettings.config.value
        if (folder.enabled) {
            add(BackupTargetState(BackupTarget.FOLDER, folder.generation.toString(), folder.lastSuccess, folder.lastError != null))
        }
        val dropbox = dropboxSettings.config.value
        if (dropbox.active) {
            add(BackupTargetState(BackupTarget.DROPBOX, dropboxSettings.generation().toString(), dropbox.lastSuccessAt, dropbox.lastError != null))
        }
    }

    private fun savedBaseline(target: BackupTarget): BackupBaseline? =
        prefs.getString("baseline_setup/${target.name}", null)?.let { BackupBaseline(it, prefs.getLong("baseline_since/${target.name}", 0L)) }

    private fun saveBaseline(target: BackupTarget, baseline: BackupBaseline) {
        if (savedBaseline(target) == baseline) return
        prefs.edit {
            putString("baseline_setup/${target.name}", baseline.setup)
            putLong("baseline_since/${target.name}", baseline.since)
        }
    }

    private fun notifiedKey(target: BackupTarget) = "notified_at/${target.name}"

    /** @return 出せたか */
    private fun notify(problems: List<BackupProblem>): Boolean {
        if (!canNotify()) return false
        val zone = clock.zone()
        val title = txtCount(R.plurals.no_backup_for_days, problems.maxOf { it.days }, problems.maxOf { it.days })
        val lines = problems.joinToString("\n") { problem ->
            val last = problem.lastSuccess.takeIf { it > 0 }
                ?.let { txt(R.string.last_successful_backup, dayFormat.format(Instant.ofEpochMilli(it).atZone(zone))) } ?: txt(R.string.no_backup_has_succeeded_yet)
            "${problem.target.label}: $last"
        }
        fun builder(text: String) = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(title)
            .setContentText(text)
        val notification = builder(lines.substringBefore('\n'))
            .setStyle(NotificationCompat.BigTextStyle().bigText(txt(R.string.tap_to_see_why_and_check_the_settings, lines)))
            .setContentIntent(AppLinks.pendingIntent(context, AppDestination.BACKUP, REQUEST_OPEN))
            .setAutoCancel(true)
            // ロック画面では、行き先までは出さない
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(builder(txt(R.string.tap_to_check)).build())
            .build()
        return try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
            true
        } catch (e: SecurityException) {
            // 通知の権限が取り消された直後など
            false
        }
    }

    /** 記録の警告とは別のチャンネルにする（個別にオフにできるように） */
    fun createNotificationChannel() {
        val channel = NotificationChannel(CHANNEL_ID, txt(R.string.backup_warnings), NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = txt(R.string.lets_you_know_when_automatic_backup_has)
        }
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    private fun canNotify(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
                NotificationManagerCompat.from(context).areNotificationsEnabled()
}
