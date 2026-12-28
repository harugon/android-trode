package com.harugon.trode.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * ユーザーが「正しい」「正しくない」とした印（記録の確認の候補・1日まとめての確認・滞在の詳細。画面では「合っている」「現在の候補ではない」と書く）
 *
 * 記録・判定・修正は変えず、確かめたことだけを残す。始まりの時刻だけで付け先を決めると、作り直しや境目の修正のあとに
 * 違う区間へ付いてしまうので、種類・時刻の範囲・場所や移動手段で持ち、表示のたびに同じ区間かを確かめる（Confirmations）。
 *
 * 滞在の場所の「正しい」（[VISIT]）と「正しくない」（[VISIT_NOT]）は、次からの場所の選び方にも生かす（PlaceFeedback）。
 * 1日まとめて確かめた滞在（[DAY_VISIT]）は、1つずつ見たとは限らないので、その滞在の場所を変えないことにだけ使う。
 *
 * @property target [VISIT] / [VISIT_NOT] / [TRIP] / [DAY] / [DAY_VISIT] / [DAY_TRIP] / [SKIP_VISIT] / [SKIP_TRIP]、または途切れなど区間ではない候補の種類（QualityKind の名前）
 * @property localDate 確かめたときの日付（EPOCH DAY。1日分をまとめて取り消すのに使う）
 * @property placeId 滞在の場所（[VISIT]・[DAY_VISIT]・[VISIT_NOT] だけ。場所が決まっていなければ null）
 * @property mode 移動手段（[TRIP]・[DAY_TRIP] だけ。MovementMode の名前）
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

        /** この滞在の場所は [placeId] ではない（この滞在には、その場所を当てはめない） */
        const val VISIT_NOT = "VISIT_NOT"
        const val TRIP = "TRIP"

        /** 1日まとめて確かめた印（中の滞在・移動も [DAY_VISIT]・[DAY_TRIP] で1行ずつ残し、判定が変わったら気づけるようにする） */
        const val DAY = "DAY"
        const val DAY_VISIT = "DAY_VISIT"
        const val DAY_TRIP = "DAY_TRIP"

        /** 「今回は保留する」とした滞在・移動（正しいとも正しくないともしていないので、判定にも場所の選び方にも使わない） */
        const val SKIP_VISIT = "SKIP_VISIT"
        const val SKIP_TRIP = "SKIP_TRIP"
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

    /** 1日まとめて確かめた印を消す（1つずつ付けた「正しい」「正しくない」「今回は保留する」は残す） */
    @Query("DELETE FROM confirmations WHERE localDate = :localDate AND target IN ('${ConfirmationEntity.DAY}', '${ConfirmationEntity.DAY_VISIT}', '${ConfirmationEntity.DAY_TRIP}')")
    suspend fun deleteForDate(localDate: Long)

    /** 記録を消した範囲に重なる印を消す（いつどこにいたかを表すため。その日をまとめて確かめた印も外れる） */
    @Query("DELETE FROM confirmations WHERE endTime > :start AND startTime < :end")
    suspend fun deleteOverlapping(start: Long, end: Long)

    @Query("DELETE FROM confirmations WHERE placeId = :placeId")
    suspend fun deleteForPlace(placeId: Long)

    @Query("DELETE FROM confirmations")
    suspend fun deleteAll()
}
