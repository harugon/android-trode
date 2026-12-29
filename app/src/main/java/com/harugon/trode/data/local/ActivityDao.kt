package com.harugon.trode.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * アクティビティイベント用DAO
 *
 * 設計思想:
 * - detectedAt をベースにした時間範囲クエリを提供（タイムラインは時刻の範囲で位置と組み合わせる）
 * - 同じ eventId で複数のサンプルを保持可能
 *
 * 命名: Flow を返すものは observe*、1回読むものは get*、時刻の範囲は *Between(start, end)（両端を含む）。
 */
@Dao
interface ActivityDao {
    /**
     * アクティビティを保存
     * sampleId は自動生成されるため、同じ eventId でも複数のサンプルを保持可能
     */
    @Insert
    suspend fun insert(activity: ActivityEntity)

    /**
     * まとめて保存する（1つのトランザクションで、全部か、まったく保存しないか）
     *
     * @return 行の ID（渡した順）
     */
    @Insert
    suspend fun insertAll(activities: List<ActivityEntity>): List<Long>

    /**
     * 特定の時間範囲のアクティビティを監視する（detectedAtベース）
     */
    @Query("SELECT * FROM activity_events WHERE detectedAt BETWEEN :startTime AND :endTime ORDER BY detectedAt ASC")
    fun observeActivitiesBetween(startTime: Long, endTime: Long): Flow<List<ActivityEntity>>

    /**
     * 特定の時間範囲のアクティビティを取得（detectedAtベース）
     */
    @Query("SELECT * FROM activity_events WHERE detectedAt BETWEEN :startTime AND :endTime ORDER BY detectedAt ASC")
    suspend fun getActivitiesBetween(startTime: Long, endTime: Long): List<ActivityEntity>

    /**
     * 特定の時間範囲のアクティビティを削除（detectedAtベース）
     */
    @Query("DELETE FROM activity_events WHERE detectedAt BETWEEN :startTime AND :endTime")
    suspend fun deleteActivitiesBetween(startTime: Long, endTime: Long)

    /**
     * 全てのアクティビティを削除
     */
    @Query("DELETE FROM activity_events")
    suspend fun deleteAll()
}
