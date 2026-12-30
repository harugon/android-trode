package com.harugon.trode.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.AppClock
import java.io.File
import java.io.FileOutputStream

/**
 * 準備した復元を、DB を開く前に当てる（MainApplication.onCreate の最初、Hilt の注入より前に呼ぶ）
 *
 * Hilt はここより後で DB を作るので、DI を使わずにファイルだけで行う。
 *
 * 元のデータを失わないよう、次の順に進め、進み具合を [JOURNAL] に残す（途中でプロセスが終わっても戻せる）。
 * 1. ユーザーが確認画面で「再起動して復元」を押した印（[CONFIRMED]）がなければ当てない（準備は捨てる）
 * 2. 今の DB と置き換える設定を退避の場所（[BACKUP_DIR]）へ移す（同じ領域の中の移動なので、容量を使わない）
 * 3. 準備した DB と設定を置き、DB を開けて版が合うことを確かめる
 * 4. 起動して Room で DB を開けたら [commit] で退避したものを消す
 *
 * 2〜3 の途中で失敗した・終わったとき、3 の後に [commit] まで進まなかったとき（DB を開けずに落ちたなど）は、
 * 次の起動で退避したものを戻す（今のデータのまま起動する）。
 *
 * 退避したものを戻しきれなかったとき（[needsRecovery]）は、DB 本体と WAL が揃っていないかもしれないので、
 * 本当の DB のファイルを開かない（DatabaseModule が空の仮の DB を使う）。画面で知らせ、[retryRecovery] でやり直す。
 */
object PendingRestore {

    private const val TAG = "PendingRestore"
    private const val DIR = "pending_restore"
    private const val BACKUP_DIR = "restore_backup"
    private const val JOURNAL = "restore_journal"
    const val DB_FILE = "database.db"

    /** 確認画面で復元を確定した印（準備の場所の中） */
    private const val CONFIRMED = "confirmed"

    private const val STATE_SWAPPING = "swapping"
    private const val STATE_APPLIED = "applied"
    private const val STATE_ROLLING_BACK = "rolling_back"

    /** DB の本体と、一緒に置き換える WAL などのファイルの後ろに付く名前（本体は最後に移す） */
    private val DB_SUFFIXES = listOf("-wal", "-shm", "-journal", "")

    private const val RESULT_PREFS = "backup_result"
    private const val KEY_RESTORED_AT = "restored_at"
    private const val KEY_RESTORED_FROM = "restored_from"
    private const val KEY_FAILED_AT = "restore_failed_at"
    private const val KEY_FAILED_REASON = "restore_failed_reason"

    /** 元に戻すのを、1回の起動の中で試す回数 */
    private const val ROLLBACK_ATTEMPTS = 3

    /** このプロセスで元のデータに戻しきれなかった（退避を残す。[commit] で消さない） */
    @Volatile
    private var rollbackIncomplete = false

    /** ファイルの移動・複製（テストで失敗を起こすために差し替える） */
    internal var fileOps: FileOps = FileOps.Default

    /** 復元で使うファイルの操作 */
    internal interface FileOps {
        /** ファイルを移す（同じ領域の中なら名前の付け替えだけで、容量を使わない） */
        fun move(from: File, to: File)

        /** ファイルを複製する（同期してから戻る） */
        fun copy(from: File, to: File)

        object Default : FileOps {
            override fun move(from: File, to: File) {
                to.parentFile?.mkdirs()
                if (from.renameTo(to)) return
                copy(from, to)
                check(from.delete()) { txt(R.string.couldnt_move, from.name) }
            }

            override fun copy(from: File, to: File) {
                to.parentFile?.mkdirs()
                from.copyTo(to, overwrite = true)
                FileOutputStream(to, true).use { it.fd.sync() }
            }
        }
    }

    fun dir(context: Context) = File(context.filesDir, DIR)

    private fun backupDir(context: Context) = File(context.filesDir, BACKUP_DIR)
    private fun journalFile(context: Context) = File(context.filesDir, JOURNAL)
    private fun prefsDir(context: Context) = File(context.dataDir, "shared_prefs")
    private fun dbFile(context: Context, suffix: String = "") =
        File(context.getDatabasePath(BackupFormat.DATABASE_NAME).path + suffix)

    /** 準備した復元があるか（manifest があれば、確かめ終えている） */
    fun isStaged(context: Context): Boolean = File(dir(context), BackupFormat.MANIFEST).exists()

    /** 準備した復元を、ユーザーが確定したか */
    fun isConfirmed(context: Context): Boolean = isStaged(context) && File(dir(context), CONFIRMED).exists()

