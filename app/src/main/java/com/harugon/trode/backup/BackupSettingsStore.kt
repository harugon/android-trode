package com.harugon.trode.backup

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.core.content.edit
import com.harugon.trode.cloud.DropboxSettingsStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 自動バックアップの設定と結果
 *
 * @property folder 保存先のフォルダ（ユーザーが選んだもの。null なら自動バックアップしない）
 * @property layout 分け方（初めて使う人は月ごと。分け方を選べる前から使っている人は、選ぶまで1つの zip のまま）
 * @property keep 残す数（[BackupLayout.FULL] のとき）
 * @property lastAt / lastError 最後に試した時刻と、失敗したときの理由
 */
data class AutoBackupConfig(
    val folder: Uri? = null,
    val layout: BackupLayout = BackupLayout.MONTHLY,
    val keep: Int = AutoBackupConfig.DEFAULT_KEEP,
    val lastAt: Long = 0L,
    val lastError: String? = null,
    val lastSuccess: Long = 0L,
    val lastFailure: Pair<Long, String>? = null,
    val generation: Long = 0L
) {
    val enabled: Boolean get() = folder != null

    companion object {
        const val DEFAULT_KEEP = 7

        /** 選べる残す数 */
        val KEEP_CHOICES = listOf(1, 3, 7)
    }
}

@Singleton
class BackupSettingsStore @Inject constructor(
    @ApplicationContext context: Context
) {
    companion object {
        // 端末ごとの設定なのでバックアップには入れない（BackupFormat.BACKUP_PREFS に含めない）
        private const val PREFS_NAME = "backup_settings"
        private const val KEY_FOLDER = "folder"
        private const val KEY_KEEP = "keep"
        private const val KEY_LAYOUT = "layout"
        private const val KEY_MONTHLY_FOLDER = "monthly_folder"
        private const val KEY_GENERATION = "generation"
        private const val KEY_LAST_AT = "last_at"
        private const val KEY_LAST_ERROR = "last_error"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(read())
    val config: StateFlow<AutoBackupConfig> = _config.asStateFlow()

    private fun readLayout(key: String, usedBefore: Boolean): BackupLayout =
        BackupLayout.entries.firstOrNull { it.name == prefs.getString(key, null) }
            ?: if (usedBefore) BackupLayout.FULL else BackupLayout.MONTHLY

    private fun read(): AutoBackupConfig {
        val folder = prefs.getString(KEY_FOLDER, null)?.let(Uri::parse)
        // 結果は保存先のフォルダごとに持つ
        return AutoBackupConfig(
            folder = folder,
            layout = readLayout(KEY_LAYOUT, usedBefore = prefs.contains(KEY_GENERATION)),
            keep = prefs.getInt(KEY_KEEP, AutoBackupConfig.DEFAULT_KEEP).coerceAtLeast(1),
            generation = prefs.getLong(KEY_GENERATION, 0L),
            lastAt = prefs.getLong("$KEY_LAST_AT/$folder", 0L),
            lastError = prefs.getString("$KEY_LAST_ERROR/$folder", null),
            lastSuccess = prefs.getLong("success/$folder", 0L),
            lastFailure = prefs.getString("failureReason/$folder", null)?.let {
                prefs.getLong("failureAt/$folder", 0L) to it
            }
        )
    }

    @Synchronized
    fun setFolder(folder: Uri?) {
        if (config.value.folder == folder) return
        prefs.edit().putString(KEY_FOLDER, folder?.toString())
            // 使い始めたら、そのときの分け方を残す（次からは「前から使っている人」と区別できなくなる）
            .putString(KEY_LAYOUT, config.value.layout.name)
            .putLong(KEY_GENERATION, config.value.generation + 1).apply()
        _config.value = read()
    }

    @Synchronized
    fun setLayout(layout: BackupLayout) {
        prefs.edit().putString(KEY_LAYOUT, layout.name).apply()
        _config.value = read()
    }

    @Synchronized
    fun setKeep(keep: Int) {
        prefs.edit().putInt(KEY_KEEP, keep.coerceAtLeast(1)).apply()
        _config.value = read()
    }

    /** 月ごとのバックアップを置く、この端末のフォルダの名前（1回作ったら変えない） */
    @Synchronized
    fun monthlyFolderName(): String = prefs.getString(KEY_MONTHLY_FOLDER, null)
        ?: (MonthlyFormat.DIR_PREFIX + DropboxSettingsStore.newDeviceFolder(Build.MODEL))
            .also { prefs.edit(commit = true) { putString(KEY_MONTHLY_FOLDER, it) } }

    fun monthlyLedger(folder: Uri): MonthlyLedger = MonthlyLedger.decode(prefs.getString("monthly/$folder", null))

    fun saveMonthlyLedger(folder: Uri, ledger: MonthlyLedger) =
        prefs.edit(commit = true) { putString("monthly/$folder", ledger.encode()) }

    @Synchronized
    fun recordResult(run: AutoBackupConfig, at: Long, error: String?) {
        if (run.generation != config.value.generation) return
        val folder = run.folder ?: return
        val edit = prefs.edit().putLong("$KEY_LAST_AT/$folder", at).putString("$KEY_LAST_ERROR/$folder", error)
        if (error == null) {
            edit.putLong("success/$folder", at)
        } else {
            edit.putLong("failureAt/$folder", at).putString("failureReason/$folder", error)
        }
        edit.apply()
        _config.value = read()
    }

    fun managed(folder: Uri): List<ManagedBackup> = runCatching {
        BackupFormat.json.decodeFromString<List<ManagedBackup>>(prefs.getString("files/$folder", null) ?: "[]")
    }.getOrDefault(emptyList())

    fun saveManaged(folder: Uri, files: List<ManagedBackup>) {
        prefs.edit().putString("files/$folder", BackupFormat.json.encodeToString(files)).apply()
    }
}
