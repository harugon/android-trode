package com.harugon.trode.diagnostics

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.data.local.RecordingEventEntity
import com.harugon.trode.i18n.txt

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
enum class TraceFilter(@param:StringRes private val labelRes: Int) {
    ALL(R.string.all),
    LOCATION(R.string.location_interval),
    MOTION(R.string.motion_detection),
    ACTIVITY(R.string.activity_recognition),
    OTHER(R.string.other);

    val label: String get() = txt(labelRes)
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

    private val IGNORED_MOTION: String get() = txt(R.string.motion_detection_ignored)

    private fun lineOf(event: RecordingEventEntity): EventLine {
        val detail = event.detail?.takeIf { it.isNotBlank() }
        val type = runCatching { RecordingEventType.valueOf(event.type) }.getOrNull()
        val (title, note) = when (type) {
            RecordingEventType.RECORDING_STARTED -> txt(R.string.recording_started) to null
            RecordingEventType.RECORDING_STOPPED -> txt(R.string.recording_stopped) to null
            RecordingEventType.DEVICE_BOOT -> txt(R.string.device_started) to null
            RecordingEventType.PROCESS_EXIT -> txt(R.string.the_app_was_closed) to listOfNotNull(
                ExitReasons.codeOf(event.detail)?.let(ExitReasons::label) ?: txt(R.string.unknown_reason),
                event.detail?.substringAfter('|', "")?.takeIf { it.isNotBlank() }
            ).joinToString(txt(R.string.dot_separator))
            RecordingEventType.SETTING_ISSUE -> txt(R.string.a_setting_is_stopping_the_recording) to detail
            RecordingEventType.SERVICE_RECOVERED -> txt(R.string.resumed_a_recording_that_had_stopped) to null
            RecordingEventType.POWER_STATE -> txt(R.string.battery_related_state_changed) to (PowerState.decode(event.detail)?.describe() ?: detail)
            RecordingEventType.DEVICE_IDLE ->
                (if (PowerLabels.isIdle(event.detail)) txt(R.string.the_device_went_to_sleep) else txt(R.string.the_device_woke_up_from_sleep)) to null
            RecordingEventType.AR_REGISTERED -> txt(R.string.activity_recognition_registered) to detail
            RecordingEventType.AR_FIRST_RESULT -> txt(R.string.activity_recognition_received) to detail
            RecordingEventType.AR_NO_RESULT -> txt(R.string.failed_to_receive_activity_recognition) to detail
            RecordingEventType.MOTION_TRIGGER -> (if (detail != null && "無視" in detail) IGNORED_MOTION else txt(R.string.motion_detection)) to detail
            RecordingEventType.PROBE_STARTED -> txt(R.string.frequent_location_started) to detail
            RecordingEventType.PROBE_ENDED -> txt(R.string.frequent_location_ended) to detail
            RecordingEventType.GPS_PROMOTION -> txt(R.string.switched_to_moving_based_on_location) to detail
            RecordingEventType.GPS_SETTLED -> txt(R.string.switched_to_still_based_on_location) to detail
            RecordingEventType.LOCATION_REQUEST -> txt(R.string.location_interval_changed) to detail
            RecordingEventType.FAST_FIXES -> txt(R.string.one_second_location_while_driving) to detail
            RecordingEventType.STEP_SENSOR -> txt(R.string.step_sensor) to detail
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
