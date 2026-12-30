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

    @Test
    fun `日付変更線の差分と経度の補間は最短方向を使う`() {
        assertEquals(0.002, GeoMath.longitudeDelta(179.999, -179.999), 1e-9)
        assertEquals(-0.002, GeoMath.longitudeDelta(-179.999, 179.999), 1e-9)
        assertEquals(0.0, GeoMath.longitudeDelta(180.0, -180.0), 0.0)
        assertEquals(-180.0, GeoMath.interpolateLongitude(179.999, -179.999, 0.5), 1e-9)
        assertEquals(-179.999, GeoMath.interpolateLongitude(179.999, -179.999, 1.0), 0.0)
        assertEquals(222.39, GeoMath.distance(0.0, 179.999, 0.0, -179.999), 0.02)
        assertEquals(139.5, GeoMath.interpolateLongitude(139.0, 140.0, 0.5), 0.0)
    }

    @Test
    fun `日付変更線を挟む平均と中央値はその場に残る`() {
        val values = listOf(179.9999, -179.9999)
        assertEquals(-180.0, GeoMath.meanLongitude(values), 1e-9)
        assertEquals(-180.0, GeoMath.medianLongitude(values.reversed()), 1e-9)
        assertEquals(139.5, GeoMath.meanLongitude(listOf(139.25, 139.75)), 0.0)
    }

    @Test
    fun `検索範囲は日付変更線で二つに分ける`() {
        val ranges = GeoMath.longitudeRanges(179.999, 180.001)
        assertEquals(2, ranges.size)
        assertEquals(179.999, ranges[0].start, 1e-9)
        assertEquals(180.0, ranges[0].endInclusive, 0.0)
        assertEquals(-180.0, ranges[1].start, 0.0)
        assertEquals(-179.999, ranges[1].endInclusive, 1e-9)
        val west = GeoMath.longitudeRanges(-180.001, -179.999)
        assertEquals(ranges[0].start, west[0].start, 1e-9)
        assertEquals(ranges[1].endInclusive, west[1].endInclusive, 1e-9)
        assertEquals(listOf(139.0..140.0), GeoMath.longitudeRanges(139.0, 140.0))
        assertEquals(listOf(-180.0..180.0), GeoMath.longitudeRanges(-200.0, 200.0))
        assertEquals(listOf(180.0..180.0, -180.0..-179.0), GeoMath.longitudeRanges(-180.0, -179.0))
    }

    @Test
    fun `全体表示の範囲は世界一周せず日付変更線をまたぐ`() {
        val span = GeoMath.longitudeSpan(listOf(179.999, -179.999, 180.0))
        assertEquals(179.999, span.start, 1e-9)
        assertEquals(180.001, span.endInclusive, 1e-9)
        assertEquals(139.0..140.0, GeoMath.longitudeSpan(listOf(140.0, 139.0)))
    }

    @Test
    fun `描画は東向きでも西向きでも境界の両側に点を足す`() {
        val points = listOf(10.0 to 179.99, 12.0 to -179.99)
        val parts = GeoMath.splitAtDateline(points)
        assertEquals(2, parts.size)
        assertEquals(180.0, parts[0].last().second, 0.0)
        assertEquals(-180.0, parts[1].first().second, 0.0)
        assertEquals(11.0, parts[0].last().first, 1e-9)
        assertEquals(parts[0].last().first, parts[1].first().first, 0.0)
        assertEquals(parts.map { it.reversed() }.reversed(), GeoMath.splitAtDateline(points.reversed()))
        val seam = listOf(10.0 to 179.99, 10.5 to 180.0, 11.0 to -180.0, 12.0 to -179.99)
        GeoMath.splitAtDateline(seam).forEach { part ->
            org.junit.Assert.assertTrue(part.zipWithNext().all { (a, b) -> kotlin.math.abs(a.second - b.second) <= 180.0 })
        }
        assertEquals(listOf(listOf(35.0 to 139.0, 35.0 to 139.1)), GeoMath.splitAtDateline(listOf(35.0 to 139.0, 35.0 to 139.1)))
    }

}
