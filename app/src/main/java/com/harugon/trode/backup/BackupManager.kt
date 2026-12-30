package com.harugon.trode.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.Log
import com.harugon.trode.BuildConfig
import com.harugon.trode.R
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.AppClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * バックアップを作る・復元の準備をする
 *
 * 復元は、この場では DB を差し替えない（開いている DB を差し替えると、記録や画面と食い違う）。
 * 中身を確かめてから準備の場所（files/pending_restore）に置き、ユーザーが確認画面で確定したら
 * アプリを再起動して、DB を開く前に PendingRestore が差し替える。
 */
@Singleton
class BackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val clock: AppClock
) {
    companion object {
        private const val TAG = "BackupManager"
        private const val BUFFER = 64 * 1024
        private val MONTHLY_PART: String get() = txt(R.string.this_is_one_part_of_a_monthly_backup_use)
    }

    /** バックアップを作る処理を1つずつにする（手動と自動が重なっても、DB の複製や作業の場所を取り合わない） */
    private val creating = Mutex()

    /** 確かめたバックアップ（復元の確認に出す） */
    sealed interface Checked {
        /**
         * @property missingMonths 月ごとのバックアップで、位置などの記録を戻せない月
         * @property olderSet いちばん新しいものは壊れている・月のファイルが揃わないので、その前のものを使う
         */
        data class Ok(val manifest: BackupManifest, val missingMonths: List<String> = emptyList(), val olderSet: Boolean = false) : Checked
        data class Invalid(val reason: String, val manifest: BackupManifest? = null, val missing: Set<String> = emptySet()) : Checked
    }

    /**
     * バックアップを [output] に書く
     *
     * @return 中身の説明
     */
    suspend fun create(output: OutputStream): BackupManifest = withContext(Dispatchers.IO) {
        creating.withLock { createLocked(output) }
    }

    private fun createLocked(output: OutputStream): BackupManifest {
        // 前に途中で終わった作業の残りを消し、今回だけの場所で作る（作っている最中のものは、ロックで重ならない）
        val root = File(context.cacheDir, "backup").apply { deleteRecursively() }
        val work = File(root, UUID.randomUUID().toString()).apply { mkdirs() }
        try {
            val snapshot = File(work, BackupFormat.DATABASE_NAME)
            // 書き込み途中の状態を含まない、詰めた複製を作る（WAL の中身も入る）
            db.openHelper.writableDatabase.execSQL("VACUUM INTO ?", arrayOf<Any>(snapshot.absolutePath))
            val manifest = describe(snapshot).copy(
                prefs = BackupFormat.BACKUP_PREFS.filter { prefsFile(it).exists() }.sorted()
            )
            ZipOutputStream(output.buffered(BUFFER)).use { zip ->
                zip.putNextEntry(ZipEntry(BackupFormat.MANIFEST))
                zip.write(BackupFormat.encode(manifest).toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry(BackupFormat.DATABASE_ENTRY))
                snapshot.inputStream().use { it.copyTo(zip, BUFFER) }
                zip.closeEntry()
                for (name in manifest.prefs) {
                    zip.putNextEntry(ZipEntry("${BackupFormat.PREFS_DIR}$name.xml"))
                    prefsFile(name).inputStream().use { it.copyTo(zip, BUFFER) }
                    zip.closeEntry()
                }
            }
            Log.d(TAG, "バックアップを作った: 位置 ${manifest.locationCount}件・場所 ${manifest.placeCount}件")
            return manifest
        } finally {
            work.deleteRecursively()
        }
    }

    /** バックアップを [uri] に書く */
    suspend fun create(uri: Uri): BackupManifest = withContext(Dispatchers.IO) {
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: error("保存先を開けませんでした")
        out.use { create(it) }
    }

    /**
     * バックアップを確かめ、復元の準備の場所に置く（まだ差し替えない。[confirmStaged] で確定するまで当てない）
     *
     * 確かめること: Trode のバックアップか、このアプリで読める版か、DB が壊れていないか。
     * 月ごとのバックアップのフォルダを丸ごと固めた zip（Dropbox からフォルダをダウンロードしたもの）も受け取る。
     */
    suspend fun stage(input: InputStream): Checked = staging { dir ->
        var manifest: BackupManifest? = null
        val parts = File(context.cacheDir, "restore_monthly").apply { deleteRecursively() }
        try {
            ZipInputStream(input.buffered(BUFFER)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val part = entry.name.substringAfterLast('/')
                    val target = BackupFormat.stagedName(entry.name)?.let { File(dir, it) }
                        ?: File(parts, part).takeIf { MonthlyFormat.isBaseFile(part) || MonthlyFormat.isMonthFile(part) }
                    when {
                        entry.name == BackupFormat.MANIFEST -> manifest = BackupFormat.decode(zip.readBytes().decodeToString())
                        entry.name == MonthlyFormat.MONTH_ENTRY -> return@staging Checked.Invalid(MONTHLY_PART)
                        target != null -> {
                            target.parentFile?.mkdirs()
                            target.outputStream().use { zip.copyTo(it, BUFFER) }
                        }
                    }
                }
            }
            when {
                // 本体だけでは位置の記録がないので、これだけで置き換えない
                manifest?.months != null -> Checked.Invalid(MONTHLY_PART)
                manifest == null && parts.exists() -> stageMonthly(LocalMonthlySource(parts), dir)
                else -> finishStaging(dir, manifest)
            }
        } finally {
            parts.deleteRecursively()
        }
    }

    /** 月ごとのバックアップのフォルダ [tree] を確かめ、1つにまとめて復元の準備の場所に置く */
    suspend fun stageFolder(tree: Uri): Checked = staging { dir ->
        stageMonthly(FolderMonthlySource.open(context.contentResolver, tree), dir)
    }

    private fun stageMonthly(source: MonthlySource, dir: File): Checked {
        val result = MonthlyRestore.assemble(source, dir, db.openHelper.readableDatabase.version)
        // まとめた後は、1つの zip から準備したものと同じ形になる
        val manifest = result.manifest.copy(format = BackupFormat.FORMAT_VERSION, months = null)
        return when (val checked = finishStaging(dir, manifest)) {
            is Checked.Ok -> checked.copy(missingMonths = result.missing, olderSet = result.skipped)
            is Checked.Invalid -> checked
        }
    }

    private fun finishStaging(dir: File, manifest: BackupManifest?): Checked {
        val dbFile = File(dir, PendingRestore.DB_FILE)
        val problem = BackupFormat.problem(manifest, db.openHelper.readableDatabase.version)
            ?: if (!dbFile.exists()) txt(R.string.the_records_database_is_missing) else checkDatabase(dbFile, manifest!!.dbVersion)
        if (problem != null) return Checked.Invalid(problem)
        val declared = manifest!!.prefs.intersect(BackupFormat.BACKUP_PREFS)
        val present = BackupFormat.BACKUP_PREFS.filter { File(dir, "$it.xml").isFile }.toSet()
        val missing = declared - present
        if (missing.isNotEmpty() || (present - declared).isNotEmpty()) {
            return Checked.Invalid(txt(R.string.cant_restore_because_the_settings_list), manifest, missing)
        }
        File(dir, BackupFormat.MANIFEST).writeText(BackupFormat.encode(manifest))
        return Checked.Ok(manifest)
    }

    /** 準備の場所を空にして [block] で置く。使えないものなら、置いたものを残さない */
    private suspend fun staging(block: (File) -> Checked): Checked = withContext(Dispatchers.IO) {
        val dir = PendingRestore.dir(context).apply { deleteRecursively(); mkdirs() }
        try {
            block(dir).also { if (it is Checked.Invalid) dir.deleteRecursively() }
        } catch (e: MonthlyRestore.Problem) {
            dir.deleteRecursively()
            Checked.Invalid(e.message!!)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "バックアップを読めませんでした: ${e.message}", e)
            dir.deleteRecursively()
            Checked.Invalid("バックアップを読めませんでした（${e.message ?: e.javaClass.simpleName}）")
        }
    }

    /**
     * 作ったバックアップ [file] を、復元するときと同じように確かめる（Dropbox に送る前。問題があれば理由）
     *
     * 説明が読めて、このアプリで読める版か、DB を最後まで読み出せ、壊れておらず（PRAGMA integrity_check）、版が説明と合うか。
     * 復元の準備の場所は使わない（準備中の復元を消さない）。
     */
    suspend fun verify(file: File): String? = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "backup_verify").apply { deleteRecursively(); mkdirs() }
        try {
            var manifest: BackupManifest? = null
            val dbFile = File(dir, PendingRestore.DB_FILE)
            ZipInputStream(file.inputStream().buffered(BUFFER)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    when (entry.name) {
                        BackupFormat.MANIFEST -> manifest = BackupFormat.decode(zip.readBytes().decodeToString())
                        BackupFormat.DATABASE_ENTRY -> dbFile.outputStream().use { zip.copyTo(it, BUFFER) }
                    }
                }
            }
            BackupFormat.problem(manifest, db.openHelper.readableDatabase.version)
                ?: if (!dbFile.exists()) txt(R.string.the_records_database_is_missing) else checkDatabase(dbFile, manifest!!.dbVersion)
        } catch (e: Exception) {
            txt(R.string.couldnt_read_the_backup, e.message ?: e.javaClass.simpleName)
        } finally {
            dir.deleteRecursively()
        }
    }

    suspend fun stage(uri: Uri): Checked = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openInputStream(uri)?.use { stage(it) }
                ?: Checked.Invalid(txt(R.string.cant_open_the_file_choose_it_again))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Checked.Invalid(txt(R.string.cant_open_the_file_choose_a_file_that_is))
        }
    }

    /**
     * 準備した復元を確定する（確認画面の「再起動して復元」を押したとき。これより前にアプリが終わっても当てない）
     */
    suspend fun confirmStaged() = withContext(Dispatchers.IO) {
        PendingRestore.confirm(context)
    }

    /** 準備した復元をやめる */
    suspend fun cancelStaged() = withContext(Dispatchers.IO) {
        PendingRestore.dir(context).deleteRecursively()
    }

    /** DB が壊れていないか・版が manifest と合うか（問題があれば理由） */
    private fun checkDatabase(file: File, expectedVersion: Int): String? = try {
        SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { sqlite ->
            val ok = sqlite.rawQuery("PRAGMA integrity_check", null).use { c -> c.moveToFirst() && c.getString(0) == "ok" }
            when {
                !ok -> txt(R.string.the_records_database_is_damaged)
                sqlite.version != expectedVersion -> txt(R.string.the_records_database_version_doesnt)
                else -> null
            }
        }
    } catch (e: Exception) {
        txt(R.string.couldnt_open_the_records_database, e.message)
    }

    /** 複製した DB の中身の説明 */
    private fun describe(snapshot: File): BackupManifest =
        SQLiteDatabase.openDatabase(snapshot.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { sqlite ->
            fun long(sql: String): Long? = sqlite.rawQuery(sql, null).use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
            }
            BackupManifest(
                appVersion = BuildConfig.VERSION_NAME,
                appVersionCode = BuildConfig.VERSION_CODE,
                dbVersion = sqlite.version,
                createdAt = clock.millis(),
                locationCount = long("SELECT COUNT(*) FROM raw_locations") ?: 0,
                placeCount = long("SELECT COUNT(*) FROM places") ?: 0,
                firstRecordAt = long("SELECT MIN(fixTime) FROM raw_locations"),
                lastRecordAt = long("SELECT MAX(fixTime) FROM raw_locations")
            )
        }

    private fun prefsFile(name: String) = File(context.dataDir, "shared_prefs/$name.xml")
}
