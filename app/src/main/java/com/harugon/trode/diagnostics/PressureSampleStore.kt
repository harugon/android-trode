package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.PressureSampleDao
import com.harugon.trode.data.local.PressureSampleEntity
import com.harugon.trode.time.AppClock
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 気圧の値（pressure_samples）を足す・消す窓口（記録の削除のあとに、消した範囲の気圧が戻らないようにする）
 *
 * 気圧は変わらない間は残すのを見送り、平均の途中の値も持ち、センサーもまとめて届けるので、消す前に測った値が
 * 遅れて保存されることがある。眠らせない種類のセンサーは端末が眠っている間は届けないので、遅れは決まった時間に収まらない。
 * - 消した範囲に測った時刻が入る値は保存しない（平均した値は、平均した最初から最後までのどれかが入れば保存しない）。
 *   保存の途中で消す依頼が来たら、保存したものを自分で消す（StepSampleStore と同じ）
 * - 消した範囲を覚えておくのは、消す前に登録したセンサーの値が届きうる間だけ。消す前の登録の値は、消したあとに
 *   届いても保存しない。消したあとに登録した値（[PressureSampleEntity.sessionId] が消した時刻より後）は、
 *   消した範囲に測ったことはないので確かめない
 * - 保存は受け取った順に1つずつ行い（PressureRecorder）、登録は前の登録の最後の値を渡し終えてから始めるので、
 *   消したあとに登録した値が届いたら、それより前の登録の値はもう届かない。そこで消した範囲を忘れる
 *   （時間で忘れると、端末が長く眠ったあとに届いた、消す前の値が戻ってしまう）
 *
 * 消す側は記録の削除のトランザクションの中から呼ぶので、ここでは DB を待つ間にロックを持たない。
 */
@Singleton
class PressureSampleStore @Inject constructor(
    private val dao: PressureSampleDao,
    private val clock: AppClock
) {
    /** 消した範囲（時刻）と、消した時刻 */
    private data class Deletion(val start: Long, val end: Long, val deletedAt: Long)

    private val lock = Any()
    private val deletions = mutableListOf<Deletion>()

    /**
     * 気圧の値を保存する（消す前に登録した値で、消した範囲に測った時刻が入るものは保存しない）
     *
     * @param measuredFrom 平均した最初の値を測った時刻（平均していなければ [PressureSampleEntity.time]）
     * @param measuredTo 平均した最後の値を測った時刻
     * @return 保存したか
     */
    suspend fun insert(
        sample: PressureSampleEntity,
        measuredFrom: Long = sample.time,
        measuredTo: Long = sample.time
    ): Boolean {
        if (isDeleted(sample, measuredFrom, measuredTo)) return false
        val id = dao.insert(sample)
        // 保存している間に消す依頼が来た: 消す側がこの値を消し終えているとは限らないので、自分で消す
        if (isDeleted(sample, measuredFrom, measuredTo)) {
            dao.delete(id)
            return false
        }
        return true
    }

    /** [startTime]〜[endTime] に測った気圧（時刻順。判定の補助 PressureEvidence に使う） */
    suspend fun getBetween(startTime: Long, endTime: Long): List<PressureSampleEntity> = dao.getBetween(startTime, endTime)

    /** [startTime]〜[endTime] に測った気圧（保存・削除のたびに流し直す） */
    fun observeBetween(startTime: Long, endTime: Long): Flow<List<PressureSampleEntity>> = dao.observeBetween(startTime, endTime)

    /** [startTime]〜[endTime] の気圧を消す */
    suspend fun deleteBetween(startTime: Long, endTime: Long, now: Long = clock.millis()) {
        // 覚える範囲は今までにする（今日を消したあとも記録は続くので、消したあとに測った値は残す）
        val upTo = minOf(endTime, now)
        if (upTo >= startTime) remember(Deletion(startTime, upTo, now))
        dao.deleteBetween(startTime, endTime)
    }

    /** 気圧をすべて消す */
    suspend fun deleteAll(now: Long = clock.millis()) {
        remember(Deletion(Long.MIN_VALUE, now, now))
        dao.deleteAll()
    }

    private fun remember(deletion: Deletion) = synchronized(lock) {
        deletions += deletion
    }

    private fun isDeleted(sample: PressureSampleEntity, measuredFrom: Long, measuredTo: Long): Boolean = synchronized(lock) {
        forgetSuperseded(sample.sessionId)
        deletions.any { sample.sessionId <= it.deletedAt && measuredFrom <= it.end && measuredTo >= it.start }
    }

    /**
     * 消したあとに登録した値が届いたら、消した範囲を忘れる（[lock] の中で呼ぶ）
     *
     * その登録より前の登録の値は、すべて保存し終えている（受け取った順に保存し、登録は前の登録を終えてから始める）。
     */
    private fun forgetSuperseded(sessionId: Long) {
        deletions.removeAll { it.deletedAt < sessionId }
    }
}
