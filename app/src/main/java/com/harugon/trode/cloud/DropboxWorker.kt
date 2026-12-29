package com.harugon.trode.cloud

import android.content.Context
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
import androidx.work.workDataOf
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.util.concurrent.TimeUnit

/**
 * Dropbox への自動バックアップ（1日1回。「今すぐ送る」とつないだ直後にも1回）
 *
 * 1回で送りきれなかった日は、すぐに続けて送る（はじめてつないで、過去の記録をまとめて送るとき）。
 * 通信できないなど時間をおけば直りそうな失敗は、何回かやり直す。
 */
@HiltWorker
class DropboxWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val manager: DropboxSyncManager,
    private val store: DropboxSettingsStore
) : CoroutineWorker(context, params) {

    companion object {
        private const val WORK_NAME = "dropbox_backup"
        private const val NOW_WORK_NAME = "dropbox_backup_now"
        private const val MORE_WORK_NAME = "dropbox_backup_more"
        private const val KEY_FORCE_FULL = "force_full"
        private const val KEY_ANY_NETWORK = "any_network"
        private const val MAX_ATTEMPTS = 3

        /** @param anyNetwork 「今すぐ送る」を押したとき（回線も電池の残りも問わない） */
        private fun constraints(wifiOnly: Boolean, anyNetwork: Boolean = false) = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly && !anyNetwork) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(!anyNetwork)
            .build()

        /** 1日1回の送信を登録する（回線の条件を変えたときも、これで置き換える） */
        fun schedule(context: Context, wifiOnly: Boolean) {
            val request = PeriodicWorkRequestBuilder<DropboxWorker>(1, TimeUnit.DAYS)
                .setConstraints(constraints(wifiOnly))
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        /**
         * 1回送る
         *
         * @param forceFull フルバックアップも必ず作る（前に送ってから間がなくても）
         * @param anyNetwork 回線を問わない（「今すぐ送る」を押したとき）。false なら「Wi-Fi のときだけ」の設定に従う
         *   （つないだ直後の1回など）
         * @param wifiOnly 「Wi-Fi のときだけ送る」の設定
         */
        fun runNow(context: Context, forceFull: Boolean, anyNetwork: Boolean, wifiOnly: Boolean) {
            val request = OneTimeWorkRequestBuilder<DropboxWorker>()
                .setConstraints(constraints(wifiOnly, anyNetwork))
                .setInputData(workDataOf(KEY_FORCE_FULL to forceFull, KEY_ANY_NETWORK to anyNetwork))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NOW_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
        }

        /**
         * 送りきれなかった日を続けて送る（動いている自分の後ろにつなぐ。置き換えると自分が止められる）
         *
         * 回線の条件は、始めた送信と同じにする（定期・つないだ直後の送信の続きは、Wi-Fi のときだけの設定に従う）
         */
        private fun continueLater(context: Context, anyNetwork: Boolean, wifiOnly: Boolean, forceFull: Boolean) {
            val request = OneTimeWorkRequestBuilder<DropboxWorker>()
                .setConstraints(constraints(wifiOnly, anyNetwork))
                .setInputData(workDataOf(KEY_FORCE_FULL to forceFull, KEY_ANY_NETWORK to anyNetwork))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(MORE_WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }

        /** 「今すぐ」か続きの送信が、動いている・待っているか（画面に出す） */
        fun running(context: Context): Flow<Boolean> {
            val wm = WorkManager.getInstance(context)
            fun active(name: String) = wm.getWorkInfosForUniqueWorkFlow(name).map { infos -> infos.any { !it.state.isFinished } }
            return combine(active(NOW_WORK_NAME), active(MORE_WORK_NAME)) { now, more -> now || more }
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(MORE_WORK_NAME)
            WorkManager.getInstance(context).cancelUniqueWork(NOW_WORK_NAME)
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }

    override suspend fun doWork(): Result =
        when (val result = manager.sync(forceFull = inputData.getBoolean(KEY_FORCE_FULL, false))) {
            is DropboxSyncResult.Done -> {
                // 送りきれなかった日・月は、続けて送る（フルバックアップを送りきっていれば、作り直さない）
                if (result.hasMore) {
                    continueLater(
                        applicationContext, inputData.getBoolean(KEY_ANY_NETWORK, false), store.config.value.wifiOnly, result.fullPending
                    )
                }
                Result.success()
            }
            is DropboxSyncResult.Failed ->
                if (result.failure.transient && runAttemptCount + 1 < MAX_ATTEMPTS) Result.retry() else Result.success()
            DropboxSyncResult.NotConnected, DropboxSyncResult.NothingSelected, DropboxSyncResult.Stopped -> Result.success()
        }
}
