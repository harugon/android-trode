package com.harugon.trode.cloud

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.backup.BackupLayout
import com.harugon.trode.backup.BackupManifest
import com.harugon.trode.backup.MonthFile
import com.harugon.trode.backup.MonthlyBackupManager
import com.harugon.trode.backup.MonthlyLedger
import com.harugon.trode.backup.MonthlyTarget
import com.harugon.trode.time.FakeClock
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Dropbox に送る流れ（DropboxSyncManager）を、偽の Dropbox と偽の中身で確かめる
 *
 * 日ごとの JSON は最初の日から確定した日だけを1回ずつ送り、直した日は送り直す。
 * フルバックアップは間隔をあけて送り、古いものを消す。失敗したら続きから、接続を切ったら止める。
 */
@RunWith(RobolectricTestRunner::class)
class DropboxSyncManagerTest {

    /** 置いたファイル（パス → 中身）を覚える偽の Dropbox */
    private class FakeStorage : DropboxStorage {
        val files = linkedMapOf<String, String>()
        val uploads = mutableListOf<String>()
        var failWhen: (String) -> Boolean = { false }
        var afterUpload: (String) -> Unit = {}

        override fun upload(path: String, file: File) {
            if (failWhen(path)) throw DropboxFailure("Dropbox に接続できませんでした", transient = true)
            files[path] = file.readText()
            uploads += path
            afterUpload(path)
        }

        override fun listFileNames(folder: String): List<String> =
            files.keys.filter { it.substringBeforeLast('/') == folder }.map { it.substringAfterLast('/') }

        override fun listFiles(folder: String): Map<String, Long> =
            listFileNames(folder).associateWith { files.getValue("$folder/$it").length.toLong() }

        override fun delete(path: String) {
            files.remove(path)
        }
    }

    /** 記録のある日・中身・確定したかを決められる偽の中身 */
    private inner class FakeContent : DropboxContent {
        var first: LocalDate? = null
        /** 日ごとの中身（ない日は滞在も移動もない） */
        val bodies = mutableMapOf<LocalDate, String>()
        val revisions = mutableListOf<Pair<LocalDate, Long>>()
        var backups = 0

        override suspend fun today(): LocalDate = today
        override suspend fun firstRecordedDate(): LocalDate? = first
        override suspend fun isFinal(date: LocalDate): Boolean = date.isBefore(today)
        override suspend fun revisedDaysSince(since: Long) = revisions.filter { it.second > since }
        override suspend fun writeDay(date: LocalDate, target: File): Boolean {
            target.writeText(bodies[date] ?: "{}")
            return bodies[date] != null
        }
        override suspend fun writeBackup(target: File) {
            backups++
            target.writeText("zip")
        }
        /** 月ごとのバックアップの代わりに、[months] を1つずつ置く */
        val months = mutableListOf("2026-11", "2026-12")
        var monthlyRuns = 0

        override suspend fun sendMonthly(
            target: MonthlyTarget,
            readLedger: () -> MonthlyLedger,
            writeLedger: (MonthlyLedger) -> Unit,
            maxMonths: Int,
            check: suspend () -> Unit
        ): MonthlyBackupManager.Outcome {
            monthlyRuns++
            val done = readLedger().months.toMutableList()
            var sent = 0
            for (month in months.filter { m -> done.none { it.month == m } }) {
                if (sent >= maxMonths) return MonthlyBackupManager.Outcome.More(sent)
                check()
                val file = File.createTempFile("month", ".zip").apply { writeText(month) }
                done += MonthFile(month, target.put("$month.zip", file), "", file.length(), "")
                writeLedger(MonthlyLedger(done))
                sent++
            }
            check()
            target.put("base.zip", File.createTempFile("base", ".zip").apply { writeText("base") })
            return MonthlyBackupManager.Outcome.Done(BackupManifest(appVersion = "1", appVersionCode = 1, dbVersion = 3, createdAt = 0), sent)
        }

        override fun backupFileName(): String = "trode-backup-%04d.zip".format(backups)
    }

