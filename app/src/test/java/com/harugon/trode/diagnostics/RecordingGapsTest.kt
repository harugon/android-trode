package com.harugon.trode.diagnostics

import android.app.ApplicationExitInfo
import android.app.usage.UsageStatsManager
import android.os.PowerManager
import com.harugon.trode.data.local.BatterySampleEntity
import com.harugon.trode.data.local.RecordingEventEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class RecordingGapsTest {

    private val minute = 60_000L
    private val dayEnd = 24 * 60 * minute - 1

    /** [from]〜[to] 分に1分ごとの測位 */
    private fun fixes(vararg ranges: LongRange) = ranges.flatMap { r -> r.map { it * minute } }

    private fun event(atMin: Long, type: RecordingEventType, detail: String? = null) =
        RecordingEventEntity(time = atMin * minute, type = type.name, detail = detail)

    private fun find(fixTimes: List<Long>, events: List<RecordingEventEntity> = emptyList(), now: Long = dayEnd + 1, enabledNow: Boolean = true) =
        RecordingGaps.find(fixTimes, events, 0, dayEnd, now, enabledAtStart = true, recordingEnabledNow = enabledNow)

    @Test
    fun `30分未満の間隔は途切れにしない`() {
        assertTrue(find(fixes(0L..600L, 620L..1439L)).isEmpty())
    }

    @Test
    fun `理由の分からない途切れ`() {
        val gaps = find(fixes(0L..600L, 700L..1439L))
        assertEquals(1, gaps.size)
        assertEquals(600 * minute, gaps[0].start)
        assertEquals(700 * minute, gaps[0].end)
        assertEquals(GapReason.UNKNOWN, gaps[0].reason)
    }

    @Test
    fun `途切れの間に端末が起動していれば、電源が切れていた`() {
        val gaps = find(fixes(0L..600L, 700L..1439L), listOf(event(690, RecordingEventType.DEVICE_BOOT)))
        assertEquals(GapReason.DEVICE_OFF, gaps.single().reason)
    }

    @Test
    fun `途切れの直前にアプリが終了していれば、その理由を添える`() {
        val gaps = find(
            fixes(0L..600L, 700L..1439L),
            listOf(event(595, RecordingEventType.PROCESS_EXIT, "${ApplicationExitInfo.REASON_LOW_MEMORY}|"))
        )
        assertEquals(GapReason.KILLED, gaps.single().reason)
        assertEquals(ExitReasons.label(ApplicationExitInfo.REASON_LOW_MEMORY), gaps.single().detail)
    }

    @Test
    fun `異常終了はほかの終了より優先する`() {
        val gaps = find(
            fixes(0L..600L, 700L..1439L),
            listOf(
                event(601, RecordingEventType.PROCESS_EXIT, "${ApplicationExitInfo.REASON_LOW_MEMORY}|"),
                event(602, RecordingEventType.PROCESS_EXIT, "${ApplicationExitInfo.REASON_CRASH}|")
            )
        )
        assertEquals(GapReason.CRASH, gaps.single().reason)
    }

    @Test
    fun `記録を止めていた時間は、直さなくてよい途切れにする`() {
        val gaps = find(
            fixes(0L..600L, 700L..1439L),
            listOf(event(600, RecordingEventType.RECORDING_STOPPED), event(699, RecordingEventType.RECORDING_STARTED))
        )
        assertEquals(GapReason.STOPPED, gaps.single().reason)
        assertFalse(gaps.single().reason.isProblem)
    }

    @Test
    fun `今も届いていなければ、今まで続く途切れにする`() {
        val now = 800 * minute
        val gaps = find(fixes(0L..600L), now = now)
        assertTrue(gaps.single().ongoing)
        assertEquals(now, gaps.single().end)
    }

    @Test
    fun `前日から続く途切れは0時から数える`() {
        val gaps = RecordingGaps.find(
            listOf(-100 * minute) + fixes(120L..1439L), emptyList(), 0, dayEnd, dayEnd + 1, true, true
        )
        assertEquals(0L, gaps.single().start)
    }

    @Test
    fun `電池は充電していない間の減りを日ごとに求める`() {
        val zone = ZoneId.of("UTC")
        // 0時から15分ごとに4時間、毎回1%ずつ減る → 1時間に4%
        val samples = (0..16).map { i ->
            BatterySampleEntity(time = i * 15 * minute, level = 100 - i, charging = false, recording = true)
        } + BatterySampleEntity(time = 17 * 15 * minute, level = 90, charging = true, recording = true)
        val daily = BatteryStats.daily(samples, zone).single()
        assertEquals(4.0, daily.drainPerHour, 0.01)
        assertEquals(96.0, daily.drainPerDay, 0.1)
        assertEquals(1.0, daily.recordingShare, 0.01)
    }

    @Test
    fun `クラッシュの記録から座標・URL・トークンを消す`() {
        val text = "Failed at 35.681236,139.767125 url=https://example.com/hook?x=1 token pk.eyJ1IjoiYWJjZGVmZ2hpams access_token=abc"
        val scrubbed = CrashScrubber.scrub(text)
        assertFalse(scrubbed.contains("35.681236"))
        assertFalse(scrubbed.contains("example.com"))
        assertFalse(scrubbed.contains("pk.eyJ1"))
        assertFalse(scrubbed.contains("access_token=abc"))
    }

    // ── 電池まわりの状態・スリープ ──

    private val normal = PowerState(UsageStatsManager.STANDBY_BUCKET_ACTIVE, false, PowerManager.LOCATION_MODE_NO_CHANGE)
    private val gpsOff = PowerState(UsageStatsManager.STANDBY_BUCKET_ACTIVE, true, PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF)

    private fun power(atMin: Long, state: PowerState) = event(atMin, RecordingEventType.POWER_STATE, state.encode())
    private fun idle(atMin: Long, idle: Boolean) = event(atMin, RecordingEventType.DEVICE_IDLE, PowerLabels.idleDetail(idle))

    @Test
    fun `途切れの前から省電力モードでGPSを止めていれば、設定の問題とする`() {
        val gaps = find(fixes(0L..600L, 700L..1439L), listOf(power(100, gpsOff)))
        assertEquals(GapReason.SETTING, gaps.single().reason)
        assertEquals("省電力モードで、画面が消えている間はGPSを止める", gaps.single().detail)
    }

    @Test
    fun `途切れの間に省電力モードになっても、設定の問題とする`() {
        val gaps = find(fixes(0L..600L, 700L..1439L), listOf(power(100, normal), power(650, gpsOff)))
        assertEquals(GapReason.SETTING, gaps.single().reason)
    }

    @Test
    fun `途切れの前に省電力モードを抜けていれば、理由にしない`() {
        val gaps = find(fixes(0L..600L, 700L..1439L), listOf(power(100, gpsOff), power(300, normal)))
        assertEquals(GapReason.UNKNOWN, gaps.single().reason)
    }

    @Test
    fun `アプリの終了が分かっていれば、電池まわりの状態より優先する`() {
        val gaps = find(
            fixes(0L..600L, 700L..1439L),
            listOf(power(100, gpsOff), event(605, RecordingEventType.PROCESS_EXIT, "${ApplicationExitInfo.REASON_LOW_MEMORY}|"))
        )
        assertEquals(GapReason.KILLED, gaps.single().reason)
    }

    @Test
    fun `理由の分からない途切れで端末がスリープしていれば、それを添える`() {
        val gaps = find(fixes(0L..600L, 700L..1439L), listOf(idle(590, false), idle(610, true), idle(690, false)))
        assertEquals(GapReason.UNKNOWN, gaps.single().reason)
        assertEquals(RecordingGaps.IDLE_DETAIL, gaps.single().detail)
    }

    @Test
    fun `スリープしていなければ何も添えない`() {
        val gaps = find(fixes(0L..600L, 700L..1439L), listOf(idle(500, true), idle(550, false)))
        assertEquals(GapReason.UNKNOWN, gaps.single().reason)
        assertEquals(null, gaps.single().detail)
    }

}
