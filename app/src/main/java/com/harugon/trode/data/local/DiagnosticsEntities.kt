package com.harugon.trode.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * 記録に関わる出来事（記録の開始・停止、端末の起動、アプリの終了理由、記録を止める設定の検出）
 *
 * タイムラインの「記録なし」や、1日の記録の途切れに理由を添えるのに使う（RecordingGaps）。
 * 端末の中にだけ残し、外へは送らない。
 *
 * @property type RecordingEventType の名前
 * @property detail 補足（終了理由の説明、検出した設定の名前など）
 */
@Entity(
    tableName = "recording_events",
    indices = [Index("time")]
)
data class RecordingEventEntity(
    @PrimaryKey(autoGenerate = true)
    val eventId: Long = 0,
    val time: Long,
    val type: String,
    val detail: String? = null
)

/**
 * 電池残量の記録（電池の減り方を見るため。端末の中にだけ残す）
 *
 * @property level 残量（%）
 * @property charging 充電中
 * @property recording 位置の記録が有効
 */
@Entity(
    tableName = "battery_samples",
    indices = [Index("time")]
)
data class BatterySampleEntity(
    @PrimaryKey(autoGenerate = true)
    val sampleId: Long = 0,
    val time: Long,
    val level: Int,
    val charging: Boolean,
    val recording: Boolean
)

/**
 * 端末本体の歩数センサー（TYPE_STEP_COUNTER）の値（設定でオフにしていなければ記録する。初期値はオン）
 *
 * センサーの値は端末の起動からの累積なので、サンプル間の差分で歩数を求める（StepCounts）。
 * 移動の詳細に歩数を出す・診断情報の画面で滞在・移動と比べるほか、タイムラインの判定では、数えていたと確かめられる
 * 時間帯でだけ補助に使う（乗り物に挟まった歩数のない短い徒歩を見直す。StepEvidence）。端末の中にだけ残し、外へは送らない。
 * 接続したウォッチ等の歩数や、Health Connect などに保存された歩数は読まない。
 *
 * @property time センサーがその値を数えた時刻（センサーの時刻を epoch ミリ秒に直したもの）
 * @property elapsedMs センサーの時刻（端末の起動からのミリ秒。再起動の判別に使う）
 * @property receivedAt アプリが値を受け取った時刻（まとめて届いたときは time より遅い）
 * @property steps 端末の起動からの累積歩数
 * @property sessionId センサーを登録した時刻。同じ登録の中の値は途切れずに受け取っているので、差分の時刻が分かる。
 *   [BREAK_SESSION] のものは記録を消した境目の印（歩数の値ではない。前後の値を差分でつながない）。
 *   負のものはセンサーの登録をやめた印（[sessionEnd]。-sessionId の登録の最後の値を、やめた時刻に置く）
 */
@Entity(
    tableName = "step_samples",
    indices = [Index("time")]
)
data class StepSampleEntity(
    @PrimaryKey(autoGenerate = true)
    val sampleId: Long = 0,
    val time: Long,
    val elapsedMs: Long,
    val receivedAt: Long,
    val steps: Long,
    val sessionId: Long
) {
    /** 記録を消した境目の印か */
    val isBreak: Boolean get() = sessionId == BREAK_SESSION

    /** センサーの登録をやめた印か（このあと次の値が来るまでは、歩数を数えていない） */
    val isSessionEnd: Boolean get() = sessionId < 0

    companion object {
        /**
         * 記録を消した境目の印の sessionId（実際の登録は登録した時刻なので、0 にはならない）
         *
         * 累積値なので、消した範囲の前と後に残った値の差分には、消した歩数も入っている。
         * 境目に印を置き、その前後を差分でつながない（StepCounts）。
         */
        const val BREAK_SESSION = 0L

        /** [time] に置く、記録を消した境目の印 */
        fun breakAt(time: Long, now: Long) =
            StepSampleEntity(time = time, elapsedMs = 0, receivedAt = now, steps = 0, sessionId = BREAK_SESSION)

        /**
         * [sessionId] の登録をやめた印（[time] にやめた。[steps] はその登録で最後に受け取った累積歩数）
         *
         * 歩数は最後の値と同じなので、差分には何も足さない。印のあと次の値が来るまでは数えていないことが分かり
         * （StepCounts.uncounted）、移動の途中で記録をやめたときに、数えた歩数がすべてのように見えないようにする。
         */
        fun sessionEnd(sessionId: Long, time: Long, elapsedMs: Long, steps: Long, now: Long) =
            StepSampleEntity(time = time, elapsedMs = elapsedMs, receivedAt = now, steps = steps, sessionId = -sessionId)
    }
}

