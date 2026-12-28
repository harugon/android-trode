package com.harugon.trode.diagnostics

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.util.Log
import androidx.core.content.FileProvider
import com.harugon.trode.BuildConfig
import com.harugon.trode.backup.BackupFormat
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.export.TimelineExportManager
import com.harugon.trode.service.health.RecordingHealthMonitor
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.TimelineEngine
import com.harugon.trode.timeline.TimelineRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 不具合の報告に入れるもの
 *
 * @property start / end 期間（両端の日を含む。最大 [DebugReportBuilder.MAX_DAYS] 日）
 * @property note 何が起きたか（ユーザーが書いたもの）
 * @property database その期間の記録の DB（位置の記録を含む）
 * @property timelineJson その期間のタイムラインの JSON（エクスポートと同じ形。位置を含む）と、滞在をつないだ・分けた理由
 * @property crashLogs 端末の中のクラッシュログ
 * @property appLog このアプリのログ（logcat。今の起動の分）
 */
data class DebugReportRequest(
    val start: LocalDate,
    val end: LocalDate,
    val note: String = "",
    val database: Boolean = true,
    val timelineJson: Boolean = true,
    val crashLogs: Boolean = true,
    val appLog: Boolean = true
) {
    val days: Long get() = end.toEpochDay() - start.toEpochDay() + 1
}

/**
 * 作った報告（zip）と、メールの件名・本文
 */
data class DebugReport(val file: File, val subject: String, val body: String) {
    val sizeBytes: Long get() = file.length()

    /** メールの添付の上限（多くのメールは 25MB）に近いか */
    val tooLargeForMail: Boolean get() = sizeBytes > MAIL_LIMIT_BYTES

    /**
     * メールで送る（メールのアプリを選ぶ。Dropbox・ドライブなどにも共有できる）
     *
     * @param to 送り先（ビルドのときに決めたもの。空なら送り先はメールのアプリで入れる）
     */
    fun shareIntent(context: Context, to: String = BuildConfig.SUPPORT_EMAIL): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            if (to.isNotBlank()) putExtra(Intent.EXTRA_EMAIL, arrayOf(to))
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "不具合の報告を送る")
    }

    companion object {
        const val MAIL_LIMIT_BYTES = 20L * 1024 * 1024
    }
}

/**
 * 不具合の報告（デバッグ情報の zip）を作る
 *
 * ```
 * report.txt                … 何が起きたか・アプリと端末・記録の状態・期間・入れたもの
 * decisions.txt             … 滞在をつないだ・分けた理由（timeline.json と一緒に入れる。StayDecisions）
 * timeline.json             … その期間のタイムライン（エクスポートの JSON と同じ形）
 * wifi.txt                  … Wi-Fi の記録の集計（DB と一緒に入れる。似かたの数値と、つながった・切れた回数だけ。WifiTrialReport）
 * database/trode.db         … その期間の行だけを残した記録の DB（DebugDatabaseExtract）
 * prefs/<名前>.xml          … 判定・地図・表示の設定（バックアップと同じもの。秘密を含む設定は入れない）
 * crashes/<名前>.txt        … クラッシュログ
 * logcat.txt                … このアプリのログ
 * ```
 *
 * 期間の前後 [MARGIN_MS] の記録も入れる（日をまたぐ移動・その日の始まりの判定に要る）。
 * 日の区切りは保存した日に合わせる（記録したときのタイムゾーン。今の端末のタイムゾーンではない）。
 * 作った zip はアプリの中（cache/debug_reports）に置き、メールなどで共有する。次に作るときに消す。
 */
