package com.harugon.trode.diagnostics

import android.app.ApplicationExitInfo
import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.data.local.RecordingEventEntity
import com.harugon.trode.i18n.txt

/**
 * 記録に関わる出来事の種類（recording_events.type）
 */
enum class RecordingEventType {
    /** ユーザーが記録を始めた */
    RECORDING_STARTED,

    /** ユーザーが記録を止めた */
    RECORDING_STOPPED,

    /** 端末が起動した（時刻は起動した時刻） */
    DEVICE_BOOT,

    /** アプリのプロセスが終わった（detail は「理由の番号|説明」。ApplicationExitInfo） */
    PROCESS_EXIT,

    /** 記録を止める端末の設定を見つけた（detail は HealthIssue の名前） */
    SETTING_ISSUE,

    /** 止まっていた記録を死活監視が再開した */
    SERVICE_RECOVERED,

    /** 電池まわりの状態（アプリの制限の段階・省電力モード・省電力時の位置情報）が変わった（detail は PowerState.encode） */
    POWER_STATE,

    // ── 記録制御のログ（出発直後の経路の欠けを後から調べるため。detail は人が読む説明） ──

    /** 行動認識の登録の成否 */
    AR_REGISTERED,

    /** 記録を始めてから最初の行動認識を受け取り、保存した（受信の経路が動いている確認） */
    AR_FIRST_RESULT,

    /** 行動認識の配信を受けたが、結果を取り出せなかった */
    AR_NO_RESULT,

    /** モーションセンサーの反応（プローブを始めたか、無視した理由と残り時間） */
    MOTION_TRIGGER,

    /** プローブ（一時的な高頻度・高精度の測位）を始めた（きっかけ） */
    PROBE_STARTED,

    /** プローブを終えた（結果・取得点数・精度・次のプローブまでの抑制） */
    PROBE_ENDED,

    /** 行動認識を待たずに、位置の連続した動きから移動モードへ切り替えた */
    GPS_PROMOTION,

    /** 行動認識が届かないまま位置も動いていないので、静止に切り替えた */
    GPS_SETTLED,

    /** 位置の取得の依頼（間隔・優先度）を実際に変えた */
    LOCATION_REQUEST,

    /** 車の移動を1秒ごとに測るか（Android Auto につながっている間だけ。給電の種類・端末の熱） */
    FAST_FIXES,

    /** 歩数センサーの登録・解除（使えないときは理由） */
    STEP_SENSOR,

    /** 端末がスリープ（Doze）に入った・出た（detail は "1" = 入った / "0" = 出た。頻繁に切り替わるので記録制御のログに入れる） */
    DEVICE_IDLE;

    companion object {
        /** 記録制御のログ（数が多いので、記録の出来事とは分けて表示し、短い期間だけ残す） */
        val TRACE: Set<RecordingEventType> = setOf(
            AR_REGISTERED, AR_FIRST_RESULT, AR_NO_RESULT, MOTION_TRIGGER,
            PROBE_STARTED, PROBE_ENDED, GPS_PROMOTION, GPS_SETTLED, LOCATION_REQUEST, FAST_FIXES, STEP_SENSOR, DEVICE_IDLE
        )

        val TRACE_NAMES: List<String> = TRACE.map { it.name }
    }
}

/**
 * 記録が途切れた理由
 *
 * @property isProblem 直した方がよい途切れか（記録を止めていたときは false）
 */
enum class GapReason(@param:StringRes private val labelRes: Int, val isProblem: Boolean) {
    STOPPED(R.string.recording_was_turned_off, false),
    DEVICE_OFF(R.string.the_device_was_off_or_restarted, true),
    CRASH(R.string.the_app_crashed, true),
    KILLED(R.string.the_system_closed_the_app, true),
    UPDATED(R.string.the_app_was_updated, false),
    SETTING(R.string.a_setting_was_stopping_the_recording, true),
    UNKNOWN(R.string.no_location_was_received, true);

    val label: String get() = txt(labelRes)
}

/**
 * 記録の途切れ
 *
 * @property detail 理由の補足（終了の理由、設定の名前など）
 * @property ongoing 今も途切れている
 */
data class RecordingGap(
    val start: Long,
    val end: Long,
    val reason: GapReason,
    val detail: String? = null,
    val ongoing: Boolean = false
) {
    val durationMs: Long get() = end - start
}

/**
 * アプリが終了した理由（ApplicationExitInfo）の説明
 */
object ExitReasons {

