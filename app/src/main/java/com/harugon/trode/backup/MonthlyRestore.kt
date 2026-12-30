package com.harugon.trode.backup

import android.database.sqlite.SQLiteDatabase
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/**
 * 月ごとに分けたバックアップから、1つの DB を組み立てる
 *
 * 新しい本体から順に組み立て、本体と月のファイルがすべて正常なもの（中身のハッシュまで確かめる）を使う。
 * すべて正常なものがなければ、戻せない月がいちばん少ないものを使い、戻せない月を返す
 * （1か月分が壊れていても、ほかの月は戻せるようにする）。
 */
internal object MonthlyRestore {

    private const val BUFFER = 64 * 1024

    /**
     * @property missing 戻せない月（ファイルがない・壊れている）
     * @property skipped これより新しい本体があったが、壊れている・月のファイルが揃わないので使わなかった
     */
    data class Assembled(val manifest: BackupManifest, val missing: List<String>, val skipped: Boolean)

    class Problem(message: String) : IOException(message)

    /** 使えない本体（ほかの本体を試す） */
    private class Unusable(message: String) : Exception(message)

    /** [dir] に、復元の準備（DB と設定）を組み立てる（[dir] の中身は消す） */
    fun assemble(source: MonthlySource, dir: File, currentDbVersion: Int): Assembled {
        val names = source.names()
        var problem: String? = null
        val baseNames = names.filter(MonthlyFormat::isBaseFile).sortedDescending()
        val bases = baseNames.mapNotNull { name ->
            val manifest = runCatching { readManifest(source, name) }.getOrNull()
            val reason = BackupFormat.problem(manifest, currentDbVersion)
            if (reason != null || manifest?.months == null) {
                if (problem == null) problem = reason
                null
            } else name to manifest
        }.toMutableList()

        /** 壊れているとわかった月のファイル（本体どうしで共有するので、同じものを何度も読まない） */
        val broken = mutableSetOf<String>()
        fun attempt(base: Pair<String, BackupManifest>, partial: Boolean): Assembled? = try {
            build(source, base, names, broken, dir, partial)?.copy(skipped = base.first != baseNames.first())
        } catch (e: Unusable) {
            if (problem == null) problem = e.message
            bases -= base
            null
        }
        // ふつうは最初の1回で済む（先に確かめてから組み立てると、すべてのファイルを2回読むことになる）
        bases.toList().firstNotNullOfOrNull { attempt(it, partial = false) }?.let { return it }
        // どれも揃っていないので、使う月のファイルをすべて確かめ、戻せない月がいちばん少ないものを選ぶ（同じなら位置の多いもの・新しいもの）
        for (month in bases.flatMap { it.second.months!! }.distinctBy { it.name }) {
            if (month.name in broken) continue
            val sha = try { source.open(month.name).use(MonthlyFormat::sha256) } catch (e: Exception) { null }
            if (sha != month.sha256) broken += month.name
        }
        fun lost(base: Pair<String, BackupManifest>) = base.second.months!!.count { it.name in broken }
        fun kept(base: Pair<String, BackupManifest>) = base.second.months!!.filter { it.name !in broken }.sumOf { it.locations }
        bases.sortedWith(compareBy(::lost).thenByDescending(::kept))
            .firstNotNullOfOrNull { attempt(it, partial = true) }?.let { return it }
        dir.listFiles()?.forEach { it.deleteRecursively() }
        throw Problem(problem ?: txt(R.string.no_monthly_backup_found))
    }

