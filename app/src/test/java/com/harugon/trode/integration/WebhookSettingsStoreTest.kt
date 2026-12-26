package com.harugon.trode.integration

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class WebhookSettingsStoreTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(WebhookSettingsStore.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `更新前から送っている利用者は、最初の送信より前に直した日も送り直しの対象になる`() {
        // 更新前から送っている（送信の進み具合はあるが、変わった日を確かめた時刻はまだない）
        val store = WebhookSettingsStore(context)
        store.advanceCursor(LocalDate.of(2026, 10, 1))

        // 更新後、最初の送信より前に過去の日を直した → revisedAt はこの時刻より後なので拾われる
        assertEquals(0L, store.revisionsCheckedAt())
        assertEquals("読んだだけでは進めない", 0L, store.revisionsCheckedAt())

        store.setRevisionsCheckedAt(1_000L)
        assertEquals(1_000L, WebhookSettingsStore(context).revisionsCheckedAt())
    }

    @Test
    fun `送信先URLを空にしたら送信も止める`() {
        val store = WebhookSettingsStore(context)
        store.setUrl("https://example.com/webhook")
        store.setEnabled(true)
        assertTrue(store.config.value.isReady)

        store.setUrl("  ")
        assertFalse(store.config.value.enabled)
        assertFalse(WebhookSettingsStore(context).config.value.enabled)
    }

    @Test
    fun 送信履歴は既知の種類だけ直近10件を保持し宛先を変更すると消える() {
        val store = WebhookSettingsStore(context)
        val url = "https://example.com/old"
        store.setUrl(url)
        repeat(12) {
            store.recordDelivery(url, WebhookDelivery(it.toLong(), WebhookPayload.EVENT_DAY, it % 2 == 0))
        }
        store.recordDelivery(url, WebhookDelivery(13, "untrusted", true))
        val entries = WebhookSettingsStore(context).history.value
        assertEquals((11L downTo 2L).toList(), entries.map { it.at })
        assertFalse(entries.first().success)
        assertTrue(entries.last().success)
        store.recordStatus(WebhookStatus(14, true, "sent"), url)
        store.setUrl("https://example.com/new")
        store.recordDelivery(url, WebhookDelivery(15, WebhookPayload.EVENT_PING, true))
        store.recordStatus(WebhookStatus(16, false, "old"), url)
        assertTrue(store.history.value.isEmpty())
        assertEquals(null, store.status.value)
        val restored = WebhookSettingsStore(context)
        assertTrue(restored.history.value.isEmpty())
        assertEquals(null, restored.status.value)
    }
}
