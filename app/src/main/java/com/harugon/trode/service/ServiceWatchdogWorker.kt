package com.harugon.trode.service

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.harugon.trode.backup.BackupHealthMonitor
import com.harugon.trode.diagnostics.BatterySampler
import com.harugon.trode.diagnostics.GapReporter
import com.harugon.trode.diagnostics.RecordingEvents
import com.harugon.trode.service.health.HealthIssue
import com.harugon.trode.service.health.RecordingHealthMonitor
import com.harugon.trode.tracker.PersistenceWriter
import com.harugon.trode.tracker.StorageReserve
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/**
 * サービス死活監視ワーカー
 *
 * 目的:
 * - アプリが強制終了・システムにkillされた後、WorkManagerが定期的に復旧を試みる
 * - フォアグラウンドサービスだけでは守れない場合のセーフティネット
 *
 * 動作:
 * - 15分ごとに起動（WorkManagerの最小間隔）
 * - ServiceStateManager.onAppStart() を呼び出してサービス状態をチェック
 * - サービスが有効なのに停止していれば自動再起動
 * - 記録を止める端末設定があれば通知する（RecordingHealthMonitor、1日1回まで）
 * - 保存できずに待っている記録があれば書いてみて、空き容量の予備がなければ作る（StorageReserve）
 * - 自動バックアップが何日もできていなければ通知する（BackupHealthMonitor）
 * - 記録の途切れの理由のために、見つけた設定の問題と記録の再開を残し、電池残量を記録する
 * - ホーム画面のウィジェットを今の状態にする（復旧に失敗した・権限がないときこそ伝えたいので、どの終わり方でも行う）
 *
 * WorkManager の特性:
 * - Dozeモードでも実行される（制約なし設定のため）
 * - アプリプロセスが死んでいても OS が Worker を起動する
 * - 端末再起動後も自動的にスケジュールが復元される
 *
 * 注意:
 * - WorkManager の最小間隔は 15分（OS制限）
 * - これより短い復旧は START_STICKY によるサービス自動再起動に依存する
 */
@HiltWorker
class ServiceWatchdogWorker @AssistedInject constructor(
    @Assisted private val context: Context,
    @Assisted workerParams: WorkerParameters,
    private val serviceStateManager: ServiceStateManager,
    private val recordingHealthMonitor: RecordingHealthMonitor,
    private val recordingEvents: RecordingEvents,
    private val batterySampler: BatterySampler,
    private val recordingStatusUpdater: RecordingStatusUpdater,
    private val gapReporter: GapReporter,
    private val persistenceWriter: PersistenceWriter,
    private val storageReserve: StorageReserve,
    private val backupHealthMonitor: BackupHealthMonitor
) : CoroutineWorker(context, workerParams) {

    companion object {
        private const val TAG = "ServiceWatchdogWorker"

        /** WorkManagerで使うユニーク名（重複登録を防ぐ） */
        const val WORK_NAME = "service_watchdog"

        /** 監視間隔（WorkManagerの最小値は15分） */
        private const val INTERVAL_MINUTES = 15L

        /**
         * WorkManagerにウォッチドッグを登録する
         *
         * アプリ起動時（MainApplication.onCreate）から呼ぶ。
         * KEEP: 既に登録済みなら何もしない（重複登録防止）
         */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ServiceWatchdogWorker>(
                INTERVAL_MINUTES, TimeUnit.MINUTES
            ).build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,  // 既存があればそのまま
                request
            )

            Log.d(TAG, "ウォッチドッグ登録 (${INTERVAL_MINUTES}分間隔)")
        }

        /**
         * ウォッチドッグをキャンセルする（サービスを恒久的に停止する場合）
         */
        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
            Log.d(TAG, "ウォッチドッグキャンセル")
        }
    }

    override suspend fun doWork(): Result {
        Log.d(TAG, "ウォッチドッグ起動")
        protectRecords()
        return try {
            check()
        } finally {
            // 復旧に失敗したとき（retry）・権限がないときも、必ずここを通す
            try {
                recordingStatusUpdater.refreshNow("死活監視")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "ウィジェットを更新できませんでした: ${e.message}")
            }
        }
    }

    /** 記録を失わないための見回り（ここで失敗しても、記録の復旧は必ず行う） */
    private suspend fun protectRecords() {
        try {
            persistenceWriter.flushPending()
            storageReserve.prepare()
            backupHealthMonitor.check(appVisible = recordingHealthMonitor.isAppVisible)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "保存とバックアップの見回りに失敗: ${e.message}", e)
        }
    }

    private suspend fun check(): Result {
        return try {
            batterySampler.sample()
            // 空き容量が残りわずかなだけでは記録は止まらないので、途切れの理由には残さない
            recordingEvents.recordIssues(recordingHealthMonitor.currentIssues() - HealthIssue.STORAGE_LOW)
            // アプリの制限の段階は通知がないので、見回りのたびに読む
            recordingEvents.recordPowerState()
            // 記録の途切れの診断に同意していれば、終わった途切れを送る
            gapReporter.sendNewGaps()

            // 権限が取り消されていたら、再起動しても記録できない。通知で知らせるだけにする
            // （再試行しても直らないので retry にはしない）
            if (!RecordingPermissions.allGranted(applicationContext)) {
                Log.w(TAG, "ウォッチドッグ: 記録に必要な権限がないため復旧しない")
                recordingHealthMonitor.notifyIfNeeded()
                return Result.success()
            }

            // サービスが有効なのに止まっていれば再起動する
            if (serviceStateManager.isServiceEnabled.value && !serviceStateManager.isServiceInstanceRunning()) {
                recordingEvents.recordRecovered()
            }
            serviceStateManager.onAppStart()
            recordingHealthMonitor.notifyIfNeeded()

            // 復旧成否を確認する
            // startService() は内部で例外を握りつぶしてログ/警告にする実装のため、
            // 呼び出し後のサービス実行状態（開始直後の待ち時間を含む）で成否を判断する。
            // 有効なのに停止したままなら復旧失敗 → WorkManager にリトライを指示する。
            if (serviceStateManager.isServiceEnabled.value &&
                !serviceStateManager.isServiceInstanceRunning()
            ) {
                Log.w(TAG, "ウォッチドッグ: 復旧失敗 → リトライ予約")
                return Result.retry()
            }

            Log.d(TAG, "ウォッチドッグ完了")
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "ウォッチドッグエラー: ${e.message}", e)
            Result.retry()
        }
    }
}
