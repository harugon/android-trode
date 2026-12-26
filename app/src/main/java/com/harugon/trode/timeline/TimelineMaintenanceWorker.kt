package com.harugon.trode.timeline

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/**
 * タイムラインの確定処理を定期的に進めるワーカー
 *
 * アプリを開かなくても、記録した日の滞在に場所を作り、訪問を保存し、自宅・職場を推定する
 * （TimelineMaterializer.catchUp）。長い記録が残っているとき（アップデート直後など）は
 * 1回で処理しきれなかった分を続けて処理する。
 */
@HiltWorker
class TimelineMaintenanceWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val materializer: TimelineMaterializer
) : CoroutineWorker(context, workerParams) {

    companion object {
        private const val TAG = "TimelineMaintenance"

        private const val PERIODIC_WORK_NAME = "timeline_maintenance"
        private const val CONTINUE_WORK_NAME = "timeline_maintenance_continue"

        /** 定期実行の間隔（新しい場所の住所・施設名や自宅の推定は、これくらいの遅れで十分） */
        private const val INTERVAL_MINUTES = 60L

        /** 1回で処理する最大日数 */
        private const val MAX_DAYS_PER_RUN = 31

        /** 定期実行を登録する（登録済みならそのまま） */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<TimelineMaintenanceWorker>(INTERVAL_MINUTES, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(PERIODIC_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** 定期実行を待たずに続きを処理する（実行中なら、その後に続ける） */
        fun runSoon(context: Context) {
            val request = OneTimeWorkRequestBuilder<TimelineMaintenanceWorker>().build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(CONTINUE_WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }

    override suspend fun doWork(): Result {
        return try {
            if (materializer.catchUp(MAX_DAYS_PER_RUN)) runSoon(applicationContext)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "確定処理でエラー: ${e.message}", e)
            Result.retry()
        }
    }
}
