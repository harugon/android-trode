package com.harugon.trode.backup

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.AppClock
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/**
 * 自動バックアップ（1日1回、ユーザーが選んだフォルダへ）
 *
 * 選んだフォルダが他のアプリで同期されていれば（Syncthing・各クラウドのアプリなど）、そのままクラウドにも残る。
 * 月ごとに分ける（[BackupLayout.MONTHLY]）なら、変わった月と本体だけを置く（[MonthlyBackupManager]）。
 * 1つの zip にする（[BackupLayout.FULL]）なら、新しい [AutoBackupConfig.keep] 個だけを残し、古いものは消す
 * （この端末が自動保存したものだけ）。分け方を変えても、前の分け方で置いたものは消さない。
 */
@HiltWorker
class BackupWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val backupManager: BackupManager,
    private val settings: BackupSettingsStore,
    private val folderBackup: MonthlyFolderBackup,
    private val clock: AppClock
) : CoroutineWorker(context, params) {

    companion object {
        private const val TAG = "BackupWorker"
        private const val WORK_NAME = "auto_backup"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<BackupWorker>(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }

    override suspend fun doWork(): Result {
        val config = settings.config.value
        val folder = config.folder ?: return Result.success()
        val now = clock.millis()
        return try {
            if (config.layout == BackupLayout.MONTHLY) {
                folderBackup.run(config)
                settings.recordResult(config, clock.millis(), null)
                return Result.success()
            }
            val resolver = applicationContext.contentResolver
            val base = BackupFormat.fileName(now, clock.zone()).removeSuffix(".zip")
            val name = "auto-$base-${java.util.UUID.randomUUID()}.zip"
            val file = createBackupFile(resolver, folder, name)
            backupManager.create(file)
            val id = DocumentsContract.getDocumentId(file)
            val saved = settings.managed(folder) + ManagedBackup(id, name, now)
            settings.saveManaged(folder, saved)
            settings.recordResult(config, clock.millis(), null)
            // 一覧を取得できないときは整理を見送る。手動保存・名前変更済みの文書は対象外。
            try {
                prune(resolver, folder, config, saved)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "保存済み。古い自動バックアップの整理を見送りました", e)
            }
            Log.d(TAG, "自動バックアップを作った")
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "自動バックアップに失敗: ${e.message}", e)
            settings.recordResult(config, clock.millis(), e.message ?: e.javaClass.simpleName)
            // フォルダの権限が外れたなど、繰り返しても直らないことが多いので、次の日に任せる
            Result.success()
        }
    }

    private fun prune(resolver: ContentResolver, folder: Uri, config: AutoBackupConfig, saved: List<ManagedBackup>) {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val existing = mutableMapOf<String, String>()
        resolver.query(children, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) existing[cursor.getString(0)] = cursor.getString(1)
            if (cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING)) return
        } ?: return
        val newest = saved.last()
        if (existing[newest.id] != newest.name) return
        val files = BackupFormat.managedFiles(saved, existing)
        val removed = files.dropLast(config.keep).filter { old ->
            settings.config.value.generation == config.generation &&
                DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(folder, old.id))
        }
        settings.saveManaged(folder, files - removed.toSet())
    }
}

internal fun createBackupFile(resolver: ContentResolver, folder: Uri, name: String): Uri {
    val parent = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
    return DocumentsContract.createDocument(resolver, parent, "application/zip", name)
        ?: error(txt(R.string.couldnt_create_a_file_in_the_backup))
}