    fun reasonOf(code: Int): GapReason = when (code) {
        ApplicationExitInfo.REASON_CRASH,
        ApplicationExitInfo.REASON_CRASH_NATIVE,
        ApplicationExitInfo.REASON_ANR,
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> GapReason.CRASH
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> GapReason.SETTING
        ApplicationExitInfo.REASON_PACKAGE_UPDATED,
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> GapReason.UPDATED
        else -> GapReason.KILLED
    }

    fun label(code: Int): String = when (code) {
        ApplicationExitInfo.REASON_CRASH -> txt(R.string.closed_because_of_an_app_error)
        ApplicationExitInfo.REASON_CRASH_NATIVE -> txt(R.string.closed_because_of_an_app_error_native)
        ApplicationExitInfo.REASON_ANR -> txt(R.string.closed_because_the_app_stopped)
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> txt(R.string.failed_to_start)
        ApplicationExitInfo.REASON_LOW_MEMORY -> txt(R.string.closed_by_the_system_because_memory_was)
        ApplicationExitInfo.REASON_SIGNALED -> txt(R.string.closed_by_the_system_or_a_power_saving)
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> txt(R.string.closed_by_the_system_for_using_too_much)
        ApplicationExitInfo.REASON_FREEZER -> txt(R.string.frozen_and_closed_by_the_system)
        ApplicationExitInfo.REASON_USER_REQUESTED -> txt(R.string.force_stopped)
        ApplicationExitInfo.REASON_USER_STOPPED -> txt(R.string.stopped_by_the_user)
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> txt(R.string.closed_because_a_permission_changed)
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> txt(R.string.app_update)
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> txt(R.string.app_state_changed_disabled_etc)
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> txt(R.string.closed_because_a_related_app_closed)
        ApplicationExitInfo.REASON_EXIT_SELF -> txt(R.string.closed_by_the_app_itself_restart_etc)
        else -> txt(R.string.closed_for_another_reason)
    }

    /** recording_events.detail（「理由の番号|説明」）から理由の番号を読む */
    fun codeOf(detail: String?): Int? = detail?.substringBefore('|')?.toIntOrNull()
}

/**
 * 1日の記録の途切れを見つけ、理由を添える
 *
 * 記録中は静止していても1分ごとに測位する（TrackingConfig.INTERVAL_STILL）ので、
 * 測位点（却下した点も含む）が [MIN_GAP_MS] 以上届いていない時間を「途切れ」とする。
 * 理由は、その時間の前後の出来事（記録の停止・端末の起動・アプリの終了・設定の問題）から推定する。
 * どれもなければ、その間の電池まわりの状態（省電力モードで位置情報を止めていた・システムがアプリを制限していた）を
 * 設定の問題とみなし、端末がスリープ（Doze）していたことが分かればそれを添える。
 *
 * android.* に依存しない（定数を除く）ため、JVMユニットテストで検証できる。
 */
object RecordingGaps {

    /** これ以上測位が届かなければ途切れとみなす */
    const val MIN_GAP_MS = 30 * 60 * 1000L

    /** 途切れの始まりより少し前の出来事も、途切れの理由とみなす（終了の記録が少し早いことがある） */
    private const val LEAD_MS = 10 * 60 * 1000L

