package com.harugon.trode.importer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.harugon.trode.R
import com.harugon.trode.data.local.ImportedSegmentDao
import com.harugon.trode.data.local.ImportedSummary
import com.harugon.trode.data.local.LocationDao
import com.harugon.trode.data.local.PlaceDao
import com.harugon.trode.data.local.TimelineSnapshotDao
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.ImportedCount
import com.harugon.trode.timeline.PlaceGeocoder
import com.harugon.trode.timeline.PlacePoiNamer
import com.harugon.trode.timeline.RecordsDeletedException
import com.harugon.trode.timeline.TimelineMaintenanceWorker
import com.harugon.trode.timeline.TimelineMaterializer
import com.harugon.trode.timeline.dayIndex
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** 選んだファイル（[size] は分からなければ null） */
data class ImportFile(val name: String, val size: Long?)

/** 1年の中で、記録のある日数 */
data class YearDays(val year: Int, val days: Int)

/**
 * 取り込む前に確かめる、ファイルの中身
 *
 * @property days 記録のある日の数
 * @property years 年ごとの、記録のある日の数（記録のない年も間に入れる）
 * @property recordedDays この端末の記録があるため取り込まない日の数
 * @property pendingDays まだ確定していない日・未来の日で、取り込まない日の数
 * @property canNameOffline 場所の名前を端末内のデータで付けられるか
 */
data class ImportPreview(
    val file: ImportFile,
    val days: Int,
    val first: LocalDate,
    val last: LocalDate,
    val years: List<YearDays>,
    val visits: Int,
    val trips: Int,
    val places: Int,
    val recordedDays: Int,
    val pendingDays: Int,
    val canNameOffline: Boolean
) {
    /** 取り込む日の数 */
    val importableDays: Int get() = days - recordedDays - pendingDays
}

/** 取り込みの状態 */
sealed interface ImportState {
    data object Idle : ImportState

    /** @property progress 読んだ割合（0〜1。ファイルの大きさが分からなければ null） */
    data class Reading(val file: ImportFile, val progress: Float?) : ImportState
    data class Preview(val preview: ImportPreview) : ImportState

    /** @property progress 終えた割合（0〜1） */
    data class Importing(val step: String, val progress: Float) : ImportState

    /** @property namedPlaces 端末内のデータで名前の付いた場所の数 */
    data class Done(val count: ImportedCount, val namedPlaces: Int) : ImportState
    data object Removing : ImportState
    data class Removed(val days: Int) : ImportState
    data class Failed(val message: String) : ImportState
}

/**
 * Google タイムラインの書き出しファイルの取り込みを進める
 *
 * ファイルを読む → 中身を確かめてもらう → 取り込む、の順に進み、今どこかを [state] で伝える。
 * 何年分もの取り込みには時間がかかるので、画面を離れても続くようアプリのスコープで動かす。
 * 書き込みはすべて TimelineMaterializer が行う。
 */