    /**
     * 準備した復元を確定する（確認画面の「再起動して復元」。これより前に終わっても、次の起動で当てない）
     */
    fun confirm(context: Context) {
        check(isStaged(context)) { txt(R.string.there_is_no_prepared_restore) }
        writeDurably(File(dir(context), CONFIRMED), "1")
    }

    /** 当てたあと、DB を開けたことを確かめる必要があるか（[commit] を呼ぶ） */
    fun awaitingCommit(context: Context): Boolean = !rollbackIncomplete && readJournal(context)?.state == STATE_APPLIED

    /**
     * 元のデータに戻しきれず、本当の DB のファイルを開いてはいけないか（[apply] の後に見る）
     *
     * 戻す途中の印が残っているなら、DB 本体と WAL が揃っていないかもしれない。このまま開くと、
     * 退避の場所に残った WAL の分を失ったり、戻した元の DB に置いた側の WAL が当てられたりする。
     */
    fun needsRecovery(context: Context): Boolean =
        rollbackIncomplete || readJournal(context)?.let { it.state != STATE_APPLIED } == true

    /**
     * 戻しきれなかった元のデータを、もう一度戻す（復旧の画面の「もう一度試す」）
     *
     * 本当の DB のファイルを開いていないプロセスで呼ぶ（[needsRecovery] の間は開かない）。
     * @return 戻せた（アプリを再起動すれば、元のデータで起動できる）
     */
    fun retryRecovery(context: Context): Boolean = rollback(context)

    /**
     * 準備した復元を当てる（DB を開く前に呼ぶ）
     *
     * @param clock 復元に失敗したときの時刻を残すための時計（Hilt の注入より前に呼ぶので、呼び出し元が渡す）
     */
    fun apply(context: Context, clock: AppClock) {
        // 前の起動で途中まで進んだ・当てたまま確かめられなかったものは戻す
        readJournal(context)?.let { journal ->
            val reason = when (journal.state) {
                STATE_APPLIED -> txt(R.string.couldnt_open_the_restored_database)
                STATE_ROLLING_BACK -> txt(R.string.it_stopped_while_putting_the_original)
                else -> txt(R.string.it_stopped_while_replacing_the_data)
            }
            Log.w(TAG, "$reason。元のデータに戻します")
            val restored = rollback(context)
            recordFailure(context, if (restored) reason else "$reason。元のデータにも戻せていません", clock.millis())
            dir(context).deleteRecursively()
            return
        }
        // 記録を守るための退避が残っていれば（印を消す前に終わった）、もう要らない
        backupDir(context).takeIf { it.exists() }?.deleteRecursively()

        val dir = dir(context)
        val manifestFile = File(dir, BackupFormat.MANIFEST)
        if (!manifestFile.exists() || !File(dir, CONFIRMED).exists()) {
            // 確かめる途中で終わったもの・確認画面で確定しないまま終わったもの
            if (dir.exists()) dir.deleteRecursively()
            return
        }
        val manifest = runCatching { BackupFormat.decode(manifestFile.readText()) }.getOrNull()
        val staged = File(dir, DB_FILE)
        if (manifest == null || !staged.exists()) {
            dir.deleteRecursively()
            return
        }
        val prefs = dir.listFiles { f -> f.name.endsWith(".xml") && f.nameWithoutExtension in BackupFormat.BACKUP_PREFS }
            ?.map { it.nameWithoutExtension }.orEmpty()
        val journal = Journal(
            STATE_SWAPPING,
            originalDbExisted = dbFile(context).exists(),
            prefs = prefs,
            originalPrefs = prefs.filter { File(prefsDir(context), "$it.xml").exists() },
            createdAt = manifest.createdAt
        )
        try {
            writeJournal(context, journal)
            // 1. 今のものを退避の場所へ移す（DB は WAL なので、本体と -wal / -shm をまとめて。本体は最後）
            val backup = backupDir(context).apply { deleteRecursively(); mkdirs() }
            for (suffix in DB_SUFFIXES) {
                val file = dbFile(context, suffix)
                if (file.exists()) move(file, File(backup, BackupFormat.DATABASE_NAME + suffix))
            }
            for (name in prefs) {
                val file = File(prefsDir(context), "$name.xml")
                if (file.exists()) move(file, File(backup, "$name.xml"))
            }
            // 2. 準備したものを置く
            dbFile(context).parentFile?.mkdirs()
            move(staged, dbFile(context))
            prefsDir(context).mkdirs()
            for (name in prefs) {
                // 書き込み途中の控え（.bak）が残っていると、読み込むときに控えの方が使われる
                File(prefsDir(context), "$name.xml.bak").delete()
                fileOps.copy(File(dir, "$name.xml"), File(prefsDir(context), "$name.xml"))
            }
            // 3. 置いた DB を開けて、版が合うことを確かめる
            val version = SQLiteDatabase.openDatabase(dbFile(context).path, null, SQLiteDatabase.OPEN_READONLY).use { it.version }
            check(version == manifest.dbVersion) { txt(R.string.the_database_version_doesnt_match_the, version, manifest.dbVersion) }
            writeJournal(context, journal.copy(state = STATE_APPLIED))
            dir.deleteRecursively()
            Log.i(TAG, "バックアップを当てた（${manifest.createdAt} に作ったもの）。DB を開けたら確定する")
        } catch (e: Exception) {
            Log.e(TAG, "復元に失敗しました。元のデータに戻します", e)
            val restored = rollback(context)
            val reason = txt(R.string.couldnt_replace_the_data, e.message ?: e.javaClass.simpleName)
            recordFailure(context, if (restored) reason else "$reason。元のデータにも戻せていません", clock.millis())
            dir.deleteRecursively()
        }
    }