@Dao
interface DiagnosticsDao {

    @Insert
    suspend fun insertEvent(event: RecordingEventEntity): Long

    @Insert
    suspend fun insertEvents(events: List<RecordingEventEntity>)

    @Query("SELECT * FROM recording_events WHERE time BETWEEN :startTime AND :endTime ORDER BY time ASC")
    suspend fun getEventsBetween(startTime: Long, endTime: Long): List<RecordingEventEntity>

    @Query("SELECT * FROM recording_events WHERE time BETWEEN :startTime AND :endTime ORDER BY time ASC")
    fun observeEventsBetween(startTime: Long, endTime: Long): Flow<List<RecordingEventEntity>>

    /** [time] より前で最後の、指定した種類の出来事（記録を止めていた期間の判定に使う） */
    @Query("SELECT * FROM recording_events WHERE time < :time AND type IN (:types) ORDER BY time DESC LIMIT 1")
    suspend fun getLastEventBefore(time: Long, types: List<String>): RecordingEventEntity?

    @Query("SELECT * FROM recording_events ORDER BY time DESC LIMIT :limit")
    fun observeRecentEvents(limit: Int): Flow<List<RecordingEventEntity>>

    /** 指定した種類の出来事（新しい順） */
    @Query("SELECT * FROM recording_events WHERE type IN (:types) ORDER BY time DESC LIMIT :limit")
    fun observeRecentEventsOfTypes(types: List<String>, limit: Int): Flow<List<RecordingEventEntity>>

    /** 指定した種類を除いた出来事（新しい順） */
    @Query("SELECT * FROM recording_events WHERE type NOT IN (:types) ORDER BY time DESC LIMIT :limit")
    fun observeRecentEventsExcept(types: List<String>, limit: Int): Flow<List<RecordingEventEntity>>

    @Query("DELETE FROM recording_events WHERE time < :before")
    suspend fun deleteEventsBefore(before: Long)

    @Query("DELETE FROM recording_events WHERE time < :before AND type IN (:types)")
    suspend fun deleteEventsOfTypesBefore(types: List<String>, before: Long)

    @Insert
    suspend fun insertBatterySample(sample: BatterySampleEntity)

    @Query("SELECT * FROM battery_samples WHERE time >= :since ORDER BY time ASC")
    suspend fun getBatterySamplesSince(since: Long): List<BatterySampleEntity>

    @Query("SELECT * FROM battery_samples ORDER BY time DESC LIMIT 1")
    suspend fun getLatestBatterySample(): BatterySampleEntity?

    @Query("DELETE FROM battery_samples WHERE time < :before")
    suspend fun deleteBatterySamplesBefore(before: Long)

    /** 歩数の値を足す（記録の削除と重ならないよう、StepSampleStore から呼ぶ） */
    @Insert
    suspend fun insertStepSample(sample: StepSampleEntity): Long

    @Query("DELETE FROM step_samples WHERE sampleId = :sampleId")
    suspend fun deleteStepSample(sampleId: Long)

    @Query("SELECT * FROM step_samples WHERE time BETWEEN :startTime AND :endTime ORDER BY time ASC, sampleId ASC")
    suspend fun getStepSamplesBetween(startTime: Long, endTime: Long): List<StepSampleEntity>

    /** 歩数の値（記録されるたびに流し直す。移動の詳細の歩数に使う） */
    @Query("SELECT * FROM step_samples WHERE time BETWEEN :startTime AND :endTime ORDER BY time ASC, sampleId ASC")
    fun observeStepSamplesBetween(startTime: Long, endTime: Long): Flow<List<StepSampleEntity>>

    /** [time] より前で最後の値（範囲の最初の値との差分を求めるため） */
    @Query("SELECT * FROM step_samples WHERE time < :time ORDER BY time DESC, sampleId DESC LIMIT 1")
    suspend fun getLastStepSampleBefore(time: Long): StepSampleEntity?

    /** [time] より後で最初の値（範囲の終わりまでの差分を求めるため） */
    @Query("SELECT * FROM step_samples WHERE time > :time ORDER BY time ASC, sampleId ASC LIMIT 1")
    suspend fun getFirstStepSampleAfter(time: Long): StepSampleEntity?

    @Query("DELETE FROM step_samples WHERE time BETWEEN :startTime AND :endTime")
    suspend fun deleteStepSamplesBetween(startTime: Long, endTime: Long)

    @Query("DELETE FROM step_samples")
    suspend fun deleteAllStepSamples()

    @Query("DELETE FROM recording_events")
    suspend fun deleteAllEvents()

    @Query("DELETE FROM battery_samples")
    suspend fun deleteAllBatterySamples()
}
