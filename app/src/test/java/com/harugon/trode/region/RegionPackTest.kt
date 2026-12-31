package com.harugon.trode.region

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.region.RegionAdvisor.Presence
import com.harugon.trode.timeline.CountryFinder
import com.harugon.trode.timeline.CountrySpot
import com.harugon.trode.timeline.CountryMap
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class RegionPackTest {
    private fun pack(id: String, vararg countries: String, west: Double? = null, east: Double? = null, part: String? = null, areas: List<String> = emptyList()) =
        RegionPack(id, countries.toList(), west, east, part, areas, tag = "t", sha256 = "s", size = 147_158_529, places = 1, release = "2026-12-17")

    private val jp = pack("jp", "JP")
    private val west = pack("us-west", "US", part = "west", areas = listOf("US-CA", "US-WA", "US-AK"))
    private val northeast = pack("us-northeast", "US", part = "northeast", areas = listOf("US-NY", "US-DC"))
    private val idWest = pack("id-west", "ID", west = 91.0, east = 107.6, part = "west")
    private val idEast = pack("id-east", "ID", west = 107.6, east = 142.0, part = "east")
    private val catalog = RegionCatalog(listOf(jp, west, northeast, idWest, idEast))
    private val finder = CountryFinder()

    private fun spot(country: String, longitude: Double, area: String? = null) = CountrySpot(country, longitude, area)

    private fun suggest(
        vararg presences: Presence,
        installed: Set<String> = emptySet(),
        manual: String? = null,
        declined: Set<String> = emptySet(),
        osmAllowed: Boolean = false
    ) = RegionAdvisor.suggest(presences.toList(), catalog, { it.id in installed }, { it == manual }, declined, osmAllowed)

    @Test
    fun `同梱の一覧を読め、名前・大きさ・ハッシュがそろっている`() {
        val packs = RegionCatalog(ApplicationProvider.getApplicationContext<Context>()).packs
        assertTrue(packs.any { it.covers(spot("JP", 139.7)) })
        assertEquals(packs.size, packs.map { it.assetPackName }.toSet().size)
        packs.forEach {
            assertTrue(it.id, it.assetPackName.matches(Regex("[a-zA-Z][a-zA-Z0-9_]*")))
            assertTrue(it.id, it.sha256.matches(Regex("[0-9a-f]{64}")))
            assertTrue("${it.id} は 200MB 未満にする", it.size in 1 until 200_000_000)
            assertTrue(it.id, it.countries.isNotEmpty() && (it.west == null) == (it.east == null))
            assertTrue(it.id, RegionAreas.codes.containsAll(it.areas))
        }
    }

    @Test
    fun `経度で分けた国は、その経度のパックだけが当てはまる`() {
        assertEquals(listOf(idWest), catalog.packsFor(spot("ID", 106.8)))
        assertEquals(listOf(idEast), catalog.packsFor(spot("ID", 115.2)))
        assertEquals(listOf(idWest, idEast), catalog.packsFor("ID"))
        assertTrue(catalog.packsFor(spot("FR", 2.35)).isEmpty())
        val acrossDateLine = pack("fj", "FJ", west = -190.0, east = -170.0)
        assertTrue("日付変更線の西側", acrossDateLine.covers(spot("FJ", 178.4)))
    }

    @Test
    fun `地方で分けた国は、その地方のパックだけが当てはまる`() {
        fun packs(latitude: Double, longitude: Double) = catalog.packsFor(finder.spot(latitude, longitude)!!)
        assertEquals("サンフランシスコ", listOf(west), packs(37.7749, -122.4194))
        assertEquals("アリューシャン列島（日付変更線の西）", listOf(west), packs(52.9, 173.0))
        assertEquals("ニューヨーク", listOf(northeast), packs(40.7128, -74.0060))
        assertTrue("用意していない州（テキサス）", packs(30.2672, -97.7431).isEmpty())
        assertEquals(listOf(west, northeast), catalog.packsFor("US"))
        assertEquals("地方が分からなければ、国だけで見る", listOf(west, northeast), catalog.packsFor(spot("US", -100.0)))
    }

    /** 施設データの分け方（tools/fsq/regions.json）と、アプリの地方の名前 */
    @Test
    fun `どの地方も名前があり、施設データのどれか1つのまとまりに入っている`() {
        val groups = Json.parseToJsonElement(File("../tools/fsq/regions.json").readText()).jsonObject.getValue("groups").jsonArray.map { it.jsonObject }
        val parts = groups.flatMap { it["parts"]?.jsonArray.orEmpty() }.map { it.jsonObject }
        val areas = parts.flatMap { part -> part.getValue("areas").jsonArray.map { it.jsonPrimitive.content } }
        assertEquals(areas.size, areas.toSet().size)
        assertEquals(RegionAreas.codes, areas.toSet())
        assertEquals(RegionAreas.codes, CountryMap.loadAreas().codes.toSet())
        assertEquals(CountryMap.WITH_AREAS, areas.map { it.take(2) }.toSet())
        for (part in parts) {
            val id = part.getValue("id").jsonPrimitive.content
            assertFalse("$id の名前を用意する", "西から" in RegionTexts.name(west.copy(part = id)))
        }
    }

    @Test
    fun `名前は国名と、分けたときの場所`() {
        assertEquals("日本", RegionTexts.name(jp))
        assertEquals("アメリカ合衆国（西部）", RegionTexts.name(west))
        assertEquals("アメリカ合衆国（西から 1/4）", RegionTexts.name(west.copy(part = "1/4")))
        assertEquals("アメリカ合衆国（北東部）", RegionTexts.name(northeast))
        assertEquals("ニューヨーク・ワシントンD.C.", RegionTexts.areas(northeast))
        assertNull(RegionTexts.areas(jp))
        val many = pack("oceania", "AU", "NZ", "GU", "FJ", "NC", "TO")
        assertEquals("オーストラリア・ニュージーランド・グアム・フィジーなど", RegionTexts.name(many))
        assertTrue(RegionTexts.hasMore(many) && !RegionTexts.hasMore(pack("uk", "GB", "IE", "IM", "JE")))
        assertEquals(many.countries.map { countryName(it) }.toSet(), RegionTexts.countries(many).split("・").toSet())
        assertEquals("147MB", RegionTexts.size(jp.size))
        assertEquals("1MB", RegionTexts.size(80_000))
    }

    @Test
    fun `ふだんの国のデータがなければ勧め、答えたあとは勧めない`() {
        assertEquals(RegionSuggestion.Install("JP", listOf(jp), certain = true), suggest(Presence("JP", emptyList())))
        assertNull(suggest(Presence("JP", emptyList()), installed = setOf("jp")))
        assertNull(suggest(Presence("JP", emptyList()), declined = setOf("jp")))
        assertNull("自分で取り込んだデータがある", suggest(Presence("JP", emptyList()), manual = "JP"))
    }

    @Test
    fun `分けた国は、行った場所の分だけを勧め、分からなければ選んでもらう`() {
        assertEquals(RegionSuggestion.Install("US", listOf(west), certain = true), suggest(Presence("US", listOf(spot("US", -122.4, "US-CA"), spot("US", -122.3, "US-WA")))))
        val unknown = suggest(Presence("US", emptyList())) as RegionSuggestion.Install
        assertEquals(listOf(west, northeast), unknown.packs)
        assertFalse(unknown.certain)
        assertNull("どれかを入れていれば、残りは勧めない", suggest(Presence("US", emptyList()), installed = setOf("us-west")))
    }

    @Test
    fun `データのない国では OpenStreetMap の同意を聞き、ほかの国のデータを先に勧める`() {
        val france = Presence("FR", listOf(spot("FR", 2.35)))
        assertEquals(RegionSuggestion.UseOpenStreetMap("FR"), suggest(france))
        assertNull(suggest(france, osmAllowed = true))
        assertNull(suggest(france, declined = setOf("osm")))
        assertEquals(RegionSuggestion.Install("JP", listOf(jp), certain = true), suggest(france, Presence("JP", listOf(spot("JP", 139.7)))))
    }
}
