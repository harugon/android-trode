package com.harugon.trode.diagnostics

import android.app.usage.UsageStatsManager
import com.harugon.trode.data.local.RecordingEventEntity

/**
 * 外部へ送る診断の中身（RemoteCrashReporter に渡す形）
 *
 * どれも位置・場所・タイムラインを含まない。文字列はアプリが決めた説明か、CrashScrubber を通したものだけ。
 */

/**
 * 記録の出来事 1件（エラー・途切れに「直前に何があったか」として添える）
 *
 * @property category 出来事の種類（RecordingEventType の名前）
 */
data class DiagnosticEvent(val time: Long, val category: String, val message: String?)

/**
 * 外部へ送る記録の途切れ 1件
 *
 * @property reason 途切れの理由（GapReason の名前）
 * @property detail 理由の補足（終了の理由・設定の問題など、アプリが決めた説明）
 * @property durationMinutes 途切れの長さ（分）
 * @property durationBucket 長さの区分（集計しやすいよう、30-60m / 1-3h / 3-12h / 12h+）
 * @property tags 途切れの始まりの電池まわりの状態（[RemoteDiagnostics.powerTags]）
 * @property events 途切れの前後の記録の出来事
 */
data class GapReport(
    val reason: String,
    val detail: String?,
    val durationMinutes: Long,
    val durationBucket: String,
    val tags: Map<String, String>,
    val events: List<DiagnosticEvent>
)

object RemoteDiagnostics {

    /** 途切れに添える出来事を、始まりのどれだけ前から読むか */
    const val EVENTS_BEFORE_GAP_MS = 2 * 60 * 60 * 1000L

    /** 途切れに添える出来事の数の上限（新しい方から） */
    private const val MAX_EVENTS = 40

    /** 外部へ送ってよい出来事の種類（記録制御のログは説明文が長く量も多いので、スリープだけにする） */
    private val SENDABLE = setOf(
        RecordingEventType.RECORDING_STARTED,
        RecordingEventType.RECORDING_STOPPED,
        RecordingEventType.DEVICE_BOOT,
        RecordingEventType.PROCESS_EXIT,
        RecordingEventType.SETTING_ISSUE,
        RecordingEventType.SERVICE_RECOVERED,
        RecordingEventType.POWER_STATE,
        RecordingEventType.DEVICE_IDLE
    ).map { it.name }.toSet()

    /** 電池まわりの状態のタグのキー */
    val POWER_TAG_KEYS = listOf("power.bucket", "power.saver", "power.location_mode", "power.doze")

    private val UNKNOWN_POWER_TAGS = POWER_TAG_KEYS.associateWith { "unknown" }

    /** 長さの区分 */
    fun durationBucket(ms: Long): String {
        val minutes = ms / 60_000
        return when {
            minutes < 60 -> "30-60m"
            minutes < 180 -> "1-3h"
            minutes < 720 -> "3-12h"
            else -> "12h+"
        }
    }

    /**
     * 記録の出来事を外へ送る形にする（送らない種類は null）
     *
     * アプリの終了は、システムの説明文（任意の文字列）ではなく理由の番号とアプリの説明だけにする。
     */
    fun event(entity: RecordingEventEntity): DiagnosticEvent? {
        if (entity.type !in SENDABLE) return null
        val message = when (entity.type) {
            RecordingEventType.PROCESS_EXIT.name -> ExitReasons.codeOf(entity.detail)?.let { "$it ${ExitReasons.label(it)}" }
            else -> entity.detail?.let(CrashScrubber::scrub)?.take(200)
        }
        return DiagnosticEvent(entity.time, entity.type, message)
    }

    /**
     * 途切れを外へ送る形にする
     *
     * @param events 途切れの始まりの [EVENTS_BEFORE_GAP_MS] 前から終わりまでの出来事。
     *   電池まわりの状態・スリープは変わったときにしか残さないので、それより前の最後のものも含めると、
     *   途切れの始まりの状態をタグに付けられる（添える出来事には入れない）
     */
    fun gapReport(gap: RecordingGap, events: List<RecordingEventEntity>): GapReport = GapReport(
        reason = gap.reason.name,
        detail = gap.detail?.let(CrashScrubber::scrub)?.take(200),
        durationMinutes = gap.durationMs / 60_000,
        durationBucket = durationBucket(gap.durationMs),
        // 始まりの状態が分からないタグは unknown にする（送るときの今の状態で補わない）
        tags = UNKNOWN_POWER_TAGS + powerTags(
            state = lastAtOrBefore(events, RecordingEventType.POWER_STATE, gap.start)?.let { PowerState.decode(it.detail) },
            idle = lastAtOrBefore(events, RecordingEventType.DEVICE_IDLE, gap.start)?.let { PowerLabels.isIdle(it.detail) }
        ),
        events = events
            .filter { it.time in (gap.start - EVENTS_BEFORE_GAP_MS)..gap.end }
            .sortedBy { it.time }
            .mapNotNull(::event)
            .takeLast(MAX_EVENTS)
    )

    private fun lastAtOrBefore(events: List<RecordingEventEntity>, type: RecordingEventType, time: Long) =
        events.filter { it.type == type.name && it.time <= time }.maxByOrNull { it.time }

    /**
     * 外へ送る途切れを選ぶ（終わった順）
     *
     * - 直した方がよい理由で、もう終わっている
     * - 同意した時刻（[consentedAt]）以降に始まった（同意する前から続いていた途切れは送らない）
     * - 送った位置（[sentUntil]）より後に終わった（前回送った途切れのすぐ後に始まった途切れも送る）
     * - 読んだ範囲の始まり（[queryStart]）で切れていない（範囲より前から続いていた途切れは、始まりが分からない）
     */
    fun gapsToSend(gaps: List<RecordingGap>, queryStart: Long, consentedAt: Long, sentUntil: Long): List<RecordingGap> =
        gaps.filter {
            it.reason.isProblem && !it.ongoing && it.start >= consentedAt && it.end > sentUntil && it.start > queryStart
        }.sortedBy { it.end }

    /** エラー・途切れに添える端末の状態（タグ）。値は集計しやすい短い英字 */
    fun powerTags(state: PowerState?, idle: Boolean?): Map<String, String> = buildMap {
        if (state != null) {
            put("power.bucket", bucketTag(state.standbyBucket))
            put("power.saver", if (state.powerSave) "on" else "off")
            put("power.location_mode", state.locationPowerSaveMode.toString())
        }
        if (idle != null) put("power.doze", if (idle) "on" else "off")
    }

    private fun bucketTag(bucket: Int?): String = when (bucket) {
        null -> "unknown"
        5 -> "exempted"
        UsageStatsManager.STANDBY_BUCKET_ACTIVE -> "active"
        UsageStatsManager.STANDBY_BUCKET_WORKING_SET -> "working_set"
        UsageStatsManager.STANDBY_BUCKET_FREQUENT -> "frequent"
        UsageStatsManager.STANDBY_BUCKET_RARE -> "rare"
        UsageStatsManager.STANDBY_BUCKET_RESTRICTED -> "restricted"
        else -> bucket.toString()
    }
}