    private val today = LocalDate.of(2026, 12, 21)
    private val clock = FakeClock.at(LocalDateTime.of(2026, 12, 21, 10, 0))
    private lateinit var store: DropboxSettingsStore
    private lateinit var storage: FakeStorage
    private lateinit var content: FakeContent
    private lateinit var manager: DropboxSyncManager

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences(DropboxSettingsStore.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        storage = FakeStorage()
        content = FakeContent()
        context.getSharedPreferences("backup_result", Context.MODE_PRIVATE).edit().clear().commit()
        store = DropboxSettingsStore(context)
        manager = DropboxSyncManager(context, store, content, { storage }, { available }, clock)
        // 送るものは、つなぐ前に選ぶ（初めはどちらもオフ）
        assertFalse(store.config.value.fullBackup || store.config.value.dailyJson)
        store.setFullBackup(true)
        store.setLayout(BackupLayout.FULL)
        store.setDailyJson(true)
        store.connect("{}", "テスト", clock.millis())
    }

    private var available = true

    private fun day(n: Long) = today.minusDays(n)
    private fun dayPath(date: LocalDate) = DropboxSyncManager.dayPath(store.deviceFolder(), date)
    private fun backup(name: String) = "${DropboxSyncManager.backupsFolder(store.deviceFolder())}/$name"
    private val days get() = "${DropboxSyncManager.deviceRoot(store.deviceFolder())}/days/"

    @Test
    fun `最初の日から確定した日を1回ずつ送り、記録のない日と今日は送らない`() = runBlocking {
        content.first = day(4)
        content.bodies[day(4)] = "a"
        content.bodies[day(2)] = "b"
        content.bodies[day(1)] = "c"
        content.bodies[today] = "まだ確定していない"

        val result = manager.sync()
        assertEquals(DropboxSyncResult.Done(days = 3, revisedDays = 0, fullBackup = true, hasMore = false), result)
        assertEquals(
            listOf(dayPath(day(4)), dayPath(day(2)), dayPath(day(1)), backup("trode-backup-0001.zip")),
            storage.uploads
        )
        assertEquals("/devices/${store.deviceFolder()}/days/2026/2026-12-17.json", dayPath(day(4)))
        assertEquals(today, store.dayCursor())
        assertNull(store.config.value.lastError)
        assertEquals("日ごとの JSON を 3日分、フルバックアップを送りました", store.config.value.lastMessage)

        // 次の回: 新しく確定した日はなく、フルバックアップも間がないので送らない
        storage.uploads.clear()
        clock.advance(60 * 60 * 1000L)
        assertEquals(DropboxSyncResult.Done(0, 0, false, false), manager.sync())
        assertTrue(storage.uploads.isEmpty())

        // 「今すぐ送る」ならフルバックアップは作る
        assertEquals(DropboxSyncResult.Done(0, 0, true, false), manager.sync(forceFull = true))
    }

    @Test
    fun `送った後に直した日は送り直す（これから送る日は数えない）`() = runBlocking {
        content.first = day(3)
        listOf(3L, 2L, 1L).forEach { content.bodies[day(it)] = "v1" }
        manager.sync()
        storage.uploads.clear()

        content.bodies[day(2)] = "v2"
        content.revisions += day(2) to clock.millis() + 1
        content.revisions += today to clock.millis() + 1
        clock.advance(60 * 60 * 1000L)
        assertEquals(DropboxSyncResult.Done(0, 1, false, false), manager.sync())
        assertEquals(listOf(dayPath(day(2))), storage.uploads)
        assertEquals("v2", storage.files[dayPath(day(2))])

        // 一度送り直したら、次は送らない
        storage.uploads.clear()
        manager.sync()
        assertTrue(storage.uploads.isEmpty())
    }

