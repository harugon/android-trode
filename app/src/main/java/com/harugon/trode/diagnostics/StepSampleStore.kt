package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.DiagnosticsDao
import com.harugon.trode.data.local.StepSampleEntity
import com.harugon.trode.time.AppClock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 歩数の値（step_samples）を足す・消す窓口（記録の削除のあとに、消した歩数が戻らないようにする）
 *
 * - 範囲を消したら、境目の印（[StepSampleEntity.breakAt]）を置く。累積値なので、消した範囲の前と後に残った
 *   値の差分には消した歩数も入っている。印をはさんで差分でつながないようにする（その分、境目をまたいで
 *   歩いた歩数は数えない。消したものが戻るよりよい）。範囲より前の値がまだ保存待ちのこともあるので、
 *   DB に前の値がなくても、保存待ちの値がありうる間（[REMEMBER_MS]）に消した範囲なら印を置く
 * - 消す前に受け取って、まだ保存していなかった値（歩き終わりを待って保存する値・まとめて届いた値・
 *   保存の途中のもの）は、消した範囲の時刻なら保存しない。保存の途中で消す依頼が来たら、保存したものを自分で消す
 *
 * 消す側は記録の削除のトランザクションの中から呼ぶので、ここでは DB を待つ間にロックを持たない
 * （保存側がロックを持ったまま DB を待つと、互いに待ち合ってしまう）。
 */
@Singleton
class StepSampleStore @Inject constructor(
    private val dao: DiagnosticsDao,
    private val clock: AppClock
) {
    companion object {
        /**
         * 消した範囲を覚えておく時間（消す前に受け取った値は、これより遅れて保存されることはない。
         * 歩き終わりの値は十数秒、センサーがまとめて届ける値は30秒ほど遅れる）
         */
        private const val REMEMBER_MS = 10 * 60 * 1000L
    }

    /** 消した範囲（時刻）と、消した時刻 */
    private data class Deletion(val start: Long, val end: Long, val deletedAt: Long)

    private val lock = Any()
    private val deletions = mutableListOf<Deletion>()

    /**
     * 歩数の値を保存する（消した範囲の時刻の値は保存しない）
     *
     * @return 保存したか
     */
    suspend fun insert(sample: StepSampleEntity, now: Long = clock.millis()): Boolean {
        if (isDeleted(sample.time, now)) return false
        val id = dao.insertStepSample(sample)
        // 保存している間に消す依頼が来た: 消す側がこの値を消し終えているとは限らないので、自分で消す
        if (isDeleted(sample.time, now)) {
            dao.deleteStepSample(id)
            return false
        }
        return true
    }

    /** [startTime]〜[endTime] の歩数を消し、前後を差分でつながないよう境目の印を置く */
    suspend fun deleteBetween(startTime: Long, endTime: Long, now: Long = clock.millis()) {
        // 印は今より後に置かない（消したあとに歩いた分は、印より後の値になる）
        val upTo = minOf(endTime, now)
        if (upTo >= startTime) remember(Deletion(startTime, upTo, now))
        dao.deleteStepSamplesBetween(startTime, endTime)
        if (upTo >= startTime && (mayHavePendingBefore(upTo, now) || dao.getLastStepSampleBefore(startTime) != null)) {
            dao.insertStepSample(StepSampleEntity.breakAt(upTo, now))
        }
    }

    /**
     * 消した範囲（〜[upTo]）より前の値が、まだ保存待ちかもしれないか
     *
     * 保存待ちの値は [REMEMBER_MS] より前の時刻ではない。範囲がそれより前に終わっていれば、
     * 保存待ちの値は範囲の後の時刻なので、範囲をはさんで差分でつながることはない（過去の日を消すたびに印を増やさない）。
     */
    private fun mayHavePendingBefore(upTo: Long, now: Long): Boolean = upTo >= now - REMEMBER_MS

    /** 歩数をすべて消す */
    suspend fun deleteAll(now: Long = clock.millis()) {
        remember(Deletion(Long.MIN_VALUE, now, now))
        dao.deleteAllStepSamples()
    }

    private fun remember(deletion: Deletion) = synchronized(lock) {
        forgetExpired(deletion.deletedAt)
        deletions += deletion
    }

    private fun isDeleted(time: Long, now: Long): Boolean = synchronized(lock) {
        forgetExpired(now)
        deletions.any { time in it.start..it.end }
    }

    /** 覚えておく時間を過ぎた範囲を忘れる（[lock] の中で呼ぶ） */
    private fun forgetExpired(now: Long) {
        deletions.removeAll { it.deletedAt < now - REMEMBER_MS }
    }
}
