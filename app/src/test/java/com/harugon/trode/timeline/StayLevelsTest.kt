package com.harugon.trode.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 気圧から、いた高さを区切る（[StayLevels]） */
class StayLevelsTest {

    private val minute = 60_000L

    /** [from] 分〜[to] 分を10秒ごとに、[pressure]（分 → 気圧）で埋める */
    private fun samples(from: Int, to: Int, pressure: (Double) -> Double) =
        (from * 6 until to * 6).map { it * 10_000L to pressure(it / 6.0) }

    @Test
    fun `高い階から降りると、降りた時刻で区切る`() {
        val levels = StayLevels.split(samples(0, 60) { 1010.0 } + samples(60, 70) { 1016.0 })
        assertEquals(2, levels.size)
        assertEquals(60 * minute, levels[1].start)
        assertEquals(1016.0, levels[1].pressure, 0.1)
    }

    @Test
    fun `家の階段・天気の変化・1点だけのノイズでは区切らない`() {
        assertEquals("2階との行き来", 1, StayLevels.split(samples(0, 120) { if (it.toInt() / 20 % 2 == 0) 1010.0 else 1010.4 }).size)
        assertEquals("4時間で 12hPa 下がる", 1, StayLevels.split(samples(0, 240) { 1015.0 - it / 20 }).size)
        val noisy = samples(0, 60) { 1010.0 }.toMutableList().also { it[100] = it[100].first to 1013.0 }
        assertEquals(1, StayLevels.split(noisy).size)
    }

    @Test
    fun `値が途切れていた間の変化は、階の移動とみなさない`() {
        assertEquals(1, StayLevels.split(samples(0, 30) { 1010.0 } + samples(60, 90) { 1013.0 }).size)
        assertTrue(StayLevels.split(emptyList()).isEmpty())
    }

    @Test
    fun `5分ごとの値でも、高さの違いが分かる`() {
        val sparse = (0..12).map { it * 5 * minute to 1010.0 } + (13..15).map { it * 5 * minute to 1016.0 }
        assertEquals(2, StayLevels.split(sparse).size)
    }
}
