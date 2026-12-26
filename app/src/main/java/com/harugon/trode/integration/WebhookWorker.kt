package com.harugon.trode.integration

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/**
 * Webhook の定期送信ワーカー
 *
 * ネットワークにつながっているときだけ、送る頻度に応じた間隔（15分〜6時間）で WebhookSyncManager.sync() を呼ぶ。
 * 中身が変わっていない日は送らないので、間隔を短くしても重い送信は記録が変わったときだけになる。
 * 到着・出発のときは WebhookTrigger が1回だけの送信を予約する（scheduleOnce）。
 */
@HiltWorker
class WebhookWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val syncManager: WebhookSyncManager
) : CoroutineWorker(context, workerParams) {

    companion object {
        private const val TAG = "WebhookWorker"

        const val WORK_NAME = "webhook_sync"
        private const val ONCE_WORK_NAME = "webhook_sync_once"

        private val networkConstraint = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        /**
         * 定期送信を登録する
         *
         * @param replace true なら間隔を変えて登録し直す（設定変更時）。false なら登録済みならそのまま（アプリ起動時）
         */
        fun schedule(context: Context, intervalMinutes: Int, replace: Boolean) {
            val request = PeriodicWorkRequestBuilder<WebhookWorker>(intervalMinutes.toLong(), TimeUnit.MINUTES)
                .setConstraints(networkConstraint)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                if (replace) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP,
                request
            )
            Log.d(TAG, "Webhook の定期送信を登録 (${intervalMinutes}分間隔)")
        }

        /**
         * [delayMs] 後に1回だけ送る（予約済みなら置き換える。到着・出発が続いたら最後の1回にまとまる）
         */
        fun scheduleOnce(context: Context, delayMs: Long) {
            val request = OneTimeWorkRequestBuilder<WebhookWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setConstraints(networkConstraint)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(ONCE_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(ONCE_WORK_NAME)
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
            Log.d(TAG, "Webhook の定期送信を解除")
        }
    }

    override suspend fun doWork(): Result {
        return try {
            when (val result = syncManager.sync()) {
                // 接続できなかっただけなら、次の周期を待たずに少し後で再試行する
                is WebhookSyncResult.Failed ->
                    if (result.result is WebhookResult.NetworkError) Result.retry() else Result.success()
                else -> Result.success()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Webhook の送信でエラー: ${e.message}", e)
            Result.retry()
        }
    }
}
