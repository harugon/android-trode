package com.harugon.trode.integration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PathEncodingTest {

    @Test
    fun Googleの例と同じ文字列になり_元に戻せる() {
        // https://developers.google.com/maps/documentation/utilities/polylinealgorithm の例
        val points = listOf(38.5 to -120.2, 40.7 to -120.95, 43.252 to -126.453)
        val encoded = PathEncoding.encode(points)
        assertEquals("_p~iF~ps|U_ulLnnqC_mqNvxq`@", encoded)

        val decoded = PathEncoding.decode(encoded)
        points.zip(decoded).forEach { (a, b) ->
            assertEquals(a.first, b.first, 1e-5)
            assertEquals(a.second, b.second, 1e-5)
        }
    }

    @Test
    fun 揺れは落とし_曲がり角は残す() {
        // 東へ約1km → 北へ約1km の L 字。途中に 3m 程度の揺れを入れる
        val east = (0..20).map { 35.0 + (if (it % 2 == 0) 0.00003 else -0.00003) to 139.0 + it * 0.00055 }
        val north = (1..20).map { 35.0 + it * 0.00045 to 139.011 }
        val simplified = PathEncoding.simplify(east + north)

        assertEquals(3, simplified.size)
        assertEquals(east.first(), simplified.first())
        assertEquals(north.last(), simplified.last())
        // 曲がり角の近くの点が残る
        assertTrue(simplified[1].second > 139.010)
    }
}
