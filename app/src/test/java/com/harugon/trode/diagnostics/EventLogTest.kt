package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.RecordingEventEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 記録制御のログを、画面で読める形にまとめる */
class EventLogTest {

    private fun event(id: Long, type: RecordingEventType, detail: String? = null) =
        RecordingEventEntity(eventId = id, time = id * 1_000, type = type.name, detail = detail)

    /** 新しい順 */
    private val events = listOf(
        event(6, RecordingEventType.LOCATION_REQUEST, "60秒・バランス"),
        event(5, RecordingEventType.MOTION_TRIGGER, "モーションセンサー: 無視（歩行で5秒ごとに測位中）"),
        event(4, RecordingEventType.MOTION_TRIGGER, "モーションセンサー: 無視（歩行で5秒ごとに測位中）"),
        event(3, RecordingEventType.MOTION_TRIGGER, "モーションセンサー: 無視（静止を確認した直後・残り90秒）"),
        event(2, RecordingEventType.MOTION_TRIGGER, "モーションセンサー: プローブを開始"),
        event(1, RecordingEventType.AR_REGISTERED, "成功")
    )

    @Test
    fun `続けて無視した動きの検知は1行にまとめる`() {
        val lines = EventLog.lines(events)
        assertEquals(listOf("測位の間隔を変更", "動きの検知（無視）", "動きの検知", "行動認識の登録"), lines.map { it.title })
        assertEquals(3, lines[1].count)
        assertEquals("まとめた範囲", 3_000L to 5_000L, lines[1].start to lines[1].end)
        assertEquals("60秒・バランス", lines[0].detail)
    }

    @Test
    fun `種類で絞り込む`() {
        assertEquals(listOf(6L), EventLog.lines(events, TraceFilter.LOCATION).map { it.id })
        assertEquals(listOf(1L), EventLog.lines(events, TraceFilter.ACTIVITY).map { it.id })
        assertEquals(emptyList<EventLine>(), EventLog.lines(events, TraceFilter.OTHER))
    }

    @Test
    fun `知らない種類は、そのまま出す`() {
        val line = EventLog.lines(listOf(RecordingEventEntity(eventId = 1, time = 1, type = "FUTURE", detail = " "))).single()
        assertEquals("FUTURE", line.title)
        assertNull(line.detail)
    }
}
