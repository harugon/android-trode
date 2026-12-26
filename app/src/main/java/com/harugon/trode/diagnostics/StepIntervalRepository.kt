package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.DiagnosticsDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 1日の歩数（歩数センサーの値の差分と、数えていないかもしれない時間帯）を読む
 *
 * 歩数は区間ごとに保存せず、表示のたびに歩数センサーの値（step_samples）から求める
 * （経路の形と同じく、保存するのは観測だけ）。歩数が記録されるたびに読み直す。
 */
@Singleton
class StepIntervalRepository @Inject constructor(
    private val diagnosticsDao: DiagnosticsDao
) {
    companion object {
        /** 日の終わりをまたぐ歩数の区間のため、翌日の最初の値まで読む */
        const val LOOKAHEAD_MS = 60 * 60 * 1000L
    }

    /**
     * [dayStart]〜[dayEnd] の歩数
     *
     * 0時をまたいで歩いた分も数えられるよう、日の始まりより前の最後の値と、日の終わりの後の値も読む。
     * 日の始まりより前に値が1つもなければ、最初の値より前は記録していない（StepCounts.uncounted）。
     */
    fun observeDay(dayStart: Long, dayEnd: Long): Flow<DaySteps> =
        diagnosticsDao.observeStepSamplesBetween(dayStart, dayEnd + LOOKAHEAD_MS)
            .map { samples ->
                val before = diagnosticsDao.getLastStepSampleBefore(dayStart)
                val all = listOfNotNull(before) + samples
                DaySteps(StepCounts.intervals(all), StepCounts.uncounted(all, recordedBefore = before != null))
            }
            .flowOn(Dispatchers.Default)
}
