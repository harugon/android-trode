package com.harugon.trode.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * ユーザーの編集の記録（取り消しのため）
 *
 * 場所の名前を変える・滞在や移動手段を直す・写真を外す、などの編集を1件ずつ残す（記録の削除は取り消せない印として残す）。
 * [payload] には取り消しに必要な「編集前の状態」を JSON で持つ（形は [kind] ごとに EditPayloads で決める）。
 * 取り消したら [undoneAt] を入れ、記録自体は残す（履歴の画面で「取り消し済み」と分かるように）。
 *
 * @property kind 編集の種類（EditKind の名前）
 * @property summary 履歴の画面に出す説明（例: 「駅前のカフェ」を「渋谷駅」にした）
 */
@Entity(
    tableName = "edit_history",
    indices = [Index("createdAt")]
)
data class EditHistoryEntity(
    @PrimaryKey(autoGenerate = true)
    val editId: Long = 0,
    val kind: String,
    val summary: String,
    val payload: String,
    val createdAt: Long,
    val undoneAt: Long? = null
)

@Dao
interface EditHistoryDao {

    @Insert
    suspend fun insert(edit: EditHistoryEntity): Long

    @Query("SELECT * FROM edit_history WHERE editId = :editId")
    suspend fun get(editId: Long): EditHistoryEntity?

    /** 新しい順 */
    @Query("SELECT * FROM edit_history ORDER BY createdAt DESC, editId DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<EditHistoryEntity>>

    /** [since] より後の、取り消していない編集（取り消してよいかの確認に使う） */
    @Query("SELECT * FROM edit_history WHERE editId > :afterEditId AND undoneAt IS NULL ORDER BY editId ASC")
    suspend fun getActiveAfter(afterEditId: Long): List<EditHistoryEntity>

    @Query("UPDATE edit_history SET undoneAt = :undoneAt WHERE editId = :editId")
    suspend fun markUndone(editId: Long, undoneAt: Long)

    @Query("SELECT * FROM edit_history WHERE kind = :kind")
    suspend fun getByKind(kind: String): List<EditHistoryEntity>

    @Query("DELETE FROM edit_history WHERE editId IN (:editIds)")
    suspend fun deleteByIds(editIds: List<Long>)

    /** 古い記録を消す（新しい [keep] 件だけ残す） */
    @Query("DELETE FROM edit_history WHERE editId NOT IN (SELECT editId FROM edit_history ORDER BY editId DESC LIMIT :keep)")
    suspend fun trim(keep: Int)

    @Query("DELETE FROM edit_history")
    suspend fun deleteAll()
}