@Singleton
class TimelineImporter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val materializer: TimelineMaterializer,
    private val segmentDao: ImportedSegmentDao,
    private val locationDao: LocationDao,
    private val placeDao: PlaceDao,
    private val snapshotDao: TimelineSnapshotDao,
    private val placePoiNamer: PlacePoiNamer,
    private val placeGeocoder: PlaceGeocoder,
    private val applicationScope: CoroutineScope,
    private val clock: AppClock
) {
    companion object {
        private const val TAG = "TimelineImporter"

        /** 1つのトランザクションで取り込む日数（長く書き込み続けて、記録の保存を待たせないため） */
        private const val DAYS_PER_BATCH = 30

        /** 取り込みの進み具合のうち、記録の保存が占める割合（残りは場所の名前付け） */
        private const val SAVE_SHARE = 0.85f

        /** 取り込み元で自宅とされていた滞在の種類 */
        private val HOME_TYPES = listOf("HOME", "INFERRED_HOME")
    }

    private val _state = MutableStateFlow<ImportState>(ImportState.Idle)
    val state: StateFlow<ImportState> = _state.asStateFlow()

    /** 確認画面に出している記録（取り込みが終わるか、やめたら手放す） */
    private var records: ImportedRecords? = null
    private var job: Job? = null

    /** 取り込んだ記録の概要（なければ null） */
    fun observeSummary(): Flow<ImportedSummary?> = segmentDao.observeSummary()

    /** 取り込んだ場所のうち、名前も住所もないものの数 */
    fun observeUnnamedPlaces(): Flow<Int> = placeDao.observeUnnamedImportedCount()

    /** 取り込み・削除の最中か（途中でやめられない） */
    private val isBusy: Boolean get() = _state.value is ImportState.Importing || _state.value is ImportState.Removing

    /** ファイルを読み、中身の確認へ進む */
    fun read(uri: Uri) {
        if (isBusy) return
        job?.cancel()
        records = null
        val file = describe(uri)
        _state.value = ImportState.Reading(file, file.size?.let { 0f })
        job = applicationScope.launch {
            _state.value = try {
                val parsed = withContext(Dispatchers.IO) {
                    val input = context.contentResolver.openInputStream(uri) ?: throw IOException(txt(R.string.couldnt_open_it))
                    var shown = 0
                    input.use { stream ->
                        GoogleTimelineParser.parse(stream) { bytes ->
                            // 読んでいる途中でやめられるように、読むたびに確かめる
                            ensureActive()
                            val percent = file.size?.takeIf { it > 0 }?.let { (bytes * 100 / it).toInt().coerceIn(0, 100) } ?: return@parse
                            if (percent > shown) {
                                shown = percent
                                _state.value = ImportState.Reading(file, percent / 100f)
                            }
                        }
                    }
                }
                val preview = withContext(Dispatchers.Default) { preview(file, parsed) }
                records = parsed
                ImportState.Preview(preview)
            } catch (e: CancellationException) {
                throw e
            } catch (e: UnsupportedTimelineException) {
                ImportState.Failed(e.reason.message)
            } catch (e: IOException) {
                ImportState.Failed(txt(R.string.couldnt_read_the_file, e.message ?: e.javaClass.simpleName))
            } catch (e: SecurityException) {
                ImportState.Failed(txt(R.string.no_permission_to_open_the_file_choose_it))
            } catch (e: OutOfMemoryError) {
                ImportState.Failed(txt(R.string.the_file_is_too_large_to_read))
            } catch (e: Exception) {
                Log.w(TAG, "ファイルを読めませんでした", e)
                ImportState.Failed("ファイルを読めませんでした（${e.message ?: e.javaClass.simpleName}）")
            }
        }
    }

    /** 読み取り・確認をやめる、または終わった結果を閉じる（取り込みの途中ではやめない） */
    fun dismiss() {
        if (isBusy) return
        job?.cancel()
        records = null
        _state.value = ImportState.Idle
    }

    /**
     * 確認した記録を取り込む
     *
     * @param nameOffline 場所の名前を端末内のデータで付ける
     */
    fun import(nameOffline: Boolean) {
        val source = records ?: return
        val preview = (_state.value as? ImportState.Preview)?.preview ?: return
        // このあとに記録が削除されたら、続きを取り込まない（消した記録を元に戻さない）
        val deletions = materializer.deletionCount()
        _state.value = ImportState.Importing(txt(R.string.saving_records), 0f)
        job = applicationScope.launch {
            _state.value = try {
                withContext(Dispatchers.Default) { save(source, preview, nameOffline && preview.canNameOffline, deletions) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RecordsDeletedException) {
                ImportState.Failed(txt(R.string.the_import_was_stopped_because_records))
            } catch (e: Exception) {
                Log.e(TAG, "取り込みに失敗", e)
                // 途中まで保存した日は残る。もう一度取り込めば続きから置き換わり、削除もできる
                ImportState.Failed("途中で取り込めなくなりました（${e.message ?: e.javaClass.simpleName}）。もう一度取り込むと、続きから取り込みます")
            } finally {
                records = null
            }
        }
    }

    private suspend fun save(source: ImportedRecords, preview: ImportPreview, nameOffline: Boolean, deletions: Long): ImportState {
        val importedAt = clock.millis()
        val dates = datesOf(source, clock.zone())
        val share = if (nameOffline) SAVE_SHARE else 1f
        var count = ImportedCount()
        try {
            dates.chunked(DAYS_PER_BATCH).forEachIndexed { i, batch ->
                count += materializer.importDays(source, batch, importedAt, deletions)
                _state.value = ImportState.Importing(txt(R.string.saving_records), share * minOf(1f, (i + 1f) * DAYS_PER_BATCH / dates.size))
            }
        } catch (e: RecordsDeletedException) {
            // 一部の期間・場所だけを削除したときは、それまでに取り込んだ日が残っている
            materializer.finishImport(preview.first)
            continueMaintenance()
            throw e
        }
        materializer.finishImport(preview.first)
        val named = if (!nameOffline) 0 else {
            val homes = segmentDao.getPlaceIdsOfTypes(HOME_TYPES).toSet()
            placePoiNamer.nameImportedPlaces(homes) { done, total ->
                _state.value = ImportState.Importing(txt(R.string.naming_places), share + (1 - share) * done / maxOf(1, total))
            }
        }
        continueMaintenance()
        return ImportState.Done(count, named)
    }

    /** 取り込んだ記録をすべて消す */
    fun removeAll() {
        if (isBusy) return
        job?.cancel()
        records = null
        _state.value = ImportState.Removing
        job = applicationScope.launch {
            _state.value = try {
                val days = materializer.removeImported()
                continueMaintenance()
                ImportState.Removed(days)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "取り込んだ記録を削除できませんでした", e)
                ImportState.Failed("取り込んだ記録を削除できませんでした（${e.message ?: e.javaClass.simpleName}）")
            }
        }
    }

    /**
     * 名前も住所もない取り込んだ場所の住所を調べる（ユーザーが頼んだときだけ。座標を端末の住所検索へ送る）
     *
     * 裏で1か所ずつ調べ、結果は場所の更新として届く。
     */
    suspend fun lookUpAddresses() {
        placeGeocoder.ensureAddresses(placeDao.getUnnamedImportedPlaces(), PlaceGeocoder.ON_DEMAND_RETRY_INTERVAL_MS, requested = true)
    }

    /** 間の記録のない日の確定を、定期処理に続けてもらう */
    private fun continueMaintenance() {
        try {
            TimelineMaintenanceWorker.runSoon(context)
        } catch (e: IllegalStateException) {
            // 次の定期処理で続ける
            Log.w(TAG, "定期処理を始められませんでした", e)
        }
    }

    private suspend fun preview(file: ImportFile, records: ImportedRecords): ImportPreview {
        val zone = clock.zone()
        val now = clock.millis()
        // 日の区切りは、取り込むとき（TimelineMaterializer.importDays）と同じく保存した日に合わせる
        val index = snapshotDao.dayIndex(zone)
        val recordedFrom = locationDao.getEarliestRecordedTime() ?: Long.MAX_VALUE
        val years = sortedMapOf<Int, Int>()
        var recordedDays = 0
        var pendingDays = 0
        val days = datesOf(records, zone).map { index.resolve(it).day }.filter { records.between(it.start, it.end).isNotEmpty() }
        for (day in days) {
            years.merge(day.date.year, 1, Int::plus)
            when {
                !day.isFinal(now) -> pendingDays++
                day.end >= recordedFrom && locationDao.hasRecordedBetween(day.start, day.end) -> recordedDays++
            }
        }
        val first = days.firstOrNull()?.date ?: dateOf(records.records.first().start, zone)
        val last = days.lastOrNull()?.date ?: first
        return ImportPreview(
            file = file,
            days = years.values.sum(),
            first = first,
            last = last,
            years = (first.year..last.year).map { YearDays(it, years[it] ?: 0) },
            visits = records.records.count { it is ImportedRecord.Visit },
            trips = records.records.count { it is ImportedRecord.Trip },
            places = records.placeCount,
            recordedDays = recordedDays,
            pendingDays = pendingDays,
            canNameOffline = placePoiNamer.canNameOffline
        )
    }

    /**
     * 取り込む候補の日付
     *
     * 今のタイムゾーンでの日付と、保存した日の区切りがずれることがあるので、両端に1日ずつ余裕を持たせる。
     */
    private fun datesOf(records: ImportedRecords, zone: ZoneId): List<LocalDate> {
        val last = dateOf(records.records.last().end - 1, zone).plusDays(1)
        return generateSequence(dateOf(records.records.first().start, zone).minusDays(1)) { it.plusDays(1) }.takeWhile { it <= last }.toList()
    }

    private fun dateOf(time: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()

    private fun describe(uri: Uri): ImportFile {
        val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val found = runCatching {
            context.contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val name = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let(cursor::getString)
                val size = cursor.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !cursor.isNull(it) }?.let(cursor::getLong)
                ImportFile(name ?: txt(R.string.selected_file), size)
            }
        }.getOrNull()
        return found ?: ImportFile(uri.lastPathSegment?.substringAfterLast('/') ?: txt(R.string.selected_file), null)
    }
}
