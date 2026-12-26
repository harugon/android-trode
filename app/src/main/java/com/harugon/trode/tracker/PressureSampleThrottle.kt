package com.harugon.trode.tracker

import kotlin.math.abs

/**
 * 気圧センサーの値（1回の通知）
 *
 * @property time センサーが測った時刻（epoch ミリ秒）
 * @property elapsedMs センサーの時刻（端末の起動からのミリ秒）
 * @property receivedAt アプリが受け取った時刻
 * @property hPa 気圧（hPa）
 */
data class PressureReading(
    val time: Long,
    val elapsedMs: Long,
    val receivedAt: Long,
    val hPa: Float
)

/**
 * 残す気圧（[PressureSampleThrottle] が平均した値）
 *
 * @property time 平均した通知の時刻の平均
 * @property sampleCount 平均した通知の数
 * @property firstTime 平均した最初の通知を測った時刻（記録の削除と重なるかを確かめる。DB には残さない）
 * @property lastTime 平均した最後の通知を測った時刻
 */
data class PressureAverage(
    val time: Long,
    val elapsedMs: Long,
    val receivedAt: Long,
    val hPa: Float,
    val sampleCount: Int,
    val firstTime: Long = time,
    val lastTime: Long = time
)

/**
 * 気圧センサーの通知を平均し、残すものを選ぶ（1回のセンサーの登録ごとに作る）
 *
 * - 1秒ごとの通知を [windowMs] ごとに平均する（1回の値は 0.01〜0.03hPa ほどばらつくので、平均してならす）
 * - 平均した値は、最後に残した値から [changeHPa] 以上変わったときに残す。変わる直前の平均も残し、
 *   止まっていた時間と動いた時間の境目が分かるようにする（時刻で結んだときに、変わり始めが前にずれない）
 * - 変わらなくても [maxIntervalMs] ごとに残す（天気による変化を追い、止まっている間の保存を減らす）
 * - 登録して最初の平均と、登録をやめる前の最後の平均は必ず残す
 *
 * 時刻はセンサーの時刻で比べる（端末がまとめて届けても、いつ測ったかで分ける）。
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
class PressureSampleThrottle(
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val changeHPa: Float = DEFAULT_CHANGE_HPA,
    private val maxIntervalMs: Long = DEFAULT_MAX_INTERVAL_MS
) {
    companion object {
        /** 平均する時間 */
        const val DEFAULT_WINDOW_MS = 10_000L

        /** 残す変化の大きさ（0.05hPa ≒ 高さ 0.4m） */
        const val DEFAULT_CHANGE_HPA = 0.05f

        /** 変わらなくても残す間隔 */
        const val DEFAULT_MAX_INTERVAL_MS = 5 * 60 * 1000L
    }

    private var lastSaved: PressureAverage? = null

    /** 残さなかった直前の平均（次の平均で変化が分かったら、先に残す） */
    private var held: PressureAverage? = null

    // 平均している途中の通知（時刻は桁あふれしないよう、窓の最初の通知からの差で足す）
    private var count = 0
    private var firstTime = 0L
    private var firstElapsedMs = 0L
    private var sumHPa = 0.0
    private var sumOffsetMs = 0L
    private var lastOffsetMs = 0L
    private var lastReceivedAt = 0L

    /** 新しい値を受け取り、いま残すもの（0〜2件、古い順）を返す */
    fun offer(reading: PressureReading): List<PressureAverage> {
        if (!reading.hPa.isFinite() || reading.hPa <= 0f) return emptyList()
        val out = mutableListOf<PressureAverage>()
        if (count > 0 && reading.elapsedMs - firstElapsedMs >= windowMs) {
            out += decide(closeWindow())
        }
        if (count == 0) {
            firstTime = reading.time
            firstElapsedMs = reading.elapsedMs
        }
        count++
        sumHPa += reading.hPa
        sumOffsetMs += reading.elapsedMs - firstElapsedMs
        lastOffsetMs = reading.elapsedMs - firstElapsedMs
        lastReceivedAt = reading.receivedAt
        return out
    }

    /**
     * 登録をやめる前に、平均の途中の値と残していない値を返す（古い順）
     *
     * 最後の値は、前に残した値から変わっていなくても残す（登録をやめた時点の値が分かるように）。
     */
    fun flush(): List<PressureAverage> {
        val out = mutableListOf<PressureAverage>()
        if (count > 0) {
            val last = closeWindow()
            out += decide(last)
            if (lastSaved !== last) {
                out += last
                save(last)
            }
        } else {
            held?.let {
                out += it
                save(it)
            }
        }
        return out
    }

    private fun closeWindow(): PressureAverage {
        val meanOffsetMs = sumOffsetMs / count
        val average = PressureAverage(
            time = firstTime + meanOffsetMs,
            elapsedMs = firstElapsedMs + meanOffsetMs,
            receivedAt = lastReceivedAt,
            hPa = (sumHPa / count).toFloat(),
            sampleCount = count,
            firstTime = firstTime,
            lastTime = firstTime + lastOffsetMs
        )
        count = 0
        sumHPa = 0.0
        sumOffsetMs = 0L
        lastOffsetMs = 0L
        return average
    }

    /** 平均した値のうち、いま残すもの */
    private fun decide(average: PressureAverage): List<PressureAverage> {
        val last = lastSaved
        if (last == null) {
            save(average)
            return listOf(average)
        }
        if (abs(average.hPa - last.hPa) >= changeHPa) {
            val out = mutableListOf<PressureAverage>()
            held?.let { out += it }
            out += average
            save(average)
            return out
        }
        if (average.elapsedMs - last.elapsedMs >= maxIntervalMs) {
            save(average)
            return listOf(average)
        }
        held = average
        return emptyList()
    }

    private fun save(average: PressureAverage) {
        lastSaved = average
        held = null
    }
}
