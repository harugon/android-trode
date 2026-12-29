package com.harugon.trode.backup

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.di.DatabaseModule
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
import java.io.File
import java.io.IOException

/**
 * 復元の途中でファイルの移動・複製に失敗したとき（容量不足・I/O エラー）に、元の記録を失わないか
 */
@RunWith(RobolectricTestRunner::class)
// アプリの起動の処理が裏で開いている DB を、消したり置き換えたりしないようにする
@Config(application = Application::class)
class PendingRestoreFailureTest {

    private val clock = SystemAppClock

    private lateinit var context: Context
    private var db: AppDatabase? = null

    /** 失敗させる操作を選べる [PendingRestore.FileOps] */
    private class FailingOps(var failWhen: (op: String, from: File, to: File) -> Boolean) : PendingRestore.FileOps {
        var failures = 0

        override fun move(from: File, to: File) {
            fail("move", from, to)
            PendingRestore.FileOps.Default.move(from, to)
        }

        override fun copy(from: File, to: File) {
            fail("copy", from, to)
            PendingRestore.FileOps.Default.copy(from, to)
        }

        private fun fail(op: String, from: File, to: File) {
            if (failWhen(op, from, to)) {
                failures++
                throw IOException("No space left on device")
            }
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(BackupFormat.DATABASE_NAME)
        PendingRestore.dir(context).deleteRecursively()
        restoreJournal().delete()
        restoreBackup().deleteRecursively()
        // 前のテストの「戻しきれなかった」状態を消す（印がなければ戻すものはない）
        PendingRestore.retryRecovery(context)
    }

    @After
    fun tearDown() {
        PendingRestore.fileOps = PendingRestore.FileOps.Default
        db?.close()
        context.deleteDatabase(BackupFormat.DATABASE_NAME)
    }

    private fun restoreJournal() = File(context.filesDir, "restore_journal")
    private fun restoreBackup() = File(context.filesDir, "restore_backup")

    private fun open(): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, BackupFormat.DATABASE_NAME)
            .allowMainThreadQueries()
            .build()
            .also { db = it }

    private fun location(t: Long) = LocationEntity(
        fixTime = t, receivedAt = t, savedAt = t, latitude = 35.68, longitude = 139.76, provider = "GPS"
    )

    /** 記録 [times] のバックアップを作り、記録を [after] に変えてから、復元を準備して確定する */
    private suspend fun stageAndConfirm(times: List<Long>, after: List<Long>) {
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
        manager.confirmStaged()
    }

    /** 置いたあとの確かめで版が合わないようにする（元に戻す処理を通らせる） */
    private fun breakManifestVersion() {
        val manifestFile = File(PendingRestore.dir(context), BackupFormat.MANIFEST)
        val manifest = BackupFormat.decode(manifestFile.readText())!!
        manifestFile.writeText(BackupFormat.encode(manifest.copy(dbVersion = manifest.dbVersion + 1)))
    }

    private fun recordedTimes(): List<Long> =
        runBlocking { open().locationDao().getAdoptedLocationsBetween(0, Long.MAX_VALUE).map { it.fixTime } }.also {
            db?.close()
            db = null
        }

    /** 退避の場所から元の場所へ戻す移動か */
    private fun isRestoringFromBackup(op: String, from: File) = op == "move" && from.parentFile?.name == "restore_backup"

    @Test
    fun `準備した DB を置く移動が容量不足で失敗しても、元の記録のまま起動する`() = runBlocking {
        stageAndConfirm(listOf(1_000L), after = listOf(5_000L, 6_000L))
        PendingRestore.fileOps = FailingOps { op, from, _ -> op == "move" && from.parentFile?.name == "pending_restore" }

        PendingRestore.apply(context, clock)

        assertFalse(PendingRestore.needsRecovery(context))
        assertFalse(PendingRestore.awaitingCommit(context))
        assertTrue("失敗を画面に出す", PendingRestore.lastFailure(context) != null)
        assertFalse(restoreBackup().exists())
        assertEquals(listOf(5_000L, 6_000L), recordedTimes())
    }

    @Test
    fun `設定の複製に失敗しても、元の記録のまま起動する`() = runBlocking {
        val settings = context.getSharedPreferences("timeline_settings", Context.MODE_PRIVATE)
        settings.edit().putInt("stay_min", 7).commit()
        stageAndConfirm(listOf(1_000L), after = listOf(5_000L))
        settings.edit().putInt("stay_min", 3).commit()
        val ops = FailingOps { op, _, _ -> op == "copy" }
        PendingRestore.fileOps = ops

        PendingRestore.apply(context, clock)

        assertTrue(ops.failures > 0)
        assertFalse(PendingRestore.needsRecovery(context))
        assertEquals(listOf(5_000L), recordedTimes())
        assertTrue(File(context.dataDir, "shared_prefs/timeline_settings.xml").readText().contains("\"stay_min\" value=\"3\""))
    }

    @Test
    fun `今の DB を退避する移動に失敗しても、元の記録のまま起動する`() = runBlocking {
        stageAndConfirm(listOf(1_000L), after = listOf(5_000L, 6_000L))
        PendingRestore.fileOps = FailingOps { op, _, to -> op == "move" && to.parentFile?.name == "restore_backup" }

        PendingRestore.apply(context, clock)

        assertFalse(PendingRestore.needsRecovery(context))
        assertEquals(listOf(5_000L, 6_000L), recordedTimes())
    }