@Singleton
class DebugReportBuilder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val exportManager: TimelineExportManager,
    private val timelineRepository: TimelineRepository,
    private val crashStore: CrashStore,
    private val health: RecordingHealthMonitor,
    private val wifiTrial: WifiTrialReader,
    private val clock: AppClock
) {
    companion object {
        private const val TAG = "DebugReportBuilder"
        const val MAX_DAYS = 31L
        const val MARGIN_MS = 6L * 60 * 60 * 1000
        const val DIR = "debug_reports"
        private const val LOG_LINES = 20_000
        private const val LOG_TIMEOUT_S = 10L
        private val fileTime = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
        private val textTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss xxx")
    }

    private val mutex = Mutex()

    suspend fun build(request: DebugReportRequest): DebugReport = withContext(Dispatchers.IO) {
        require(!request.end.isBefore(request.start)) { "終わりの日が始まりの日より前です" }
        require(request.days <= MAX_DAYS) { "期間は ${MAX_DAYS}日までにしてください" }
        mutex.withLock { buildLocked(request) }
    }

    /** 失敗しても続ける（作るのをやめたときは、残りの処理もやめる） */
    private inline fun <T> attempt(block: () -> T): Result<T> = runCatching(block).onFailure { if (it is CancellationException) throw it }

    private suspend fun buildLocked(request: DebugReportRequest): DebugReport {
        val zone = clock.zone()
        val now = clock.millis()
        val dir = File(context.cacheDir, DIR).apply { deleteRecursively(); mkdirs() }
        val work = File(dir, "work").apply { mkdirs() }
        try {
            // 日の区切りは、タイムライン（と JSON）と同じく保存した日に合わせる
            // （旅行先で、別のタイムゾーンで記録した日を選んでも、その日の記録を抜かさず、ほかの時間を混ぜない）
            val from = timelineRepository.resolveDay(request.start, zone).start - MARGIN_MS
            val to = timelineRepository.resolveDay(request.end, zone).nextDayStart + MARGIN_MS
            val included = mutableListOf<String>()
            val problems = mutableListOf<String>()

            val json = File(work, "timeline.json")
            if (request.timelineJson) {
                attempt { exportManager.writeRangeJson(request.start, request.end, json) }
                    .onSuccess { included += "timeline.json（滞在 ${it.visits}・移動 ${it.trips}）" }
                    .onFailure { problems += "タイムラインの JSON: ${it.message}"; json.delete() }
            }

            val decisions = File(work, "decisions.txt")
            if (request.timelineJson) {
                attempt { writeDecisions(request, zone, decisions) }
                    .onSuccess { included += "decisions.txt（滞在をつないだ・分けた理由 ${it}件）" }
                    .onFailure { problems += "滞在の判定の理由: ${it.message}"; decisions.delete() }
            }

            val database = File(work, BackupFormat.DATABASE_NAME)
            var counts: Map<String, Long> = emptyMap()
            if (request.database) {
                attempt {
                    db.openHelper.writableDatabase.execSQL("VACUUM INTO ?", arrayOf<Any>(database.absolutePath))
                    counts = DebugDatabaseExtract.keepRange(database, from, to)
                }.onSuccess { included += "database/${BackupFormat.DATABASE_NAME}（DB の版 ${db.openHelper.readableDatabase.version}）" }
                    .onFailure { problems += "DB: ${it.message}"; database.delete() }
            }

            val wifi = File(work, "wifi.txt")
            if (request.database) {
                attempt { wifiTrial.load(from, to) }
                    .onSuccess {
                        if (!it.isEmpty) {
                            wifi.writeText(it.text(zone))
                            included += "wifi.txt（Wi-Fi の集計。滞在 ${it.stays.size}・つないだ回数 ${it.links.connections}）"
                        }
                    }
                    .onFailure { problems += "Wi-Fi の記録: ${it.message}" }
            }

            val prefs = BackupFormat.BACKUP_PREFS.map { File(context.applicationInfo.dataDir, "shared_prefs/$it.xml") }.filter { it.exists() }
            if (prefs.isNotEmpty()) included += "prefs/（判定・地図・表示の設定 ${prefs.size}個）"

            val crashes = if (request.crashLogs) crashStore.list() else emptyList()
            if (crashes.isNotEmpty()) included += "crashes/（${crashes.size}件）"

            val log = File(work, "logcat.txt")
            if (request.appLog) {
                attempt { readAppLog(log) }
                    .onSuccess { included += "logcat.txt" }
                    .onFailure { problems += "アプリのログ: ${it.message}"; log.delete() }
            }

            val stamp = fileTime.format(Instant.ofEpochMilli(now).atZone(zone))
            val text = reportText(request, now, from, to, counts, included, problems)
            val zip = File(dir, "trode-debug-$stamp.zip")
            ZipOutputStream(zip.outputStream().buffered()).use { out ->
                fun add(name: String, file: File) {
                    out.putNextEntry(ZipEntry(name))
                    file.inputStream().use { it.copyTo(out) }
                    out.closeEntry()
                }
                out.putNextEntry(ZipEntry("report.txt"))
                out.write(text.toByteArray())
                out.closeEntry()
                if (json.exists()) add("timeline.json", json)
                if (decisions.exists()) add("decisions.txt", decisions)
                if (wifi.exists()) add("wifi.txt", wifi)
                if (database.exists()) add("database/${BackupFormat.DATABASE_NAME}", database)
                prefs.forEach { add("prefs/${it.name}", it) }
                crashes.forEach { add("crashes/${it.file.name}", it.file) }
                if (log.exists()) add("logcat.txt", log)
            }
            Log.d(TAG, "不具合の報告を作った: ${zip.length()} bytes")

            val subject = "Trode 不具合の報告（${request.start}〜${request.end}・${BuildConfig.VERSION_NAME}）"
            val body = buildString {
                appendLine("何が起きたか:")
                appendLine(request.note.ifBlank { "（書いてください）" })
                appendLine()
                appendLine(deviceLine())
                appendLine("期間: ${request.start}〜${request.end}")
                appendLine("添付: ${zip.name}（${formatSize(zip.length())}）")
                if (problems.isNotEmpty()) appendLine("入れられなかったもの: ${problems.joinToString(" / ")}")
            }
            return DebugReport(zip, subject, body)
        } finally {
            work.deleteRecursively()
        }
    }

    /** 日ごとに、滞在をつないだ・分けた理由を書く（件数を返す） */
    private suspend fun writeDecisions(request: DebugReportRequest, zone: ZoneId, target: File): Int {
        var count = 0
        target.bufferedWriter().use { out ->
            out.appendLine("滞在をつないだ・分けた理由（判定の版 ${TimelineEngine.VERSION}。残っている記録から判定し直したもの）")
            for (day in 0 until request.days) {
                val date = request.start.plusDays(day)
                val lines = timelineRepository.explainDay(date, zone)
                count += lines.size
                out.appendLine()
                out.appendLine("## $date")
                if (lines.isEmpty()) out.appendLine("（なし）") else lines.forEach { out.appendLine(it) }
            }
        }
        return count
    }

    /** このアプリのログ（同じアプリのものは権限なしで読める） */
    private fun readAppLog(target: File) {
        val process = ProcessBuilder("logcat", "-d", "-v", "threadtime", "-t", LOG_LINES.toString(), "--pid", Process.myPid().toString())
            .redirectErrorStream(true)
            .redirectOutput(target)
            .start()
        if (!process.waitFor(LOG_TIMEOUT_S, TimeUnit.SECONDS)) {
            process.destroy()
            error("時間内に読めませんでした")
        }
        check(target.length() > 0) { "ログが空でした" }
    }

    private fun deviceLine(): String =
        "アプリ: ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}${if (BuildConfig.DEBUG) "・デバッグ版" else ""}）" +
                " / 端末: ${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}）"

    private fun reportText(
        request: DebugReportRequest,
        now: Long,
        from: Long,
        to: Long,
        counts: Map<String, Long>,
        included: List<String>,
        problems: List<String>
    ): String = buildString {
        val zone = clock.zone()
        fun time(ms: Long) = textTime.format(Instant.ofEpochMilli(ms).atZone(zone))
        appendLine("Trode 不具合の報告")
        appendLine("作った時刻: ${time(now)}（${zone.id}・${Locale.getDefault().toLanguageTag()}）")
        appendLine(deviceLine())
        appendLine()
        appendLine("## 何が起きたか")
        appendLine(request.note.ifBlank { "（なし）" })
        appendLine()
        appendLine("## 期間")
        appendLine("${request.start}〜${request.end}（DB は前後 ${MARGIN_MS / 3_600_000}時間を含む: ${time(from)}〜${time(to)}）")
        appendLine()
        appendLine("## 記録の状態")
        runCatching {
            val state = health.deviceState()
            appendLine("記録: ${if (state.recordingEnabled) "オン" else "オフ"} / 権限: ${state.recordingPermissionsGranted} / " +
                    "バックグラウンドの位置: ${state.backgroundLocationGranted} / 位置情報: ${state.locationEnabled}")
            appendLine("電池の最適化の対象外: ${state.ignoringBatteryOptimizations} / バックグラウンドの制限: ${state.backgroundRestricted} / " +
                    "アプリのスタンバイの制限: ${state.standbyRestricted} / 省電力で画面オフ中の位置を止める: ${state.locationLimitedWhenScreenOff}")
            appendLine("位置が届いていない: ${state.recordingStalled}")
            val issues = health.currentIssues()
            appendLine("警告: " + if (issues.isEmpty()) "なし" else issues.joinToString(" / ") { it.title })
        }.onFailure { appendLine("読めませんでした（${it.message}）") }
        appendLine()
        if (counts.isNotEmpty()) {
            appendLine("## DB に残した行の数")
            counts.toSortedMap().forEach { (table, n) -> appendLine("$table: $n") }
            appendLine()
        }
        appendLine("## 入れたもの")
        included.forEach { appendLine("- $it") }
        if (problems.isNotEmpty()) {
            appendLine()
            appendLine("## 入れられなかったもの")
            problems.forEach { appendLine("- $it") }
        }
    }
}

/** 大きさを読みやすく（1.2 MB など） */
fun formatSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
    bytes >= 1024 -> "%d KB".format(bytes / 1024)
    else -> "$bytes B"
}
