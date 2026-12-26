package com.harugon.trode.diagnostics

import android.content.Context
import android.util.Log
import com.harugon.trode.BuildConfig
import io.sentry.Breadcrumb
import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.SentryLevel
import io.sentry.SentryOptions
import io.sentry.android.core.SentryAndroid
import io.sentry.protocol.Message
import io.sentry.protocol.SentryId
import java.util.concurrent.ConcurrentHashMap

/**
 * 外部へのクラッシュ送信の実装を作る（このソースは trode.sentry=true のビルドだけに入る）
 */
object RemoteCrashReporters {
    fun create(): RemoteCrashReporter = SentryCrashReporter(BuildConfig.SENTRY_DSN)
}

/**
 * Sentry へのクラッシュ送信
 *
 * - 送るのはクラッシュ（例外）・応答なし（ANR）と、そのときの電池まわりの状態（タグ）
 * - 記録の途切れの診断に同意したときだけ、記録の途切れと、その前後の記録の出来事（パンくず）も送る
 * - 画面の操作の記録・画面のスクショ・利用状況・個人を特定する情報・位置は送らない
 *   （Sentry が自動で集めるパンくずはすべて止め、アプリの記録の出来事だけを通す）
 * - 例外のメッセージから座標・URL・トークンを消してから送る（CrashScrubber）
 * - 自動の初期化は AndroidManifest で止めてあり、ユーザーが同意したときだけここで始める
 */
private class SentryCrashReporter(private val dsn: String) : RemoteCrashReporter {

    private companion object {
        /** アプリの記録の出来事のパンくずの category の頭 */
        const val EVENT_CATEGORY = "recording."
        const val MAX_EVENTS = 50

        /** 途切れの報告に付けるタグ（エラーと見分ける） */
        const val GAP_REASON_TAG = "gap.reason"
    }

    /** エラーに添えるタグ（Sentry を始める前に決まった値も、送るときに付ける） */
    private val tags = ConcurrentHashMap<String, String>()

    @Volatile
    private var recordingDiagnostics = false

    override fun setRecordingDiagnostics(enabled: Boolean) {
        recordingDiagnostics = enabled
        if (!enabled && Sentry.isEnabled()) Sentry.configureScope { it.clearBreadcrumbs() }
    }

    override fun setTags(tags: Map<String, String>) {
        this.tags.putAll(tags)
    }

    override fun addEvent(event: DiagnosticEvent) {
        if (!recordingDiagnostics || !Sentry.isEnabled()) return
        Sentry.addBreadcrumb(breadcrumb(event))
    }

    override fun reportGap(report: GapReport): Boolean {
        if (!recordingDiagnostics || !Sentry.isEnabled()) return false
        val event = SentryEvent().apply {
            level = SentryLevel.WARNING
            message = Message().apply { message = "記録の途切れ: ${report.reason}" }
            // 同じ理由・補足の途切れを1つの課題にまとめる
            fingerprints = listOf("recording-gap", report.reason, report.detail.orEmpty())
            setTag(GAP_REASON_TAG, report.reason)
            setTag("gap.duration", report.durationBucket)
            report.detail?.let { setTag("gap.detail", it) }
            setExtra("gap.duration_minutes", report.durationMinutes)
            report.tags.forEach { (key, value) -> setTag(key, value) }
        }
        // この途切れの前後の出来事だけを添える（今のプロセスで溜まったパンくずは別の時間のもの）
        val id = try {
            Sentry.captureEvent(event) { scope ->
                scope.clearBreadcrumbs()
                report.events.forEach { scope.addBreadcrumb(breadcrumb(it)) }
            }
        } catch (e: Exception) {
            Log.w("SentryCrashReporter", "記録の途切れを送れませんでした: ${e.message}")
            return false
        }
        // 受け付けなかった（送信をやめた・beforeSend で落とした）ときは空の ID が返る
        return id != SentryId.EMPTY_ID
    }

    private fun breadcrumb(event: DiagnosticEvent) = Breadcrumb(event.time).apply {
        category = EVENT_CATEGORY + event.category
        message = event.message
        level = SentryLevel.INFO
    }

    override val isAvailable: Boolean get() = dsn.isNotBlank()

    override val serviceName: String = "Sentry"

    override fun setEnabled(context: Context, enabled: Boolean) {
        if (!isAvailable) return
        if (!enabled) {
            if (Sentry.isEnabled()) Sentry.close()
            return
        }
        if (Sentry.isEnabled()) return
        try {
            SentryAndroid.init(context) { options ->
                options.isEnableNdk = true
                options.dsn = dsn
                options.release = "trode@${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}"
                options.isSendDefaultPii = false
                options.isAttachScreenshot = false
                options.isAttachViewHierarchy = false
                // パンくずはアプリの記録の出来事だけ（記録の途切れの診断がオンのとき。beforeBreadcrumb で絞る）
                options.maxBreadcrumbs = MAX_EVENTS
                // 応答なし（ANR）も送る。前回までに起きたものは、次に起動したときに終了の理由から読んで送る
                options.isAnrEnabled = true
                options.isAttachAnrThreadDump = true
                options.isEnableAutoSessionTracking = false
                options.isEnableActivityLifecycleBreadcrumbs = false
                options.isEnableAppLifecycleBreadcrumbs = false
                options.isEnableSystemEventBreadcrumbs = false
                options.isEnableAppComponentBreadcrumbs = false
                options.isEnableUserInteractionBreadcrumbs = false
                options.isEnableNetworkEventBreadcrumbs = false
                options.beforeBreadcrumb = SentryOptions.BeforeBreadcrumbCallback { crumb, _ ->
                    if (recordingDiagnostics && crumb.category?.startsWith(EVENT_CATEGORY) == true) crumb else null
                }
                options.beforeSend = SentryOptions.BeforeSendCallback { event, _ ->
                    event.message?.let { m ->
                        m.formatted = m.formatted?.let(CrashScrubber::scrub)
                        m.message = m.message?.let(CrashScrubber::scrub)
                    }
                    event.exceptions?.forEach { e -> e.value = e.value?.let(CrashScrubber::scrub) }
                    event.breadcrumbs = if (recordingDiagnostics) {
                        event.breadcrumbs?.filter { it.category?.startsWith(EVENT_CATEGORY) == true }
                    } else {
                        null
                    }
                    // 今の状態のタグはエラーにだけ付ける。途切れの報告は途切れの始まりの状態（分からなければ unknown）のまま
                    if (event.getTag(GAP_REASON_TAG) == null) tags.forEach { (key, value) -> event.setTag(key, value) }
                    event.user = null
                    event.serverName = null
                    event
                }
            }
        } catch (e: Exception) {
            Log.w("SentryCrashReporter", "Sentry を始められませんでした: ${e.message}")
        }
    }
}