    @Test
    fun `元に戻す移動が一度だけ失敗したら、その場でやり直して戻す`() = runBlocking {
        stageAndConfirm(listOf(1_000L), after = listOf(5_000L, 6_000L))
        breakManifestVersion()
        var remaining = 1
        PendingRestore.fileOps = FailingOps { op, from, _ -> isRestoringFromBackup(op, from) && remaining-- > 0 }

        PendingRestore.apply(context, clock)

        assertFalse(PendingRestore.needsRecovery(context))
        assertFalse(restoreJournal().exists())
        assertEquals(listOf(5_000L, 6_000L), recordedTimes())
    }

    @Test
    fun `元に戻せなければ、退避を残して本当の DB を開かない。もう一度試して戻せたら元の記録になる`() = runBlocking {
        stageAndConfirm(listOf(1_000L), after = listOf(5_000L, 6_000L))
        breakManifestVersion()
        val ops = FailingOps { op, from, _ -> isRestoringFromBackup(op, from) }
        PendingRestore.fileOps = ops

        PendingRestore.apply(context, clock)

        assertTrue("戻しきれなかったら、DB を開かない", PendingRestore.needsRecovery(context))
        assertFalse(PendingRestore.awaitingCommit(context))
        assertTrue("その場で何回か試す", ops.failures >= 2)
        assertTrue("退避した元の DB を残す", File(restoreBackup(), BackupFormat.DATABASE_NAME).exists())
        assertTrue(restoreJournal().exists())
        assertTrue(PendingRestore.lastFailure(context)!!.second.contains("元のデータにも戻せていません"))
        // 置いた側の DB は消してある（元の DB と取り違えて開かない）
        assertFalse(context.getDatabasePath(BackupFormat.DATABASE_NAME).exists())

        // まだ戻せない
        assertFalse(PendingRestore.retryRecovery(context))
        assertTrue(PendingRestore.needsRecovery(context))

        // 空きができた
        ops.failWhen = { _, _, _ -> false }
        assertTrue(PendingRestore.retryRecovery(context))

        assertFalse(PendingRestore.needsRecovery(context))
        assertFalse(restoreJournal().exists())
        assertFalse(restoreBackup().exists())
        assertEquals(listOf(5_000L, 6_000L), recordedTimes())
    }

    @Test
    fun `元に戻す途中で終わったら、次の起動で戻しきる`() = runBlocking {
        stageAndConfirm(listOf(1_000L), after = listOf(5_000L, 6_000L))
        breakManifestVersion()
        val ops = FailingOps { op, from, _ -> isRestoringFromBackup(op, from) }
        PendingRestore.fileOps = ops
        PendingRestore.apply(context, clock)
        assertTrue(PendingRestore.needsRecovery(context))

        // 次の起動（ファイルを移せるようになった）
        ops.failWhen = { _, _, _ -> false }
        PendingRestore.apply(context, clock)

        assertFalse(PendingRestore.needsRecovery(context))
        assertFalse(PendingRestore.awaitingCommit(context))
        assertNull(PendingRestore.lastRestore(context))
        assertEquals(listOf(5_000L, 6_000L), recordedTimes())
    }

    @Test
    fun `当てたあとの起動で元に戻せなければ、確定せずに DB を開かない`() = runBlocking {
        stageAndConfirm(listOf(1_000L), after = listOf(5_000L, 6_000L))
        PendingRestore.apply(context, clock)
        assertTrue(PendingRestore.awaitingCommit(context))

        // commit まで進まずに落ちた。次の起動で戻そうとしたが、戻せない
        val ops = FailingOps { op, from, _ -> isRestoringFromBackup(op, from) }
        PendingRestore.fileOps = ops
        PendingRestore.apply(context, clock)

        assertTrue(PendingRestore.needsRecovery(context))
        assertFalse(PendingRestore.awaitingCommit(context))
        PendingRestore.commit(context, clock)
        assertTrue("確定で退避を消さない", File(restoreBackup(), BackupFormat.DATABASE_NAME).exists())

        ops.failWhen = { _, _, _ -> false }
        assertTrue(PendingRestore.retryRecovery(context))
        assertEquals(listOf(5_000L, 6_000L), recordedTimes())
    }

    @Test
    fun `元に戻せていない間は、本当の DB のファイルを開かずに空の仮の DB を使う`() = runBlocking {
        stageAndConfirm(listOf(1_000L), after = listOf(5_000L))
        breakManifestVersion()
        val ops = FailingOps { op, from, _ -> isRestoringFromBackup(op, from) }
        PendingRestore.fileOps = ops
        PendingRestore.apply(context, clock)

        val provided = DatabaseModule.provideDatabase(context)
        try {
            assertNull("ファイルのない（メモリの中の）DB", provided.openHelper.databaseName)
            assertTrue(provided.locationDao().getAdoptedLocationsBetween(0, Long.MAX_VALUE).isEmpty())
            assertFalse(context.getDatabasePath(BackupFormat.DATABASE_NAME).exists())
        } finally {
            provided.close()
        }

        ops.failWhen = { _, _, _ -> false }
        assertTrue(PendingRestore.retryRecovery(context))
        val real = DatabaseModule.provideDatabase(context)
        try {
            assertEquals(BackupFormat.DATABASE_NAME, real.openHelper.databaseName)
        } finally {
            real.close()
        }
    }
}