    /**
     * @param fixTimes 測位の時刻（昇順。日の範囲より前の最後の点を含めると、0時をまたぐ途切れも見つかる）
     * @param events 範囲内（と少し前）の出来事。電池まわりの状態・スリープは、範囲より前の最後のものも含めると、
     *   途切れの始まりの状態が分かる
     * @param enabledAtStart 範囲の始まりで記録が有効だったか（分からなければ null = 有効とみなす）
     * @param recordingEnabledNow いま記録が有効か（今も続いている途切れを出すか）
     */
    fun find(
        fixTimes: List<Long>,
        events: List<RecordingEventEntity>,
        rangeStart: Long,
        rangeEnd: Long,
        now: Long,
        enabledAtStart: Boolean?,
        recordingEnabledNow: Boolean
    ): List<RecordingGap> {
        val end = minOf(rangeEnd, now)
        if (end <= rangeStart) return emptyList()
        val holes = mutableListOf<Pair<Long, Long>>()
        var previous: Long? = null
        for (t in fixTimes) {
            if (t > end) break
            val p = previous
            if (p != null && t - p >= MIN_GAP_MS && t > rangeStart) holes += maxOf(p, rangeStart) to t
            previous = t
        }
        // 最後の点から今（範囲の終わり）まで
        val last = previous
        val ongoingHole = last != null && end - last >= MIN_GAP_MS && end == now
        if (last != null && end - last >= MIN_GAP_MS && last < end) holes += maxOf(last, rangeStart) to end

        val stateEvents = events.filter {
            it.type == RecordingEventType.RECORDING_STARTED.name || it.type == RecordingEventType.RECORDING_STOPPED.name
        }.sortedBy { it.time }

        return holes.filter { (a, b) -> b - a >= MIN_GAP_MS }.mapNotNull { (a, b) ->
            val isOngoing = ongoingHole && b == end
            if (isOngoing && !recordingEnabledNow) {
                return@mapNotNull RecordingGap(a, b, GapReason.STOPPED, ongoing = true)
            }
            if (stoppedMostOf(a, b, stateEvents, enabledAtStart)) {
                return@mapNotNull RecordingGap(a, b, GapReason.STOPPED, ongoing = isOngoing)
            }
            val around = events.filter { it.time in (a - LEAD_MS)..b }
            val boot = around.firstOrNull { it.type == RecordingEventType.DEVICE_BOOT.name }
            val exit = around.filter { it.type == RecordingEventType.PROCESS_EXIT.name }
                .minByOrNull { if (ExitReasons.reasonOf(ExitReasons.codeOf(it.detail) ?: -1) == GapReason.CRASH) 0 else 1 }
            val setting = around.firstOrNull { it.type == RecordingEventType.SETTING_ISSUE.name }
            when {
                boot != null -> RecordingGap(a, b, GapReason.DEVICE_OFF, ongoing = isOngoing)
                exit != null -> {
                    val code = ExitReasons.codeOf(exit.detail) ?: -1
                    RecordingGap(a, b, ExitReasons.reasonOf(code), ExitReasons.label(code), ongoing = isOngoing)
                }
                setting != null -> RecordingGap(a, b, GapReason.SETTING, setting.detail, ongoing = isOngoing)
                else -> {
                    val power = powerProblem(a, b, events)
                    if (power != null) {
                        RecordingGap(a, b, GapReason.SETTING, power, ongoing = isOngoing)
                    } else {
                        RecordingGap(a, b, GapReason.UNKNOWN, if (wasIdle(a, b, events)) IDLE_DETAIL else null, ongoing = isOngoing)
                    }
                }
            }
        }
    }

    /** 端末がスリープしていた途切れに添える説明 */
    val IDLE_DETAIL: String get() = txt(R.string.the_device_was_asleep_doze)

    /**
     * [a]〜[b] の間の電池まわりの状態のうち、記録を止めたり遅らせたりしうるもの（最初に見つかったもの）
     *
     * 途切れの始まりの状態（それより前の最後の出来事）と、途切れの間に変わった状態を見る。
     */
    private fun powerProblem(a: Long, b: Long, events: List<RecordingEventEntity>): String? =
        statesDuring(a, b, events, RecordingEventType.POWER_STATE)
            .firstNotNullOfOrNull { PowerState.decode(it.detail)?.problems?.firstOrNull() }

    /** [a]〜[b] の間に端末がスリープしていたか */
    private fun wasIdle(a: Long, b: Long, events: List<RecordingEventEntity>): Boolean =
        statesDuring(a, b, events, RecordingEventType.DEVICE_IDLE).any { PowerLabels.isIdle(it.detail) }

    private fun statesDuring(a: Long, b: Long, events: List<RecordingEventEntity>, type: RecordingEventType): List<RecordingEventEntity> {
        val ofType = events.filter { it.type == type.name }.sortedBy { it.time }
        return listOfNotNull(ofType.lastOrNull { it.time <= a }) + ofType.filter { it.time in (a + 1) until b }
    }

    /** [a]〜[b] の半分以上、記録を止めていたか */
    private fun stoppedMostOf(a: Long, b: Long, stateEvents: List<RecordingEventEntity>, enabledAtStart: Boolean?): Boolean {
        var enabled = stateEvents.lastOrNull { it.time <= a }?.let { it.type == RecordingEventType.RECORDING_STARTED.name }
            ?: enabledAtStart ?: true
        var cursor = a
        var stoppedMs = 0L
        for (e in stateEvents.filter { it.time in (a + 1)..b }) {
            if (!enabled) stoppedMs += e.time - cursor
            enabled = e.type == RecordingEventType.RECORDING_STARTED.name
            cursor = e.time
        }
        if (!enabled) stoppedMs += b - cursor
        return stoppedMs * 2 >= b - a
    }
}
