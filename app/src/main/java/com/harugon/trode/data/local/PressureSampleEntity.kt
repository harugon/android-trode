package com.harugon.trode.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * 気圧センサー（TYPE_PRESSURE）の値（位置の記録中だけ。PressureRecorder）
 *
 * 10秒ごとの平均を、前に残した値から変わったとき（0.05hPa、高さで約0.4m）と、変わらなくても5分ごとに残す
 * （PressureSampleThrottle）。保存した点を時刻で結べば、高さの変わり方が分かる（気圧 0.1hPa ≒ 高さ 0.84m）。
 * 端末ごとに数 hPa のずれがあり、天気でも変わるので、値そのものより短い時間の変わり方（階段・エレベーター・
 * 地下・坂）を見るのに使う。判定では、位置の取れない空白の間に地下にいたか（地下鉄の推定の証拠。PressureEvidence）、滞在の中で階を移ったか（StayLevels）、
 * 前に選んだ店と同じ高さか（PlaceContext）に使う。端末の中にだけ残し、外へは送らない。
 *
 * @property time その値を測った時刻（平均した値の時刻の平均。センサーの時刻を epoch ミリ秒に直したもの）
 * @property elapsedMs [time] の起動からの時刻（ミリ秒）
 * @property receivedAt アプリが値を受け取った時刻（センサーがまとめて届けたときは time より遅い）
 * @property pressure 気圧（hPa。[sampleCount] 回の値の平均）
 * @property sampleCount 平均した値の数
 * @property sessionId センサーを登録した時刻（同じ登録の中の値は続けて受け取っている）
 */
@Entity(
    tableName = "pressure_samples",
    indices = [Index("time")]
)
data class PressureSampleEntity(
    @PrimaryKey(autoGenerate = true)
    val sampleId: Long = 0,
    val time: Long,
    val elapsedMs: Long,
    val receivedAt: Long,
    val pressure: Float,
    val sampleCount: Int,
    val sessionId: Long
)

/** 気圧の値の DAO（足すのは PressureSampleStore から。記録の削除と重ならないようにする） */
@Dao
interface PressureSampleDao {

    @Insert
    suspend fun insert(sample: PressureSampleEntity): Long

    @Query("DELETE FROM pressure_samples WHERE sampleId = :sampleId")
    suspend fun delete(sampleId: Long)

    @Query("SELECT * FROM pressure_samples WHERE time BETWEEN :startTime AND :endTime ORDER BY time ASC, sampleId ASC")
    suspend fun getBetween(startTime: Long, endTime: Long): List<PressureSampleEntity>

    /** 気圧の値（保存されるたびに流し直す。遅れて届いた気圧でタイムラインを計算し直すきっかけに使う） */
    @Query("SELECT * FROM pressure_samples WHERE time BETWEEN :startTime AND :endTime ORDER BY time ASC, sampleId ASC")
    fun observeBetween(startTime: Long, endTime: Long): Flow<List<PressureSampleEntity>>

    @Query("DELETE FROM pressure_samples WHERE time BETWEEN :startTime AND :endTime")
    suspend fun deleteBetween(startTime: Long, endTime: Long)

    @Query("DELETE FROM pressure_samples")
    suspend fun deleteAll()
}