    @Test
    fun `1回の上限を超える日は次に回す`() = runBlocking {
        val total = DropboxSyncManager.MAX_DAYS_PER_RUN + 5
        content.first = day(total.toLong())
        (1..total).forEach { content.bodies[day(it.toLong())] = "x" }
        store.setFullBackup(false)

        val first = manager.sync() as DropboxSyncResult.Done
        assertEquals(DropboxSyncManager.MAX_DAYS_PER_RUN, first.days)
        assertTrue(first.hasMore)
        assertEquals("日ごとの JSON を ${DropboxSyncManager.MAX_DAYS_PER_RUN}日分送りました（続きを送っています）", store.config.value.lastMessage)

        val second = manager.sync() as DropboxSyncResult.Done
        assertEquals(5, second.days)
        assertFalse(second.hasMore)
        assertEquals(total, storage.files.keys.count { it.startsWith(days) })
    }

    @Test
    fun `フルバックアップは新しいものを残す数だけ残す（ほかの名前のファイルは消さない）`() = runBlocking {
        store.setDailyJson(false)
        storage.files[backup("memo.txt")] = "手で置いたもの"
        repeat(DropboxConfig.DEFAULT_KEEP + 2) { manager.sync(forceFull = true) }

        val zips = storage.files.keys.filter { it.endsWith(".zip") }
        assertEquals(DropboxConfig.DEFAULT_KEEP, zips.size)
        assertEquals(backup("trode-backup-0009.zip"), zips.max())
        assertEquals(backup("trode-backup-0003.zip"), zips.min())
        assertTrue(backup("memo.txt") in storage.files)
        assertTrue("日ごとの JSON は送らない", storage.files.keys.none { it.startsWith(days) })
    }

    @Test
    fun `日ごとの JSON で失敗したらそこで止め（フルバックアップは送る）、次は続きから送る`() = runBlocking {
        content.first = day(3)
        listOf(3L, 2L, 1L).forEach { content.bodies[day(it)] = "x" }
        storage.failWhen = { it == dayPath(day(2)) }

        val failed = manager.sync()
        assertTrue(failed is DropboxSyncResult.Failed && failed.failure.transient)
        assertEquals("Dropbox に接続できませんでした", store.config.value.lastError)
        assertEquals(day(2), store.dayCursor())
        assertTrue("フルバックアップは送る", backup("trode-backup-0001.zip") in storage.files)

        storage.failWhen = { false }
        storage.uploads.clear()
        manager.sync()
        assertEquals(dayPath(day(2)), storage.uploads.first())
        assertNull(store.config.value.lastError)
    }

    @Test
    fun `送っている途中で接続を切ったら止め、結果も進み具合も書かない`() = runBlocking {
        content.first = day(3)
        listOf(3L, 2L, 1L).forEach { content.bodies[day(it)] = "x" }
        storage.afterUpload = { if (it == dayPath(day(3))) store.disconnect() }

        assertEquals(DropboxSyncResult.Stopped, manager.sync())
        assertEquals(1, storage.uploads.size)
        assertFalse(store.config.value.connected)
        assertNull(store.dayCursor())
        assertEquals(0L, store.config.value.lastAt)
        assertEquals(DropboxSyncResult.NotConnected, manager.sync())
    }

    @Test
    fun `つなぎ直すと日ごとの JSON は最初の日から送り直す`() = runBlocking {
        content.first = day(2)
        listOf(2L, 1L).forEach { content.bodies[day(it)] = "x" }
        manager.sync()
        assertNotNull(store.dayCursor())

        store.connect("{}", "別のアカウント", clock.millis())
        assertNull(store.dayCursor())
        assertEquals(0L, store.config.value.lastFullAt)
        storage.uploads.clear()
        assertEquals(DropboxSyncResult.Done(2, 0, true, false), manager.sync())
    }

