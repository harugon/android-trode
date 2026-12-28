package com.harugon.trode.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * 鉄道の乗りつぶしで、ユーザーが決めたこと（この路線に乗った・鉄道ではない）
 *
 * 乗った区間そのものは保存せず、記録と同梱の線路から毎回求める（記録を消したり直したりすると、塗りも変わる）。
 * 残すのは、記録だけでは分からないところをユーザーが決めた結果だけ。移動手段の修正と同じく時刻の範囲で持ち、
 * 範囲の大半が重なる移動に当てはめる。同じ移動に2つ以上あれば、新しいほうを使う。
 *
 * 答えは次の4つ。はじめの2つは、次の路線の選び方にも生かす（RailLearning）:
 * - この路線で正しい: [accepted] = true、[route] = 路線と区間
 * - 鉄道だが、この路線ではない: [accepted] = false、[route] = 印（[wrongLine]）+ 路線と区間
 * - 鉄道ではない（同じ区間のほかの移動も）: [accepted] = false、[route] = 路線と区間
 * - この移動だけを外す: [accepted] = false、[route] = 空文字（ほかの移動には当てはめない）
 *
 * @property accepted [route] に乗った（false なら鉄道ではない・この路線ではない）
 * @property route 路線と区間（RailRides.key の形式）。同じ区間のほかの移動にも当てはめる
 */
@Entity(tableName = "rail_decisions", indices = [Index("startTime")])
data class RailDecisionEntity(
    @PrimaryKey(autoGenerate = true)
    val decisionId: Long = 0,
    val startTime: Long,
    val endTime: Long,
    val accepted: Boolean,
    val route: String,
    val createdAt: Long
) {
    /** 答えの種類（[accepted] と [route] の形を読み解くのは、ここだけにする） */
    enum class Answer { CORRECT, WRONG_LINE, NOT_RAIL, NOT_THIS_RIDE }

    val answer: Answer
        get() = when {
            route.isEmpty() -> Answer.NOT_THIS_RIDE
            accepted -> Answer.CORRECT
            route.startsWith(WRONG_LINE) -> Answer.WRONG_LINE
            else -> Answer.NOT_RAIL
        }

    /** 答えた路線と区間（この移動だけを外したなら空） */
    val line: String get() = route.removePrefix(WRONG_LINE)

    companion object {
        /** 「この路線ではない」とした [route] の頭に付ける印（路線の名前には使われない文字） */
        private const val WRONG_LINE = "!"

        /** 「この路線ではない」と残すときの [route] */
        fun wrongLine(line: String): String = WRONG_LINE + line
    }
}

/** 鉄道の乗りつぶしの決定用DAO */
@Dao
interface RailDecisionDao {
    @Insert
    suspend fun insert(decision: RailDecisionEntity): Long

    /** まとめて残す（この路線ではない・こちらの路線だった、を一緒に答えたとき） */
    @Insert
    suspend fun insertAll(decisions: List<RailDecisionEntity>): List<Long>

    @Query("SELECT * FROM rail_decisions ORDER BY createdAt, decisionId")
    fun observeAll(): Flow<List<RailDecisionEntity>>

    @Query("DELETE FROM rail_decisions WHERE decisionId IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    /** 記録を消した範囲に重なる決定を消す（どの路線に乗ったかを表すため） */
    @Query("DELETE FROM rail_decisions WHERE endTime > :start AND startTime < :end")
    suspend fun deleteOverlapping(start: Long, end: Long)

    @Query("DELETE FROM rail_decisions")
    suspend fun deleteAll()
}
