package com.harugon.trode.timeline

import org.junit.Assert.assertEquals
import org.junit.Test

class GeoMathTest {

    @Test
    fun `重みがすべて等しいときの重み付きパーセンタイルは、従来のパーセンタイルと同じ`() {
        for (n in 1..30) {
            val values = (1..n).map { (it * 7 % 31).toDouble() }
            val sorted = values.sorted()
            for (p in listOf(0.0, 0.15, 0.5, 0.85, 1.0)) {
                assertEquals("n=$n p=$p", GeoMath.percentile(sorted, p), GeoMath.weightedPercentile(values.map { it to 30.0 }, p), 0.0)
            }
        }
    }

    @Test
    fun `長いステップは重みの分だけ分布を占める`() {
        // 駅の間の140秒（10m/s）と、駅に停車中の短いステップ2つ（重みの下限30秒）
        val values = listOf(10.0 to 140.0, 3.0 to 30.0, 1.7 to 30.0)
        assertEquals(10.0, GeoMath.weightedPercentile(values, 0.5), 0.0)
        assertEquals(10.0, GeoMath.weightedPercentile(values, 0.85), 0.0)
        assertEquals(1.7, GeoMath.weightedPercentile(values, 0.0), 0.0)
    }
}
