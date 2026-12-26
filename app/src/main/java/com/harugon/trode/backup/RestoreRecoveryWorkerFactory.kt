package com.harugon.trode.backup

import android.content.Context
import android.util.Log
import androidx.work.ListenableWorker
import androidx.work.Worker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import com.harugon.trode.data.local.DatabaseGate

/**
 * 本当の DB を開けない間（[DatabaseGate.isBlocked]: 復元に失敗して元のデータに戻しきれなかった・
 * 端末の DB がアプリより新しい版）に使う WorkerFactory
 *
 * そのあいだ DB は空の仮のものなので、登録済みの作業（自動バックアップ・Webhook・タイムラインの確定など）は
 * どれも実行せずに後回しにする（復旧する・新しい版を入れてアプリを再起動すれば、通常の WorkerFactory でやり直される）。
 */
object RestoreRecoveryWorkerFactory : WorkerFactory() {

    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters
    ): ListenableWorker = PostponedWorker(appContext, workerParameters, workerClassName)

    private class PostponedWorker(
        context: Context,
        params: WorkerParameters,
        private val workerClassName: String
    ) : Worker(context, params) {
        override fun doWork(): Result {
            Log.w("RestoreRecovery", "本当の DB を開けないため、作業を後回しにします: $workerClassName")
            return Result.retry()
        }
    }
}
