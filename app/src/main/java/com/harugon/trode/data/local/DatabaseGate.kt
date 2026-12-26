package com.harugon.trode.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import com.harugon.trode.backup.BackupFormat
import com.harugon.trode.backup.PendingRestore
import java.io.File

/**
 * 本当の記録の DB を開いてよいかを決める
 *
 * 開いてはいけない間は、空の仮の DB（メモリの中）で起動し、記録・作業を始めず、画面で理由を案内する。
 * 記録は取り戻せないので、開いて壊したり消したりするより、開かずに止まる方を選ぶ。
 */
object DatabaseGate {

    private const val TAG = "DatabaseGate"

    /** 本当の DB を開いてはいけない理由 */
    sealed interface Block {
        /** 復元に失敗して、元のデータに戻しきれていない（[PendingRestore.needsRecovery]） */
        data object RestoreIncomplete : Block

        /**
         * 端末の DB が、このアプリより新しい版で上げてある（新しい版のあとに、古い版を上書きで入れた）
         *
         * Room は下げるマイグレーションがないと例外を投げてアプリが落ちる。壊す方のマイグレーション
         * （fallbackToDestructiveMigrationOnDowngrade）は記録が全部消えるので使わない。
         * 新しい版のアプリを入れ直せば、そのまま元の記録で動く。
         */
        data class NewerThanApp(val storedVersion: Int, val appVersion: Int) : Block
    }

    /** 端末の DB の版（プロセスの中で1回だけ読む。読めなければ -1） */
    @Volatile
    private var storedVersionCache: Int? = null

    /** 本当の DB を開いてはいけない理由（開いてよければ null） */
    fun block(context: Context): Block? {
        if (PendingRestore.needsRecovery(context)) return Block.RestoreIncomplete
        val stored = storedVersionCache ?: readStoredVersion(context).also { storedVersionCache = it }
        if (stored > AppDatabase.VERSION) return Block.NewerThanApp(stored, AppDatabase.VERSION)
        return null
    }

    /** 本当の DB を開いてはいけないか */
    fun isBlocked(context: Context): Boolean = block(context) != null

    /**
     * 端末の DB の版を読む（DB がない・読めなければ -1。読めないときは Room に任せる）
     *
     * 読み取り専用で開く（読み書きで開くと、ジャーナルモードを WAL から戻されることがある）。
     * WAL の中にある分も含めて読むので、ファイルの先頭を直接読むより確か。
     */
    internal fun readStoredVersion(context: Context): Int {
        val file = context.getDatabasePath(BackupFormat.DATABASE_NAME)
        return readStoredVersion(file)
    }

    internal fun readStoredVersion(file: File): Int {
        if (!file.exists()) return -1
        return try {
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { it.version }
        } catch (e: Exception) {
            Log.w(TAG, "DB の版を読めませんでした", e)
            -1
        }
    }

    /** テストで、読んだ版を忘れる */
    internal fun resetForTest() {
        storedVersionCache = null
    }
}