    /**
     * 当てた DB を Room で開けたら呼ぶ（退避した元のデータを消し、復元した記録を残す）
     */
    fun commit(context: Context, clock: AppClock) {
        if (rollbackIncomplete) return
        val journal = readJournal(context)?.takeIf { it.state == STATE_APPLIED } ?: return
        context.getSharedPreferences(RESULT_PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_RESTORED_AT, clock.millis())
            .putLong(KEY_RESTORED_FROM, journal.createdAt)
            .remove(KEY_FAILED_AT)
            .remove(KEY_FAILED_REASON)
            .commit()
        // 印を先に消す（退避を消す途中で終わっても、次の起動で戻さずに退避の残りを消す）
        journalFile(context).delete()
        backupDir(context).deleteRecursively()
        Log.i(TAG, "復元を確定した")
    }

    /**
     * 退避したものを元の場所に戻す（何度呼んでも同じ結果になるようにする）
     *
     * 進み具合の印（[JOURNAL]）がなければ戻すものはない（印は何かを移す前に書く。容量不足で印を書けなかったときは、
     * まだ何も移していない）。失敗したら何回か試し、それでも戻せなければ退避と印を残して false を返す
     * （[needsRecovery] が true になる）。
     */
    private fun rollback(context: Context): Boolean {
        var last: Exception? = null
        repeat(ROLLBACK_ATTEMPTS) { attempt ->
            // 前の回で「戻している途中」まで進んでいれば、印から読む（置いた側のものを消し直さない）
            val journal = readJournal(context) ?: run {
                rollbackIncomplete = false
                return true
            }
            try {
                rollbackOnce(context, journal)
                rollbackIncomplete = false
                return true
            } catch (e: Exception) {
                last = e
                Log.w(TAG, "元のデータに戻せませんでした（${attempt + 1}回目）", e)
            }
        }
        // 戻せなかったときは、退避と印を残す（本当の DB を開かずに起動し、復旧の画面でやり直す）
        rollbackIncomplete = true
        Log.e(TAG, "元のデータに戻せませんでした。DB を開かずに起動します", last)
        return false
    }

    private fun rollbackOnce(context: Context, journal: Journal) {
        val backup = backupDir(context)
        // 1. 置いた側のものを消す（元のものを戻し始める前だけ。戻している途中で終わったら、もう消さない）
        if (journal.state != STATE_ROLLING_BACK) {
            // 元の DB の本体を退避した（または元の DB がなかった）なら、今ある DB は置いた側のもの。
            // 本体を最後に退避するので、本体が退避の場所にないときは、元の DB がまだ元の場所にある
            val mainBackedUp = File(backup, BackupFormat.DATABASE_NAME).exists()
            // 置いた側の WAL が残ると、戻した元の DB に当てられて壊れるので、消せたことを確かめる
            if (mainBackedUp || !journal.originalDbExisted) DB_SUFFIXES.forEach { deleteOrFail(dbFile(context, it)) }
            for (name in journal.prefs) {
                // 退避した設定・元はなかった設定は、今あるのが置いた側のもの。元からあって退避していないものは元のまま
                if (File(backup, "$name.xml").exists() || name !in journal.originalPrefs) {
                    deleteOrFail(File(prefsDir(context), "$name.xml"))
                }
            }
            writeJournal(context, journal.copy(state = STATE_ROLLING_BACK))
        }
        // 2. 退避したものを戻す（戻したものは退避の場所から消えるので、やり直しても同じになる）。
        //    1つ戻せなくても、ほかは戻しておく（残りが少ないほど、やり直しで戻しやすい）
        var failure: Exception? = null
        fun restore(saved: File, target: File) {
            if (!saved.exists()) return
            try {
                move(saved, target)
            } catch (e: Exception) {
                if (failure == null) failure = e
            }
        }
        for (suffix in DB_SUFFIXES) restore(File(backup, BackupFormat.DATABASE_NAME + suffix), dbFile(context, suffix))
        for (name in journal.prefs) restore(File(backup, "$name.xml"), File(prefsDir(context), "$name.xml"))
        failure?.let { throw it }
        journalFile(context).delete()
        backup.deleteRecursively()
    }

