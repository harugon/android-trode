package com.harugon.trode.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * 他のアプリから取り込んだ、滞在・移動の区間（今は Google タイムラインの書き出しファイルだけ）
 *
 * 設計思想:
 * - 取り込んだ区間は、測位点と同じ「観測」として残す。確定した日（timeline_days / timeline_items）は判定の結果なので、
 *   滞在の修正・記録の削除・「過去の日にも適用」で作り直される。Google の経路は点がまばらで、TimelineEngine で
 *   作り直すと滞在がほとんど消えてしまうため、作り直すときはこの区間から組み立てる（ImportedTimeline）
 * - 経路の点は raw_locations に provider = IMPORT で入れる（LocationEntity.PROVIDER_IMPORT）
 * - Trode の記録がある日には取り込まない。1日の中身は、Trode の記録か取り込んだ区間のどちらかだけになる
 * - 区間は日の区切りで切り詰めてから保存する（日をまたぐ滞在は、日ごとに1行ずつ）
 *
 * @property source 取り込み元（[SOURCE_GOOGLE_TIMELINE]）
 * @property kind [KIND_VISIT] か [KIND_TRIP]
 * @property latitude / longitude 滞在の場所（移動では null。移動の始点・終点は経路の点として raw_locations に入れる）
 * @property mode 移動手段（MovementMode の名前。滞在では null）
 * @property sourceType 取り込み元での種類をそのまま（移動なら IN_TRAIN など、滞在なら INFERRED_HOME など）。
 *                      移動手段より細かい種類（電車・飛行機など）の表示に使う
 * @property distanceMeters 移動の距離（取り込み元が測ったもの。日の区切りで切ったときは時間で割り振る）
 * @property externalPlaceId 取り込み元での場所の ID（同じ ID の滞在を、同じ場所に割り当てる）
 * @property placeId 割り当てた場所。作り直しても同じ場所になるよう残す（場所が消えていれば位置で当てはめ直す）
 */
@Entity(
    tableName = "imported_segments",
    indices = [Index("startTime"), Index("placeId")]
)
data class ImportedSegmentEntity(
    @PrimaryKey(autoGenerate = true)
    val segmentId: Long = 0,
    val source: String,
    val kind: String,
    val startTime: Long,
    val endTime: Long,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val mode: String? = null,
    val sourceType: String? = null,
    val distanceMeters: Double? = null,
    val externalPlaceId: String? = null,
    val placeId: Long? = null,
    val importedAt: Long
) {
    val isVisit: Boolean get() = kind == KIND_VISIT

    companion object {
        const val SOURCE_GOOGLE_TIMELINE = "GOOGLE_TIMELINE"

        const val KIND_VISIT = "VISIT"
        const val KIND_TRIP = "TRIP"
    }
}

/** 取り込み元の場所の ID と、割り当てた場所 */
data class ImportedPlaceLink(val externalPlaceId: String, val placeId: Long)

/**
 * 取り込んだ記録の概要（設定の「Google タイムラインを取り込む」に出す）
 *
 * @property days 取り込んだ区間のある日の数
 */
data class ImportedSummary(
    val days: Int,
    val visits: Int,
    val trips: Int,
    val firstTime: Long,
    val lastTime: Long,
    val importedAt: Long
)

/**
 * 取り込んだ区間用DAO（書き込みは TimelineMaterializer だけが行う）
 */
@Dao
interface ImportedSegmentDao {

    @Insert
    suspend fun insertAll(segments: List<ImportedSegmentEntity>)

    /**
     * [start]〜[end] に重なる区間
     *
     * 区間は日の区切りで切ってあり、1日の長さは最大でも約50時間（DayBoundaries.MAX_SHIFT_MS）なので、
     * 始まりが3日より前の区間は見ない（始まりの時刻の索引で絞る）。
     */
    @Query(
        "SELECT * FROM imported_segments WHERE startTime BETWEEN :start - 259200000 AND :end AND endTime >= :start " +
                "ORDER BY startTime ASC"
    )
    suspend fun getBetween(start: Long, end: Long): List<ImportedSegmentEntity>

    /** [getBetween] を監視する */
    @Query(
        "SELECT * FROM imported_segments WHERE startTime BETWEEN :start - 259200000 AND :end AND endTime >= :start " +
                "ORDER BY startTime ASC"
    )
    fun observeBetween(start: Long, end: Long): Flow<List<ImportedSegmentEntity>>

    /** [start]〜[end] に始まる区間の、始まりの時刻（区間は日の区切りで切ってあるので、どの日を取り込んだかが分かる） */
    @Query("SELECT startTime FROM imported_segments WHERE startTime BETWEEN :start AND :end")
    suspend fun getStartTimesBetween(start: Long, end: Long): List<Long>

    /** 取り込んだ移動すべて（「ここにいつ来た」の通過の行に、取り込み元の種類を出す） */
    @Query("SELECT * FROM imported_segments WHERE kind = 'TRIP' ORDER BY startTime")
    suspend fun getAllTrips(): List<ImportedSegmentEntity>

    @Query("DELETE FROM imported_segments WHERE segmentId IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM imported_segments")
    suspend fun deleteAll()

    /** 取り込み元の場所の ID ごとの、割り当てた場所（今も残っている場所だけ） */
    @Query(
        "SELECT s.externalPlaceId AS externalPlaceId, MAX(s.placeId) AS placeId FROM imported_segments s " +
                "JOIN places p ON p.placeId = s.placeId WHERE s.externalPlaceId IS NOT NULL GROUP BY s.externalPlaceId"
    )
    suspend fun getPlaceLinks(): List<ImportedPlaceLink>

    /** 取り込み元で [types] の種類だった滞在を割り当てた場所 */
    @Query("SELECT DISTINCT placeId FROM imported_segments WHERE placeId IS NOT NULL AND kind = 'VISIT' AND sourceType IN (:types)")
    suspend fun getPlaceIdsOfTypes(types: List<String>): List<Long>

    /** 取り込んだ区間のある、保存した日 */
    @Query(
        "SELECT * FROM timeline_days d WHERE EXISTS " +
                "(SELECT 1 FROM imported_segments s WHERE s.startTime BETWEEN d.dayStart AND d.dayEnd) ORDER BY d.dayStart ASC"
    )
    suspend fun getImportedDays(): List<TimelineDayEntity>

    /** 取り込んだ記録の概要（なければ null） */
    @Query(
        "SELECT * FROM (SELECT (SELECT COUNT(*) FROM timeline_days d WHERE EXISTS " +
                "(SELECT 1 FROM imported_segments s WHERE s.startTime BETWEEN d.dayStart AND d.dayEnd)) AS days, " +
                "SUM(CASE WHEN kind = 'VISIT' THEN 1 ELSE 0 END) AS visits, SUM(CASE WHEN kind = 'TRIP' THEN 1 ELSE 0 END) AS trips, " +
                "MIN(startTime) AS firstTime, MAX(endTime) AS lastTime, MAX(importedAt) AS importedAt FROM imported_segments) " +
                "WHERE importedAt IS NOT NULL"
    )
    fun observeSummary(): Flow<ImportedSummary?>
}
