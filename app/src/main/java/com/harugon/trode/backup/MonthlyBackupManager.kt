package com.harugon.trode.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import com.harugon.trode.BuildConfig
import com.harugon.trode.R
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.AppClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 月ごとに分けたバックアップを作る（形は [MonthlyFormat]）
 *
 * 記録の DB を丸ごと複製しないので、作っている間に要る空き容量は1か月分で済む。
 * 1か月置くたびに台帳を書くので、途中で止められても次は続きから置く。
 * 月のファイルは本体を作ったときの記録に揃える（作っている間に足された記録は次に入れ、消された・書き換わったら本体から作り直す）。
 */
@Singleton
class MonthlyBackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val clock: AppClock
) {
    companion object {
        private const val TAG = "MonthlyBackupManager"
        private const val BUFFER = 64 * 1024

        private val ENTRY_TIME = LocalDateTime.of(1980, 1, 1, 0, 0)

        /** 作っている間に記録が消された・書き換わったとき、作り直す回数の上限 */
        private const val MAX_PASSES = 5
    }

    sealed interface Outcome {
        /** 本体まで置けた（[sent] は新しく置いた月の数） */
        data class Done(val manifest: BackupManifest, val sent: Int) : Outcome

        /** 1回の上限まで月を置いた（本体はまだ。続けて呼ぶ） */
        data class More(val sent: Int) : Outcome
    }

    /** 1つずつにする（手動・自動・Dropbox が重なっても、作業の場所と台帳を取り合わない） */
    private val running = Mutex()

    private data class MonthState(val fingerprint: String, val locations: Long)

    /**
     * 本体の DB を作ったときの記録の状態
     *
     * @property lastIds 表ごとの最後の ID（これより後に足された行は、次のバックアップに入れる）
     */
    private class Snapshot(
        val months: Map<String, MonthState>, val lastIds: Map<String, Long>,
        val dbVersion: Int, val places: Long, val first: Long?, val last: Long?
    )

    /**
     * 変わった月と本体を [target] に置き、古くなったものを消す
     *
     * @param readLedger / writeLedger 保存先の台帳
     * @param maxMonths 1回に置く月の数の上限
     * @param check 1つ置く・消す前に呼ぶ（保存先が変わったなど、続けてはいけないときは例外を投げる）
     */
    suspend fun run(
        target: MonthlyTarget,
        readLedger: () -> MonthlyLedger,
        writeLedger: (MonthlyLedger) -> Unit,
        maxMonths: Int = Int.MAX_VALUE,
        check: suspend () -> Unit = {}
    ): Outcome = withContext(Dispatchers.IO) {
        running.withLock {
            val work = File(context.cacheDir, "backup_monthly").apply { deleteRecursively(); mkdirs() }
            try {
                runLocked(work, target, readLedger, writeLedger, maxMonths) {
                    currentCoroutineContext().ensureActive()
                    check()
                }
            } finally {
                work.deleteRecursively()
            }
        }
    }

    private suspend fun runLocked(
        work: File,
        target: MonthlyTarget,
        readLedger: () -> MonthlyLedger,
        writeLedger: (MonthlyLedger) -> Unit,
        maxMonths: Int,
        check: suspend () -> Unit
    ): Outcome {
        val baseDb = File(work, "base.db")
        var snapshot = exportBase(baseDb)
        check()
        var ledger = readLedger()
        val stored = target.list()
        val placed = ledger.months.filter { month ->
            month.name in stored && stored[month.name].let { it == null || it == month.size }
        }.associateBy { it.month }.toMutableMap()

        // 前に置いた月も、1回に1つずつ順に読み直して、壊れていれば置き直す
        val old = placed.values.filter { snapshot.months[it.month]?.fingerprint == it.fingerprint }.sortedBy { it.month }
        if (old.isNotEmpty()) {
            val month = old[Math.floorMod(clock.millis() / (24 * 60 * 60 * 1000L), old.size.toLong()).toInt()]
            if (!target.intact(month)) {
                Log.w(TAG, "${month.month} のファイルが壊れているので置き直します")
                placed.remove(month.month)
            }
        }

        var sent = 0
        var pass = 1
        val months = mutableListOf<MonthFile>()
        val waiting = ArrayDeque(snapshot.months.keys.sorted())
        while (waiting.isNotEmpty()) {
            val month = waiting.removeFirst()
            val state = snapshot.months.getValue(month)
            val before = placed[month]
            if (before != null && before.fingerprint == state.fingerprint) {
                months += before
                continue
            }
            if (sent >= maxMonths) return Outcome.More(sent)
            check()
            val file = exportMonth(work, month, snapshot)
            if (file == null) {
                // 本体を作った後に、この月の記録が消された・書き換わった。前の本体と後の月を混ぜないよう、本体から作り直す
                // （置けた月で変わっていないものは、そのまま使う）
                if (pass++ >= MAX_PASSES) throw IOException(txt(R.string.couldnt_complete_a_consistent_backup))
                snapshot = exportBase(baseDb)
                months.clear()
                waiting.clear()
                waiting += snapshot.months.keys.sorted()
                continue
            }
            val sha = MonthlyFormat.sha256(file)
            val name = target.put(MonthlyFormat.monthFileName(month, sha), file)
            val entry = MonthFile(month, name, sha, file.length(), state.fingerprint, state.locations)
            file.delete()
            months += entry
            placed[month] = entry
            ledger = ledger.copy(months = placed.values.sortedBy { it.month })
            writeLedger(ledger)
            sent++
        }

        // 月がすべて揃ってから、本体を置く
        check()
        val manifest = BackupManifest(
            format = MonthlyFormat.BASE_FORMAT,
            appVersion = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE,
            dbVersion = snapshot.dbVersion,
            createdAt = clock.millis(),
            locationCount = months.sumOf { it.locations },
            placeCount = snapshot.places,
            firstRecordAt = snapshot.first,
            lastRecordAt = snapshot.last,
            prefs = BackupFormat.BACKUP_PREFS.filter { prefsFile(it).exists() }.sorted(),
            months = months
        )
        val baseZip = File(work, "base.zip")
        writeZip(baseZip) { zip ->
            zip.entry(BackupFormat.MANIFEST) { it.write(BackupFormat.encode(manifest).toByteArray()) }
            zip.entry(BackupFormat.DATABASE_ENTRY) { out -> baseDb.inputStream().use { it.copyTo(out, BUFFER) } }
            for (name in manifest.prefs) {
                zip.entry("${BackupFormat.PREFS_DIR}$name.xml") { out -> prefsFile(name).inputStream().use { it.copyTo(out, BUFFER) } }
            }
        }
        checkZip(baseZip, BackupFormat.DATABASE_ENTRY, baseDb)
        var at = clock.millis()
        while (MonthlyFormat.baseFileName(at).let { name -> name in stored || ledger.sets.any { it.name == name } }) at += 1000
        // 置いている途中で終わっても、どの本体かわかるように先に台帳へ書く
        val planned = BackupSet(MonthlyFormat.baseFileName(at), months.map { it.name })
        val before = ledger.sets
        ledger = MonthlyLedger(months, before + planned)
        writeLedger(ledger)
        val placedName = target.put(planned.name, baseZip)
        ledger = MonthlyLedger(months, before + planned.copy(name = placedName, complete = true))
        writeLedger(ledger)

        // 整理できなくても、バックアップは置けている
        try {
            prune(target, ledger, writeLedger, check)
        } catch (e: IOException) {
            Log.w(TAG, "保存済み。古いものの整理を見送りました", e)
        } catch (e: RuntimeException) {
            if (e is CancellationException) throw e
            Log.w(TAG, "保存済み。古いものの整理を見送りました", e)
        }
        return Outcome.Done(manifest, sent)
    }

    private suspend fun prune(target: MonthlyTarget, ledger: MonthlyLedger, writeLedger: (MonthlyLedger) -> Unit, check: suspend () -> Unit) {
        val existing = target.list().keys
        val prune = MonthlyFormat.prune(ledger, existing)
        // 今回置いたものが一覧に出ないなら、一覧が古い・途中なので消さない
        if (ledger.sets.last().let { it.name !in existing || !existing.containsAll(it.files) }) return
        // 1つ消せなくても、ほかは消す（いつまでも消せないものがあっても、整理が止まらないようにする）
        suspend fun delete(name: String) {
            check()
            try {
                target.delete(name)
            } catch (e: IOException) {
                Log.w(TAG, "$name を消せませんでした", e)
            }
        }
        // 本体を先に消す（月のファイルを先に消すと、途中で終わったときに、月の欠けた本体が残る）
        prune.bases.forEach { delete(it) }
        // 消したはずの本体が残っていることがある（保存先のアプリが途中で落ちたなど）ので、一覧を読み直し、
        // 残っている本体は台帳に残して、それが使う月のファイルを消さない
        val left = if (prune.bases.isEmpty()) emptySet() else target.list().keys.intersect(prune.bases.toSet())
        val sets = ledger.sets.filter { it in prune.kept || it.name in left }
        writeLedger(ledger.copy(sets = sets))
        val used = sets.flatMap { it.files }.toSet()
        prune.months.filter { it !in used }.forEach { delete(it) }
    }

    /**
     * 作業用の DB [file] を開き、記録の DB を `live` としてつなぐ
     *
     * 記録の DB には書かない。まとめて読むときは SAVEPOINT を使う（Android の BEGIN は、つないだ DB にも
     * 書き込みのロックを取り、その間の記録を待たせる）。
     */
    private fun <T> withLive(file: File, block: (SQLiteDatabase) -> T): T {
        db.openHelper.writableDatabase
        val live = db.openHelper.databaseName?.let(context::getDatabasePath) ?: error(txt(R.string.cant_back_up_because_the_records))
        file.delete()
        return SQLiteDatabase.openOrCreateDatabase(file, null).use { sqlite ->
            sqlite.execSQL("ATTACH DATABASE ? AS live", arrayOf<Any>(live.absolutePath))
            block(sqlite)
        }
    }

    /** 本体の DB を作る（すべての表と索引を作り、月に分ける表は空にしておく） */
    private fun exportBase(file: File): Snapshot {
        val snapshot = withLive(file) { sqlite ->
            sqlite.execSQL("SAVEPOINT export")
            val version = sqlite.long("PRAGMA live.user_version")!!.toInt()
            val partitioned = MonthlyFormat.TABLES.map { it.name }.toSet()
            val schema = sqlite.rows("SELECT type, name, sql FROM live.sqlite_master WHERE sql IS NOT NULL AND name NOT LIKE 'sqlite_%' AND name != 'android_metadata'")
            for ((_, name, sql) in schema.filter { it[0] == "table" }) {
                sqlite.execSQL(sql!!)
                if (name !in partitioned) sqlite.execSQL("INSERT INTO main.`$name` SELECT * FROM live.`$name`")
            }
            for ((_, _, sql) in schema.filter { it[0] != "table" }) sqlite.execSQL(sql!!)
            // 消した行の ID を使い回さないよう、次に付ける ID も引き継ぐ
            sqlite.execSQL("DELETE FROM main.sqlite_sequence")
            sqlite.execSQL("INSERT INTO main.sqlite_sequence SELECT * FROM live.sqlite_sequence")
            val result = Snapshot(
                months = monthStates(sqlite, null),
                lastIds = MonthlyFormat.TABLES.associate { it.name to (sqlite.long("SELECT MAX(${it.id}) FROM live.`${it.name}`") ?: 0) },
                dbVersion = version,
                places = sqlite.long("SELECT COUNT(*) FROM live.places") ?: 0,
                first = sqlite.long("SELECT MIN(fixTime) FROM live.raw_locations"),
                last = sqlite.long("SELECT MAX(fixTime) FROM live.raw_locations")
            )
            sqlite.execSQL("RELEASE export")
            sqlite.version = version
            result
        }
        checkIntegrity(file)
        return snapshot
    }

    /**
     * [month] の記録を、本体を作ったとき（[snapshot]）のまま zip にする
     *
     * その後に足された行は入れない。消された・書き換わった行があって、同じ状態にならなければ null。
     */
    private fun exportMonth(work: File, month: String, snapshot: Snapshot): File? {
        val file = File(work, MonthlyFormat.MONTH_ENTRY)
        val state = withLive(file) { sqlite ->
            sqlite.execSQL("SAVEPOINT export")
            for (table in MonthlyFormat.TABLES) {
                sqlite.execSQL(tableSql(sqlite, table.name))
                sqlite.execSQL(
                    "INSERT INTO main.`${table.name}` SELECT * FROM live.`${table.name}` " +
                        "WHERE ${MonthlyFormat.monthCondition(table.time, month)} AND ${table.id} <= ${snapshot.lastIds.getValue(table.name)} ORDER BY ${table.id}"
                )
            }
            val state = monthStates(sqlite, month, snapshot.lastIds)[month]
            sqlite.execSQL("RELEASE export")
            state
        }
        if (state != snapshot.months[month]) return null
        checkIntegrity(file)
        val zip = File(work, "month.zip")
        writeZip(zip) { out -> out.entry(MonthlyFormat.MONTH_ENTRY) { o -> file.inputStream().use { it.copyTo(o, BUFFER) } } }
        checkZip(zip, MonthlyFormat.MONTH_ENTRY, file)
        file.delete()
        return zip
    }

    private fun tableSql(sqlite: SQLiteDatabase, name: String): String =
        sqlite.rows("SELECT sql FROM live.sqlite_master WHERE type = 'table' AND name = '$name'").single()[0]!!

    /**
     * 月ごとの記録の状態（[month] の [lastIds] までの行だけ、または null ならすべての月）
     *
     * 中身をすべて読み比べる代わりに、件数・ID の合計・時刻の合計・書き換わる列の合計で比べる。
     * ID は使い回さないので、足した・消した・書き換えたのどれでも変わる。表の形が変わったときも変わる。
     */
    private fun monthStates(sqlite: SQLiteDatabase, month: String?, lastIds: Map<String, Long> = emptyMap()): Map<String, MonthState> {
        val parts = sortedMapOf<String, MutableList<String>>()
        val locations = mutableMapOf<String, Long>()
        val shape = MonthlyFormat.sha256(MonthlyFormat.TABLES.joinToString("\n") { tableSql(sqlite, it.name) }.byteInputStream()).take(12)
        for (t in MonthlyFormat.TABLES) {
            val expression = if (month == null) MonthlyFormat.monthExpression(t.time) else "'$month'"
            val where = if (month == null) "" else "WHERE ${MonthlyFormat.monthCondition(t.time, month)} AND ${t.id} <= ${lastIds.getValue(t.name)}"
            // 時刻はそのまま足すと桁あふれしうるので、余りを足す
            sqlite.rows(
                "SELECT $expression AS m, COUNT(*), SUM(${t.id}), SUM(${t.time} % 1000000007), SUM(${t.flag}) " +
                    "FROM live.`${t.name}` $where GROUP BY m"
            ).forEach { row ->
                val m = row[0]!!
                parts.getOrPut(m) { mutableListOf() } += "${t.name}:${row.drop(1).joinToString(":")}"
                if (t.name == "raw_locations") locations[m] = row[1]!!.toLong()
            }
        }
        return parts.mapValues { (m, p) -> MonthState("v${MonthlyFormat.CONTENT_VERSION}|$shape|${p.joinToString("|")}", locations[m] ?: 0) }
    }

    private fun checkIntegrity(file: File) {
        val result = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use {
            it.rows("PRAGMA integrity_check").first()[0]
        }
        if (result != "ok") throw IOException(txt(R.string.there_was_a_problem_with_the_backup_that, result))
    }

    /** zip を読み直し、[original] と同じ中身が入っているか確かめる */
    private fun checkZip(zip: File, entry: String, original: File) {
        ZipInputStream(zip.inputStream().buffered(BUFFER)).use { input ->
            while (true) {
                val next = input.nextEntry ?: throw IOException(txt(R.string.there_was_a_problem_with_the_backup_that_2))
                if (next.name != entry) continue
                if (MonthlyFormat.sha256(input) != MonthlyFormat.sha256(original)) throw IOException(txt(R.string.there_was_a_problem_with_the_backup_that_3))
                return
            }
        }
    }

    private fun writeZip(file: File, block: (ZipOutputStream) -> Unit) =
        ZipOutputStream(file.outputStream().buffered(BUFFER)).use(block)

    private fun ZipOutputStream.entry(name: String, write: (ZipOutputStream) -> Unit) {
        // 時刻を決めておき、中身が同じなら同じファイル（同じ名前）になるようにする。壊れた月を同じ名前で書き直せ、
        // それを使う前の本体も直る
        putNextEntry(ZipEntry(name).apply { timeLocal = ENTRY_TIME })
        write(this)
        closeEntry()
    }

    private fun prefsFile(name: String) = File(context.dataDir, "shared_prefs/$name.xml")
}

internal fun SQLiteDatabase.rows(sql: String): List<List<String?>> = rawQuery(sql, null).use { c ->
    buildList { while (c.moveToNext()) add((0 until c.columnCount).map(c::getString)) }
}

internal fun SQLiteDatabase.long(sql: String): Long? = rows(sql).firstOrNull()?.get(0)?.toLong()
