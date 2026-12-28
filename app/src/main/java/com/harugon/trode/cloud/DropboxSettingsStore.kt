package com.harugon.trode.cloud

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.harugon.trode.backup.BackupLayout
import com.harugon.trode.backup.MonthlyLedger
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import android.os.Build
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Dropbox への自動バックアップの設定と結果
 *
 * @property connected Dropbox につないであるか（認可の情報を持っているか）
 * @property accountName つないだアカウントの名前（画面に出す。取れなければ null）
 * @property fullBackup フルバックアップ（zip。記録・場所・設定のすべて）を送る
 * @property dailyJson 日ごとの JSON（確定した日を1日1ファイル）を送る
 *   （どちらも初めはオフ。つなぐ前にユーザーが選ぶ。選んだものだけを、つないだ直後から送る）
 * @property wifiOnly 定期の送信を Wi-Fi など従量制でない回線のときだけにする
 * @property layout フルバックアップの分け方（初めて使う人は月ごと。分け方を選べる前から使っている人は、選ぶまで1つの zip のまま）
 * @property keep フルバックアップを残す数（[BackupLayout.FULL] のとき）
 * @property lastAt / lastError / lastMessage 最後に試した時刻と、失敗したときの理由・うまくいったときの説明
 * @property lastSuccessAt 最後にうまくいった時刻（まだなければ 0）
 * @property lastFullAt 最後にフルバックアップを送れた時刻
 * @property deviceFolder この端末の送り先のフォルダ（devices/ の下。つなぐときに作る）
 */
data class DropboxConfig(
    val connected: Boolean = false,
    val accountName: String? = null,
    val fullBackup: Boolean = false,
    val dailyJson: Boolean = false,
    val wifiOnly: Boolean = true,
    val layout: BackupLayout = BackupLayout.MONTHLY,
    val keep: Int = DEFAULT_KEEP,
    val lastAt: Long = 0L,
    val lastError: String? = null,
    val lastMessage: String? = null,
    val lastSuccessAt: Long = 0L,
    val lastFullAt: Long = 0L,
    val deviceFolder: String? = null
) {
    /** 送るものが1つでも選ばれている */
    val active: Boolean get() = connected && (fullBackup || dailyJson)

    companion object {
        const val DEFAULT_KEEP = 7
    }
}

/**
 * Dropbox への自動バックアップの設定（端末ごと。バックアップには入れない: BackupFormat.BACKUP_PREFS に含めない）
 *
 * 認可の情報（更新用のトークンを含む）もここに置く。Android の自動バックアップからは外してある
 * （data_extraction_rules.xml）ので、端末の外には出ない。
 *
 * 送っている途中で接続を切った・つなぎ直したときに古い送信を止めるよう、つなぐ・切るたびに番号（[generation]）を変える。
 */
