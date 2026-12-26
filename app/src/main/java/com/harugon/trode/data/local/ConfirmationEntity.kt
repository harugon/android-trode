package com.harugon.trode.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * ユーザーが「正しい」と確かめた印（記録の品質の候補と、1日まとめての確認）
 *
 * 記録・判定・修正は変えず、確かめたことだけを残す。始まりの時刻だけで付け先を決めると、作り直しや境目の修正のあとに
 * 違う区間へ付いてしまうので、種類・時刻の範囲・場所や移動手段で持ち、表示のたびに同じ区間かを確かめる（Confirmations）。
 *
 * @property target [VISIT] / [TRIP] / [DAY]、または途切れなど区間ではない候補の種類（QualityKind の名前）
 * @property localDate 確かめたときの日付（EPOCH DAY。1日分をまとめて取り消すのに使う）
 * @property placeId 滞在の場所（[VISIT] だけ。場所が決まっていなければ null）
 * @property mode 移動手段（[TRIP] だけ。MovementMode の名前）
 */
@Entity(tableName = "confirmations", indices = [Index("startTime"), Index("localDate")])
data class ConfirmationEntity(
    @PrimaryKey(autoGenerate = true)
    val confirmationId: Long = 0,
    val target: String,
    val localDate: Long,
    val startTime: Long,
    val endTime: Long,
    val placeId: Long? = null,
    val mode: String? = null,
    val createdAt: Long
) {
    companion object {
        const val VISIT = "VISIT"
        const val TRIP = "TRIP"

        /** 1日まとめて確かめた印（中の滞在・移動も1行ずつ残し、判定が変わったら気づけるようにする） */
        const val DAY = "DAY"
    }
}

/** 確認済みの印用DAO */
@Dao
interface ConfirmationDao {
    @Insert
    suspend fun insertAll(confirmations: List<ConfirmationEntity>): List<Long>

    /** [start]〜[end] にかかる印（付けた順） */
    @Query("SELECT * FROM confirmations WHERE endTime >= :start AND startTime <= :end ORDER BY createdAt, confirmationId")
    fun observeBetween(start: Long, end: Long): Flow<List<ConfirmationEntity>>

    @Query("SELECT * FROM confirmations WHERE endTime >= :start AND startTime <= :end ORDER BY createdAt, confirmationId")
    suspend fun getBetween(start: Long, end: Long): List<ConfirmationEntity>

    @Query("DELETE FROM confirmations WHERE confirmationId IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM confirmations WHERE localDate = :localDate")
    suspend fun deleteForDate(localDate: Long)

    /** 記録を消した範囲に重なる印を消す（いつどこにいたかを表すため。その日をまとめて確かめた印も外れる） */
    @Query("DELETE FROM confirmations WHERE endTime > :start AND startTime < :end")
    suspend fun deleteOverlapping(start: Long, end: Long)

    @Query("DELETE FROM confirmations WHERE placeId = :placeId")
    suspend fun deleteForPlace(placeId: Long)

    @Query("DELETE FROM confirmations")
    suspend fun deleteAll()
}