    @Test
    fun `送っている途中で日ごとの JSON をオフにしたら、次の日から送らない`() = runBlocking {
        content.first = day(3)
        listOf(3L, 2L, 1L).forEach { content.bodies[day(it)] = "x" }
        storage.afterUpload = { if (it == dayPath(day(3))) store.setDailyJson(false) }

        val result = manager.sync() as DropboxSyncResult.Done
        assertEquals(1, result.days)
        assertEquals(listOf(dayPath(day(3)), backup("trode-backup-0001.zip")), storage.uploads)
        assertEquals("送った日の次から", day(2), store.dayCursor())
    }

    @Test
    fun `フルバックアップを作っている間にオフにしたら送らない`() = runBlocking {
        store.setDailyJson(false)
        val withHook = object : DropboxContent by content {
            override suspend fun writeBackup(target: File) {
                content.writeBackup(target)
                store.setFullBackup(false)
            }
        }
        val context = ApplicationProvider.getApplicationContext<Context>()
        val result = DropboxSyncManager(context, store, withHook, { storage }, { true }, clock).sync(forceFull = true)
        assertEquals(DropboxSyncResult.Done(0, 0, false, false), result)
        assertTrue(storage.uploads.isEmpty())
    }

    @Test
    fun `何も選んでいなければ送らない`() = runBlocking {
        store.setDailyJson(false)
        store.setFullBackup(false)
        assertFalse(store.config.value.active)
        assertEquals(DropboxSyncResult.NothingSelected, manager.sync())
        assertTrue(storage.uploads.isEmpty())
    }

    @Test
    fun `2台の端末が同じ Dropbox に送っても、互いのバックアップを上書き・削除しない`() = runBlocking {
        store.setDailyJson(false)
        repeat(DropboxConfig.DEFAULT_KEEP) { manager.sync(forceFull = true) }
        val mine = storage.files.keys.toSet()

        // 別の端末（設定は端末ごと）: 同じ Dropbox（storage）に、同じ名前のファイルを送る
        val context = ApplicationProvider.getApplicationContext<Context>()
        val otherPrefs = context.getSharedPreferences(DropboxSettingsStore.PREFS_NAME, Context.MODE_PRIVATE)
        val folder = store.deviceFolder()
        otherPrefs.edit().clear().commit()
        val other = DropboxSettingsStore(context)
        other.setFullBackup(true)
        other.setDailyJson(true)
        other.connect("{}", "テスト", clock.millis())
        assertTrue("端末ごとに別のフォルダ", other.deviceFolder() != folder)
        content.first = day(2)
        content.bodies[day(2)] = "別の端末"
        val otherContent = object : DropboxContent by content {
            override fun backupFileName(): String = "trode-backup-0001.zip"
        }
        repeat(DropboxConfig.DEFAULT_KEEP + 2) { DropboxSyncManager(context, other, otherContent, { storage }, { true }, clock).sync(forceFull = true) }

        assertTrue("前の端末のファイルはそのまま", storage.files.keys.containsAll(mine))
        assertEquals(DropboxConfig.DEFAULT_KEEP, mine.size)
        assertTrue(storage.files.keys.none { it.startsWith(DropboxSyncManager.deviceRoot(folder) + "/days/") })
        assertEquals("別の端末", storage.files[DropboxSyncManager.dayPath(other.deviceFolder(), day(2))])
    }

    @Test
    fun `端末のフォルダは切ってつなぎ直しても変えない`() {
        val folder = store.deviceFolder()
        assertTrue(folder, Regex("[A-Za-z0-9-]+-[0-9a-f]{8}").matches(folder))
        store.disconnect()
        store.connect("{}", "テスト", clock.millis())
        assertEquals(folder, store.deviceFolder())
        assertEquals(folder, store.config.value.deviceFolder)
    }

    @Test
    fun `アプリのキーのないビルドでは、接続が残っていても送らない`() = runBlocking {
        content.first = day(2)
        content.bodies[day(2)] = "x"
        available = false
        assertEquals(DropboxSyncResult.NotConnected, manager.sync(forceFull = true))
        assertTrue(storage.uploads.isEmpty())
        assertEquals(0L, store.config.value.lastAt)
    }

