package com.harugon.trode.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * 写真の紐付けの修正
 *
 * 写真は撮影時刻でタイムラインの区間に自動で結びつける（端末の写真を読むだけで、ここには保存しない）。
 * ここに残すのはユーザーの修正だけ:
 * - EXCLUDE: この写真をタイムラインに出さない（自動の紐付けを外した。次の自動処理でも付け直さない）
 * - ATTACH: 写真選択から追加した写真を、[startTime]〜[endTime] の滞在に付ける（撮影時刻に関係なく）
 *
 * 写真そのものはアプリに取り込まず、端末の写真への参照（[uri]）だけを持つ。写真が消されたら表示から消えるだけ。
 *
 * @property uri 写真の content URI（MediaStore の URI、または写真選択の URI）
 * @property kind EXCLUDE / ATTACH
 * @property takenAt 撮影時刻（分かれば。ATTACH の並び順に使う）
 */
@Entity(
    tableName = "photo_overrides",
    indices = [Index("uri"), Index("startTime")]
)
data class PhotoOverrideEntity(
    @PrimaryKey(autoGenerate = true)
    val overrideId: Long = 0,
    val uri: String,
    val kind: String,
    val takenAt: Long? = null,
    val startTime: Long? = null,
    val endTime: Long? = null,
    val placeId: Long? = null,
    val createdAt: Long
) {
    companion object {
        const val KIND_EXCLUDE = "EXCLUDE"
        const val KIND_ATTACH = "ATTACH"
    }
}

@Dao
interface PhotoOverrideDao {

    @Insert
    suspend fun insert(override: PhotoOverrideEntity): Long

    @Insert
    suspend fun insertAll(overrides: List<PhotoOverrideEntity>)

    @Query("SELECT * FROM photo_overrides")
    fun observeAll(): Flow<List<PhotoOverrideEntity>>

    @Query("SELECT * FROM photo_overrides")
    suspend fun getAll(): List<PhotoOverrideEntity>

    @Query("SELECT * FROM photo_overrides WHERE uri = :uri")
    suspend fun getForUri(uri: String): List<PhotoOverrideEntity>

    @Query("DELETE FROM photo_overrides WHERE uri = :uri")
    suspend fun deleteForUri(uri: String)

    @Query("DELETE FROM photo_overrides WHERE overrideId IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    /** [startTime]〜[endTime] の滞在に追加した写真の紐付けを消す（記録の削除と一緒に） */
    @Query("DELETE FROM photo_overrides WHERE kind = 'ATTACH' AND startTime < :endTime AND endTime > :startTime")
    suspend fun deleteAttachedBetween(startTime: Long, endTime: Long)

    @Query("DELETE FROM photo_overrides")
    suspend fun deleteAll()
}
