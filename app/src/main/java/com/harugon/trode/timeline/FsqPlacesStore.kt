package com.harugon.trode.timeline

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.util.Log
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.region.RegionCatalog
import com.harugon.trode.region.RegionFiles
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * FSQ OS Places のデータの概要
 *
 * @property pack 地域データのパックか（false なら、自分で作って取り込んだ SQLite）
 * @property country 取り込んだデータの国（作るときに記録した ISO 3166-1 の2文字。古いデータにはない）
 */
data class FsqDataInfo(val release: String?, val builtAt: String?, val rowCount: Long, val pack: Boolean = false, val country: String? = null)

/** ある場所を、端末内の FSQ OS Places で調べられるか */
enum class FsqCoverage {
    /** 端末内にデータがある */
    READY,

    /** その国のデータを用意しているが、まだ端末にない */
    NOT_INSTALLED,

    /** その国のデータは用意していない */
    NO_DATA
}

/** FSQ OS Places のデータを取り込んだ結果 */
sealed interface FsqImportResult {
    data class Imported(val info: FsqDataInfo) : FsqImportResult

    /** 読めなかった・形が違った（理由は利用者向けの文） */
    data class Invalid(val reason: String) : FsqImportResult
}

/**
 * 端末内の FSQ OS Places。手動で取り込んだ SQLite を優先し、その場所の施設がなければ地域データ（[RegionFiles]）を使う。
 *
 * - 取り込んだファイルは noBackupFilesDir に置く（大きく、配布元からいつでも作り直せるので、バックアップや機種変更の引き継ぎに含めない）
 * - 取り込みは別名に写して形を確かめてから入れ替える（途中で失敗しても前のデータが残る）
 * - 検索は読み取り専用で開き、端末の中だけで行う（位置を外に送らない）
 */
