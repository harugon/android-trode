package com.harugon.trode.ui.navigation

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

/**
 * 通知・ウィジェットからアプリの画面を開く Intent
 */
@RunWith(RobolectricTestRunner::class)
class AppLinksTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `開く画面を Intent に入れて取り出せる`() {
        AppDestination.entries.forEach {
            assertEquals(it, AppLinks.destinationOf(AppLinks.intent(context, it)))
        }
    }

    @Test
    fun `頼まれていない・知らない値なら何も開かない`() {
        assertNull(AppLinks.destinationOf(null))
        assertNull(AppLinks.destinationOf(Intent(context, MainActivity::class.java)))
        assertNull(AppLinks.destinationOf(Intent().putExtra(AppLinks.EXTRA_DESTINATION, "unknown")))
    }

    @Test
    fun `開いている画面を作り直さず、画面ごとに別の PendingIntent になる`() {
        val timeline = AppLinks.intent(context, AppDestination.TIMELINE)
        val settings = AppLinks.intent(context, AppDestination.RECORDING_SETTINGS)

        assertTrue(timeline.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
        assertEquals(MainActivity::class.java.name, timeline.component?.className)
        // PendingIntent は extra を区別しないので、action で区別する
        assertNotEquals(timeline.action, settings.action)
    }

    @Test
    fun `保存した値が変わらないよう、固定の文字列を使う`() {
        assertEquals("timeline", AppDestination.TIMELINE.key)
        assertEquals("recording_settings", AppDestination.RECORDING_SETTINGS.key)
        assertEquals("backup", AppDestination.BACKUP.key)
    }

    @Test
    fun `タイムラインを開くときは、前に見ていた日ではなく今日を出す`() {
        val today = LocalDate.of(2026, 10, 31)
        assertEquals(today, AppDestination.TIMELINE.dateToShow(today))
        // 記録の設定を開くときは、タイムラインの日付を変えない
        assertNull(AppDestination.RECORDING_SETTINGS.dateToShow(today))
    }
}
