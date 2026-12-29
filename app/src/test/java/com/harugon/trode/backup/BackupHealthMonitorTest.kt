package com.harugon.trode.backup

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.cloud.DropboxSettingsStore
import com.harugon.trode.time.AppClock
import com.harugon.trode.time.SystemAppClock
import com.harugon.trode.ui.navigation.AppDestination
import com.harugon.trode.ui.navigation.AppLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** 自動バックアップが何日もできていないときの通知 */
@RunWith(RobolectricTestRunner::class)
class BackupHealthMonitorTest {

    private val day = 24 * 60 * 60 * 1000L
    private var now = 1_798_000_000_000L
    private val clock = object : AppClock by SystemAppClock { override fun millis() = now }

    private lateinit var context: Context
    private lateinit var folder: BackupSettingsStore
    private lateinit var dropbox: DropboxSettingsStore
    private lateinit var monitor: BackupHealthMonitor

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        folder = BackupSettingsStore(context)
        dropbox = DropboxSettingsStore(context)
        monitor = BackupHealthMonitor(context, folder, dropbox, clock)
        monitor.createNotificationChannel()
    }

    private fun shown(): Notification? =
        shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(BackupHealthMonitor.NOTIFICATION_ID)

    private fun text(notification: Notification) = notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()

    private fun clear() = context.getSystemService(NotificationManager::class.java).cancelAll()

    /** 1日1回見回りながら [days] 日進める（[backup] はその日のバックアップの結果） */
    private fun pass(days: Int, appVisible: Boolean = false, backup: () -> Unit = {}) = repeat(days) {
        now += day
        backup()
        monitor.check(appVisible)
    }

    private fun folderResult(error: String?) = folder.recordResult(folder.config.value, now, error)

    @Test
    fun `自動バックアップを使っていなければ知らせない`() {
        monitor.check(appVisible = false)
        pass(30)
        assertNull(shown())
    }

    @Test
    fun `失敗が3日続いたら知らせ、タップでバックアップの画面を開き、直ったら消す`() {
        folder.setFolder(Uri.parse("content://demo/tree/A"))
        folderResult(null)
        monitor.check(appVisible = false)
        pass(2) { folderResult("フォルダに書けません") }
        assertNull("1〜2回の失敗では知らせない", shown())
        pass(1) { folderResult("フォルダに書けません") }

        val notification = shown()
        assertNotNull(notification)
        assertEquals("バックアップが3日間できていません", notification!!.extras.getString(Notification.EXTRA_TITLE))
        assertTrue(text(notification).contains(BackupTarget.FOLDER.label))
        val opened = shadowOf(notification.contentIntent).savedIntent
        assertEquals(AppDestination.BACKUP, AppLinks.destinationOf(opened))

        clear()
        pass(6) { folderResult("フォルダに書けません") }
        assertNull("7日に1回まで", shown())
        pass(1) { folderResult("フォルダに書けません") }
        assertNotNull(shown())
        pass(1) { folderResult(null) }
        assertNull(shown())
    }

    @Test
    fun `Wi-Fi につながらず Dropbox に一度も送れていなければ7日で知らせる`() {
        dropbox.setFullBackup(true)
        dropbox.connect("{}", "テスト", now)
        dropbox.recordResult(now, null, "送った", dropbox.generation())
        assertEquals(now, dropbox.config.value.lastSuccessAt)
        monitor.check(appVisible = false)
        pass(6)
        assertNull(shown())
        pass(1)
        assertTrue(text(shown()!!).contains(BackupTarget.DROPBOX.label))
        // やめたら消す
        dropbox.disconnect()
        assertEquals(0L, dropbox.config.value.lastSuccessAt)
        monitor.check(appVisible = false)
        assertNull(shown())
    }

    @Test
    fun `失敗しても、最後に送れた時刻は残る`() {
        dropbox.setFullBackup(true)
        dropbox.connect("{}", "テスト", now)
        dropbox.recordResult(now, null, "送った", dropbox.generation())
        dropbox.recordResult(now + day, "失敗", null, dropbox.generation())
        assertEquals(now, dropbox.config.value.lastSuccessAt)
    }

    @Test
    fun `画面を見ている間は知らせず、閉じた後に知らせる`() {
        folder.setFolder(Uri.parse("content://demo/tree/A"))
        monitor.check(appVisible = false)
        pass(4, appVisible = true) { folderResult("失敗") }
        assertNull(shown())
        monitor.check(appVisible = false)
        assertNotNull(shown())
    }
}
