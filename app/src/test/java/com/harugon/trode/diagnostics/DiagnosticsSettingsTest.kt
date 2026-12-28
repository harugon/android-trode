package com.harugon.trode.diagnostics

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.time.FakeClock
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DiagnosticsSettingsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val clock = FakeClock(now = 1_000_000L)

    private class RecordingReporter : RemoteCrashReporter {
        override val isAvailable = true
        override val serviceName = "Test"
        var enabled = false
        var diagnostics = false
        override fun setEnabled(context: Context, enabled: Boolean) {
            this.enabled = enabled
        }
        override fun setRecordingDiagnostics(enabled: Boolean) {
            diagnostics = enabled
        }
    }

    @After
    fun clear() {
        context.getSharedPreferences(DiagnosticsSettings.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `初期値はどちらも送らない`() {
        val settings = DiagnosticsSettings(context, RecordingReporter(), clock)
        assertFalse(settings.remoteEnabled.value)
        assertFalse(settings.recordingDiagnostics.value)
    }

    @Test
    fun `クラッシュの送信がオフなら記録の途切れの診断はオンにできない`() {
        val reporter = RecordingReporter()
        val settings = DiagnosticsSettings(context, reporter, clock)
        settings.setRecordingDiagnostics(true)
        assertFalse(settings.recordingDiagnostics.value)
        assertFalse(reporter.diagnostics)
    }

    @Test
    fun `オンにした時刻より後の途切れから送る`() {
        val reporter = RecordingReporter()
        val settings = DiagnosticsSettings(context, reporter, clock)
        settings.setRemoteEnabled(true)
        settings.setRecordingDiagnostics(true)
        assertTrue(settings.recordingDiagnostics.value)
        assertTrue(reporter.diagnostics)
        assertEquals(1_000_000L, settings.gapConsent()!!.consentedAt)
        assertEquals(1_000_000L, settings.gapConsent()!!.sentUntil)
    }

    @Test
    fun `同意を解除して再同意すると古い同意では送らない`() {
        val settings = DiagnosticsSettings(context, RecordingReporter(), clock)
        settings.setRemoteEnabled(true)
        settings.setRecordingDiagnostics(true)
        val old = settings.gapConsent()!!
        settings.setRecordingDiagnostics(false)
        clock.advance(60_000L)
        settings.setRecordingDiagnostics(true)
        assertEquals(null, settings.whileConsented(old) { "送った" })
        assertFalse(settings.markGapsSent(old, 5_000_000L))
        // 再同意の時刻は巻き戻らない
        assertEquals(1_060_000L, settings.gapConsent()!!.consentedAt)
        assertEquals(1_060_000L, settings.gapConsent()!!.sentUntil)
        assertEquals("送った", settings.whileConsented(settings.gapConsent()!!) { "送った" })
    }

    @Test
    fun `送った位置は巻き戻さない`() {
        val settings = DiagnosticsSettings(context, RecordingReporter(), clock)
        settings.setRemoteEnabled(true)
        settings.setRecordingDiagnostics(true)
        val consent = settings.gapConsent()!!
        assertTrue(settings.markGapsSent(consent, 3_000_000L))
        assertTrue(settings.markGapsSent(consent, 2_000_000L))
        assertEquals(3_000_000L, settings.gapConsent()!!.sentUntil)
    }

    @Test
    fun `前の送り先への同意は引き継がず消す`() {
        val prefs = context.getSharedPreferences(DiagnosticsSettings.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean("remote_crash_reports", true)
            .putBoolean("remote_recording_diagnostics", true)
            .putLong("remote_gaps_sent_until", 777L)
            .commit()
        val settings = DiagnosticsSettings(context, RecordingReporter(), clock)
        assertFalse(settings.remoteEnabled.value)
        assertFalse(settings.recordingDiagnostics.value)
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun `クラッシュの送信をオフにすると記録の途切れの診断もオフになる`() {
        val reporter = RecordingReporter()
        val settings = DiagnosticsSettings(context, reporter, clock)
        settings.setRemoteEnabled(true)
        settings.setRecordingDiagnostics(true)
        settings.setRemoteEnabled(false)
        assertFalse(settings.recordingDiagnostics.value)
        assertFalse(reporter.diagnostics)
        assertFalse(reporter.enabled)
        // もう一度クラッシュの送信をオンにしても、途切れの診断は自動でオンにならない
        settings.setRemoteEnabled(true)
        assertFalse(DiagnosticsSettings(context, RecordingReporter(), clock).recordingDiagnostics.value)
    }

    @Test
    fun `起動時に設定を送信の仕組みへ伝える`() {
        DiagnosticsSettings(context, RecordingReporter(), clock).apply {
            setRemoteEnabled(true)
            setRecordingDiagnostics(true)
        }
        val reporter = RecordingReporter()
        DiagnosticsSettings(context, reporter, clock).applyOnStart()
        assertTrue(reporter.enabled)
        assertTrue(reporter.diagnostics)
    }
}
