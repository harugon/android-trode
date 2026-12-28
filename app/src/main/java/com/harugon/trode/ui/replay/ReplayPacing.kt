package com.harugon.trode.ui.replay

import com.harugon.trode.ui.TimelineItem
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * ナビの再生の速さ（直進は選んだ倍率のまま、曲がり角と出発・到着ではゆっくり進む）
 *
 * 60倍では時速50kmの車が90度の角を曲がるのに 0.1秒もかからず、カメラが追いつかない。向きの変わる速さを
 * 再生で1秒に [TURN_DEG_PER_S] 度までにして、カメラが回りきれる速さで曲がる。
 *
 * - 急に遅く・速くならないよう、[EASE_MS] かけて移る
 * - 実際より遅くはしない（1倍が下限）
 * - 曲がりくねった道でも、移動の長さは選んだ倍率の [MAX_STRETCH] 倍までしか延ばさない
 */
object ReplayPacing {
    /** 曲がるときに向きの変わる速さの上限（度/秒。カメラの回せる速さより遅くする） */
    const val TURN_DEG_PER_S = 60.0

    /** 出発・到着の遅さ（選んだ倍率の何分の1か） */
    const val EDGE_SLOWNESS = 2.5

    /** 遅くする限度（選んだ倍率の何分の1か） */
    const val MAX_SLOWNESS = 12.0

    /** 移動を再生する長さを延ばしてよい限度 */
    const val MAX_STRETCH = 3.0

    /** 遅さが移る速さ（時定数） */
    const val EASE_MS = 250.0

    private const val SAMPLE_PLAY_MS = 25.0
    private const val MIN_SAMPLES = 40
    private const val MAX_SAMPLES = 6_000

    /**
     * 再生した時間と実際の時刻の対応（等間隔の時刻 i ÷ (点の数 - 1) ごとの、始めからの再生した時間）
     *
     * @param basePlayMs 速さを変えずに再生したときの長さ
     */
    fun of(item: TimelineItem, basePlayMs: Double): DoubleArray {
        val realMs = item.endTime - item.startTime
        val rate = realMs / basePlayMs
        val count = min((basePlayMs / SAMPLE_PLAY_MS).toInt().coerceIn(MIN_SAMPLES, MAX_SAMPLES).toLong(), realMs).toInt().coerceAtLeast(1)
        val step = basePlayMs / count
        val slowest = min(MAX_SLOWNESS, rate)
        val slowness = DoubleArray(count) { 1.0 }
        if (slowest > 1.0) {
            val track = ReplayTrack.of(item)
            val span = ReplayNavigation.headingSpanM(ReplayMotionProfile.of(item), rate)
            var before = track.headingAt(item.startTime, span)
            for (i in 0 until count) {
                val after = track.headingAt(item.startTime + realMs * (i + 1) / count, span)
                if (before != null && after != null) {
                    val turnMs = abs(ReplayCameraPolicy.shortestDelta(before, after)) / TURN_DEG_PER_S * 1000
                    slowness[i] = (turnMs / step).coerceIn(1.0, slowest)
                }
                before = after ?: before
            }
            slowness[0] = max(slowness[0], min(EDGE_SLOWNESS, slowest))
            slowness[count - 1] = max(slowness[count - 1], min(EDGE_SLOWNESS, slowest))
            // 遅いところの前後を、なだらかにつなぐ
            for (i in 1 until count) slowness[i] = max(slowness[i], eased(slowness[i - 1], step))
            for (i in count - 2 downTo 0) slowness[i] = max(slowness[i], eased(slowness[i + 1], step))
            val extra = slowness.sumOf { it - 1.0 } / count
            if (extra > MAX_STRETCH - 1) {
                val k = (MAX_STRETCH - 1) / extra
                for (i in 0 until count) slowness[i] = 1 + (slowness[i] - 1) * k
            }
        }
        val played = DoubleArray(count + 1)
        for (i in 0 until count) played[i + 1] = played[i] + step * slowness[i]
        return played
    }

    private fun eased(slowness: Double, step: Double): Double = 1 + (slowness - 1) * exp(-slowness * step / EASE_MS)
}
