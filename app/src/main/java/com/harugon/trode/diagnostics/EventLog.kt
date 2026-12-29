package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.RecordingEventEntity

/**
 * 記録の出来事・記録制御のログを、画面で読みやすくまとめたもの
 *
 * @property start / end 出来事の時刻（まとめたときは最初と最後）
 * @property title 何が起きたか（短い言葉）
 * @property detail 補足（なければ null）
 * @property count まとめた件数
 */
data class EventLine(
    val id: Long,
    val start: Long,
    val end: Long,
    val title: String,
    val detail: String?,
    val filter: TraceFilter,
    val count: Int = 1
)

/** 記録制御のログの絞り込み */
enum class TraceFilter(val label: String) {
    ALL("すべて"),
    LOCATION("測位の間隔"),
    MOTION("動きの検知"),
    ACTIVITY("行動認識"),
    OTHER("その他")
}

/** 出来事の言葉と、並べ方（純粋ロジック） */
object EventLog {

    /** [events]（新しい順）を1行ずつにする。無視した動きの検知は数が多いので、続いた分を1行にまとめる */
    fun lines(events: List<RecordingEventEntity>, filter: TraceFilter = TraceFilter.ALL): List<EventLine> {
        val result = mutableListOf<EventLine>()
        for (event in events) {
            val line = lineOf(event)
            if (filter != TraceFilter.ALL && line.filter != filter) continue
            val last = result.lastOrNull()
            if (last != null && line.title == IGNORED_MOTION && last.title == IGNORED_MOTION) {
                result[result.lastIndex] = last.copy(start = event.time, count = last.count + 1, detail = null)
            } else {
                result += line
            }
        }
        return result
    }

    private const val IGNORED_MOTION = "動きの検知（無視）"

    private fun lineOf(event: RecordingEventEntity): EventLine {
        val detail = event.detail?.takeIf { it.isNotBlank() }
        val type = runCatching { RecordingEventType.valueOf(event.type) }.getOrNull()
        val (title, note) = when (type) {
            RecordingEventType.RECORDING_STARTED -> "記録を始めました" to null
            RecordingEventType.RECORDING_STOPPED -> "記録を止めました" to null
            RecordingEventType.DEVICE_BOOT -> "端末が起動しました" to null
            RecordingEventType.PROCESS_EXIT -> "アプリが終了しました" to listOfNotNull(
                ExitReasons.codeOf(event.detail)?.let(ExitReasons::label) ?: "理由不明",
                event.detail?.substringAfter('|', "")?.takeIf { it.isNotBlank() }
            ).joinToString("・")
            RecordingEventType.SETTING_ISSUE -> "記録を止める設定があります" to detail
            RecordingEventType.SERVICE_RECOVERED -> "止まっていた記録を再開しました" to null
            RecordingEventType.POWER_STATE -> "電池まわりの状態が変わりました" to (PowerState.decode(event.detail)?.describe() ?: detail)
            RecordingEventType.DEVICE_IDLE ->
                (if (PowerLabels.isIdle(event.detail)) "端末がスリープに入りました" else "端末がスリープから戻りました") to null
            RecordingEventType.AR_REGISTERED -> "行動認識の登録" to detail
            RecordingEventType.AR_FIRST_RESULT -> "行動認識を受信" to detail
            RecordingEventType.AR_NO_RESULT -> "行動認識の受信に失敗" to detail
            RecordingEventType.MOTION_TRIGGER -> (if (detail != null && "無視" in detail) IGNORED_MOTION else "動きの検知") to detail
            RecordingEventType.PROBE_STARTED -> "高頻度の測位を開始" to detail
            RecordingEventType.PROBE_ENDED -> "高頻度の測位を終了" to detail
            RecordingEventType.GPS_PROMOTION -> "位置から移動に切り替え" to detail
            RecordingEventType.GPS_SETTLED -> "位置から静止に切り替え" to detail
            RecordingEventType.LOCATION_REQUEST -> "測位の間隔を変更" to detail
            RecordingEventType.FAST_FIXES -> "車の移動の1秒ごとの測位" to detail
            RecordingEventType.STEP_SENSOR -> "歩数センサー" to detail
            null -> event.type to detail
        }
        return EventLine(event.eventId, event.time, event.time, title, note, filterOf(type))
    }

    private fun filterOf(type: RecordingEventType?): TraceFilter = when (type) {
        RecordingEventType.LOCATION_REQUEST, RecordingEventType.FAST_FIXES, RecordingEventType.GPS_PROMOTION, RecordingEventType.GPS_SETTLED -> TraceFilter.LOCATION
        RecordingEventType.MOTION_TRIGGER, RecordingEventType.PROBE_STARTED, RecordingEventType.PROBE_ENDED -> TraceFilter.MOTION
        RecordingEventType.AR_REGISTERED, RecordingEventType.AR_FIRST_RESULT, RecordingEventType.AR_NO_RESULT -> TraceFilter.ACTIVITY
        else -> TraceFilter.OTHER
    }
}
