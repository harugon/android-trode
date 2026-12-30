package com.harugon.trode.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.harugon.trode.R
import com.harugon.trode.backup.createBackupFile
import com.harugon.trode.i18n.txt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.backup.AutoBackupConfig
import com.harugon.trode.backup.BackupFormat
import com.harugon.trode.backup.BackupLayout
import com.harugon.trode.backup.BackupManager
import com.harugon.trode.backup.BackupManifest
import com.harugon.trode.backup.BackupSettingsStore
import com.harugon.trode.backup.BackupWorker
import com.harugon.trode.backup.MonthlyFolderBackup
import com.harugon.trode.backup.PendingRestore
import com.harugon.trode.backup.RestartActivity
import com.harugon.trode.time.AppClock
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * バックアップの画面の状態
 */
sealed interface BackupState {
    data object Idle : BackupState
    data object Working : BackupState

    /** 作れた */
    data class Created(val manifest: BackupManifest) : BackupState

    /** 復元の準備ができた（確認画面で確定して再起動すると当たる。確定しないまま終わったら当てない） */
    data class ReadyToRestore(
        val manifest: BackupManifest, val missingMonths: List<String> = emptyList(), val olderSet: Boolean = false
    ) : BackupState

    data class Failed(
        val message: String, val restore: Boolean = false,
        val manifest: BackupManifest? = null, val missing: Set<String> = emptySet()
    ) : BackupState
}

/**
 * バックアップと復元の ViewModel
 */
@HiltViewModel
class BackupViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val backupManager: BackupManager,
    private val settings: BackupSettingsStore,
    private val folderBackup: MonthlyFolderBackup,
    private val clock: AppClock
) : ViewModel() {

    private val _state = MutableStateFlow<BackupState>(BackupState.Idle)
    val state: StateFlow<BackupState> = _state.asStateFlow()

    val autoBackup: StateFlow<AutoBackupConfig> = settings.config

    /** 最後に復元した時刻と、そのバックアップを作った時刻 */
    val lastRestore: Pair<Long, Long>? = PendingRestore.lastRestore(context)

    /** 最後の復元に失敗して元のデータに戻した時刻と理由 */
    val lastRestoreFailure: Pair<Long, String>? = PendingRestore.lastFailure(context)

    fun suggestedFileName(): String = BackupFormat.fileName(clock.millis(), clock.zone())

    fun create(uri: Uri) {
        _state.value = BackupState.Working
        viewModelScope.launch {
            _state.value = try {
                BackupState.Created(backupManager.create(uri))
            } catch (e: Exception) {
                BackupState.Failed(txt(R.string.couldnt_create_the_backup, e.message ?: e.javaClass.simpleName))
            }
        }
    }

    fun stageRestore(uri: Uri) = stageRestore { backupManager.stage(uri) }

    /** 月ごとのバックアップのフォルダを選んだ */
    fun stageMonthlyRestore(folder: Uri) = stageRestore { backupManager.stageFolder(folder) }

    private fun stageRestore(stage: suspend () -> BackupManager.Checked) {
        _state.value = BackupState.Working
        viewModelScope.launch {
            _state.value = when (val checked = stage()) {
                is BackupManager.Checked.Ok -> BackupState.ReadyToRestore(checked.manifest, checked.missingMonths, checked.olderSet)
                is BackupManager.Checked.Invalid -> BackupState.Failed(checked.reason, true, checked.manifest, checked.missing)
            }
        }
    }

    fun cancelRestore() {
        _state.value = BackupState.Idle
        viewModelScope.launch { backupManager.cancelStaged() }
    }

    /** 復元を確定し、アプリを再起動して当てる（確定の印を書けなければ再起動しない） */
    fun restartToRestore() {
        _state.value = BackupState.Working
        viewModelScope.launch {
            try {
                backupManager.confirmStaged()
                RestartActivity.restart(context)
            } catch (e: Exception) {
                backupManager.cancelStaged()
                _state.value = BackupState.Failed(txt(R.string.couldnt_start_the_restore, e.message ?: e.javaClass.simpleName))
            }
        }
    }

    fun dismiss() {
        _state.value = BackupState.Idle
    }

    fun setLayout(layout: BackupLayout) = settings.setLayout(layout)

    fun setKeep(keep: Int) = settings.setKeep(keep)

    /**
     * 今すぐ、選んだフォルダに置く
     *
     * 月ごとなら自動と同じものを1回分進める。1つの zip なら手動保存として作り、自動整理の台帳には入れない。
     */
    fun backupNow() {
        val config = autoBackup.value
        val folder = config.folder ?: return
        _state.value = BackupState.Working
        viewModelScope.launch {
            _state.value = try {
                if (config.layout == BackupLayout.MONTHLY) {
                    val manifest = folderBackup.run(config)
                    settings.recordResult(config, clock.millis(), null)
                    _state.value = BackupState.Created(manifest)
                    return@launch
                }
                val uri = withContext(Dispatchers.IO) {
                    createBackupFile(context.contentResolver, folder, suggestedFileName())
                }
                BackupState.Created(backupManager.create(uri))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BackupState.Failed(txt(R.string.couldnt_save_check_the_backup_location))
            }
        }
    }

    fun setAutoBackupFolder(folder: Uri?) {
        val previous = settings.config.value.folder
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val resolver = context.contentResolver
        _state.value = BackupState.Working
        viewModelScope.launch {
            _state.value = try {
                withContext(Dispatchers.IO) {
                    if (folder != null) {
                        resolver.takePersistableUriPermission(folder, flags)
                        try {
                            val parent = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
                            val column = DocumentsContract.Document.COLUMN_FLAGS
                            val writable = resolver.query(parent, arrayOf(column), null, null, null)?.use {
                                it.moveToFirst() && (it.getInt(0) and DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE) != 0
                            }
                            check(writable == true)
                        } catch (e: Exception) {
                            if (folder != previous) runCatching { resolver.releasePersistableUriPermission(folder, flags) }
                            throw e
                        }
                    }
                    settings.setFolder(folder)
                    if (folder == null) BackupWorker.cancel(context) else BackupWorker.schedule(context)
                    if (previous != null && previous != folder) {
                        runCatching { resolver.releasePersistableUriPermission(previous, flags) }
                    }
                }
                BackupState.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BackupState.Failed(txt(R.string.couldnt_set_the_backup_location_choose_a))
            }
        }
    }
}
