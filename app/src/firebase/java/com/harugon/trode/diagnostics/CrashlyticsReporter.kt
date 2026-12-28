package com.harugon.trode.diagnostics

import android.content.Context
import android.util.Log
import com.google.firebase.crashlytics.CustomKeysAndValues
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.harugon.trode.analytics.FirebaseStarter
import java.time.Instant

/**
 * Firebase Crashlytics へのクラッシュ送信
 *
 * - 送るのはクラッシュ（例外）・応答なし（ANR）・ネイティブのクラッシュの要約と、そのときの電池まわりの状態（キー）
 * - 記録の途切れの診断に同意したときだけ、記録の途切れ（致命的でないエラー）と、その前後の記録の出来事（キー）も送る
 * - 例外の文面から座標・URL・トークンを消してから渡す（[FirebaseStarter]・[ScrubbedThrowable]）
 * - ネイティブ用のライブラリ（firebase-crashlytics-ndk）は入れない。落ちたときのメモリの一部を送ることがあり、
 *   座標が混ざらないと言えないため。代わりに、次の起動で読む終了の記録（[NativeTombstone]）の要約だけを送る
 * - 致命的でないエラー（途切れ・ネイティブのクラッシュ）は、Crashlytics の決まりで次にアプリを起動したときに送られる
 */
internal class CrashlyticsReporter(
    private val firebase: FirebaseStarter,
    override val isAvailable: Boolean
) : RemoteCrashReporter {

    private companion object {
        const val TAG = "CrashlyticsReporter"
    }

    override val serviceName: String = "Firebase Crashlytics"

    /** エラーに添えるタグ（送信を始める前に決まった値も、始めたときに渡す） */
    private val tags = mutableMapOf<String, String>()
    private val events = EventKeys()
    private var enabled = false
    private var recordingDiagnostics = false

    @Synchronized
    override fun setEnabled(context: Context, enabled: Boolean) {
        if (!isAvailable) return
        guarded {
            if (enabled) {
                // 利用状況にも同意していれば、そちらが先に始めている（MainApplication の順番）
                if (!firebase.start(usageAllowed = false)) return
                val crashlytics = FirebaseCrashlytics.getInstance()
                tags.forEach { (key, value) -> crashlytics.setCustomKey(key, value) }
                crashlytics.setCrashlyticsCollectionEnabled(true)
                this.enabled = true
            } else {
                this.enabled = false
                if (!firebase.isStarted) return
                FirebaseCrashlytics.getInstance().run {
                    setCrashlyticsCollectionEnabled(false)
                    deleteUnsentReports()
                }
            }
        }
    }

    @Synchronized
    override fun setRecordingDiagnostics(enabled: Boolean) {
        recordingDiagnostics = enabled
        // もう添えないよう、渡してある出来事を消す
        if (!enabled) setKeys(events.clear())
    }

    @Synchronized
    override fun setTags(tags: Map<String, String>) {
        this.tags.putAll(tags)
        setKeys(tags)
    }

    @Synchronized
    override fun addEvent(event: DiagnosticEvent) {
        if (enabled && recordingDiagnostics) setKeys(mapOf(events.add(event)))
    }

    @Synchronized
    override fun reportGap(report: GapReport): Boolean {
        if (!enabled || !recordingDiagnostics) return false
        // 今の状態は添えない。途切れの始まりの状態で置き換え、分からないものは unknown にする
        val keys = tags.keys.associateWith { "unknown" } + EventKeys.forGap(report) + report.tags
        return record(RecordingGapException(report), keys)
    }

    @Synchronized
    override fun reportNativeCrash(summary: String) {
        // 形の分からない記録から拾った文字列には何が入っているか分からないので、読み解けた要約だけを送る
        if (enabled && summary.startsWith(NativeTombstone.PARSED_PREFIX)) {
            record(NativeCrashException(summary), (tags.keys + EventKeys.RECENT).associateWith { "unknown" })
        }
    }

    private fun record(exception: Exception, keys: Map<String, String>): Boolean = guarded {
        val builder = CustomKeysAndValues.Builder()
        keys.forEach { (key, value) -> builder.putString(key, value) }
        FirebaseCrashlytics.getInstance().recordException(exception, builder.build())
    }

    private fun setKeys(keys: Map<String, String>) {
        if (!enabled) return
        guarded {
            val crashlytics = FirebaseCrashlytics.getInstance()
            keys.forEach { (key, value) -> crashlytics.setCustomKey(key, value) }
        }
    }

    private inline fun guarded(block: () -> Unit): Boolean = try {
        block()
        true
    } catch (e: Exception) {
        Log.w(TAG, "Crashlytics に渡せませんでした: ${e.javaClass.simpleName}")
        false
    }
}

/**
 * 記録の出来事を入れるキー
 *
 * Crashlytics のログは後から消せない（同意をやめた後のクラッシュにも付く）ので、書き換えられるキーに入れる。
 * キーは1件のエラーに64個までなので、数を決めて古いものから上書きする。
 */
internal class EventKeys {
    private var next = 0

    fun add(event: DiagnosticEvent): Pair<String, String> = RECENT[next].also { next = (next + 1) % RECENT.size } to format(event)

    fun clear(): Map<String, String> {
        next = 0
        return RECENT.associateWith { "" }
    }

    companion object {
        /** クラッシュに添える、直前の出来事の数 */
        private const val RECENT_COUNT = 20

        private fun key(index: Int) = "event.%02d".format(java.util.Locale.ROOT, index)
        val RECENT: List<String> = List(RECENT_COUNT, ::key)

        private fun format(event: DiagnosticEvent) =
            listOfNotNull(Instant.ofEpochMilli(event.time).toString(), event.category, event.message).joinToString(" ")

        /** 途切れに添えるキー。今のプロセスで溜まった出来事は別の時間のものなので、残りは空で上書きする */
        fun forGap(report: GapReport): Map<String, String> = buildMap {
            RECENT.forEach { put(it, "") }
            report.events.forEachIndexed { i, event -> put(key(i), format(event)) }
            put("gap.reason", report.reason)
            put("gap.duration", report.durationBucket)
            put("gap.duration_minutes", report.durationMinutes.toString())
            report.detail?.let { put("gap.detail", it) }
        }
    }
}

/** 記録の途切れ。Crashlytics は発生箇所でまとめるので、理由と補足を発生箇所として入れる */
internal class RecordingGapException(report: GapReport) : Exception("記録の途切れ: ${report.reason}") {
    init {
        stackTrace = arrayOf(StackTraceElement("recording.gap.${report.reason}", report.detail ?: "gap", "RecordingGap", 1))
    }
}

/** ネイティブのクラッシュ（[NativeTombstone] の要約）。同じ箇所のものがまとまるよう、読めたフレームを発生箇所にする */
internal class NativeCrashException(summary: String) : Exception(summary.lineSequence().takeWhile { !it.startsWith("#") }.joinToString("\n")) {
    init {
        stackTrace = summary.lineSequence().mapNotNull(FRAME::matchEntire).map {
            val (file, function) = it.destructured
            StackTraceElement(file.ifEmpty { "native" }, function.ifEmpty { "unknown" }, file.ifEmpty { "native" }, -1)
        }.toList().toTypedArray()
    }

    private companion object {
        val FRAME = Regex("""#\d+ pc \S+ (\S*) (.*)\+\d+""")
    }
}
