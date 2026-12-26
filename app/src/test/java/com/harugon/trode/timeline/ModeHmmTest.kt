package com.harugon.trode.timeline

import com.harugon.trode.timeline.MovementMode.BICYCLE
import com.harugon.trode.timeline.MovementMode.VEHICLE
import com.harugon.trode.timeline.MovementMode.WALKING
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModeHmmTest {

    /** 5秒ごとのステップを [seconds] 秒分、暫定の手段 [label] で並べる */
    private fun steps(label: MovementMode, seconds: Int, stepsPerMinute: Double? = null) =
        List(seconds / 5) { ModeHmm.Observation(5_000L, label, stepsPerMinute) }

    private fun runsOf(modes: List<MovementMode>): List<Pair<MovementMode, Int>> {
        val runs = mutableListOf<Pair<MovementMode, Int>>()
        for (m in modes) {
            val last = runs.lastOrNull()
            if (last != null && last.first == m) runs[runs.lastIndex] = m to last.second + 1 else runs += m to 1
        }
        return runs
    }

    @Test
    fun 証拠が一貫していればそのまま() {
        val obs = steps(WALKING, 300) + steps(VEHICLE, 600) + steps(WALKING, 300)
        assertEquals(obs.map { it.label }, ModeHmm.decode(obs))
    }

    @Test
    fun 前後と違う1分の揺れは前後の手段にする() {
        // 車の途中で1分だけ徒歩に見えた（信号待ち）
        val obs = steps(VEHICLE, 300) + steps(WALKING, 60) + steps(VEHICLE, 300)
        assertEquals(listOf(VEHICLE to obs.size), runsOf(ModeHmm.decode(obs)))
    }

    @Test
    fun 前後と違う手段が約2分以上続けば残す() {
        val obs = steps(VEHICLE, 300) + steps(WALKING, 150) + steps(VEHICLE, 300)
        val runs = runsOf(ModeHmm.decode(obs))
        assertEquals(listOf(VEHICLE, WALKING, VEHICLE), runs.map { it.first })
    }

    @Test
    fun 細かく揺れる区間は全体として筋の通る方にまとめる() {
        // 自転車と徒歩が20秒ずつ交互に3分、その前後は自転車
        val flicker = (0 until 9).flatMap { if (it % 2 == 0) steps(WALKING, 20) else steps(BICYCLE, 20) }
        val obs = steps(BICYCLE, 300) + flicker + steps(BICYCLE, 300)
        assertEquals(listOf(BICYCLE to obs.size), runsOf(ModeHmm.decode(obs)))
    }

    @Test
    fun 歩数は暫定の手段より弱い補助の証拠() {
        // 速度とARは1分半だけ徒歩に見え、その間は歩いていた（100歩/分）→ 歩数が後押しして徒歩を残す
        val walkWithSteps = steps(VEHICLE, 300) + steps(WALKING, 90, stepsPerMinute = 100.0) + steps(VEHICLE, 300)
        assertEquals(listOf(VEHICLE, WALKING, VEHICLE), runsOf(ModeHmm.decode(walkWithSteps)).map { it.first })
        // 歩数がなければ同じ長さの揺れは前後にまとめる
        val walkWithoutSteps = steps(VEHICLE, 300) + steps(WALKING, 90) + steps(VEHICLE, 300)
        assertEquals(listOf(VEHICLE), runsOf(ModeHmm.decode(walkWithoutSteps)).map { it.first })
        // 歩数がほぼ 0 でも、ここでは乗り物の証拠にしない（修正を確かめてから absorbSteplessWalks がつなぐ）
        val stepless = steps(VEHICLE, 300) + steps(WALKING, 150, stepsPerMinute = 0.0) + steps(VEHICLE, 300)
        assertEquals(listOf(VEHICLE, WALKING, VEHICLE), runsOf(ModeHmm.decode(stepless)).map { it.first })
    }

    @Test
    fun 歩数では自転車と徒歩を見分けない() {
        // 自転車はペダルの動きも歩数に数えるので、歩数が多くても自転車を不利にしない
        assertEquals(
            ModeHmm.cadenceLogLikelihood(80.0, WALKING),
            ModeHmm.cadenceLogLikelihood(80.0, BICYCLE),
            0.0
        )
        assertTrue(ModeHmm.cadenceLogLikelihood(80.0, VEHICLE) < ModeHmm.cadenceLogLikelihood(80.0, WALKING))
        assertEquals(0.0, ModeHmm.cadenceLogLikelihood(30.0, VEHICLE), 0.0)
        assertEquals(0.0, ModeHmm.cadenceLogLikelihood(null, VEHICLE), 0.0)
    }

    @Test
    fun 証拠はステップの数ではなく時間で数える() {
        // 30秒ごとの点の徒歩3分（6ステップ）は、5秒ごとの点の徒歩3分（36ステップ）と同じ重み
        val sparse = steps(VEHICLE, 300) + List(6) { ModeHmm.Observation(30_000L, WALKING) } + steps(VEHICLE, 300)
        assertEquals(listOf(VEHICLE, WALKING, VEHICLE), runsOf(ModeHmm.decode(sparse)).map { it.first })
        assertEquals(
            ModeHmm.emission(ModeHmm.Observation(30_000L, WALKING), WALKING),
            6 * ModeHmm.emission(ModeHmm.Observation(5_000L, WALKING), WALKING),
            1e-9
        )
    }

    @Test
    fun 切り替えの罰点は2分の食い違いの半分() {
        val perMinute = kotlin.math.ln(0.8) - kotlin.math.ln(0.2 / 3)
        assertEquals(perMinute, ModeHmm.switchPenalty, 1e-9)
        assertTrue(ModeHmm.decode(emptyList()).isEmpty())
    }
}
