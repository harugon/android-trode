package com.harugon.trode.simulation

import com.harugon.trode.data.local.PressureSampleEntity
import com.harugon.trode.data.local.StepSampleEntity
import com.harugon.trode.simulation.GpsSimulator.Leg
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 位置のシミュレーション（[GpsSimulator]）と同じ行動から、気圧と歩数の記録を作る
 *
 * - 気圧: 地上は [groundHPa] から天気でゆっくり変わり（1時間に [weatherHPaPerHour]）、地下（[Leg.Subway]）では
 *   [undergroundDepthM] の深さの分だけ、地下の滞在（[Leg.Stay] の depthM）ではその深さの分だけ高い。
 *   地下に入る・出る前後の1分は階段・エスカレーター・スロープで少しずつ変わる。
 *   地上の移動で高さが変わる区間（[Leg.Move] の elevationM）は、その高さの分だけ変わる。
 *   値は 0.02hPa ほどばらつき、アプリ（PressureSampleThrottle）と同じく、0.05hPa 以上変わったときと
 *   5分ごとに残す（変わっている間ほど多く残る）。
 * - 歩数: 徒歩の区間（[Leg.Move] の mode = "WALK"）は1分あたり [cadence] 歩。自転車の区間（mode = "BIKE"）は、
 *   ペダルの動きを数える端末をまねて1分あたり pedalingCadence 歩（既定は 0。数えない端末）。
 *   アプリ（StepSampleThrottle）と同じく、歩数が増えている間は10秒ごとに値を残す。記録の前から数えていたことにする（StepEvidence.of の recordedBefore = true）。
 */
class SensorSimulator(seed: Int = 1) {

    private val random = Random(seed)

    fun pressure(
        result: GpsSimulator.Result,
        undergroundDepthM: Double = 20.0,
        groundHPa: Double = 1013.0,
        weatherHPaPerHour: Double = 0.3
    ): List<PressureSampleEntity> {
        val start = result.truth.first().first
        val end = result.truth.last().first
        val underground = result.legs.mapNotNull { (leg, range) ->
            when {
                leg is Leg.Subway -> range to undergroundDepthM
                leg is Leg.Stay && leg.depthM > 0 -> range to leg.depthM
                else -> null
            }
        }
        val slopes = result.legs.mapNotNull { (leg, range) -> (leg as? Leg.Move)?.elevationM?.let { range to it } }

        fun trueValue(time: Long): Double {
            val weather = groundHPa + weatherHPaPerHour * (time - start) / 3_600_000.0
            // 地下の区間の端から1分かけて上り下りする
            val depth = underground.maxOfOrNull { (range, depthM) ->
                depthM * when {
                    time in range -> 1.0
                    time in range.first - STAIRS_MS until range.first -> 1.0 - (range.first - time).toDouble() / STAIRS_MS
                    time in range.last + 1..range.last + STAIRS_MS -> 1.0 - (time - range.last).toDouble() / STAIRS_MS
                    else -> 0.0
                }
            } ?: 0.0
            val elevation = slopes.sumOf { (range, elevationAt) ->
                if (time in range) elevationAt((time - range.first).toDouble() / (range.last - range.first)) else 0.0
            }
            return weather + (depth - elevation) / METERS_PER_HPA
        }

        val samples = mutableListOf<PressureSampleEntity>()
        var lastSaved: Double? = null
        var lastSavedAt = Long.MIN_VALUE
        var t = start
        while (t <= end) {
            // 10秒ごとの平均（1回の値は 0.02hPa ほどばらつく）
            val value = trueValue(t) + gaussian() * 0.02
            val changed = lastSaved == null || abs(value - lastSaved) >= CHANGE_HPA
            if (changed || t - lastSavedAt >= MAX_INTERVAL_MS || t + WINDOW_MS > end) {
                samples += PressureSampleEntity(
                    time = t, elapsedMs = t - start + 3_600_000L, receivedAt = t,
                    pressure = value.toFloat(), sampleCount = 10, sessionId = start
                )
                lastSaved = value
                lastSavedAt = t
            }
            t += WINDOW_MS
        }
        return samples
    }

    fun steps(result: GpsSimulator.Result, cadence: Double = 110.0, pedalingCadence: Double = 0.0): List<StepSampleEntity> {
        val start = result.truth.first().first
        val end = result.truth.last().first
        val walks = result.legs.mapNotNull { (leg, range) ->
            when {
                leg is Leg.Move && leg.mode == "WALK" -> range to cadence
                leg is Leg.Move && leg.mode == "BIKE" && pedalingCadence > 0 -> range to pedalingCadence
                else -> null
            }
        }

        fun countAt(time: Long): Long = walks.sumOf { (range, perMinute) ->
            val walked = (min(time, range.last) - range.first).coerceAtLeast(0)
            (walked * perMinute / 60_000.0).toLong()
        }

        fun sample(time: Long) = StepSampleEntity(
            time = time, elapsedMs = time - start + 3_600_000L, receivedAt = time,
            steps = BASE_STEPS + countAt(time), sessionId = start
        )

        val times = sortedSetOf(start, end)
        walks.forEach { (range, _) -> (range.first..range.last step WALKING_SAVE_MS).forEach { times += it }; times += range.last }
        return times.map { sample(it) }
    }

    private fun gaussian(): Double {
        val u1 = random.nextDouble().coerceAtLeast(1e-12)
        return sqrt(-2.0 * ln(u1)) * cos(2 * PI * random.nextDouble())
    }

    private companion object {
        /** 地表付近で 1hPa あたりの高さ（m） */
        const val METERS_PER_HPA = 8.3
        const val STAIRS_MS = 60_000L
        const val WINDOW_MS = 10_000L
        const val CHANGE_HPA = 0.05
        const val MAX_INTERVAL_MS = 5 * 60_000L
        const val WALKING_SAVE_MS = 10_000L
        const val BASE_STEPS = 3_000L
    }
}
