package com.harugon.trode.diagnostics

import android.app.ApplicationExitInfo
import android.app.usage.UsageStatsManager
import android.os.PowerManager
import com.harugon.trode.data.local.RecordingEventEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteDiagnosticsTest {

    private val minute = 60_000L

    private fun event(atMin: Long, type: RecordingEventType, detail: String? = null) =
        RecordingEventEntity(time = atMin * minute, type = type.name, detail = detail)

    @Test
    fun `長さの区分`() {
        assertEquals("30-60m", RemoteDiagnostics.durationBucket(45 * minute))
        assertEquals("1-3h", RemoteDiagnostics.durationBucket(60 * minute))
        assertEquals("3-12h", RemoteDiagnostics.durationBucket(5 * 60 * minute))
        assertEquals("12h+", RemoteDiagnostics.durationBucket(20 * 60 * minute))
    }

    @Test
    fun `アプリの終了はシステムの説明文を送らず理由の番号と説明だけにする`() {
        val exit = event(10, RecordingEventType.PROCESS_EXIT, "${ApplicationExitInfo.REASON_SIGNALED}|stop com.example user 0 at 35.12345,139.12345")
        val sent = RemoteDiagnostics.event(exit)!!
        assertEquals("PROCESS_EXIT", sent.category)
        assertEquals("${ApplicationExitInfo.REASON_SIGNALED} ${ExitReasons.label(ApplicationExitInfo.REASON_SIGNALED)}", sent.message)
        assertFalse(sent.message!!.contains("35.12345"))
    }

    @Test
    fun `記録制御のログはスリープ以外送らない`() {
        assertNull(RemoteDiagnostics.event(event(1, RecordingEventType.PROBE_STARTED, "動きを検知")))
        assertNull(RemoteDiagnostics.event(event(1, RecordingEventType.LOCATION_REQUEST, "5秒・高精度")))
        assertEquals("1", RemoteDiagnostics.event(event(1, RecordingEventType.DEVICE_IDLE, "1"))!!.message)
    }

    @Test
    fun `出来事の文面の座標は消す`() {
        val sent = RemoteDiagnostics.event(event(1, RecordingEventType.SETTING_ISSUE, "位置 35.681236,139.767125 で検知"))!!
        assertFalse(sent.message!!, sent.message!!.contains("35.681236"))
    }

    @Test
    fun `途切れには前後の出来事と始まりの電池まわりの状態を添える`() {
        val restricted = PowerState(UsageStatsManager.STANDBY_BUCKET_RARE, powerSave = true, PowerManager.LOCATION_MODE_ALL_DISABLED_WHEN_SCREEN_OFF)
        val gap = RecordingGap(start = 600 * minute, end = 700 * minute, reason = GapReason.KILLED, detail = "システム（または省電力機能）が終了")
        val events = listOf(
            // 途切れより十分前の状態（タグには使うが、出来事としては添えない）
            event(100, RecordingEventType.POWER_STATE, restricted.encode()),
            event(200, RecordingEventType.DEVICE_IDLE, "1"),
            event(590, RecordingEventType.RECORDING_STARTED),
            event(650, RecordingEventType.PROCESS_EXIT, "${ApplicationExitInfo.REASON_SIGNALED}|"),
            event(800, RecordingEventType.SERVICE_RECOVERED)
        )
        val report = RemoteDiagnostics.gapReport(gap, events)
        assertEquals("KILLED", report.reason)
        assertEquals(100L, report.durationMinutes)
        assertEquals("1-3h", report.durationBucket)
        assertEquals(listOf("RECORDING_STARTED", "PROCESS_EXIT"), report.events.map { it.category })
        assertEquals("rare", report.tags["power.bucket"])
        assertEquals("on", report.tags["power.saver"])
        assertEquals("on", report.tags["power.doze"])
    }

    @Test
    fun `送る途切れは直した方がよい理由で終わっていて前回より後のものだけ`() {
        val gaps = listOf(
            RecordingGap(100 * minute, 200 * minute, GapReason.UNKNOWN), // 前回送った
            RecordingGap(300 * minute, 400 * minute, GapReason.STOPPED), // 記録を止めていた
            RecordingGap(500 * minute, 600 * minute, GapReason.UPDATED), // 更新
            RecordingGap(700 * minute, 800 * minute, GapReason.KILLED), // 送る
            RecordingGap(900 * minute, 1000 * minute, GapReason.UNKNOWN, ongoing = true) // 続いている
        )
        val sent = RemoteDiagnostics.gapsToSend(gaps, queryStart = 49 * minute, consentedAt = 50 * minute, sentUntil = 200 * minute)
        assertEquals(listOf(GapReason.KILLED), sent.map { it.reason })
    }

    @Test
    fun `前回送った途切れのすぐ後に始まった途切れも送る`() {
        // 測位が1回だけ届いて、また途切れた
        val gaps = listOf(
            RecordingGap(100 * minute, 200 * minute, GapReason.UNKNOWN),
            RecordingGap(200 * minute, 300 * minute, GapReason.KILLED)
        )
        val sent = RemoteDiagnostics.gapsToSend(gaps, queryStart = 49 * minute, consentedAt = 50 * minute, sentUntil = 200 * minute)
        assertEquals(listOf(GapReason.KILLED), sent.map { it.reason })
    }

    @Test
    fun `同意した時刻より前に始まった途切れは送らない`() {
        val before = RecordingGap(40 * minute, 120 * minute, GapReason.UNKNOWN)
        val atConsent = RecordingGap(50 * minute, 130 * minute, GapReason.KILLED)
        val sent = RemoteDiagnostics.gapsToSend(listOf(before, atConsent), queryStart = 30 * minute, consentedAt = 50 * minute, sentUntil = 50 * minute)
        assertEquals(listOf(GapReason.KILLED), sent.map { it.reason })
    }

    @Test
    fun `範囲の始まりで切れた途切れは送らない`() {
        val clipped = RecordingGap(50 * minute, 200 * minute, GapReason.UNKNOWN)
        assertTrue(RemoteDiagnostics.gapsToSend(listOf(clipped), queryStart = 50 * minute, consentedAt = 0, sentUntil = 0).isEmpty())
    }

    @Test
    fun `送る途切れは終わった順`() {
        val gaps = listOf(
            RecordingGap(500 * minute, 600 * minute, GapReason.KILLED),
            RecordingGap(100 * minute, 200 * minute, GapReason.UNKNOWN)
        )
        val sent = RemoteDiagnostics.gapsToSend(gaps, queryStart = 0, consentedAt = 1, sentUntil = 1)
        assertEquals(listOf(200 * minute, 600 * minute), sent.map { it.end })
    }

    @Test
    fun `始まりの電池まわりの状態が分からない途切れは unknown にする`() {
        val gap = RecordingGap(start = 600 * minute, end = 700 * minute, reason = GapReason.UNKNOWN)
        val report = RemoteDiagnostics.gapReport(gap, listOf(event(650, RecordingEventType.DEVICE_IDLE, "0")))
        // 途切れの途中で出たスリープの解除は、始まりの状態ではない
        RemoteDiagnostics.POWER_TAG_KEYS.forEach { assertEquals(it, "unknown", report.tags[it]) }
    }

    @Test
    fun `電池まわりの状態のタグ`() {
        val tags = RemoteDiagnostics.powerTags(PowerState(5, powerSave = false, PowerManager.LOCATION_MODE_NO_CHANGE), idle = false)
        assertEquals(mapOf("power.bucket" to "exempted", "power.saver" to "off", "power.location_mode" to "0", "power.doze" to "off"), tags)
        assertEquals(mapOf("power.doze" to "on"), RemoteDiagnostics.powerTags(null, idle = true))
    }
}
