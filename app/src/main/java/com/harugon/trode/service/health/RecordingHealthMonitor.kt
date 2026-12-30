package com.harugon.trode.service.health

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.onboarding.OnboardingStore
import com.harugon.trode.service.RecordingPermissions
import com.harugon.trode.service.ServiceStateManager
import com.harugon.trode.time.AppClock
import com.harugon.trode.tracker.PendingRecords
import com.harugon.trode.tracker.StorageReserve
import com.harugon.trode.ui.navigation.AppDestination
import com.harugon.trode.ui.navigation.AppLinks
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 記録を止める端末の設定を調べ、1日1回まで警告する
 *
 * 設定はアプリから変更できないため、警告と設定画面への案内だけを行う。
 * - アプリを開いたとき: ダイアログ（MainActivity）
 * - アプリを開いていないとき: 通知（ServiceWatchdogWorker から15分ごとに確認）
 * OK を押すと、問題が続いていても24時間はどちらも出さない（HealthWarningPolicy）。
 */
@Singleton
class RecordingHealthMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val serviceStateManager: ServiceStateManager,
    private val clock: AppClock,
    private val pendingRecords: PendingRecords = PendingRecords(),
    private val storage: StorageReserve = StorageReserve(context),
    private val onboardingStore: OnboardingStore = OnboardingStore(context)
) {
    companion object {
        private const val PREFS_NAME = "recording_health_prefs"
        private const val KEY_ACKNOWLEDGED_AT = "acknowledged_at"
        private const val KEY_ACKNOWLEDGED_ISSUES = "acknowledged_issues"
        private const val KEY_SAMSUNG_ADVICE_SEEN = "samsung_advice_seen"
        private const val KEY_NOTIFIED_AT = "notified_at"
        private const val KEY_NOTIFIED_ISSUES = "notified_issues"

        const val CHANNEL_ID = "recording_health_channel"
        private const val NOTIFICATION_ID = 2

        /** 通知をタップしたときの PendingIntent（記録中の常駐通知のものと重ならない値） */
        private const val REQUEST_OPEN = 200
    }

    /** アプリの画面を表示中か（表示中はダイアログで伝えるので通知しない） */
    @Volatile
    var isAppVisible = false

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * 今表示すべき警告
     *
     * @param showing すでにダイアログを表示中なら、24時間の判定をせず最新の問題を返す
     *   （設定画面から戻ったときに、直した項目を消すため）
     */
    fun warningsToShow(showing: Boolean, now: Long = clock.millis()): List<HealthIssue> {
        val issues = detectIssues()
        if (showing) return issues
        val show = HealthWarningPolicy.shouldShow(
            issues, prefs.getLong(KEY_ACKNOWLEDGED_AT, 0L), issueSet(KEY_ACKNOWLEDGED_ISSUES), now
        )
        return if (show) issues else emptyList()
    }

    private fun detectIssues(): List<HealthIssue> = HealthWarningPolicy.detect(
        readState(),
        samsungAdviceSeen = prefs.getBoolean(KEY_SAMSUNG_ADVICE_SEEN, false),
        samsungConfirmed = onboardingStore.makerConfirmed
    )

    /**
     * 今見つかっている設定の問題（Galaxy の案内は除く。記録の途切れの理由として残す）
     */
    fun currentIssues(): List<HealthIssue> =
        HealthWarningPolicy.detect(readState(), samsungAdviceSeen = true).filter { it != HealthIssue.SAMSUNG_SLEEP }

    /** 記録を保存できない・空き容量が残りわずか（1分ごとの確認に使うので、ほかの設定は読まない） */
    fun hasStorageProblem(now: Long = clock.millis()): Boolean =
        pendingRecords.failure.value?.shouldReport(now) == true || storage.freeBytes() < HealthWarningPolicy.LOW_STORAGE_BYTES

    /**
     * アプリを開いていないときの通知
     *
     * 問題がなくなっていれば、出したままの通知を消す。
     */
    fun notifyIfNeeded(now: Long = clock.millis()) {
        val issues = detectIssues()
        if (issues.isEmpty()) {
            cancelNotification()
            return
        }
        if (isAppVisible) return
        val notify = HealthWarningPolicy.shouldNotify(
            issues,
            prefs.getLong(KEY_ACKNOWLEDGED_AT, 0L), issueSet(KEY_ACKNOWLEDGED_ISSUES),
            prefs.getLong(KEY_NOTIFIED_AT, 0L), issueSet(KEY_NOTIFIED_ISSUES),
            now
        )
        if (!notify || !canNotify()) return

        val text = if (issues.size == 1) issues.first().title else txt(R.string.and_more, issues.first().title, issues.size - 1)
        // 記録の状態と対処を表示する設定トップを開く
        val openApp = AppLinks.pendingIntent(context, AppDestination.RECORDING_SETTINGS, REQUEST_OPEN)
        // ロック画面では、どの設定かまでは出さない
        val publicVersion = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(txt(R.string.recording_may_be_interrupted))
            .build()
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(txt(R.string.recording_may_be_interrupted))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(issues.joinToString("\n") { txt(R.string.bullet_item, it.title) }))
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            // 通知の権限が取り消された直後など
            return
        }
        prefs.edit()
            .putLong(KEY_NOTIFIED_AT, now)
            .putStringSet(KEY_NOTIFIED_ISSUES, issues.map { it.name }.toSet())
            .apply()
    }

    /** 警告の通知チャンネル（記録中の常駐通知とは分け、ユーザーが個別にオフにできるようにする） */
    fun createNotificationChannel() {
        val channel = NotificationChannel(CHANNEL_ID, txt(R.string.recording_warnings), NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = txt(R.string.tells_you_about_device_settings_that_may)
        }
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    private fun cancelNotification() {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    private fun canNotify(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED &&
                NotificationManagerCompat.from(context).areNotificationsEnabled()

    private fun issueSet(key: String): Set<HealthIssue> =
        prefs.getStringSet(key, emptySet()).orEmpty()
            .mapNotNull { name -> HealthIssue.entries.find { it.name == name } }
            .toSet()

    /** OK が押された */
    fun acknowledge(issues: List<HealthIssue>, now: Long = clock.millis()) {
        val editor = prefs.edit()
            .putLong(KEY_ACKNOWLEDGED_AT, now)
            .putStringSet(KEY_ACKNOWLEDGED_ISSUES, issues.map { it.name }.toSet())
        if (HealthIssue.SAMSUNG_SLEEP in issues) editor.putBoolean(KEY_SAMSUNG_ADVICE_SEEN, true)
        editor.apply()
        cancelNotification()
    }

    /** 各問題を直すための設定画面 */
    fun settingsIntent(issue: HealthIssue): Intent {
        val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
        return when (issue) {
            HealthIssue.LOCATION_OFF -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            HealthIssue.BATTERY_OPTIMIZATION ->
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
            HealthIssue.SAVE_FAILED,
            HealthIssue.STORAGE_LOW -> Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
            HealthIssue.LOCATION_POWER_SAVE -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
            HealthIssue.PERMISSION_MISSING,
            HealthIssue.BACKGROUND_LOCATION,
            HealthIssue.BACKGROUND_RESTRICTED,
            HealthIssue.STANDBY_RESTRICTED,
            HealthIssue.SAMSUNG_SLEEP -> appDetails
        }
    }

    /** 設定画面を開けなかったときの代わり（アプリ情報の画面） */
    fun fallbackIntent(): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))

    /** 今の端末の状態（不具合の報告に入れる） */
    fun deviceState(): DeviceHealthState = readState()

    private fun readState(): DeviceHealthState {
        val power = context.getSystemService(PowerManager::class.java)
        val activity = context.getSystemService(ActivityManager::class.java)
        val usage = context.getSystemService(UsageStatsManager::class.java)
        val location = context.getSystemService(LocationManager::class.java)
        // 位置が届いていない時間は、記録の状態と同じ数え方（オンにし直した直後は、オンにした時刻から数える）
        val snapshot = serviceStateManager.currentStatus()
        val enabled = serviceStateManager.isServiceEnabled.value

        return DeviceHealthState(
            recordingEnabled = enabled,
            recordingPermissionsGranted = RecordingPermissions.allGranted(context),
            locationEnabled = location?.isLocationEnabled ?: true,
            backgroundLocationGranted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED,
            backgroundRestricted = activity?.isBackgroundRestricted ?: false,
            standbyRestricted = usage?.appStandbyBucket == UsageStatsManager.STANDBY_BUCKET_RESTRICTED,
            ignoringBatteryOptimizations = power?.isIgnoringBatteryOptimizations(context.packageName) ?: true,
            // 省電力モードがオフのときは常に NO_CHANGE が返る。
            // FOREGROUND_ONLY は位置情報のフォアグラウンドサービスには影響しないため警告しない
            locationLimitedWhenScreenOff = power?.locationPowerSaveMode in setOf(
                PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF,
                PowerManager.LOCATION_MODE_ALL_DISABLED_WHEN_SCREEN_OFF,
                PowerManager.LOCATION_MODE_THROTTLE_REQUESTS_WHEN_SCREEN_OFF
            ),
            isSamsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true),
            recordingStalled = enabled && snapshot.lastFixAt > 0 &&
                    snapshot.silentForMs > ServiceStateManager.LOCATION_WARNING_THRESHOLD_MS,
            saveFailing = pendingRecords.failure.value?.shouldReport(clock.millis()) == true,
            freeBytes = storage.freeBytes()
        )
    }
}