@Singleton
class DropboxSettingsStore @Inject constructor(
    @ApplicationContext context: Context
) {
    companion object {
        const val PREFS_NAME = "dropbox_settings"
        private const val KEY_CREDENTIAL = "credential"
        private const val KEY_ACCOUNT = "account_name"
        private const val KEY_FULL = "full_backup"
        private const val KEY_DAILY = "daily_json"
        private const val KEY_WIFI_ONLY = "wifi_only"
        private const val KEY_KEEP = "keep"
        private const val KEY_LAYOUT = "layout"
        private const val KEY_MONTHLY = "monthly_ledger"
        private const val KEY_LAST_AT = "last_at"
        private const val KEY_LAST_ERROR = "last_error"
        private const val KEY_LAST_MESSAGE = "last_message"
        private const val KEY_LAST_SUCCESS_AT = "last_success_at"
        private const val KEY_LAST_FULL_AT = "last_full_at"
        private const val KEY_DAY_CURSOR = "day_cursor"
        private const val KEY_REVISIONS_CHECKED_AT = "revisions_checked_at"
        private const val KEY_GENERATION = "generation"
        private const val KEY_DEVICE_FOLDER = "device_folder"
        private const val KEY_RESTORE_SEEN = "restore_seen"

        /** 端末のフォルダの名前（機種名と、端末ごとに1回だけ作る番号。例: Pixel-8-1a2b3c4d） */
        internal fun newDeviceFolder(model: String?): String {
            val name = (model ?: "").replace(Regex("[^A-Za-z0-9]+"), "-").trim('-').take(24).ifEmpty { "Android" }
            return "$name-${UUID.randomUUID().toString().replace("-", "").take(8)}"
        }
    }

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(read())
    val config: StateFlow<DropboxConfig> = _config.asStateFlow()

    private fun read() = DropboxConfig(
        connected = prefs.getString(KEY_CREDENTIAL, null) != null,
        accountName = prefs.getString(KEY_ACCOUNT, null),
        fullBackup = prefs.getBoolean(KEY_FULL, false),
        dailyJson = prefs.getBoolean(KEY_DAILY, false),
        wifiOnly = prefs.getBoolean(KEY_WIFI_ONLY, true),
        layout = BackupLayout.entries.firstOrNull { it.name == prefs.getString(KEY_LAYOUT, null) }
            ?: if (prefs.contains(KEY_FULL)) BackupLayout.FULL else BackupLayout.MONTHLY,
        keep = prefs.getInt(KEY_KEEP, DropboxConfig.DEFAULT_KEEP).coerceAtLeast(1),
        lastAt = prefs.getLong(KEY_LAST_AT, 0L),
        lastError = prefs.getString(KEY_LAST_ERROR, null),
        lastMessage = prefs.getString(KEY_LAST_MESSAGE, null),
        // 成功した時刻を残す前の版で最後がうまくいっていれば、その時刻を使う
        lastSuccessAt = prefs.getLong(KEY_LAST_SUCCESS_AT, if (prefs.getString(KEY_LAST_ERROR, null) == null) prefs.getLong(KEY_LAST_AT, 0L) else 0L),
        lastFullAt = prefs.getLong(KEY_LAST_FULL_AT, 0L),
        deviceFolder = prefs.getString(KEY_DEVICE_FOLDER, null)
    )

    private fun update(block: SharedPreferences.Editor.() -> Unit) {
        prefs.edit(commit = true, action = block)
        _config.value = read()
    }

    /** 今の設定の番号（つなぐ・切るたびに変わる） */
    @Synchronized
    fun generation(): Long = prefs.getLong(KEY_GENERATION, 0L)

    /** 送り始めたときから、つなぎ直していない・切っていない */
    @Synchronized
    fun isCurrent(generation: Long): Boolean = generation == generation() && prefs.getString(KEY_CREDENTIAL, null) != null

    /**
     * この端末の送り先のフォルダの名前
     *
     * 同じ Dropbox に何台からつないでも、互いのバックアップを上書き・削除しないよう、端末ごとに分ける。
     * 1回作ったら、切ってつなぎ直しても変えない（この設定は端末の引っ越し・バックアップに入らないので、
     * 新しい端末では別のフォルダになる）。
     */
    @Synchronized
    fun deviceFolder(): String =
        prefs.getString(KEY_DEVICE_FOLDER, null) ?: newDeviceFolder(Build.MODEL).also { folder ->
            update { putString(KEY_DEVICE_FOLDER, folder) }
        }

    /**
     * バックアップから復元した後に、送った進み具合を最初からにする
     *
     * 復元すると記録が入れ替わるので、送った日・直した日の印が合わなくなる。日ごとの JSON は最初の日から送り直し
     * （同じ名前に上書き）、フルバックアップも次の回に送る。送っている途中のものは止める。
     *
     * @param restoredAt 復元した時刻（同じ復元で何度もやり直さないよう覚える）
     * @return やり直すことにした（つないでいて、まだ見ていない復元だった）
     */
    @Synchronized
    fun onRestored(restoredAt: Long, now: Long): Boolean {
        if (prefs.getLong(KEY_RESTORE_SEEN, 0L) == restoredAt) return false
        val connected = prefs.getString(KEY_CREDENTIAL, null) != null
        update {
            putLong(KEY_RESTORE_SEEN, restoredAt)
            // つないでいなければ、つなぐときに最初から送るので、印だけ覚える
            if (connected) {
                putLong(KEY_GENERATION, generation() + 1)
                remove(KEY_DAY_CURSOR)
                putLong(KEY_REVISIONS_CHECKED_AT, now)
                remove(KEY_LAST_FULL_AT)
            }
        }
        return connected
    }

    /** 認可の情報（DbxCredential を JSON にしたもの） */
    fun credential(): String? = prefs.getString(KEY_CREDENTIAL, null)

    /**
     * つなぐ（つなぎ直したときも、日ごとの JSON は記録の最初の日から送り直す。前の結果は消す）
     *
     * @param now つないだ時刻（これより前の「直した日」は、最初の日から送るときに一緒に送られるので数えない）
     */
    @Synchronized
    fun connect(credential: String, accountName: String?, now: Long) = update {
        if (!prefs.contains(KEY_DEVICE_FOLDER)) putString(KEY_DEVICE_FOLDER, newDeviceFolder(Build.MODEL))
        putString(KEY_CREDENTIAL, credential)
        putString(KEY_ACCOUNT, accountName)
        putLong(KEY_GENERATION, generation() + 1)
        remove(KEY_DAY_CURSOR)
        putLong(KEY_REVISIONS_CHECKED_AT, now)
        remove(KEY_LAST_AT)
        remove(KEY_LAST_ERROR)
        remove(KEY_LAST_MESSAGE)
        remove(KEY_LAST_SUCCESS_AT)
        remove(KEY_LAST_FULL_AT)
        remove(KEY_MONTHLY)
    }

    fun setAccountName(name: String?) = update { putString(KEY_ACCOUNT, name) }

    /** 切る（Dropbox に送ったファイルはそのまま残る） */
    @Synchronized
    fun disconnect() = update {
        remove(KEY_CREDENTIAL)
        remove(KEY_ACCOUNT)
        putLong(KEY_GENERATION, generation() + 1)
        remove(KEY_DAY_CURSOR)
        remove(KEY_REVISIONS_CHECKED_AT)
        remove(KEY_LAST_AT)
        remove(KEY_LAST_ERROR)
        remove(KEY_LAST_MESSAGE)
        remove(KEY_LAST_SUCCESS_AT)
        remove(KEY_LAST_FULL_AT)
        remove(KEY_MONTHLY)
    }

    fun setFullBackup(enabled: Boolean) = update {
        putBoolean(KEY_FULL, enabled)
        // 使い始めたら、そのときの分け方を残す（次からは「前から使っている人」と区別できなくなる）
        putString(KEY_LAYOUT, config.value.layout.name)
    }

    /** 分け方を変える（次の回に、新しい分け方で送る。前の分け方で送ったものは残る） */
    fun setLayout(layout: BackupLayout) = update {
        putString(KEY_LAYOUT, layout.name)
        remove(KEY_LAST_FULL_AT)
    }

    fun setKeep(keep: Int) = update { putInt(KEY_KEEP, keep.coerceAtLeast(1)) }

    /** 送った月ごとのバックアップの台帳（つなぎ直したら最初から） */
    fun monthlyLedger(): MonthlyLedger = MonthlyLedger.decode(prefs.getString(KEY_MONTHLY, null))

    @Synchronized
    fun saveMonthlyLedger(ledger: MonthlyLedger, generation: Long): Boolean {
        if (!isCurrent(generation)) return false
        prefs.edit(commit = true) { putString(KEY_MONTHLY, ledger.encode()) }
        return true
    }
    fun setDailyJson(enabled: Boolean) = update { putBoolean(KEY_DAILY, enabled) }
    fun setWifiOnly(enabled: Boolean) = update { putBoolean(KEY_WIFI_ONLY, enabled) }

    /** 次に送る日（ここより前の確定した日は送ってある。null ならまだ1日も送っていない） */
    fun dayCursor(): LocalDate? = prefs.getLong(KEY_DAY_CURSOR, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }?.let(LocalDate::ofEpochDay)

    /** [date] まで送った（次は翌日から） */
    @Synchronized
    fun advanceDayCursor(date: LocalDate, generation: Long): Boolean {
        if (!isCurrent(generation)) return false
        prefs.edit(commit = true) { putLong(KEY_DAY_CURSOR, date.plusDays(1).toEpochDay()) }
        return true
    }

    fun revisionsCheckedAt(): Long = prefs.getLong(KEY_REVISIONS_CHECKED_AT, 0L)

    @Synchronized
    fun setRevisionsCheckedAt(at: Long, generation: Long): Boolean {
        if (!isCurrent(generation)) return false
        prefs.edit(commit = true) { putLong(KEY_REVISIONS_CHECKED_AT, at) }
        return true
    }

    @Synchronized
    fun recordFullBackup(at: Long, generation: Long) {
        if (isCurrent(generation)) update { putLong(KEY_LAST_FULL_AT, at) }
    }

    /** 試した結果（失敗なら [error]、うまくいったなら [message]） */
    @Synchronized
    fun recordResult(at: Long, error: String?, message: String?, generation: Long) {
        if (!isCurrent(generation)) return
        update {
            putLong(KEY_LAST_AT, at)
            putString(KEY_LAST_ERROR, error)
            putString(KEY_LAST_MESSAGE, message)
            if (error == null) putLong(KEY_LAST_SUCCESS_AT, at)
        }
    }
}
