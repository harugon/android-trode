package com.harugon.trode.export

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.AppClock
import com.harugon.trode.time.today
import com.harugon.trode.timeline.GapSegment
import com.harugon.trode.timeline.TimelineDay
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TimelineMaterializer
import com.harugon.trode.timeline.TimelineRepository
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.TripTitler
import com.harugon.trode.timeline.VisitSegment
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.io.Writer
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/**
 * エクスポートの出力形式
 */
enum class ExportFormat(@param:StringRes private val displayNameRes: Int, val extension: String, val mimeType: String, @param:StringRes private val descriptionRes: Int) {
    GPX(
        R.string.gpx, "gpx", "application/gpx+xml",
        R.string.recommended_stays_are_exported_as_points
    ),
    CSV(
        R.string.csv, "csv", "text/csv",
        R.string.one_row_per_stay_or_trip_good_for
    ),
    JSON(
        R.string.json, "json", "application/json",
        R.string.for_developers_exports_the_list_of
    );

    val displayName: String get() = txt(displayNameRes)
    val description: String get() = txt(descriptionRes)
}

/**
 * エクスポートの期間
 */
enum class ExportRange(@param:StringRes private val displayNameRes: Int, val days: Int?) {
    TODAY(R.string.today, 1),
    LAST_7_DAYS(R.string.last_7_days, 7),
    LAST_30_DAYS(R.string.last_30_days, 30),
    ALL(R.string.all_time, null);

    val displayName: String get() = txt(displayNameRes)
}

/**
 * エクスポート結果の概要
 */
data class ExportSummary(val days: Int, val visits: Int, val trips: Int)

/**
 * エクスポートの結果（Webhook の WebhookResult・施設検索の PoiSearchResult と同じく、外部 I/O の結果は sealed で表す）
 */
sealed interface ExportResult {
    data class Success(val summary: ExportSummary) : ExportResult

    /** 記録が1件もない（全期間を選んだとき） */
    data object NoRecords : ExportResult

    /** 期間内に滞在・移動がない */
    data object NothingInRange : ExportResult

    /** 出力先を開けなかった */
    data object CannotOpenDestination : ExportResult

    /** 書き出し中の失敗（ストレージがいっぱい等） */
    data class Failed(val message: String?) : ExportResult
}

/**
 * タイムラインのエクスポート
 *
 * 画面と同じタイムラインエンジン（同じユーザー設定）で日ごとに計算し、
 * 滞在・移動・記録なしをそのまま書き出す。却下された点（ワープ等）は含まない。
 * 期間が長くてもメモリに全データを載せないよう、日ごとにストリーム出力する。
 */
class TimelineExportManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val timelineRepository: TimelineRepository,
    private val materializer: TimelineMaterializer,
    private val titler: TripTitler,
    private val clock: AppClock
) {
    companion object {
        private const val TAG = "TimelineExportManager"
    }

    /**
     * 書き出す前に、期間に滞在・移動があるか確かめる（保存先を選ぶ前に呼ぶ。なければ保存先に何も作らない）
     *
     * @return 書き出すものがあれば null。なければ [ExportResult.NoRecords] か [ExportResult.NothingInRange]
     */
    suspend fun check(range: ExportRange): ExportResult? =
        withContext(Dispatchers.IO) {
            val zone = clock.zone()
            val days = daysFor(range, zone) ?: return@withContext ExportResult.NoRecords
            materializer.ensureMaterialized(days, zone)
            val places = timelineRepository.getPlaces()
            // 新しい日から見る（最近の記録があれば、すぐ分かる）
            val any = days.asReversed().any { day ->
                timelineRepository.buildDay(day.date, places, zone).any { it.segment is VisitSegment || it.segment is TripSegment }
            }
            if (any) null else ExportResult.NothingInRange
        }

    suspend fun export(uri: Uri, format: ExportFormat, range: ExportRange): ExportResult =
        export(format, range, open = { context.contentResolver.openOutputStream(uri) }, discard = { discard(uri) })

    /**
     * 書き出す
     *
     * 本文はいったんアプリの一時ファイルに書き、滞在・移動が1件以上あったときだけ [open] の出力先へ写す
     * （書き出すものがなければ、保存先に何も書かない。保存先を選んだときにできた空のファイルは [discard] で消す）。
     */
    internal suspend fun export(
        format: ExportFormat,
        range: ExportRange,
        open: () -> OutputStream?,
        discard: () -> Unit
    ): ExportResult =
        withContext(Dispatchers.IO) {
            // 一時ファイルを作れない（容量不足など）ときも、失敗として返す（例外のまま上げない）
            var body: File? = null
            try {
                val file = File.createTempFile("export", ".tmp", context.cacheDir).also { body = it }
                // 書き出しの間にタイムゾーンが変わっても、同じ区切りで書き出す
                val zone = clock.zone()
                val days = daysFor(range, zone) ?: return@withContext ExportResult.NoRecords.also { discard() }

                // アプリで開いていない日の滞在にも場所を作ってから書き出す（場所の一覧に揃える）
                materializer.ensureMaterialized(days, zone)

                val summary = file.bufferedWriter(Charsets.UTF_8).use { writer ->
                    when (format) {
                        ExportFormat.GPX -> writeGpx(writer, days, zone)
                        ExportFormat.CSV -> writeCsv(writer, days, zone)
                        ExportFormat.JSON -> writeJson(writer, days, zone)
                    }
                }

                if (summary.visits == 0 && summary.trips == 0) {
                    discard()
                    return@withContext ExportResult.NothingInRange
                }
                val stream = open() ?: return@withContext ExportResult.CannotOpenDestination
                stream.use { out -> file.inputStream().use { it.copyTo(out) } }
                ExportResult.Success(summary)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "エクスポートに失敗", e)
                ExportResult.Failed(e.message)
            } finally {
                body?.delete()
            }
        }

    /**
     * 1日分を JSON（エクスポートと同じ形）で [target] に書く（Dropbox の日ごとの JSON）
     *
     * @return 書いた滞在・移動の数（どちらも 0 なら、その日は記録がない）
     */
    suspend fun writeDayJson(date: LocalDate, target: File): ExportSummary = writeRangeJson(date, date, target)

    /**
     * [start] から [end] まで（両端を含む）を JSON（エクスポートと同じ形）で [target] に書く（不具合の報告）
     */
    suspend fun writeRangeJson(start: LocalDate, end: LocalDate, target: File): ExportSummary =
        withContext(Dispatchers.IO) {
            require(!end.isBefore(start)) { "end before start" }
            val zone = clock.zone()
            val days = generateSequence(start) { it.plusDays(1) }.takeWhile { !it.isAfter(end) }.map { TimelineDay.of(it, zone) }.toList()
            materializer.ensureMaterialized(days, zone)
            target.bufferedWriter(Charsets.UTF_8).use { writeJson(it, days, zone) }
        }

    /** 保存先を選んだときにできたファイルを消す（書き出すものがなかったとき。消せなければそのまま） */
    private fun discard(uri: Uri) {
        try {
            if (DocumentsContract.isDocumentUri(context, uri)) DocumentsContract.deleteDocument(context.contentResolver, uri)
        } catch (e: Exception) {
            Log.w(TAG, "空のファイルを消せませんでした", e)
        }
    }

    /**
     * 1日分の書き出す区間（日の範囲の外の測位点は除く。TimelineExportFormat.withinRange。移動には一覧と同じ名前を付ける）
     */
    private suspend fun entriesOf(day: TimelineDay, places: List<PlaceEntity>, zone: ZoneId, titles: TripTitler.Session): List<TimelineEntry> {
        val resolved = timelineRepository.resolveDay(day.date, zone)
        return titles.title(timelineRepository.buildDay(day.date, places, zone))
            .map { TimelineExportFormat.withinRange(it, resolved.start, resolved.end) }
    }

    // ============================================================
    // 形式ごとの書き出し
    // ============================================================

    private suspend fun writeGpx(writer: Writer, days: List<TimelineDay>, zone: ZoneId): ExportSummary {
        val places = timelineRepository.getPlaces()
        val titles = titler.session()
        writer.write(TimelineExportFormat.gpxHeader(clock.millis()))

        // GPX 1.1 は wpt（滞在）を trk（移動）より前に置く必要がある。
        // 各日のタイムラインは1回だけ計算し、地点はそのまま書き、経路は一時ファイルにためて最後に足す
        // （経路は点が多いのでメモリには載せない）。点が2つ未満の移動は経路を出さず、数にも入れない
        var visits = 0
        var trips = 0
        val trackFile = File.createTempFile("gpx_tracks", ".tmp", context.cacheDir)
        try {
            trackFile.bufferedWriter(Charsets.UTF_8).use { tracks ->
                for (day in days) {
                    entriesOf(day, places, zone, titles).forEach { entry ->
                        TimelineExportFormat.gpxWaypoint(entry, zone)?.let { writer.write(it); visits++ }
                        TimelineExportFormat.gpxTrack(entry, zone)?.let { tracks.write(it); trips++ }
                    }
                }
            }
            trackFile.bufferedReader(Charsets.UTF_8).use { it.copyTo(writer) }
        } finally {
            trackFile.delete()
        }

        writer.write(TimelineExportFormat.GPX_FOOTER)
        return ExportSummary(days.size, visits, trips)
    }

    private suspend fun writeCsv(writer: Writer, days: List<TimelineDay>, zone: ZoneId): ExportSummary {
        val places = timelineRepository.getPlaces()
        val titles = titler.session()
        writer.write(TimelineExportFormat.CSV_BOM)
        writer.write(TimelineExportFormat.CSV_HEADER)
        val counter = Counter()
        for (day in days) {
            entriesOf(day, places, zone, titles).forEach { entry ->
                writer.write(TimelineExportFormat.csvRow(entry, zone))
                counter.count(entry)
            }
        }
        return ExportSummary(days.size, counter.visits, counter.trips)
    }

    /**
     * JSON: タイムラインを一時ファイルに書きながら、滞在が参照する場所の ID を集め、
     * 場所の一覧はその場所だけを先頭に書く（期間の外の場所の位置や住所を出さない。全期間をメモリに載せない）
     */
    private suspend fun writeJson(writer: Writer, days: List<TimelineDay>, zone: ZoneId): ExportSummary {
        val places = timelineRepository.getPlaces()
        val titles = titler.session()
        val counter = Counter()
        val referenced = HashSet<Long>()
        val timelineFile = File.createTempFile("json_timeline", ".tmp", context.cacheDir)
        try {
            timelineFile.bufferedWriter(Charsets.UTF_8).use { timeline ->
                var isFirst = true
                for (day in days) {
                    entriesOf(day, places, zone, titles).forEach { entry ->
                        timeline.write(TimelineExportFormat.jsonEntry(entry, isFirst))
                        isFirst = false
                        counter.count(entry)
                        TimelineExportFormat.placeIdOf(entry)?.let(referenced::add)
                    }
                }
            }
            writer.write(
                TimelineExportFormat.jsonHeader(
                    exportedAt = clock.millis(),
                    // 本文と同じく、保存した日に合わせた区切りで期間を書く
                    rangeStart = timelineRepository.resolveDay(days.first().date, zone).start,
                    rangeEnd = timelineRepository.resolveDay(days.last().date, zone).end,
                    places = TimelineExportFormat.referencedPlaces(places, referenced)
                )
            )
            timelineFile.bufferedReader(Charsets.UTF_8).use { it.copyTo(writer) }
        } finally {
            timelineFile.delete()
        }
        writer.write(TimelineExportFormat.JSON_FOOTER)
        return ExportSummary(days.size, counter.visits, counter.trips)
    }

    private class Counter {
        var visits = 0
        var trips = 0
        fun count(entry: TimelineEntry) {
            when (entry.segment) {
                is VisitSegment -> visits++
                is TripSegment -> trips++
                is GapSegment -> {}
            }
        }
    }

    // ============================================================
    // 期間
    // ============================================================

    /**
     * 期間を日ごとに分割する（古い順）。記録がなければ null
     */
    private suspend fun daysFor(range: ExportRange, zone: ZoneId): List<TimelineDay>? {
        // 今日・記録の最初の日は、タイムラインと同じ決め方にする（別のタイムゾーンで保存した日を抜かさない）
        val today = timelineRepository.today(zone)
        val firstDay = when (val days = range.days) {
            null -> timelineRepository.firstRecordedDate(zone) ?: return null
            else -> today.minusDays((days - 1).toLong())
        }
        return generateSequence(firstDay) { it.plusDays(1) }
            .takeWhile { !it.isAfter(today) }
            .map { TimelineDay.of(it, zone) }
            .toList()
            .takeIf { it.isNotEmpty() }
    }
}
