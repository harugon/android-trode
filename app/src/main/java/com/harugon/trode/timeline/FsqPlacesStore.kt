package com.harugon.trode.timeline

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.util.Log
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

/** 同梱した、または取り込んだ FSQ OS Places のデータの概要 */
data class FsqDataInfo(val release: String?, val builtAt: String?, val rowCount: Long, val bundled: Boolean = false)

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
 * 端末内の FSQ OS Places。手動で取り込んだ SQLite を優先し、なければ [FsqBundle] を使う。
 *
 * - 取り込んだファイルは noBackupFilesDir に置く（大きく、配布元からいつでも作り直せるので、バックアップや機種変更の引き継ぎに含めない）
 * - 取り込みは別名に写して形を確かめてから入れ替える（途中で失敗しても前のデータが残る）
 * - 検索は読み取り専用で開き、端末の中だけで行う（位置を外に送らない）
 */
@Singleton
class FsqPlacesStore @Inject constructor(@ApplicationContext private val context: Context) {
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

    private val bundledInfo = try {
        FsqBundle.info(context.assets)
    } catch (e: IOException) {
        Log.w(TAG, "同梱の FSQ OS Places を確認できません", e)
        null
    }
    private val bundle by lazy { FsqBundle.open(context.assets) }
    private val _info = MutableStateFlow(readInfo(file) ?: bundledInfo)

    /** 有効なデータの概要（同梱と取り込みの両方がなければ null） */
    val info: StateFlow<FsqDataInfo?> = _info.asStateFlow()

    /** 同梱データまたは手動で取り込んだデータを使えるか */
    val isAvailable: Boolean get() = _info.value != null

    /**
     * その場所を端末内のデータで調べられるか
     *
     * @param country 場所のある国（ISO 3166-1 の2文字）。海の上などで分からなければ null
     */
    suspend fun coverage(country: String?, latitude: Double, longitude: Double): FsqCoverage = when {
        country == null || country == CountryMap.JAPAN -> if (isAvailable) FsqCoverage.READY else FsqCoverage.NOT_INSTALLED
        // 自分で作ったデータを取り込んだときは、どの国のものか分からないので、近くに施設があるかで決める
        _info.value?.bundled == false && !queryNearby(latitude, longitude, COVERAGE_RADIUS_M).isNullOrEmpty() -> FsqCoverage.READY
        else -> FsqCoverage.NO_DATA
    }

    /**
     * 中心から半径 radiusM の行を返す（データがない・読めなければ null）
     */
    suspend fun queryNearby(latitude: Double, longitude: Double, radiusM: Double): List<FsqOsPlaces.Row>? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (_info.value?.bundled == true) {
                    return@withLock try {
                        bundle.query(FsqOsPlaces.boundingBox(latitude, longitude, radiusM))
                    } catch (e: IOException) {
                        Log.w(TAG, "同梱の FSQ OS Places を読めません", e)
                        null
                    }
                }
                val database = openLocked() ?: return@withLock null
                try {
                    val box = FsqOsPlaces.boundingBox(latitude, longitude, radiusM)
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
                    ?: return@withLock FsqImportResult.Invalid("ファイルを開けませんでした")
                var copied = 0L
                input.use { source ->
                    temp.outputStream().use { out ->
                        val buffer = ByteArray(1024 * 1024)
                        while (true) {
                            val n = source.read(buffer)
                            if (n < 0) break
                            copied += n
                            if (copied > MAX_FILE_BYTES) {
                                return@withLock FsqImportResult.Invalid("ファイルが大きすぎます")
                            }
                            out.write(buffer, 0, n)
                        }
                    }
                }
                val problem = validate(temp)
                if (problem != null) return@withLock FsqImportResult.Invalid(problem)
                val info = readInfo(temp) ?: return@withLock FsqImportResult.Invalid("データを読めませんでした")

                closeLocked()
                if (!temp.renameTo(file)) return@withLock FsqImportResult.Invalid("ファイルを保存できませんでした")
                _info.value = info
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
            _info.value = bundledInfo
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
                if (!found.containsAll(columns)) return@use "FSQ OS Places の端末用ファイルではありません（$table の列が足りません）"
            }
            val version = metaValue(database, "schema_version")
            if (version != FsqOsPlaces.SCHEMA_VERSION) {
                return@use "ファイルの形の版（${version ?: "不明"}）に対応していません。tools/fsq の手順で作り直してください"
            }
            null
        }
    } catch (e: SQLiteException) {
        "SQLite のファイルとして読めませんでした"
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
                    rowCount = count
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