    /**
     * 1つの本体から組み立てる
     *
     * @param broken 壊れている月のファイル（見つけたら足す）
     * @param partial 戻せない月を除いて組み立てる（false なら、戻せない月があれば null）
     */
    private fun build(
        source: MonthlySource, base: Pair<String, BackupManifest>, names: Set<String>, broken: MutableSet<String>, dir: File, partial: Boolean
    ): Assembled? {
        val (baseName, manifest) = base
        val months = manifest.months!!
        fun usable(month: MonthFile) = month.name in names && month.name !in broken
        if (!partial && !months.all(::usable)) return null

        dir.listFiles()?.forEach { it.deleteRecursively() }
        extractBase(source, baseName, dir)
        val dbFile = File(dir, PendingRestore.DB_FILE)
        if (!dbFile.exists()) throw Unusable(txt(R.string.the_records_database_is_missing))
        if (manifest.prefs.any { it in BackupFormat.BACKUP_PREFS && !File(dir, "$it.xml").isFile }) {
            throw Unusable(txt(R.string.cant_restore_because_the_settings_list))
        }
        val missing = mutableListOf<String>()
        var restored = 0L
        SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { sqlite ->
            // 索引を外してから入れ、最後に作り直す（1行ずつ索引を直すより速い）
            val tables = MonthlyFormat.TABLES.joinToString { "'${it.name}'" }
            val indices = sqlite.rows("SELECT name, sql FROM sqlite_master WHERE type = 'index' AND sql IS NOT NULL AND tbl_name IN ($tables)")
            indices.forEach { sqlite.execSQL("DROP INDEX `${it[0]}`") }
            for (month in months) {
                if (usable(month) && addMonth(source, month, dir, sqlite)) {
                    restored += month.locations
                    continue
                }
                broken += month.name
                if (!partial) return null
                missing += month.month
            }
            indices.forEach { sqlite.execSQL(it[1]!!) }
            val count = sqlite.long("SELECT COUNT(*) FROM raw_locations") ?: 0
            if (count != restored) throw Unusable(txt(R.string.the_number_of_location_records_doesnt))
        }
        return Assembled(manifest.copy(locationCount = restored), missing, skipped = false)
    }

    /** 1か月分を足す（ファイルが壊れていれば足さずに false。端末に書けないときは例外） */
    private fun addMonth(source: MonthlySource, month: MonthFile, dir: File, sqlite: SQLiteDatabase): Boolean {
        val zip = File(dir, "month.zip")
        val file = File(dir, MonthlyFormat.MONTH_ENTRY)
        try {
            if (!download(source, month.name, zip)) return false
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

    /** [name] を端末の中の [file] に写す（読めなければ false。端末に書けないときは例外） */
    private fun download(source: MonthlySource, name: String, file: File): Boolean {
        val input = try { source.open(name) } catch (e: Exception) { return false }
        file.outputStream().use { out ->
            input.use {
                val buffer = ByteArray(BUFFER)
                while (true) {
                    val n = try { it.read(buffer) } catch (e: IOException) { return false }
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
            }
        }
        return true
    }

    /** 本体の中身を取り出す（zip の CRC で中身まで確かめる。壊れていれば [Unusable]、端末に書けないときは例外） */
    private fun extractBase(source: MonthlySource, name: String, dir: File) {
        val local = File(dir, "base.zip")
        try {
            if (!download(source, name, local)) throw Unusable(txt(R.string.couldnt_read_the_backup_data))
            ZipInputStream(local.inputStream().buffered(BUFFER)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    BackupFormat.stagedName(entry.name)?.let { target -> File(dir, target).outputStream().use { zip.copyTo(it, BUFFER) } }
                }
            }
        } catch (e: ZipException) {
            throw Unusable(txt(R.string.the_backup_data_is_damaged))
        } catch (e: EOFException) {
            throw Unusable(txt(R.string.the_backup_data_is_damaged))
        } catch (e: IllegalArgumentException) {
            throw Unusable(txt(R.string.the_backup_data_is_damaged))
        } finally {
            local.delete()
        }
    }
}

/** 端末の中のフォルダから読む（フォルダごと固めた zip を展開したもの） */
internal class LocalMonthlySource(private val dir: File) : MonthlySource {
    override fun names(): Set<String> = dir.list()?.toSet().orEmpty()
    override fun open(name: String) = File(dir, name).inputStream()
}
