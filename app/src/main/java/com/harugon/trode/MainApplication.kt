package com.harugon.trode

import android.app.Application
import android.util.Log
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.harugon.trode.analytics.Analytics
import com.harugon.trode.backup.BackupHealthMonitor
import com.harugon.trode.backup.BackupSettingsStore
import com.harugon.trode.backup.BackupWorker
import com.harugon.trode.cloud.DropboxSettingsStore
import com.harugon.trode.cloud.DropboxWorker
import com.harugon.trode.backup.PendingRestore
import com.harugon.trode.backup.RestoreRecoveryWorkerFactory
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.data.local.DatabaseGate
import com.harugon.trode.diagnostics.BatterySampler
import com.harugon.trode.diagnostics.CrashStore
import com.harugon.trode.diagnostics.DiagnosticsSettings
import com.harugon.trode.diagnostics.RecordingEvents
import com.harugon.trode.integration.WebhookSettingsStore
import com.harugon.trode.integration.WebhookTrigger
import com.harugon.trode.integration.WebhookWorker
import com.harugon.trode.service.ServiceWatchdogWorker
import com.harugon.trode.service.TrackingNotification
import com.harugon.trode.service.health.RecordingHealthMonitor
import com.harugon.trode.time.AppClock
import com.harugon.trode.time.SystemAppClock
import com.harugon.trode.timeline.TimelineMaintenanceWorker
import com.harugon.trode.widget.StatusWidget
import com.harugon.updater.Updater
import com.harugon.updater.UpdaterConfig
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * HiltAndroidApp + WorkManager Configuration.Provider の両立
 *
 * WorkManager と Hilt を連携させるには:
 * 1. Application が Configuration.Provider を実装する
 * 2. HiltWorkerFactory を注入して WorkManager に渡す
 *
 * WorkManager の自動初期化（androidx.startup の WorkManagerInitializer）は AndroidManifest で外している
 * （Configuration.Provider の設定で初期化させ、HiltWorkerFactory を使わせるため）。
 */
@HiltAndroidApp
class MainApplication : Application(), Configuration.Provider {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var recordingHealthMonitor: RecordingHealthMonitor

    @Inject
    lateinit var backupHealthMonitor: BackupHealthMonitor

    @Inject
    lateinit var webhookSettingsStore: WebhookSettingsStore

    @Inject
    lateinit var webhookTrigger: WebhookTrigger

    @Inject
    lateinit var crashStore: CrashStore

    @Inject
    lateinit var diagnosticsSettings: DiagnosticsSettings

    @Inject
    lateinit var analytics: Analytics

    @Inject
    lateinit var recordingEvents: RecordingEvents

    @Inject
    lateinit var batterySampler: BatterySampler

    @Inject
    lateinit var applicationScope: CoroutineScope

    @Inject
    lateinit var backupSettingsStore: BackupSettingsStore

    @Inject
    lateinit var dropboxSettingsStore: DropboxSettingsStore

    @Inject
    lateinit var database: AppDatabase

    @Inject
    lateinit var clock: AppClock

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            // 本当の DB を開けない（元のデータに戻しきれなかった・DB がアプリより新しい版）ときは、どの作業も
            // DB を使わずに後回しにする（自動バックアップが空の仮の DB を書き出して古いバックアップを消す・
            // Webhook が空の場所の一覧を送る、などを防ぐ）
            .setWorkerFactory(if (DatabaseGate.isBlocked(this)) RestoreRecoveryWorkerFactory else workerFactory)
            // 端末の空き容量がないと WorkManager は自分の DB に書けず、何も渡さなければアプリごと落ちる。
            // 記録は続けられるので落とさない（定期の作業は、空きが戻った後の起動で動く）
            .setInitializationExceptionHandler { Log.e("MainApplication", "WorkManager を始められませんでした", it) }
            .build()

