package com.harugon.trode.backup

import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.time.FakeClock
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 月ごとのバックアップを実際の DB で作り、1つの DB に戻るまでを確かめる */
@RunWith(RobolectricTestRunner::class)
class MonthlyBackupTest {

    /** 端末の中のフォルダに置く保存先（失敗を起こせる） */
    private class LocalTarget(val dir: File) : MonthlyTarget {
        val puts = mutableListOf<String>()
        var failWhen: (String) -> Boolean = { false }
        var broken: Set<String> = emptySet()

        override suspend fun list(): Map<String, Long?> = dir.listFiles().orEmpty().associate { it.name to it.length() }
        override suspend fun put(name: String, file: File): String {
            if (failWhen(name)) {
                File(dir, name).writeText("書きかけ")
                throw IOException("保存先に書けませんでした")
            }
            file.copyTo(File(dir, name), overwrite = true)
            puts += name
            return name
        }
        override suspend fun intact(file: MonthFile): Boolean = file.month !in broken
        override suspend fun delete(name: String) { File(dir, name).delete() }
    }

    private val clock = FakeClock.at(LocalDateTime.of(2026, 12, 28, 9, 0))
    private lateinit var context: Context
    private lateinit var target: LocalTarget
    private lateinit var db: AppDatabase
    private var ledger = MonthlyLedger()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(BackupFormat.DATABASE_NAME)
        PendingRestore.dir(context).deleteRecursively()
        target = LocalTarget(File(context.cacheDir, "target").apply { deleteRecursively(); mkdirs() })
        db = open()
    }

    @After
    fun tearDown() {
        db.close()
        context.deleteDatabase(BackupFormat.DATABASE_NAME)
    }

    private fun open(): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, BackupFormat.DATABASE_NAME).allowMainThreadQueries().build()

    private fun time(year: Int, month: Int, day: Int) = LocalDateTime.of(year, month, day, 0, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun location(t: Long, save: Boolean = true) = LocationEntity(
        fixTime = t, receivedAt = t, savedAt = t, latitude = 35.0 + t % 1000 / 1000.0, longitude = 139.76, accuracy = 5.5f,
        provider = "GPS", isAdopted = save, rejectReason = if (save) null else "ACCURACY"
    )

    private fun activity(t: Long) = ActivityEntity(
        eventId = "e$t", detectedAt = t, receivedAt = t, savedAt = t, mostType = "WALKING", mostConfidence = 90, top3Json = null, source = "TEST"
    )

    private suspend fun fill() {
        // 月の境目・ほかの月から離れた月・日付にならない時刻
        val times = listOf(time(2026, 9, 30), time(2026, 10, 31), time(2026, 11, 1) - 1, time(2026, 11, 1), time(2026, 12, 1) - 1, time(2026, 12, 28), 5L, Long.MAX_VALUE / 2)
        times.forEach { db.locationDao().insert(location(it)) }
        listOf(time(2026, 8, 2), time(2026, 12, 2)).forEach { db.activityDao().insert(activity(it)) }
        db.placeDao().insertPlace(PlaceEntity(latitude = 35.68, longitude = 139.76, radiusMeters = 50.0, name = "いつものカフェ", createdAt = 0, updatedAt = 0))
        context.getSharedPreferences("timeline_settings", Context.MODE_PRIVATE).edit().putInt("stay_min", 7).commit()
    }

    private suspend fun backup(maxMonths: Int = Int.MAX_VALUE, to: MonthlyTarget = target): MonthlyBackupManager.Outcome {
        clock.advance(24 * 60 * 60 * 1000L)
        return MonthlyBackupManager(context, db, clock).run(to, { ledger }, { ledger = MonthlyLedger.decode(it.encode()) }, maxMonths)
    }

    /** DB のすべての表の中身（端末ごとの表は除く） */
    private fun dump(file: File): Map<String, List<List<String?>>> =
        android.database.sqlite.SQLiteDatabase.openDatabase(file.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { sqlite ->
            sqlite.rows("SELECT name FROM sqlite_master WHERE type = 'table' AND name != 'android_metadata' ORDER BY name").map { it[0]!! }
                .associateWith { t ->
                    // 次に付ける ID が 0 の行は、行がないのと同じ
                    sqlite.rows("SELECT * FROM `$t` " + (if (t == "sqlite_sequence") "WHERE seq > 0 " else "") + "ORDER BY 1")
                } +
                ("schema" to sqlite.rows("SELECT name, sql FROM sqlite_master WHERE sql IS NOT NULL ORDER BY name")) +
                ("version" to listOf(listOf(sqlite.version.toString())))
        }

    /** 違う表だけを出して比べる */
    private fun assertSameDb(expected: Map<String, List<List<String?>>>, actual: Map<String, List<List<String?>>>, message: String = "") {
        val differ = (expected.keys + actual.keys).filter { expected[it] != actual[it] }
        assertEquals(message, differ.associateWith { expected[it] }, differ.associateWith { actual[it] })
    }

    private fun live(): Map<String, List<List<String?>>> {
        db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
        return dump(context.getDatabasePath(BackupFormat.DATABASE_NAME))
    }

    private fun stagedDb() = File(PendingRestore.dir(context), PendingRestore.DB_FILE)

    private fun folderZip(): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            target.dir.listFiles()!!.sortedBy { it.name }.forEach {
                zip.putNextEntry(ZipEntry("monthly/${it.name}"))
                zip.write(it.readBytes())
                zip.closeEntry()
            }
        }
    }.toByteArray()

    private suspend fun stage() = BackupManager(context, db, clock).stage(ByteArrayInputStream(folderZip()))

    @Test
    fun `月ごとに分けて置き、復元すると、すべての表と設定が元と同じになる`() = runBlocking {
        fill()
        val before = live()
        val done = backup() as MonthlyBackupManager.Outcome.Done
        assertEquals(8L, done.manifest.locationCount)
        assertEquals(
            listOf("1970-01", "2026-08", "2026-09", "2026-10", "2026-11", "2026-12", "other"), done.manifest.months!!.map { it.month }
        )
        assertTrue("本体は最後に置く", MonthlyFormat.isBaseFile(target.puts.last()))

        db.locationDao().deleteAll()
        val checked = stage() as BackupManager.Checked.Ok
        assertEquals(emptyList<String>(), checked.missingMonths)
        assertEquals(8L, checked.manifest.locationCount)
        assertSameDb(before, dump(stagedDb()))
        assertTrue(File(PendingRestore.dir(context), "timeline_settings.xml").readText().contains("\"stay_min\" value=\"7\""))

        // 確定して当て、Room で開けるところまで
        BackupManager(context, db, clock).confirmStaged()
        db.close()
        PendingRestore.apply(context, clock)
        db = open()
        assertEquals("いつものカフェ", db.placeDao().getPlaces().single().name)
        PendingRestore.commit(context, clock)
        assertNull(PendingRestore.lastFailure(context))
        assertEquals(before.getValue("raw_locations"), live().getValue("raw_locations"))
    }

    @Test
    fun `次からは、足した・消した・直した月だけを置く`() = runBlocking {
        fill()
        val rejected = db.locationDao().insert(location(time(2026, 10, 5), save = false))
        backup()
        fun months() = target.puts.filter(MonthlyFormat::isMonthFile).map { it.substring(6, 13) }

        target.puts.clear()
        backup()
        assertEquals("変わっていなければ本体だけ", emptyList<String>(), months())
        assertEquals(1, target.puts.size)

        target.puts.clear()
        db.locationDao().insert(location(time(2026, 12, 29)))
        db.openHelper.writableDatabase.execSQL("UPDATE raw_locations SET shouldSave = 1, rejectReason = NULL WHERE rawId = $rejected")
        db.activityDao().deleteActivitiesBetween(time(2026, 8, 1), time(2026, 8, 31))
        backup()
        assertEquals(listOf("2026-10", "2026-12"), months())
        assertFalse("記録のなくなった月は本体に入れない", ledger.months.any { it.month == "2026-08" })
        stage()
        assertSameDb(live(), dump(stagedDb()))
    }

    @Test
    fun `途中で書けなくなっても、前のバックアップから戻せ、次は続きから置く`() = runBlocking {
        fill()
        backup()
        val first = live()
        db.locationDao().insert(location(time(2026, 11, 20)))
        db.locationDao().insert(location(time(2026, 12, 20)))
        target.failWhen = { it.startsWith("trode-2026-12") }
        assertTrue(runCatching { backup() }.exceptionOrNull() is IOException)
        assertTrue(stage() is BackupManager.Checked.Ok)
        assertSameDb(first, dump(stagedDb()), "書きかけがあっても、揃っている前のものに戻る")

        // 本体を書いている途中で終わった
        target.failWhen = MonthlyFormat::isBaseFile
        assertTrue(runCatching { backup() }.exceptionOrNull() is IOException)
        stage()
        assertSameDb(first, dump(stagedDb()))

        target.failWhen = { false }
        target.puts.clear()
        backup()
        assertEquals("置けていた月は置き直さない", 1, target.puts.size)
        stage()
        assertSameDb(live(), dump(stagedDb()))
        assertEquals("書きかけの本体は消す", 2, target.dir.list()!!.count(MonthlyFormat::isBaseFile))
    }

    @Test
    fun `1回の上限まで置き、続けて呼べば最後まで置く`() = runBlocking {
        fill()
        assertEquals(MonthlyBackupManager.Outcome.More(3), backup(maxMonths = 3))
        assertEquals(MonthlyBackupManager.Outcome.More(3), backup(maxMonths = 3))
        assertTrue(backup(maxMonths = 3) is MonthlyBackupManager.Outcome.Done)
        assertEquals(8, target.puts.distinct().size)
        assertEquals(8, target.puts.size)
    }

    @Test
    fun `置いた月がなくなった・壊れたら置き直す`() = runBlocking {
        fill()
        backup()
        File(target.dir, ledger.months.first { it.month == "2026-09" }.name).delete()
        File(target.dir, ledger.months.first { it.month == "2026-10" }.name).writeText("短い")
        target.broken = setOf("2026-11")
        target.puts.clear()
        repeat(ledger.months.size) { backup() }
        val months = target.puts.filter(MonthlyFormat::isMonthFile).map { it.substring(6, 13) }
        assertEquals(setOf("2026-09", "2026-10", "2026-11"), months.toSet())
        assertSameDb(live(), stage().let { dump(stagedDb()) })
    }

    @Test
    fun `月のファイルが欠けた・壊れたら、揃っている前のものを使い、なければほかの月を戻して知らせる`() = runBlocking {
        fill()
        backup()
        db.locationDao().insert(location(time(2026, 12, 20)))
        backup()
        // 新しい方の12月だけがない → 前のものを使う
        File(target.dir, ledger.months.first { it.month == "2026-12" }.name).delete()
        val older = stage() as BackupManager.Checked.Ok
        assertTrue(older.olderSet)
        assertEquals(8L, older.manifest.locationCount)

        // どちらも使う11月が壊れた → 11月だけを除いて戻す（ほかの月は失わない）
        val november = File(target.dir, ledger.months.first { it.month == "2026-11" }.name)
        november.writeBytes(november.readBytes().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() })
        val partial = stage() as BackupManager.Checked.Ok
        assertEquals(listOf("2026-11"), partial.missingMonths)
        assertEquals(6L, partial.manifest.locationCount)
        assertEquals(6, dump(stagedDb()).getValue("raw_locations").size)
    }

    @Test
    fun `古い本体と使わなくなった月を消し、残した分はすべて月が揃っている`() = runBlocking {
        fill()
        repeat(MonthlyFormat.KEEP_SETS + 3) {
            db.locationDao().insert(location(time(2026, 12, 1) + it))
            backup()
        }
        val names = target.dir.list()!!.toSet()
        assertEquals(MonthlyFormat.KEEP_SETS, names.count(MonthlyFormat::isBaseFile))
        assertEquals("12月は残した回の分だけ", MonthlyFormat.KEEP_SETS, names.count { it.startsWith("trode-2026-12") })
        assertEquals(names, ledger.sets.flatMap { it.files + it.name }.toSet())
    }

    @Test
    fun `本体や月のファイルを1つだけ選んだら、位置のない DB で置き換えずに断る`() = runBlocking {
        fill()
        backup()
        for (file in target.dir.listFiles()!!.filter { MonthlyFormat.isBaseFile(it.name) || it.name.startsWith("trode-2026-12") }) {
            val checked = BackupManager(context, db, clock).stage(file.inputStream())
            assertTrue((checked as BackupManager.Checked.Invalid).reason.contains("フォルダごと"))
            assertFalse(PendingRestore.isStaged(context))
        }
    }

    @Test
    fun `バックアップを作っている間も、記録を書ける`() = runBlocking {
        fill()
        val hook = object : MonthlyTarget by target {
            override suspend fun put(name: String, file: File): String {
                db.locationDao().insert(location(time(2026, 12, 28) + target.puts.size))
                return target.put(name, file)
            }
        }
        backup(to = hook)
        assertEquals(8 + 8, db.locationDao().getAdoptedLocationsBetween(0, Long.MAX_VALUE).size)
        assertTrue(stage() is BackupManager.Checked.Ok)
    }

    /** 端末の中のフォルダを見せる、テスト用の保存先のアプリ */
    class FolderProvider : DocumentsProvider() {
        lateinit var base: File
        private fun file(id: String) = File(base, id)
        override fun onCreate() = true
        override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(projection ?: emptyArray())
        private fun row(cursor: MatrixCursor, id: String) = file(id).let { f ->
            cursor.addRow(cursor.columnNames.map {
                when (it) {
                    Document.COLUMN_DOCUMENT_ID -> id
                    Document.COLUMN_DISPLAY_NAME -> f.name
                    Document.COLUMN_SIZE -> f.length()
                    Document.COLUMN_MIME_TYPE -> if (f.isDirectory) Document.MIME_TYPE_DIR else "application/zip"
                    else -> null
                }
            })
        }
        override fun queryDocument(documentId: String, projection: Array<out String>?) = MatrixCursor(projection!!).also { row(it, documentId) }
        override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?) =
            MatrixCursor(projection!!).also { c -> file(parentDocumentId).list()!!.forEach { row(c, "$parentDocumentId/$it") } }
        override fun isChildDocument(parentDocumentId: String, documentId: String) = documentId.startsWith(parentDocumentId)
        override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
            val f = File(file(parentDocumentId), displayName)
            if (mimeType == Document.MIME_TYPE_DIR) f.mkdirs() else f.createNewFile()
            return "$parentDocumentId/$displayName"
        }
        override fun deleteDocument(documentId: String) { file(documentId).delete() }
        override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor =
            ParcelFileDescriptor.open(file(documentId), ParcelFileDescriptor.parseMode(mode))
    }

    @Test
    fun `選んだフォルダの中に端末のフォルダを作って置き、フォルダを選んで復元できる`() = runBlocking {
        val authority = "com.harugon.trode.test.documents"
        val provider = Robolectric.buildContentProvider(FolderProvider::class.java).create(ProviderInfo().apply {
            this.authority = authority
            exported = true
            grantUriPermissions = true
            readPermission = android.Manifest.permission.MANAGE_DOCUMENTS
            writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
        }).get()
        provider.base = File(context.cacheDir, "documents").apply { deleteRecursively() }
        val root = File(provider.base, "root").apply { mkdirs() }
        val tree: Uri = DocumentsContract.buildTreeDocumentUri(authority, "root")
        context.getSharedPreferences("backup_settings", Context.MODE_PRIVATE).edit().clear().commit()
        val settings = BackupSettingsStore(context)
        assertEquals(BackupLayout.MONTHLY, settings.config.value.layout)
        settings.setFolder(tree)
        assertEquals("使い始めても月ごとのまま", BackupLayout.MONTHLY, BackupSettingsStore(context).config.value.layout)

        fill()
        val folderBackup = MonthlyFolderBackup(context, MonthlyBackupManager(context, db, clock), settings)
        folderBackup.run(settings.config.value)
        val device = root.listFiles()!!.single()
        assertEquals(settings.monthlyFolderName(), device.name)
        assertEquals(8, device.list()!!.size)
        // 置いた月が1つ壊れても、読み直して見つけ、置き直す
        val broken = File(device, settings.monthlyLedger(tree).months.first { it.month == "2026-11" }.name)
        val good = broken.readBytes()
        broken.writeBytes(ByteArray(good.size))
        repeat(7) {
            clock.advance(24 * 60 * 60 * 1000L)
            folderBackup.run(settings.config.value)
        }
        assertEquals(MonthlyFormat.sha256(good.inputStream()), MonthlyFormat.sha256(broken))
        assertEquals("月のファイルは増えない", 7 + 7, device.list()!!.size)

        val manager = BackupManager(context, db, clock)
        assertTrue(manager.stageFolder(tree) is BackupManager.Checked.Ok)
        assertSameDb(live(), dump(stagedDb()))
        assertTrue(manager.stageFolder(DocumentsContract.buildTreeDocumentUri(authority, "root/${device.name}")) is BackupManager.Checked.Ok)

        // 2台分あるときは、どちらかを勝手に選ばない
        device.copyRecursively(File(root, MonthlyFormat.DIR_PREFIX + "other"))
        assertTrue((manager.stageFolder(tree) as BackupManager.Checked.Invalid).reason.contains("複数の端末"))
    }

    @Test
    fun `分け方を選べる前から自動バックアップを使っていた人は、まるごとのまま`() {
        val prefs = context.getSharedPreferences("backup_settings", Context.MODE_PRIVATE)
        prefs.edit().clear().putString("folder", "content://x/tree/y").putLong("generation", 1).commit()
        val store = BackupSettingsStore(context)
        assertEquals(BackupLayout.FULL, store.config.value.layout)
        assertEquals(7, store.config.value.keep)
        store.setKeep(3)
        store.setLayout(BackupLayout.MONTHLY)
        assertEquals(BackupLayout.MONTHLY to 3, BackupSettingsStore(context).config.value.let { it.layout to it.keep })
    }
}
