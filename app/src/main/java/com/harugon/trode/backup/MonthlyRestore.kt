package com.harugon.trode.backup

import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream

/**
 * 月ごとに分けたバックアップから、1つの DB を組み立てる
 *
 * 新しい本体から順に見て、月のファイルがすべて揃っているものを使う。どれも揃っていなければ、いちばん新しい本体を使い、
 * 戻せない月を返す（1か月分が壊れていても、ほかの月は戻せるようにする）。
 */
internal object MonthlyRestore {

    private const val BUFFER = 64 * 1024

    /**
     * @property missing 戻せない月（ファイルがない・壊れている）
     * @property skipped これより新しい本体があったが、月のファイルが揃わないので使わなかった
     */
    data class Assembled(val manifest: BackupManifest, val missing: List<String>, val skipped: Boolean)

    class Problem(message: String) : IOException(message)

    /** [dir] に、復元の準備（DB と設定）を組み立てる */
    fun assemble(source: MonthlySource, dir: File, currentDbVersion: Int): Assembled {
        val names = source.names()
        var problem: String? = null
        val bases = names.filter(MonthlyFormat::isBaseFile).sortedDescending().mapNotNull { name ->
            val manifest = runCatching { readManifest(source, name) }.getOrNull()
            val reason = BackupFormat.problem(manifest, currentDbVersion)
            if (reason != null || manifest?.months == null) {
                if (problem == null) problem = reason
                null
            } else name to manifest
        }
        val newest = bases.firstOrNull() ?: throw Problem(problem ?: "月ごとのバックアップが見つかりません")
        val chosen = bases.firstOrNull { (_, m) -> m.months!!.all { it.name in names } } ?: newest
        val (baseName, manifest) = chosen

        extractBase(source, baseName, dir)
        val dbFile = File(dir, PendingRestore.DB_FILE)
        if (!dbFile.exists()) throw Problem("記録の DB が入っていません")
        val missing = mutableListOf<String>()
        var restored = 0L
        SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { sqlite ->
            // 索引を外してから入れ、最後に作り直す（1行ずつ索引を直すより速い）
            val tables = MonthlyFormat.TABLES.joinToString { "'${it.name}'" }
            val indices = sqlite.rows("SELECT name, sql FROM sqlite_master WHERE type = 'index' AND sql IS NOT NULL AND tbl_name IN ($tables)")
            indices.forEach { sqlite.execSQL("DROP INDEX `${it[0]}`") }
            for (month in manifest.months!!) {
                if (month.name in names && addMonth(source, month, dir, sqlite)) restored += month.locations else missing += month.month
            }
            indices.forEach { sqlite.execSQL(it[1]!!) }
            val count = sqlite.long("SELECT COUNT(*) FROM raw_locations") ?: 0
            if (count != restored) throw Problem("位置の記録の数が説明と合いません")
        }
        return Assembled(manifest.copy(locationCount = restored), missing, skipped = chosen !== newest)
    }

    /** 1か月分を足す（ファイルが壊れていれば足さずに false。端末に書けないときは例外） */
    private fun addMonth(source: MonthlySource, month: MonthFile, dir: File, sqlite: SQLiteDatabase): Boolean {
        val zip = File(dir, "month.zip")
        val file = File(dir, MonthlyFormat.MONTH_ENTRY)
        try {
            val input = try { source.open(month.name) } catch (e: Exception) { return false }
            zip.outputStream().use { out ->
                input.use {
                    val buffer = ByteArray(BUFFER)
                    while (true) {
                        val n = try { it.read(buffer) } catch (e: IOException) { return false }
                        if (n < 0) break
                        out.write(buffer, 0, n)
                    }
                }
            }
            if (MonthlyFormat.sha256(zip) != month.sha256) return false
            var found = false
            ZipInputStream(zip.inputStream().buffered(BUFFER)).use { z ->
                while (true) {
                    val entry = z.nextEntry ?: break
                    if (entry.name != MonthlyFormat.MONTH_ENTRY) continue
                    file.outputStream().use { z.copyTo(it, BUFFER) }
                    found = true
                }
            }
            if (!found) return false
            sqlite.execSQL("ATTACH DATABASE ? AS month", arrayOf<Any>(file.absolutePath))
            try {
                fun columns(db: String, table: String) = sqlite.rows("PRAGMA $db.table_info(`$table`)").map { it[1]!! }
                // 本体と形の違う月は、そのままでは入れられない（作るときに作り直しているので、ふつうは起きない）
                if (MonthlyFormat.TABLES.any { columns("main", it.name) != columns("month", it.name) }) return false
                for (table in MonthlyFormat.TABLES) {
                    sqlite.execSQL("INSERT INTO main.`${table.name}` SELECT * FROM month.`${table.name}`")
                }
            } finally {
                sqlite.execSQL("DETACH DATABASE month")
            }
            return true
        } finally {
            zip.delete()
            file.delete()
        }
    }

    private fun readManifest(source: MonthlySource, name: String): BackupManifest? =
        ZipInputStream(source.open(name).buffered(BUFFER)).use { zip ->
            generateSequence { zip.nextEntry }.firstOrNull { it.name == BackupFormat.MANIFEST }
                ?.let { BackupFormat.decode(zip.readBytes().decodeToString()) }
        }

    private fun extractBase(source: MonthlySource, name: String, dir: File) {
        ZipInputStream(source.open(name).buffered(BUFFER)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                BackupFormat.stagedName(entry.name)?.let { target -> File(dir, target).outputStream().use { zip.copyTo(it, BUFFER) } }
            }
        }
    }
}

/** 端末の中のフォルダから読む（フォルダごと固めた zip を展開したもの） */
internal class LocalMonthlySource(private val dir: File) : MonthlySource {
    override fun names(): Set<String> = dir.list()?.toSet().orEmpty()
    override fun open(name: String) = File(dir, name).inputStream()
}
