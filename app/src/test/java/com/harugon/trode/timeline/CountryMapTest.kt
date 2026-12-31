package com.harugon.trode.timeline

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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

    @Test
    fun `施設データの分け方（tools fsq regions json）に、どの国も1度だけ入っている`() {
        val groups = dataGroups()
        val countries = groups.flatMap { it.value }
        assertEquals(countries.size, countries.toSet().size)
        assertEquals("どのパックにも入っていない国", emptySet<String>(), map.codes.toSet() - countries.toSet())
    }

    @Test
    fun `施設データを分けた国では地方も分かり、ほかの国では付けない`() {
        val finder = CountryFinder()
        val cities = mapOf(
            "CA" to (34.0522 to -118.2437), "NV" to (36.1147 to -115.1728), "TX" to (29.4241 to -98.4936), "FL" to (25.7617 to -80.1918),
            "NY" to (40.6413 to -73.7781), "NJ" to (40.6895 to -74.1745), "DC" to (38.8977 to -77.0365), "HI" to (21.2767 to -157.8275),
            "AK" to (61.2181 to -149.9003), "IL" to (41.8781 to -87.6298), "MO" to (38.6270 to -90.1994),
            "OH" to (39.1031 to -84.5120), "KY" to (39.0837 to -84.5086), "VA" to (38.8512 to -77.0402)
        )
        for ((state, at) in cities) assertEquals(CountrySpot("US", at.second, "US-$state"), finder.spot(at.first, at.second))
        val others = mapOf(
            "ID-JW" to listOf(-6.2088 to 106.8456, -6.9175 to 107.6191, -8.2192 to 114.3691), "ID-BA" to listOf(-8.6705 to 115.2126, -8.1670 to 114.4370),
            "ID-SM" to listOf(3.5952 to 98.6722, 1.1301 to 104.0529), "ID-NU" to listOf(-8.5833 to 116.1167), "TL-TL" to listOf(-8.5569 to 125.5603),
            "TR-MR" to listOf(41.0082 to 28.9784, 40.9903 to 29.0291, 40.7569 to 30.3781), "TR-EG" to listOf(38.4237 to 27.1428, 36.6592 to 29.1263),
            "TR-CA" to listOf(39.9334 to 32.8597, 39.7667 to 30.5256), "TR-MD" to listOf(36.8969 to 30.7133), "TR-BS" to listOf(41.0027 to 39.7168)
        )
        for ((area, points) in others) for ((lat, lng) in points) assertEquals(CountrySpot(area.take(2), lng, area), finder.spot(lat, lng))
        assertEquals(CountrySpot("JP", 139.7671), finder.spot(35.6812, 139.7671))
        assertNull(finder.spot(30.0, 160.0))
    }

    /** 境界では本国に含まれる海外の領土は、データでは別の符号になっている。本国のパックに入れないと、入れても見つからない */
    @Test
    fun `境界で本国に含まれる海外の領土は、本国と同じパックに入っている`() {
        val territories = mapOf(
            "RE" to (-20.8823 to 55.4504), "GP" to (16.2411 to -61.5331), "MQ" to (14.6161 to -61.0588),
            "GF" to (4.9372 to -52.3260), "YT" to (-12.7806 to 45.2278), "BQ" to (12.1500 to -68.2667),
            "SJ" to (78.2232 to 15.6267), "CX" to (-10.4217 to 105.6791), "CC" to (-12.1571 to 96.8225)
        )
        val groups = dataGroups()
        for ((territory, position) in territories) {
            val country = map.at(position.first, position.second)
            val pack = groups.entries.single { territory in it.value }
            assertTrue("$territory は $country のパックに入れる（いまは ${pack.key}）", country in pack.value)
        }
    }

    /** まとまりの名前 → 国 */
    private fun dataGroups(): Map<String, List<String>> =
        Json.parseToJsonElement(File("../tools/fsq/regions.json").readText()).jsonObject.getValue("groups").jsonArray.associate { group ->
            group.jsonObject.getValue("id").jsonPrimitive.content to group.jsonObject.getValue("countries").jsonArray.map { it.jsonPrimitive.content }
        }
}
