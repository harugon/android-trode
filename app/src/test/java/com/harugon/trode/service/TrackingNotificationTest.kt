package com.harugon.trode.service

import android.app.Notification
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.ui.navigation.AppDestination
import com.harugon.trode.ui.navigation.AppLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * 記録中の常駐通知の内容と、通知から開く画面
 */
@RunWith(RobolectricTestRunner::class)
class TrackingNotificationTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val minute = 60_000L
    private val now = 1_800_000_000_000L

    private fun snapshot(status: RecordingStatus, lastFixAt: Long = now - minute, silentFor: Long = minute) =
        RecordingSnapshot(status, lastFixAt, silentFor)

    // --- 内容（更新しすぎない・断定しない・場所を出さない） ---

    @Test
    fun `記録中は時刻を出さず、位置が届くたびに内容が変わらない`() {
        val a = TrackingNotificationTexts.of(snapshot(RecordingStatus.RECORDING, lastFixAt = now - minute))
        val b = TrackingNotificationTexts.of(snapshot(RecordingStatus.RECORDING, lastFixAt = now))
        assertEquals(a, b)
        assertEquals(0L, a.lastFixAt)
        assertEquals("Trode 記録中", a.title)
    }

    @Test
    fun `位置が遅れている・古いときは最終測位の時刻を出し、届かない間は内容が変わらない`() {
        val fix = now - 15 * minute
        val delayed = TrackingNotificationTexts.of(snapshot(RecordingStatus.LOCATION_DELAYED, fix, 15 * minute))
        assertEquals(fix, delayed.lastFixAt)
        assertEquals(RecordingStatus.LOCATION_DELAYED.label, delayed.title)
        // 時間がたっても（経過時間は OS が出す）内容は同じ
        assertEquals(delayed, TrackingNotificationTexts.of(snapshot(RecordingStatus.LOCATION_DELAYED, fix, 25 * minute)))

        val stale = TrackingNotificationTexts.of(snapshot(RecordingStatus.LOCATION_STALE, fix, 40 * minute))
        assertNotEquals(delayed, stale)
        assertEquals(fix, stale.lastFixAt)
    }

    @Test
    fun `状態ごとに見出しを変え、記録中以外は状態の文言をそのまま使う`() {
        RecordingStatus.entries.filter { it != RecordingStatus.RECORDING }.forEach {
            assertEquals(it.label, TrackingNotificationTexts.of(snapshot(it)).title)
        }
        val titles = RecordingStatus.entries.map { TrackingNotificationTexts.of(snapshot(it)).title }
        assertEquals(titles.size, titles.toSet().size)
    }

    @Test
    fun `一度も位置が届いていなければ時刻を出さない`() {
        val content = TrackingNotificationTexts.of(snapshot(RecordingStatus.LOCATION_STALE, lastFixAt = 0L, silentFor = 40 * minute))
        assertEquals(0L, content.lastFixAt)
    }

    // --- 通知（OS の標準の通知・ボタン・ロック画面） ---

    @Test
    fun `タイムラインと記録の設定を開くボタンを付け、それぞれ別の画面を開く`() {
        val notification = TrackingNotification.build(context, TrackingNotificationTexts.of(snapshot(RecordingStatus.RECORDING)))

        assertEquals(listOf("タイムライン", "記録の設定"), notification.actions.map { it.title.toString() })
        val destinations = notification.actions.map { AppLinks.destinationOf(shadowOf(it.actionIntent).savedIntent) }
        assertEquals(listOf(AppDestination.TIMELINE, AppDestination.RECORDING_SETTINGS), destinations)
        // 本文のタップは、問題がなければタイムライン
        assertEquals(AppDestination.TIMELINE, AppLinks.destinationOf(shadowOf(notification.contentIntent).savedIntent))
        // ボタンと本文で PendingIntent が上書きし合わない
        val requestCodes = (notification.actions.map { it.actionIntent } + notification.contentIntent).map { shadowOf(it).requestCode }
        assertEquals(3, requestCodes.toSet().size)
    }

    @Test
    fun `問題があるときは、本文のタップで記録の設定を開く`() {
        val notification = TrackingNotification.build(context, TrackingNotificationTexts.of(snapshot(RecordingStatus.LOCATION_STALE)))
        assertEquals(AppDestination.RECORDING_SETTINGS, AppLinks.destinationOf(shadowOf(notification.contentIntent).savedIntent))
    }

    @Test
    fun `常駐のまま、音を鳴らし直さず、ロック画面では状態だけを出す`() {
        val content = TrackingNotificationTexts.of(snapshot(RecordingStatus.LOCATION_DELAYED, now - 15 * minute))
        val notification = TrackingNotification.build(context, content)

        assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertTrue(notification.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertEquals(TrackingNotification.CHANNEL_ID, notification.channelId)
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, notification.visibility)
        assertEquals(content.title, notification.publicVersion.extras.getString(Notification.EXTRA_TITLE))
        assertNull(notification.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertEquals(now - 15 * minute, notification.`when`)
    }
}
