package com.harugon.trode.data.local

import com.harugon.trode.timeline.Flights
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** 測位品質の確認用。連続した却下を見分けるため、採用した点も時刻だけ読む。 */
data class QualityFix(val fixTime: Long, val rejectReason: String?)

/**
 * Raw位置ログ用DAO
 *
 * 設計思想:
 * - fixTime をベースにした時間範囲クエリを提供（タイムラインは時刻の範囲で AR と組み合わせる）
 * - 列 shouldSave（LocationEntity.isAdopted）で採用・非採用を区別
 * - 取り込んだ点（provider = 'IMPORT'）は採用した点として読めるが、「この端末で測ったか」を見るもの
 *   （最後の測位・記録の途切れ・取り込んでよい日か）からは除く
 *
 * 命名: Flow を返すものは observe*、1回読むものは get*、時刻の範囲は *Between(start, end)（両端を含む）。
 */
@Dao
interface LocationDao {
    /**
     * 位置データを保存
     */
    @Insert
    suspend fun insert(location: LocationEntity): Long

    /**
     * まとめて保存する（1つのトランザクションで、全部か、まったく保存しないか）
     *
     * @return 行の ID（渡した順）
     */
    @Insert
    suspend fun insertAll(locations: List<LocationEntity>): List<Long>

    /**
     * 却下済みの点を採用に戻す（参照点の再設定で、実は正しかったと判明した場合）
     */
    @Query("UPDATE raw_locations SET shouldSave = 1, rejectReason = NULL WHERE rawId = :rawId")
    suspend fun markAdopted(rawId: Long)

    /**
     * 採用された位置を監視する（時間範囲）
     */
    @Query("SELECT * FROM raw_locations WHERE fixTime BETWEEN :startTime AND :endTime AND shouldSave = 1 ORDER BY fixTime ASC")
    fun observeAdoptedLocationsBetween(startTime: Long, endTime: Long): Flow<List<LocationEntity>>

    /**
     * 採用された位置を取得（時間範囲）
     */
    @Query("SELECT * FROM raw_locations WHERE fixTime BETWEEN :startTime AND :endTime AND shouldSave = 1 ORDER BY fixTime ASC")
    suspend fun getAdoptedLocationsBetween(startTime: Long, endTime: Long): List<LocationEntity>

    /**
     * 却下した点も含めた全ての点（保存時の判定ごとの分析など、診断に使う）
     */
    @Query("SELECT * FROM raw_locations WHERE fixTime BETWEEN :startTime AND :endTime ORDER BY fixTime ASC")
    suspend fun getAllLocationsBetween(startTime: Long, endTime: Long): List<LocationEntity>

    @Query("SELECT fixTime, rejectReason FROM raw_locations WHERE fixTime BETWEEN :start AND :end ORDER BY fixTime, rawId")
    fun observeQualityFixes(start: Long, end: Long): Flow<List<QualityFix>>

    /**
     * 最新の位置を取得（却下した点を含む。取り込んだ点は除く）
     */
    @Query("SELECT * FROM raw_locations WHERE provider != 'IMPORT' ORDER BY fixTime DESC LIMIT 1")
    suspend fun getLatestLocation(): LocationEntity?

    /**
     * 測位の時刻（却下した点も含む。記録の途切れを見つけるのに使う。取り込んだ点は、記録が動いていた証拠にならないので除く）
     */
    @Query("SELECT fixTime FROM raw_locations WHERE fixTime BETWEEN :startTime AND :endTime AND provider != 'IMPORT' ORDER BY fixTime ASC")
    fun observeFixTimesBetween(startTime: Long, endTime: Long): Flow<List<Long>>

    /**
     * 精度不足で却下された粗い測位を監視する（地下鉄などの移動推定の根拠に使う）
     *
     * ワープや時刻の問題で却下された点は含めない（位置そのものが信用できないため）。
     * 'POOR_ACCURACY' は RejectReason.POOR_ACCURACY の名前（rejectReason 列には enum の名前を保存している）。
     */
    @Query(
        "SELECT * FROM raw_locations WHERE fixTime BETWEEN :startTime AND :endTime " +
                "AND shouldSave = 0 AND rejectReason = 'POOR_ACCURACY' AND accuracy <= :maxAccuracy " +
                "ORDER BY fixTime ASC"
    )
    fun observeCoarseLocations(startTime: Long, endTime: Long, maxAccuracy: Float): Flow<List<LocationEntity>>