    @Test
    fun `直した日がたくさんあっても1回の上限までにし、送れたところから続ける`() = runBlocking {
        val total = DropboxSyncManager.MAX_DAYS_PER_RUN + 60
        content.first = day(total.toLong())
        (1..total).forEach { content.bodies[day(it.toLong())] = "v1" }
        store.setFullBackup(false)
        manager.sync()
        manager.sync()
        assertEquals(today, store.dayCursor())

        // すべての日を直した（日ごとに別の時刻）。途中の1日で失敗する
        (1..total).forEach { content.revisions += day(it.toLong()) to clock.millis() + it }
        storage.uploads.clear()
        val failAt = dayPath(day(50))
        storage.failWhen = { it == failAt }
        assertTrue(manager.sync() is DropboxSyncResult.Failed)
        // 直した時刻の順（day(1) から）に送り、失敗した日の前まで覚えている
        assertEquals(49, storage.uploads.size)
        assertEquals(clock.millis() + 49, store.revisionsCheckedAt())

        storage.failWhen = { false }
        storage.uploads.clear()
        val second = manager.sync() as DropboxSyncResult.Done
        assertEquals(DropboxSyncManager.MAX_DAYS_PER_RUN, second.revisedDays)
        assertTrue(second.hasMore)
        assertEquals(dayPath(day(50)), storage.uploads.first())

        storage.uploads.clear()
        val third = manager.sync() as DropboxSyncResult.Done
        assertEquals(total - 49 - DropboxSyncManager.MAX_DAYS_PER_RUN, third.revisedDays)
        assertFalse(third.hasMore)
        assertEquals(clock.millis() + total, store.revisionsCheckedAt())
    }

    @Test
    fun `同じ日が何度直されても1回だけ送る`() = runBlocking {
        content.first = day(2)
        listOf(2L, 1L).forEach { content.bodies[day(it)] = "v1" }
        store.setFullBackup(false)
        manager.sync()
        storage.uploads.clear()
        content.revisions += day(2) to clock.millis() + 1
        content.revisions += day(2) to clock.millis() + 5
        assertEquals(DropboxSyncResult.Done(0, 1, false, false), manager.sync())
        assertEquals(listOf(dayPath(day(2))), storage.uploads)
        assertEquals(clock.millis() + 5, store.revisionsCheckedAt())
    }

    @Test
    fun `バックアップから復元した後は、日ごとの JSON を最初の日から送り直す（1回だけ）`() = runBlocking {
        content.first = day(2)
        listOf(2L, 1L).forEach { content.bodies[day(it)] = "x" }
        manager.sync()
        assertEquals(today, store.dayCursor())

        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("backup_result", Context.MODE_PRIVATE).edit().putLong("restored_at", clock.millis() + 1).commit()
        clock.advance(60 * 60 * 1000L)
        storage.uploads.clear()
        assertEquals(DropboxSyncResult.Done(2, 0, true, false), manager.sync())

        storage.uploads.clear()
        assertEquals(DropboxSyncResult.Done(0, 0, false, false), manager.sync())
        assertTrue(storage.uploads.isEmpty())
    }

    @Test
    fun `古いバックアップを消している途中で接続を切ったら、それ以上消さない`() = runBlocking {
        store.setDailyJson(false)
        repeat(DropboxConfig.DEFAULT_KEEP) { manager.sync(forceFull = true) }
        // 消すたびに数える。1つ消したところで接続を切る
        var deleted = 0
        val counting = object : DropboxStorage by storage {
            override fun delete(path: String) {
                storage.delete(path)
                deleted++
                store.disconnect()
            }
        }
        store.setDailyJson(false)
        // 残す数を超える分（3つ）を作ってから送る
        storage.files[backup("trode-backup-0000.zip")] = "zip"
        storage.files[backup("trode-backup-0000a.zip")] = "zip"
        val context = ApplicationProvider.getApplicationContext<Context>()
        val result = DropboxSyncManager(context, store, content, { counting }, { true }, clock).sync(forceFull = true)
        assertEquals(DropboxSyncResult.Stopped, result)
        assertEquals(1, deleted)
    }