@Singleton
class FsqPlacesStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val regions: RegionFiles = RegionFiles.None,
    private val catalog: RegionCatalog = RegionCatalog(context)
) {
    companion object {
        private const val TAG = "FsqPlacesStore"
        const val FILE_NAME = "fsq_places_jp.sqlite"
        private const val IMPORTING_SUFFIX = ".importing"

        /** 取り込めるファイルの大きさの上限（日本の分は数百MBの見込み。端末の容量を守る） */
        const val MAX_FILE_BYTES = 4L * 1024 * 1024 * 1024

        /** 取り込んだデータがその場所の国のものかを、施設がこの距離にあるかで見分ける（メートル） */
        private const val COVERAGE_RADIUS_M = 10_000.0
    }

    private val dir: File = context.noBackupFilesDir
    private val file: File get() = File(dir, FILE_NAME)

    private val mutex = Mutex()

    @Volatile private var db: SQLiteDatabase? = null

    private val _manual = MutableStateFlow(readInfo(file))

    /** 手動で取り込んだデータの概要（なければ null） */
    val manual: StateFlow<FsqDataInfo?> = _manual.asStateFlow()

    /** 開いた地域データ（ファイルが入れ替わったら開き直す） */
    private val opened = mutableMapOf<File, Pair<Long, FsqBundle>>()

    /** 地域データか、手動で取り込んだデータを使えるか */
    val isAvailable: Boolean get() = _manual.value != null || regions.installed.isNotEmpty()

    /** いま使えるデータを表す値（データを入れ替えると変わる。調べた結果を覚えておくときの鍵） */
    val dataKey: Any get() = listOf(_manual.value) + regions.installed.map { it.file to it.file.lastModified() }

    /**
     * その場所を端末内のデータで調べられるか
     *
     * @param spot 場所のある国と、国の中のどこか。海の上などで分からなければ null
     */
    suspend fun coverage(spot: CountrySpot?, latitude: Double, longitude: Double): FsqCoverage {
        val manual = _manual.value
        val packs = if (spot == null) emptyList() else catalog.packsFor(spot)
        return when {
            spot == null -> if (isAvailable) FsqCoverage.READY else FsqCoverage.NOT_INSTALLED
            regions.installed.any { it.pack.covers(spot) } -> FsqCoverage.READY
            // 国の記録がない古いデータは日本のもの。ほかの国のデータかもしれないときは、近くに施設があるかで決める
            manual != null && (spot.country == (manual.country ?: CountryMap.JAPAN) ||
                    !queryNearby(latitude, longitude, COVERAGE_RADIUS_M).isNullOrEmpty()) -> FsqCoverage.READY
            // 地方が分からないとき。その国のパックを全部入れているか、入れたパックで近くに施設が見つかれば、調べられる
            packs.isNotEmpty() && regions.installed.map { it.pack.id }.containsAll(packs.map { it.id }) -> FsqCoverage.READY
            regions.installed.any { it.pack.unsure(spot) } && !queryNearby(latitude, longitude, COVERAGE_RADIUS_M).isNullOrEmpty() -> FsqCoverage.READY
            packs.isNotEmpty() -> FsqCoverage.NOT_INSTALLED
            else -> FsqCoverage.NO_DATA
        }
    }

    /**
     * 中心から半径 radiusM の行を返す（データがない・読めなければ null）
     */
    suspend fun queryNearby(latitude: Double, longitude: Double, radiusM: Double): List<FsqOsPlaces.Row>? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (!isAvailable) return@withLock null
                // 日付変更線をまたぐときは、両側を別々に引く
                val boxes = FsqOsPlaces.boundingBoxes(latitude, longitude, radiusM)
                val manual = if (_manual.value != null) queryAll(boxes, ::queryManual) else null
                if (!manual.isNullOrEmpty() || regions.installed.isEmpty()) return@withLock manual
                val packs = regions.installed.mapNotNull { pack -> queryAll(boxes) { queryPack(pack.file, it) } }
                if (packs.isEmpty()) manual else packs.flatten().distinctBy { it.fsqPlaceId }
            }
        }

    /** 範囲を1つずつ引いてまとめる（1つでも読めなければ null） */
    private fun queryAll(
        boxes: List<FsqOsPlaces.BoundingBox>, query: (FsqOsPlaces.BoundingBox) -> List<FsqOsPlaces.Row>?
    ): List<FsqOsPlaces.Row>? = boxes.flatMap { query(it) ?: return null }.distinctBy { it.fsqPlaceId }

    /** 地域データから引く（読めなければ null） */
    private fun queryPack(file: File, box: FsqOsPlaces.BoundingBox): List<FsqOsPlaces.Row>? = try {
        val modified = file.lastModified()
        val bundle = opened[file]?.takeIf { it.first == modified }?.second
            ?: FsqBundle.open(file).also { opened[file] = modified to it }
        bundle.query(box)
    } catch (e: IOException) {
        Log.w(TAG, "地域データを読めません: ${file.name}", e)
        opened -= file
        null
    }

    private fun queryManual(box: FsqOsPlaces.BoundingBox): List<FsqOsPlaces.Row>? {
        val database = openLocked() ?: return null
        return try {
            database.rawQuery(FsqOsPlaces.NEARBY_SQL, box.args).use { c ->
                buildList {
                    while (c.moveToNext()) {
                        add(
                            FsqOsPlaces.Row(
                                fsqPlaceId = c.getString(0) ?: continue,
                                name = c.getString(1) ?: continue,
                                latitude = c.getDouble(2),
                                longitude = c.getDouble(3),
                                category = if (c.isNull(4)) null else c.getString(4)
                            )
                        )
                    }
                }
            }
        } catch (e: SQLiteException) {
            Log.w(TAG, "FSQ OS Places の検索に失敗: ${e.message}")
            null
        }
    }

    /**
     * ストレージアクセスフレームワークで選んだファイルを取り込む（前のデータと入れ替える）
     */
    suspend fun import(uri: Uri): FsqImportResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val temp = File(dir, FILE_NAME + IMPORTING_SUFFIX)
            temp.delete()
            try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: return@withLock FsqImportResult.Invalid(txt(R.string.couldnt_open_the_file))
                var copied = 0L
                input.use { source ->
                    temp.outputStream().use { out ->
                        val buffer = ByteArray(1024 * 1024)
                        while (true) {
                            val n = source.read(buffer)
                            if (n < 0) break
                            copied += n
                            if (copied > MAX_FILE_BYTES) {
                                return@withLock FsqImportResult.Invalid(txt(R.string.the_file_is_too_large))
                            }
                            out.write(buffer, 0, n)
                        }
                    }
                }
                val problem = validate(temp)
                if (problem != null) return@withLock FsqImportResult.Invalid(problem)
                val info = readInfo(temp) ?: return@withLock FsqImportResult.Invalid(txt(R.string.couldnt_read_the_data))

                closeLocked()
                if (!temp.renameTo(file)) return@withLock FsqImportResult.Invalid(txt(R.string.couldnt_save_the_file))
                _manual.value = info
                FsqImportResult.Imported(info)
            } catch (e: IOException) {
                Log.w(TAG, "FSQ OS Places の取り込みに失敗: ${e.message}")
                FsqImportResult.Invalid("ファイルを読み込めませんでした")
            } finally {
                temp.delete()
            }
        }
    }

    /** 取り込んだデータを消す */
    suspend fun delete() = withContext(Dispatchers.IO) {
        mutex.withLock {
            closeLocked()
            file.delete()
            _manual.value = null
        }
    }

    private fun openLocked(): SQLiteDatabase? {
        db?.let { return it }
        if (!file.exists()) return null
        return try {
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).also { db = it }
        } catch (e: SQLiteException) {
            Log.w(TAG, "FSQ OS Places のデータを開けません: ${e.message}")
            null
        }
    }

    private fun closeLocked() {
        db?.close()
        db = null
    }

    /** 形を確かめる（問題がなければ null、あれば利用者向けの理由） */
    private fun validate(candidate: File): String? = try {
        SQLiteDatabase.openDatabase(candidate.path, null, SQLiteDatabase.OPEN_READONLY).use { database ->
            for ((table, columns) in FsqOsPlaces.REQUIRED_COLUMNS) {
                val found = database.rawQuery("PRAGMA table_info($table)", null).use { c ->
                    buildSet { while (c.moveToNext()) add(c.getString(1)) }
                }
                if (!found.containsAll(columns)) return@use txt(R.string.this_isnt_an_fsq_os_places_file_for_this, table)
            }
            val version = metaValue(database, "schema_version")
            if (version != FsqOsPlaces.SCHEMA_VERSION) {
                return@use txt(R.string.this_file_format_version_isnt_supported, version ?: txt(R.string.unknown))
            }
            null
        }
    } catch (e: SQLiteException) {
        txt(R.string.couldnt_read_it_as_an_sqlite_file)
    }

    private fun readInfo(target: File): FsqDataInfo? {
        if (!target.exists()) return null
        return try {
            SQLiteDatabase.openDatabase(target.path, null, SQLiteDatabase.OPEN_READONLY).use { database ->
                val count = metaValue(database, "row_count")?.toLongOrNull()
                    ?: database.rawQuery("SELECT COUNT(*) FROM places", null).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
                FsqDataInfo(
                    release = metaValue(database, "release"),
                    builtAt = metaValue(database, "built_at"),
                    rowCount = count,
                    country = metaValue(database, "country")
                )
            }
        } catch (e: SQLiteException) {
            Log.w(TAG, "FSQ OS Places のデータを読めません: ${e.message}")
            null
        }
    }

    private fun metaValue(database: SQLiteDatabase, key: String): String? =
        database.rawQuery("SELECT value FROM meta WHERE key = ?", arrayOf(key)).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
        }
}