    /** [observeCoarseLocations] を1回読む */
    @Query(
        "SELECT * FROM raw_locations WHERE fixTime BETWEEN :startTime AND :endTime " +
                "AND shouldSave = 0 AND rejectReason = 'POOR_ACCURACY' AND accuracy <= :maxAccuracy " +
                "ORDER BY fixTime ASC"
    )
    suspend fun getCoarseLocations(startTime: Long, endTime: Long, maxAccuracy: Float): List<LocationEntity>

    /**
     * 最も古い採用された位置を取得（全期間エクスポート・確定処理の開始日に使う。取り込んだ点も含む）
     */
    @Query("SELECT * FROM raw_locations WHERE shouldSave = 1 ORDER BY fixTime ASC LIMIT 1")
    suspend fun getEarliestAdoptedLocation(): LocationEntity?

    /** 採用された位置の数を監視する（記録が増えた・消えたことだけを知りたいとき。中身は読まない） */
    @Query("SELECT COUNT(*) FROM raw_locations WHERE fixTime BETWEEN :startTime AND :endTime AND shouldSave = 1")
    fun observeAdoptedCountBetween(startTime: Long, endTime: Long): Flow<Int>

    /**
     * 最新の採用された位置を取得（取り込んだ点は除く）
     */
    @Query("SELECT * FROM raw_locations WHERE shouldSave = 1 AND provider != 'IMPORT' ORDER BY fixTime DESC LIMIT 1")
    suspend fun getLatestAdoptedLocation(): LocationEntity?

    /** [time] より前の、この端末で測って採用した最後の位置（飛行機に乗る前の点を探す） */
    @Query("SELECT * FROM raw_locations WHERE fixTime < :time AND shouldSave = 1 AND provider != 'IMPORT' ORDER BY fixTime DESC LIMIT 1")
    suspend fun getAdoptedBefore(time: Long): LocationEntity?

    /** [time] より後の、この端末で測って採用した最初の位置（飛行機で着いた後の点を探す） */
    @Query("SELECT * FROM raw_locations WHERE fixTime > :time AND shouldSave = 1 AND provider != 'IMPORT' ORDER BY fixTime ASC LIMIT 1")
    suspend fun getAdoptedAfter(time: Long): LocationEntity?

    /** この端末で測って採用した位置が、[startTime]〜[endTime] に1つでもあるか（あればその日には取り込まない） */
    @Query(
        "SELECT EXISTS (SELECT 1 FROM raw_locations WHERE fixTime BETWEEN :startTime AND :endTime " +
                "AND shouldSave = 1 AND provider != 'IMPORT')"
    )
    suspend fun hasRecordedBetween(startTime: Long, endTime: Long): Boolean

    /** この端末で測って採用した、最も古い位置の時刻（なければ null） */
    @Query("SELECT MIN(fixTime) FROM raw_locations WHERE shouldSave = 1 AND provider != 'IMPORT'")
    suspend fun getEarliestRecordedTime(): Long?

    /** 取り込んだ点を消す（時間範囲。同じ日を取り込み直すとき） */
    @Query("DELETE FROM raw_locations WHERE fixTime BETWEEN :startTime AND :endTime AND provider = 'IMPORT'")
    suspend fun deleteImportedBetween(startTime: Long, endTime: Long)

    /** 取り込んだ点をすべて消す */
    @Query("DELETE FROM raw_locations WHERE provider = 'IMPORT'")
    suspend fun deleteImported()

    /**
     * 特定の時間範囲の位置を削除（fixTimeベース）
     */
    @Query("DELETE FROM raw_locations WHERE fixTime BETWEEN :startTime AND :endTime")
    suspend fun deleteLocationsBetween(startTime: Long, endTime: Long)

    /**
     * 全ての位置データを削除
     */
    @Query("DELETE FROM raw_locations")
    suspend fun deleteAll()
}

/**
 * 1日のタイムラインの計算に使う、採用した位置（日の前後の余裕を含めた [loadStart]〜[loadEnd]）
 *
 * 余裕より長い便に乗った日は、範囲の外の離陸前・着陸後の点も足す（[Flights.withEdges]）。
 */
suspend fun LocationDao.getDayLocations(loadStart: Long, loadEnd: Long): List<LocationEntity> =
    withFlightEdges(getAdoptedLocationsBetween(loadStart, loadEnd), loadStart, loadEnd)

suspend fun LocationDao.withFlightEdges(locations: List<LocationEntity>, loadStart: Long, loadEnd: Long): List<LocationEntity> =
    Flights.withEdges(locations, loadStart, loadEnd, ::getAdoptedBefore, ::getAdoptedAfter)
