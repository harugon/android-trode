package com.harugon.updater

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * バックグラウンドの更新確認（15章）。定期実行と起動時確認の両方で使う。
 * Debug ビルドではワーカー内部でも判定し、何もせずに定期ジョブを止める（6.3）。
 */
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val manager = Updater.getOrNull() ?: return Result.failure()
        if (!manager.isEnabled) {
            manager.cancelBackgroundWork()
            return Result.success()
        }
        return when (manager.runBackground()) {
            BackgroundResult.DONE -> Result.success()
            BackgroundResult.RETRY -> if (runAttemptCount < manager.config.maxRetries) Result.retry() else Result.failure()
            BackgroundResult.FAILED -> Result.failure()
        }
    }
}

internal enum class BackgroundResult { DONE, RETRY, FAILED }
