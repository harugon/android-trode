package com.harugon.trode.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * 住所キャッシュ用DAO
 *
 * 設計思想:
 * - eventIdで1:1の関係（UPSERT動作）
 * - 取得失敗時はnull行を作らない
 * - 場所（places）の住所の補完で、位置（矩形）で引いて再利用する
 */
@Dao
interface EventGeocodeDao {
    /**
     * 住所キャッシュを保存（同一eventIdは上書き）
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(geocode: EventGeocodeEntity)

    /**
     * 指定した矩形範囲内の住所キャッシュを取得（場所の住所補完用）
     */
    @Query(
        "SELECT * FROM event_geocode WHERE latitude BETWEEN :minLat AND :maxLat " +
                "AND longitude BETWEEN :minLon AND :maxLon ORDER BY generatedAt DESC"
    )
    suspend fun getGeocodesInBox(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double): List<EventGeocodeEntity>

    /**
     * 最新の住所キャッシュの座標を取得（レート制限用）
     */
    @Query("SELECT latitude, longitude, generatedAt FROM event_geocode ORDER BY generatedAt DESC LIMIT 1")
    suspend fun getLatestGeocodeLocation(): GeocodeLocationInfo?

    /**
     * 全ての住所キャッシュを削除
     */
    @Query("DELETE FROM event_geocode WHERE fixTime BETWEEN :startTime AND :endTime")
    suspend fun deleteBetween(startTime: Long, endTime: Long)

    @Query("DELETE FROM event_geocode")
    suspend fun deleteAll()
}

/**
 * レート制限チェック用のデータクラス
 */
data class GeocodeLocationInfo(
    val latitude: Double,
    val longitude: Double,
    val generatedAt: Long
)
