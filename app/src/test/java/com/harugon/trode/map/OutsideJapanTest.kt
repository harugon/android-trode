package com.harugon.trode.map

import com.harugon.trode.timeline.CountryMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OutsideJapanTest {
    private companion object { val countries by lazy(CountryMap::load) }

    private val tokyo = 35.6812 to 139.7671
    private val honolulu = 21.3069 to -157.8583

    private fun included(vararg points: Pair<Double, Double>) = OutsideJapan.includedIn(points.asSequence(), { countries })

    @Test
    fun `日本の中は、離れた島や国境の近くも日本のまま`() {
        listOf(
            tokyo, 43.0687 to 141.3508, 45.41 to 141.68, 34.2 to 129.29, 34.65 to 129.47, 24.4494 to 122.98,
            26.2124 to 127.6809, 27.09 to 142.19, 24.29 to 153.98, 44.02 to 145.86
        ).forEach { assertFalse("$it", included(it)) }
    }

    @Test
    fun `日本の外は、近い国も遠い国も分かる`() {
        listOf(
            35.1796 to 129.0756, 37.5665 to 126.9780, 25.0330 to 121.5654, 43.1155 to 131.8855, 46.9591 to 142.738,
            13.4443 to 144.7937, honolulu, 4.1755 to 73.5093
        ).forEach { assertTrue("$it", included(it)) }
    }

    @Test
    fun `日本と外国が混ざる日は含み、海の上だけでは含まない`() {
        assertTrue(included(tokyo, 30.0 to 180.0, honolulu))
        assertFalse(included(tokyo, 30.0 to 160.0, 41.0 to 137.0))
        assertFalse(included())
        // 日付変更線をまたいで続けた経度と、壊れた値
        assertTrue(included(21.3069 to 202.1417))
        assertFalse(included(Double.NaN to 10.0, 10.0 to Double.POSITIVE_INFINITY, 99.0 to 10.0))
    }

    @Test
    fun `日本にいるだけなら、国境を読まない`() {
        assertFalse(OutsideJapan.includedIn(sequenceOf(tokyo, 26.2124 to 127.6809, 33.59 to 130.4), { error("読んだ") }))
    }

    @Test
    fun `国境を読まずに決める範囲に、ほかの国は入っていない`() {
        val foreign = generateSequence(23.9) { it + 0.1 }.takeWhile { it <= 45.7 }.flatMap { latitude ->
            generateSequence(122.8) { it + 0.1 }.takeWhile { it <= 150.1 }.map { latitude to it }
        }.filter { (latitude, longitude) -> OutsideJapan.isSurelyJapan(latitude, longitude) }
            .mapNotNull { (latitude, longitude) -> countries.borders.at(latitude, longitude)?.name }
            .filter { it != CountryMap.JAPAN }.toSet()
        assertEquals(emptySet<String>(), foreign)
    }
}