    override fun onCreate() {
        // 再起動用のプロセス（RestartActivity の :restart）では何もしない
        // （ここで復元を当てると、まだ動いている元のプロセスの DB を差し替えてしまう）
        if (getProcessName() != packageName) {
            super.onCreate()
            return
        }
        // バックアップからの復元を準備してあれば、DB を開く前（Hilt の注入より前）に当てる
        // （注入より前なので、時計は端末のシステム時計を直接渡す）
        PendingRestore.apply(this, SystemAppClock)
        super.onCreate()
        // 復元を当てたなら、Room で開けることを確かめてから確定する（開けずに落ちたら、次の起動で元に戻す）
        if (PendingRestore.awaitingCommit(this)) {
            applicationScope.launch {
                database.openHelper.writableDatabase
                PendingRestore.commit(this@MainApplication, clock)
            }
        }
        // クラッシュを端末内に残す
        crashStore.install()
        // 利用状況の計測は、前に同意しているときだけ始める（答える前・断った後は何も集めない）
        analytics.startIfAllowed()
        // クラッシュの外部への送信も、同意したときだけ始める（Firebase を共用するので、利用状況の計測より後にする）
        diagnosticsSettings.applyOnStart()
        // 記録中の常駐通知のチャンネル（警告の通知のチャンネルとは分ける）
        TrackingNotification.createChannel(this)
        // 自動アップデート（配信サーバーの URL を渡してビルドしたときだけ。デバッグ版では確認もしない）。
        // DB を開けないときも更新は受け取れるようにする（DB がアプリより新しい版のときは、更新で直ることがあるため）
        if (BuildConfig.UPDATE_BASE_URL.isNotBlank()) {
            Updater.initialize(
                this,
                UpdaterConfig(
                    baseUrl = BuildConfig.UPDATE_BASE_URL,
                    appId = BuildConfig.UPDATE_APP_ID,
                    isDebugBuild = BuildConfig.DEBUG,
                    notificationIcon = R.drawable.ic_stat_update
                )
            ).onAppStart()
        }
        // 本当の DB を開けない（復元に失敗して元のデータに戻しきれなかった・DB がアプリより新しい版）。
        // 記録・作業も始めない（画面で理由を案内する）
        if (DatabaseGate.isBlocked(this)) return
        // 記録の開始・停止・アプリの終了の理由などを残す（記録の途切れの理由に使う）
        recordingEvents.start()
        applicationScope.launch { batterySampler.sample() }
        // ウィジェットの選択画面のプレビュー（アプリの版ごとに1回。架空の固定の内容）
        applicationScope.launch { StatusWidget.publishPreviews(this@MainApplication) }

        recordingHealthMonitor.createNotificationChannel()
        backupHealthMonitor.createNotificationChannel()

        // サービス死活監視ワーカーを定期実行で登録
        // - 15分ごとにサービス状態をチェック → 止まっていれば自動再起動
        // - 端末再起動後も WorkManager がスケジュールを自動復元する
        // - 記録を止める端末設定があれば通知する（1日1回まで）
        ServiceWatchdogWorker.schedule(this)

        // タイムラインの確定処理（場所の作成・訪問の保存・自宅/職場の推定）を、アプリを開かなくても進める
        TimelineMaintenanceWorker.schedule(this)

        // 自動バックアップ（保存先のフォルダを選んであるときだけ）
        if (backupSettingsStore.config.value.enabled) BackupWorker.schedule(this)

        // Dropbox への自動バックアップ（つないであるときだけ。回線の条件は設定のとおりに置き換える）
        // アプリのキーを入れずにビルドしたものでは、前のビルドの接続が残っていても送らない（定期の送信も止める）
        if (BuildConfig.DROPBOX_APP_KEY.isEmpty()) {
            DropboxWorker.cancel(this)
            if (dropboxSettingsStore.config.value.connected) dropboxSettingsStore.disconnect()
        } else {
            dropboxSettingsStore.config.value.takeIf { it.connected }?.let { DropboxWorker.schedule(this, it.wifiOnly) }
        }

        // Webhook の定期送信（有効なときだけ。登録済みならそのまま）と、到着・出発での送信
        val webhook = webhookSettingsStore.config.value
        if (webhook.isReady) WebhookWorker.schedule(this, webhook.frequency.intervalMinutes, replace = false)
        webhookTrigger.start()
    }
}