    private fun monthly(name: String) = "${DropboxSyncManager.monthlyFolder(store.deviceFolder())}/$name"

    @Test
    fun `月ごとに分けるなら monthly に送り、前に送ったまるごとの zip は消さない`() = runBlocking {
        store.setDailyJson(false)
        manager.sync(forceFull = true)
        store.setLayout(BackupLayout.MONTHLY)

        // 分け方を変えたら、間がなくても次の回に送る
        assertEquals(DropboxSyncResult.Done(0, 0, true, false), manager.sync())
        assertEquals(setOf(backup("trode-backup-0001.zip"), monthly("2026-11.zip"), monthly("2026-12.zip"), monthly("base.zip")), storage.files.keys)
        assertEquals("フルバックアップを送りました", store.config.value.lastMessage)
        // 間がなければ送らない
        manager.sync()
        assertEquals(1, content.monthlyRuns)
    }

    @Test
    fun `過去の月が多ければ分けて送り、送りきるまで続ける`() = runBlocking {
        store.setDailyJson(false)
        store.setLayout(BackupLayout.MONTHLY)
        content.months.clear()
        repeat(DropboxSyncManager.MAX_MONTHS_PER_RUN + 1) { content.months += "2026-0${it + 1}" }

        assertEquals(DropboxSyncResult.Done(0, 0, false, hasMore = true, fullPending = true), manager.sync())
        assertFalse("本体はまだ置かない", monthly("base.zip") in storage.files)
        assertEquals(DropboxSyncResult.Done(0, 0, true, false), manager.sync(forceFull = true))
        assertEquals("同じ月は送り直さない", storage.uploads.distinct(), storage.uploads)
        assertTrue(monthly("base.zip") in storage.files)
    }

    @Test
    fun `月ごとに送っている途中で接続を切る・オフにすると、次の月から送らない`() = runBlocking {
        store.setDailyJson(false)
        store.setLayout(BackupLayout.MONTHLY)
        storage.afterUpload = { store.setFullBackup(false) }
        assertEquals(DropboxSyncResult.Done(0, 0, false, false), manager.sync())
        assertEquals(listOf(monthly("2026-11.zip")), storage.uploads)

        store.setFullBackup(true)
        storage.afterUpload = { store.disconnect() }
        assertEquals(DropboxSyncResult.Stopped, manager.sync(forceFull = true))
        assertEquals(2, storage.uploads.size)
        assertEquals("つなぎ直したら最初から", MonthlyLedger(), store.monthlyLedger())
    }

    @Test
    fun `分け方を選べる前から使っていた人はまるごとのまま、初めて使う人は月ごとになる`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences(DropboxSettingsStore.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().putBoolean("full_backup", true).commit()
        assertEquals(BackupLayout.FULL, DropboxSettingsStore(context).config.value.layout)

        prefs.edit().clear().commit()
        DropboxSettingsStore(context).setFullBackup(true)
        assertEquals(BackupLayout.MONTHLY, DropboxSettingsStore(context).config.value.layout)
    }

    @Test
    fun `Dropbox のハッシュは 4MB ごとの SHA-256 をつないだものになる`() {
        val file = File.createTempFile("hash", ".bin").apply { writeBytes(ByteArray(4 * 1024 * 1024 + 1)) }
        fun sha(b: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(b)
        val expected = sha(sha(ByteArray(4 * 1024 * 1024)) + sha(ByteArray(1))).joinToString("") { "%02x".format(it) }
        assertEquals(expected, dropboxContentHash(file))
    }
}
