package com.harugon.trode.diagnostics

import android.content.Context
import android.os.Build
import android.util.Log
import com.harugon.trode.BuildConfig
import com.harugon.trode.time.AppClock
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 端末内のクラッシュログ
 *
 * アプリが例外で落ちたとき、その場でスタックトレースをファイル（files/crashes）に書き、
 * 設定の「診断情報」から見る・共有する・消すことができるようにする。外へは送らない
 * （外部への送信は RemoteCrashReporter。入れるかどうかはビルドで選び、送るかどうかはユーザーが選ぶ）。
 *
 * 位置や秘密の情報になりうる文字列は CrashScrubber で消してから書く。
 */
@Singleton
class CrashStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val clock: AppClock
) {
    /**
     * クラッシュログ1件
     *
     * @property title 例外の種類とメッセージの1行目
     */
    data class CrashLog(val file: File, val time: Long, val title: String)

    companion object {
        private const val TAG = "CrashStore"
        private const val DIR = "crashes"

        /** 残す件数（古いものから消す） */
        const val KEEP = 20

        private val timeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
    }

    private val dir: File get() = File(context.filesDir, DIR).apply { mkdirs() }

    @Volatile
    private var installed = false

    /**
     * 捕まえられなかった例外を記録するようにする（Application.onCreate で1回呼ぶ）
     *
     * 記録してから、もとの処理（システムの「アプリが停止しました」など）に渡す。
     */
    fun install() {
        if (installed) return
        installed = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                write(thread.name, throwable)
            } catch (_: Throwable) {
                // 記録に失敗しても、もとの処理は必ず呼ぶ
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    /** クラッシュを書く（落ちる直前に呼ばれるので、同期で短く済ませる） */
    fun write(threadName: String, throwable: Throwable, now: Long = clock.millis()) {
        val trace = StringWriter().also { throwable.printStackTrace(PrintWriter(it)) }.toString()
        val text = buildString {
            appendLine("時刻: ${timeFormat.format(Instant.ofEpochMilli(now).atZone(clock.zone()))}")
            appendLine("アプリ: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("端末: ${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("スレッド: $threadName")
            appendLine()
            append(CrashScrubber.scrub(trace))
        }
        File(dir, "crash-$now.txt").writeText(text)
        trim()
    }

    /** 同じ終了を再び取り込んでも重複させない */
    @Synchronized
    fun writeNative(timestamp: Long, pid: Int, summary: String): Boolean {
        try {
            val file = File(dir, "native-$timestamp-$pid.txt")
            if (file.exists()) return true
            file.writeText("時刻: $timestamp\nプロセス: $pid\n\n\n\nネイティブクラッシュ\n" + CrashScrubber.scrub(summary))
            trim()
            return true
        } catch (_: Exception) {
            Log.w(TAG, "ネイティブクラッシュを残せませんでした")
            return false
        }
    }

    /** クラッシュログ（新しい順） */
    fun list(): List<CrashLog> =
        dir.listFiles { f -> (f.name.startsWith("crash-") || f.name.startsWith("native-")) && f.name.endsWith(".txt") }.orEmpty()
            .mapNotNull { f ->
                val time = f.name.removePrefix("crash-").removePrefix("native-").removeSuffix(".txt").substringBefore('-').toLongOrNull() ?: return@mapNotNull null
                val title = runCatching { f.useLines { lines -> lines.drop(5).firstOrNull { it.isNotBlank() } } }.getOrNull()
                CrashLog(f, time, title ?: "（内容を読めませんでした）")
            }
            .sortedByDescending { it.time }

    fun read(log: CrashLog): String = runCatching { log.file.readText() }.getOrDefault("")

    fun deleteAll() {
        dir.listFiles()?.forEach { it.delete() }
        Log.d(TAG, "クラッシュログを消した")
    }

    private fun trim() {
        list().drop(KEEP).forEach { it.file.delete() }
    }
}
