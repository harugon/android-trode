package com.harugon.trode.diagnostics

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.time.FakeClock
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GapReporterTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val minute = 60_000L
    private val clock = FakeClock(now = 100 * minute)

    /** 受け付けるかを決められる送信の仕組み */
    private class FakeReporter : RemoteCrashReporter {
        override val isAvailable = true
        override val serviceName = "Test"
        var diagnostics = false
        var accept: (GapReport) -> Boolean = { true }
        val reported = mutableListOf<GapReport>()
        override fun setEnabled(context: Context, enabled: Boolean) = Unit
        override fun setRecordingDiagnostics(enabled: Boolean) {
            diagnostics = enabled
        }
        override fun reportGap(report: GapReport): Boolean {
            if (!diagnostics || !accept(report)) return false
            reported += report
            return true
        }
    }

    private val reporter = FakeReporter()
    private lateinit var settings: DiagnosticsSettings
    private var gaps: List<RecordingGap> = emptyList()
    private var onFind: () -> Unit = {}

    private fun gapReporter() = GapReporter(
        settings, reporter, clock,
        findGaps = { start, end ->
            onFind()
            // RecordingGaps.find と同じく、範囲の始まりより前から続く途切れは始まりで切る
            gaps.filter { it.end > start && it.end <= end }.map { if (it.start < start) it.copy(start = start) else it }
        },
        eventsAround = { emptyList() }
    )

    @Before
    fun consent() {
        settings = DiagnosticsSettings(context, reporter, clock)
        settings.setRemoteEnabled(true)
        settings.setRecordingDiagnostics(true) // 100分に同意
    }

    @After
    fun clear() {
        context.getSharedPreferences(DiagnosticsSettings.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `連続する途切れの2件目も送る`() = runBlocking {
        val reporterUnderTest = gapReporter()
        gaps = listOf(RecordingGap(200 * minute, 300 * minute, GapReason.UNKNOWN))
        clock.now = 310 * minute
        assertEquals(1, reporterUnderTest.sendNewGaps())
        // 300分に測位が1回だけ届き、また途切れた
        gaps = gaps + RecordingGap(300 * minute, 400 * minute, GapReason.KILLED)
        clock.now = 410 * minute
        assertEquals(1, reporterUnderTest.sendNewGaps())
        assertEquals(listOf("UNKNOWN", "KILLED"), reporter.reported.map { it.reason })
        // 3回目は何も送らない（二重に送らない）
        assertEquals(0, reporterUnderTest.sendNewGaps())
    }

    @Test
    fun `同意する前に始まった途切れは送らない`() = runBlocking {
        gaps = listOf(RecordingGap(50 * minute, 150 * minute, GapReason.UNKNOWN))
        clock.now = 200 * minute
        assertEquals(0, gapReporter().sendNewGaps())
        assertTrue(reporter.reported.isEmpty())
    }

    @Test
    fun `受け付けられなかった途切れは送ったことにせず次の見回りで送る`() = runBlocking {
        gaps = listOf(
            RecordingGap(200 * minute, 300 * minute, GapReason.UNKNOWN),
            RecordingGap(400 * minute, 500 * minute, GapReason.KILLED)
        )
        clock.now = 600 * minute
        // 2件目で送信の仕組みが止まった
        reporter.accept = { it.reason != "KILLED" }
        assertEquals(1, gapReporter().sendNewGaps())
        assertEquals(300 * minute, settings.gapConsent()!!.sentUntil)

        reporter.accept = { true }
        assertEquals(1, gapReporter().sendNewGaps())
        assertEquals(listOf("UNKNOWN", "KILLED"), reporter.reported.map { it.reason })
        assertEquals(500 * minute, settings.gapConsent()!!.sentUntil)
    }

    @Test
    fun `読み出しの途中で同意を解除して再同意したら古い同意では送らない`() = runBlocking {
        gaps = listOf(RecordingGap(200 * minute, 300 * minute, GapReason.UNKNOWN))
        clock.now = 400 * minute
        // 途切れを読んでいる間に、ユーザーがオフにして、またオンにした
        onFind = {
            onFind = {}
            settings.setRecordingDiagnostics(false)
            settings.setRecordingDiagnostics(true) // 400分に再同意
        }
        assertEquals(0, gapReporter().sendNewGaps())
        assertTrue(reporter.reported.isEmpty())
        // 再同意の時刻は古い見回りで巻き戻らず、再同意より前の途切れは次の見回りでも送らない
        assertEquals(400 * minute, settings.gapConsent()!!.sentUntil)
        clock.now = 420 * minute
        assertEquals(0, gapReporter().sendNewGaps())
        assertTrue(reporter.reported.isEmpty())
    }

    @Test
    fun `同意を解除したら送らない`() = runBlocking {
        gaps = listOf(RecordingGap(200 * minute, 300 * minute, GapReason.UNKNOWN))
        clock.now = 400 * minute
        settings.setRecordingDiagnostics(false)
        assertEquals(0, gapReporter().sendNewGaps())
        assertTrue(reporter.reported.isEmpty())
    }
}