    private fun deleteOrFail(file: File) {
        check(file.delete() || !file.exists()) { txt(R.string.couldnt_delete, file.name) }
    }

    private fun move(from: File, to: File) = fileOps.move(from, to)

    private fun recordFailure(context: Context, reason: String, now: Long) {
        context.getSharedPreferences(RESULT_PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_FAILED_AT, now)
            .putString(KEY_FAILED_REASON, reason)
            .commit()
    }

    /** 最後に復元した時刻と、復元したバックアップを作った時刻（復元していなければ null） */
    fun lastRestore(context: Context): Pair<Long, Long>? {
        val prefs = context.getSharedPreferences(RESULT_PREFS, Context.MODE_PRIVATE)
        val at = prefs.getLong(KEY_RESTORED_AT, 0L).takeIf { it > 0 } ?: return null
        return at to prefs.getLong(KEY_RESTORED_FROM, 0L)
    }

    /** 最後の復元に失敗して元のデータに戻した時刻と理由（そのあと復元できていれば null） */
    fun lastFailure(context: Context): Pair<Long, String>? {
        val prefs = context.getSharedPreferences(RESULT_PREFS, Context.MODE_PRIVATE)
        val at = prefs.getLong(KEY_FAILED_AT, 0L).takeIf { it > 0 } ?: return null
        return at to (prefs.getString(KEY_FAILED_REASON, null) ?: txt(R.string.couldnt_restore))
    }

    /**
     * 置き換えの進み具合
     *
     * @property originalDbExisted 置き換える前に DB があったか（なかったなら、戻すときに置いた DB を消すだけ）
     * @property prefs 置き換える設定の名前
     * @property originalPrefs [prefs] のうち、置き換える前からあったもの
     * @property createdAt 当てるバックアップを作った時刻
     */
    private data class Journal(
        val state: String,
        val originalDbExisted: Boolean,
        val prefs: List<String>,
        val originalPrefs: List<String>,
        val createdAt: Long
    )

    private fun writeJournal(context: Context, journal: Journal) {
        writeDurably(
            journalFile(context),
            listOf(
                "state=${journal.state}",
                "originalDb=${journal.originalDbExisted}",
                "prefs=${journal.prefs.joinToString(",")}",
                "originalPrefs=${journal.originalPrefs.joinToString(",")}",
                "createdAt=${journal.createdAt}"
            ).joinToString("\n")
        )
    }

    private fun readJournal(context: Context): Journal? {
        val file = journalFile(context).takeIf { it.exists() } ?: return null
        val values = file.readLines().mapNotNull { line -> line.split("=", limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
        return Journal(
            state = values["state"] ?: STATE_SWAPPING,
            // 読めなければ、元の DB があったものとして扱う（置いた側と見誤って消さない）
            originalDbExisted = values["originalDb"]?.toBooleanStrictOrNull() ?: true,
            prefs = values["prefs"].orEmpty().split(",").filter { it in BackupFormat.BACKUP_PREFS },
            // 読めなければ、元からあったものとして扱う（元の設定を消さない）
            originalPrefs = values["originalPrefs"]?.split(",")?.filter { it in BackupFormat.BACKUP_PREFS }
                ?: values["prefs"].orEmpty().split(","),
            createdAt = values["createdAt"]?.toLongOrNull() ?: 0L
        )
    }

    /** 書きかけのまま残らないよう、別の名前に書いて同期してから付け替える */
    private fun writeDurably(file: File, text: String) {
        val tmp = File(file.path + ".tmp")
        FileOutputStream(tmp).use { out ->
            out.write(text.toByteArray())
            out.fd.sync()
        }
        check(tmp.renameTo(file)) { txt(R.string.couldnt_write, file.name) }
    }
}
