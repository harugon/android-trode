package com.harugon.trode.backup

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.time.SystemAppClock
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * バックアップを作り、確かめて、再起動時に当てるまでを実際の DB で確かめる
 */
@RunWith(RobolectricTestRunner::class)
// アプリの起動の処理が裏で開いている DB を、消したり置き換えたりしないようにする
@Config(application = Application::class)
class BackupManagerTest {

    private val clock = SystemAppClock

    private lateinit var context: Context
    private var db: AppDatabase? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(BackupFormat.DATABASE_NAME)
        PendingRestore.dir(context).deleteRecursively()
        java.io.File(context.filesDir, "restore_journal").delete()
        java.io.File(context.filesDir, "restore_backup").deleteRecursively()
    }

    @After
    fun tearDown() {
        db?.close()
        context.deleteDatabase(BackupFormat.DATABASE_NAME)
    }

    private fun open(): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, BackupFormat.DATABASE_NAME)
            .allowMainThreadQueries()
            .build()
            .also { db = it }

    private fun location(t: Long) = LocationEntity(
        fixTime = t, receivedAt = t, savedAt = t, latitude = 35.68, longitude = 139.76, provider = "GPS"
    )

    @Test
    fun `バックアップを作って復元すると、記録と場所と設定が戻る`() = runBlocking {
        val original = open()
        listOf(1_000L, 2_000L, 3_000L).forEach { original.locationDao().insert(location(it)) }
        original.placeDao().insertPlace(
            PlaceEntity(latitude = 35.68, longitude = 139.76, radiusMeters = 50.0, name = "いつものカフェ", createdAt = 0, updatedAt = 0)
        )
        context.getSharedPreferences("timeline_settings", Context.MODE_PRIVATE).edit().putInt("stay_min", 7).commit()
        context.getSharedPreferences("webhook", Context.MODE_PRIVATE).edit().putString("url", "https://example.com").commit()

        val out = ByteArrayOutputStream()
        val manifest = BackupManager(context, original, clock).create(out)
        assertEquals(3L, manifest.locationCount)
        assertEquals(1L, manifest.placeCount)
        assertEquals(1_000L, manifest.firstRecordAt)
        assertTrue("判定の設定は入る", "timeline_settings" in manifest.prefs)
        assertFalse("Webhook の設定は入れない", "webhook" in manifest.prefs)

        // バックアップの後に記録が増え、設定も変わった
        original.locationDao().insert(location(4_000L))
        original.placeDao().deleteAllPlaces()
        context.getSharedPreferences("timeline_settings", Context.MODE_PRIVATE).edit().putInt("stay_min", 15).commit()

        val checked = BackupManager(context, original, clock).stage(ByteArrayInputStream(out.toByteArray()))
        assertTrue(checked is BackupManager.Checked.Ok)
        assertTrue(PendingRestore.isStaged(context))
        original.close()
        db = null

        // 確認画面で確定してから、再起動したつもりで、DB を開く前に当てる
        BackupManager(context, original, clock).confirmStaged()
        PendingRestore.apply(context, clock)
        assertFalse(PendingRestore.isStaged(context))
        assertTrue("DB を開けるまでは確定しない", PendingRestore.awaitingCommit(context))
        val restored = open()
        restored.openHelper.writableDatabase
        PendingRestore.commit(context, clock)
        assertFalse(PendingRestore.awaitingCommit(context))
        assertEquals(3, restored.locationDao().getAdoptedLocationsBetween(0, 10_000).size)
        assertEquals("いつものカフェ", restored.placeDao().getPlaces().single().name)
        // SharedPreferences はファイルを差し替えるので、読み込み直すと戻っている
        val prefsFile = java.io.File(context.dataDir, "shared_prefs/timeline_settings.xml")
        assertTrue(prefsFile.readText().contains("\"stay_min\" value=\"7\""))
        assertTrue(PendingRestore.lastRestore(context) != null)
    }

    /** 位置を [times] だけ記録した DB でバックアップを作り、そのあと記録を [after] に変えて、復元を準備する */
    private suspend fun stageAfterChange(times: List<Long>, after: List<Long>): BackupManager {
        val original = open()
        times.forEach { original.locationDao().insert(location(it)) }
        val out = ByteArrayOutputStream()
        BackupManager(context, original, clock).create(out)
        original.locationDao().deleteAll()
        after.forEach { original.locationDao().insert(location(it)) }
        val manager = BackupManager(context, original, clock)
        assertTrue(manager.stage(ByteArrayInputStream(out.toByteArray())) is BackupManager.Checked.Ok)
        original.close()
        db = null
        return manager
    }

    private fun recordedTimes(): List<Long> =
        runBlocking { open().locationDao().getAdoptedLocationsBetween(0, Long.MAX_VALUE).map { it.fixTime } }.also {
            db?.close()
            db = null
        }

    @Test
    fun `確認画面で確定しないまま終わったら、次の起動で復元しない`() = runBlocking {
        stageAfterChange(listOf(1_000L), after = listOf(5_000L, 6_000L))

        // 「このバックアップで置き換えますか？」を出したまま、OS にプロセスを終わらされた
        PendingRestore.apply(context, clock)

        assertFalse("確定していない準備は捨てる", PendingRestore.isStaged(context))
        assertFalse(PendingRestore.awaitingCommit(context))
        assertEquals(listOf(5_000L, 6_000L), recordedTimes())
    }

    @Test
    fun `置いた DB を確かめられなければ、元の記録に戻して起動する`() = runBlocking {
        val manager = stageAfterChange(listOf(1_000L), after = listOf(5_000L, 6_000L))
        manager.confirmStaged()
        // 置いたあとの確かめで版が合わないようにする
        val manifestFile = java.io.File(PendingRestore.dir(context), BackupFormat.MANIFEST)
        val manifest = BackupFormat.decode(manifestFile.readText())!!
        manifestFile.writeText(BackupFormat.encode(manifest.copy(dbVersion = manifest.dbVersion + 1)))

        PendingRestore.apply(context, clock)

        assertEquals(listOf(5_000L, 6_000L), recordedTimes())
        assertTrue("失敗を画面に出す", PendingRestore.lastFailure(context) != null)
        assertFalse(PendingRestore.awaitingCommit(context))
        assertFalse(java.io.File(context.filesDir, "restore_backup").exists())
    }

    @Test
    fun `当てたあと DB を開く前に終わったら、次の起動で元の記録に戻す`() = runBlocking {
        stageAfterChange(listOf(1_000L), after = listOf(5_000L, 6_000L)).confirmStaged()
        PendingRestore.apply(context, clock)
        assertTrue(PendingRestore.awaitingCommit(context))

        // commit まで進まずに落ちた（復元した DB を Room で開けなかったなど）。次の起動
        PendingRestore.apply(context, clock)

        assertFalse(PendingRestore.awaitingCommit(context))
        assertEquals(listOf(5_000L, 6_000L), recordedTimes())
        assertTrue(PendingRestore.lastFailure(context) != null)
        assertNull(PendingRestore.lastRestore(context))
    }

    @Test
    fun `確定した復元は、次の起動で戻さない`() = runBlocking {
        stageAfterChange(listOf(1_000L, 2_000L), after = listOf(5_000L)).confirmStaged()
        PendingRestore.apply(context, clock)
        open().openHelper.writableDatabase
        PendingRestore.commit(context, clock)
        db?.close()
        db = null

        PendingRestore.apply(context, clock)

        assertEquals(listOf(1_000L, 2_000L), recordedTimes())
        assertFalse(java.io.File(context.filesDir, "restore_backup").exists())
    }

    @Test
    fun `送る前の確かめでは、作ったバックアップは通り、DB が壊れたもの・途中で切れたものは通らない`() = runBlocking {
        val original = open()
        listOf(1_000L, 2_000L).forEach { original.locationDao().insert(location(it)) }
        val manager = BackupManager(context, original, clock)
        val good = java.io.File(context.cacheDir, "verify-good.zip")
        good.outputStream().use { manager.create(it) }
        assertNull(manager.verify(good))

        // DB の中身を壊したもの（説明はそのまま）
        val broken = java.io.File(context.cacheDir, "verify-broken.zip")
        java.util.zip.ZipFile(good).use { zip ->
            ZipOutputStream(broken.outputStream()).use { out ->
                for (entry in zip.entries()) {
                    out.putNextEntry(ZipEntry(entry.name))
                    val bytes = zip.getInputStream(entry).use { it.readBytes() }
                    if (entry.name == BackupFormat.DATABASE_ENTRY) {
                        // ヘッダーは残し、ページを壊す
                        for (i in 4096 until bytes.size step 7) bytes[i] = 0x5A
                    }
                    out.write(bytes)
                    out.closeEntry()
                }
            }
        }
        assertTrue(manager.verify(broken) != null)

        // 途中で切れたもの
        val cut = java.io.File(context.cacheDir, "verify-cut.zip")
        cut.writeBytes(good.readBytes().copyOf(good.length().toInt() / 2))
        assertTrue(manager.verify(cut) != null)
        listOf(good, broken, cut).forEach { it.delete() }
    }

    @Test
    fun `Trode のバックアップでないファイルは復元しない`() = runBlocking {
        val database = open()
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("hello.txt"))
            zip.write("hi".toByteArray())
            zip.closeEntry()
        }

        val checked = BackupManager(context, database, clock).stage(ByteArrayInputStream(out.toByteArray()))

        assertTrue(checked is BackupManager.Checked.Invalid)
        assertFalse(PendingRestore.isStaged(context))
    }

    @Test
    fun `新しい版のアプリで作ったバックアップは復元しない`() {
        val manifest = BackupManifest(appVersion = "9.0", appVersionCode = 90, dbVersion = 99, createdAt = 0)
        assertTrue(BackupFormat.problem(manifest, currentDbVersion = 11) != null)
        assertNull(BackupFormat.problem(manifest.copy(dbVersion = 10), currentDbVersion = 11))
    }

    @Test
    fun `自動バックアップは新しいものを残し、ほかのファイルは消さない`() {
        val saved = (1..3).map { ManagedBackup("$it", "auto-$it.zip", it.toLong()) }
        val existing = saved.associate { it.id to it.name } + mapOf(
            "4" to "trode-backup-20250101-1200-preserved.zip",
            "5" to "auto-2.zip"
        )
        assertEquals(listOf(saved.first()), BackupFormat.managedFiles(saved, existing).dropLast(2))
        assertTrue(BackupFormat.managedFiles(saved, existing + ("1" to "残す.zip")).dropLast(2).isEmpty())
        assertTrue(BackupFormat.managedFiles(saved, existing - "2").dropLast(2).isEmpty())
    }

    @Test
    fun missingFileIsHandled() = runBlocking {
        val uri = android.net.Uri.fromFile(java.io.File(context.cacheDir, "missing-archive.zip"))
        val result = BackupManager(context, open(), clock).stage(uri)
        assertTrue(result is BackupManager.Checked.Invalid)
    }

    @Test
    fun backupFolderChangeResetsResult() {
        val settings = BackupSettingsStore(context)
        settings.setFolder(android.net.Uri.parse("content://demo/tree/A"))
        val a = settings.config.value
        settings.recordResult(a, 12345, null)
        settings.recordResult(a, 12500, "失敗")
        assertEquals(12345L, settings.config.value.lastSuccess)
        settings.setFolder(android.net.Uri.parse("content://demo/tree/B"))
        settings.recordResult(a, 13000, null)
        assertEquals(0L, settings.config.value.lastAt)
        settings.setFolder(a.folder)
        settings.recordResult(a, 14000, null)
        assertEquals(12345L, settings.config.value.lastSuccess)
        assertEquals("失敗", settings.config.value.lastError)
        settings.recordResult(settings.config.value, 15000, null)
        assertEquals(12500L to "失敗", settings.config.value.lastFailure)
        assertNull(settings.config.value.lastError)
    }

    @Test
    fun incompletePrefsAreReported() = runBlocking {
        val manager = BackupManager(context, open(), clock)
        val out = ByteArrayOutputStream()
        manager.create(out)
        val broken = ByteArrayOutputStream()
        ZipOutputStream(broken).use { zip ->
            java.util.zip.ZipInputStream(out.toByteArray().inputStream()).use { input ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    if (entry.name.startsWith(BackupFormat.PREFS_DIR)) continue
                    zip.putNextEntry(ZipEntry(entry.name))
                    if (entry.name == BackupFormat.MANIFEST) {
                        val m = BackupFormat.decode(input.readBytes().decodeToString())!!
                        zip.write(BackupFormat.encode(m.copy(prefs = listOf("timeline_settings"))).toByteArray())
                    } else input.copyTo(zip)
                    zip.closeEntry()
                }
            }
        }
        val result = manager.stage(broken.toByteArray().inputStream())
        assertTrue(result is BackupManager.Checked.Invalid)
        assertEquals(setOf("timeline_settings"), (result as BackupManager.Checked.Invalid).missing)
        assertFalse(PendingRestore.isStaged(context))
    }
}
