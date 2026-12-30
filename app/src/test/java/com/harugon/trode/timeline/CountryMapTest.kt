package com.harugon.trode.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CountryMapTest {
    private companion object { val map by lazy(CountryMap::load) }

    @Test
    fun `主な都市の国が分かる`() {
        val cities = mapOf(
            "JP" to listOf(35.6812 to 139.7671, 26.2124 to 127.6809, 43.0687 to 141.3508, 24.3448 to 124.1572),
            "US" to listOf(40.7128 to -74.0060, 37.7749 to -122.4194, 21.3069 to -157.8583, 61.2181 to -149.9003),
            "KR" to listOf(37.5665 to 126.9780), "TW" to listOf(25.0330 to 121.5654), "HK" to listOf(22.3027 to 114.1772),
            "SG" to listOf(1.2834 to 103.8607), "TH" to listOf(13.7563 to 100.5018), "AU" to listOf(-33.8688 to 151.2093),
            "FR" to listOf(48.8566 to 2.3522), "NO" to listOf(59.9139 to 10.7522), "GU" to listOf(13.4443 to 144.7937),
            "RU" to listOf(55.7558 to 37.6173, 43.1155 to 131.8855)
        )
        for ((country, points) in cities) for ((lat, lng) in points) assertEquals("$lat, $lng", country, map.at(lat, lng))
    }

    @Test
    fun `岸の近くは近い国、沖は国なしにする`() {
        // 東京湾アクアラインの海ほたる
        assertEquals("JP", map.at(35.4636, 139.8755))
        assertNull(map.at(30.0, 160.0))
        assertNull(map.at(0.0, -30.0))
    }

    @Test
    fun `日本の立場の境界を使い、北方領土と竹島は日本に入る`() {
        assertEquals("JP", map.at(44.02, 145.86))
        assertEquals("JP", map.at(37.2414, 131.8653))
    }

    @Test
    fun `符号は重ならず、番号と合っている`() {
        assertEquals(map.codes.size, map.codes.toSet().size)
        assertTrue(map.codes.size > 200)
        for (area in map.borders.municipalities) assertEquals(area.code, CountryMap.codeOf(area.name))
    }
}
