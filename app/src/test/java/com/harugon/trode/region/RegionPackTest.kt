package com.harugon.trode.region

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.region.RegionAdvisor.Presence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RegionPackTest {
    private fun pack(id: String, vararg countries: String, west: Double? = null, east: Double? = null, part: String? = null) =
        RegionPack(id, countries.toList(), west, east, part, tag = "t", sha256 = "s", size = 147_158_529, places = 1, release = "2026-12-17")

    private val jp = pack("jp", "JP")
    private val west = pack("us-west", "US", west = -190.0, east = -100.0, part = "west")
    private val east = pack("us-east", "US", west = -100.0, east = -60.0, part = "east")
    private val catalog = RegionCatalog(listOf(jp, west, east))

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
        assertTrue(packs.any { it.covers("JP", 139.7) })
        assertEquals(packs.size, packs.map { it.assetPackName }.toSet().size)
        packs.forEach {
            assertTrue(it.id, it.assetPackName.matches(Regex("[a-zA-Z][a-zA-Z0-9_]*")))
            assertTrue(it.id, it.sha256.matches(Regex("[0-9a-f]{64}")))
            assertTrue("${it.id} は 200MB 未満にする", it.size in 1 until 200_000_000)
            assertTrue(it.id, it.countries.isNotEmpty() && (it.west == null) == (it.east == null))
        }
    }

    @Test
    fun `経度で分けた国は、その経度のパックだけが当てはまる`() {
        assertEquals(listOf(west), catalog.packsFor("US", -122.4))
        assertEquals(listOf(east), catalog.packsFor("US", -74.0))
        assertEquals("日付変更線の西のアリューシャン列島", listOf(west), catalog.packsFor("US", 172.9))
        assertEquals(listOf(west, east), catalog.packsFor("US"))
        assertTrue(catalog.packsFor("FR", 2.35).isEmpty())
    }

    @Test
    fun `名前は国名と、分けたときの場所`() {
        assertEquals("日本", RegionTexts.name(jp))
        assertEquals("アメリカ合衆国（西部）", RegionTexts.name(west))
        assertEquals("アメリカ合衆国（西から 1/4）", RegionTexts.name(west.copy(part = "1/4")))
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
        assertEquals(RegionSuggestion.Install("US", listOf(west), certain = true), suggest(Presence("US", listOf(-122.4, -118.2))))
        val unknown = suggest(Presence("US", emptyList())) as RegionSuggestion.Install
        assertEquals(listOf(west, east), unknown.packs)
        assertFalse(unknown.certain)
        assertNull("どれかを入れていれば、残りは勧めない", suggest(Presence("US", emptyList()), installed = setOf("us-west")))
    }

    @Test
    fun `データのない国では OpenStreetMap の同意を聞き、ほかの国のデータを先に勧める`() {
        val france = Presence("FR", listOf(2.35))
        assertEquals(RegionSuggestion.UseOpenStreetMap("FR"), suggest(france))
        assertNull(suggest(france, osmAllowed = true))
        assertNull(suggest(france, declined = setOf("osm")))
        assertEquals(RegionSuggestion.Install("JP", listOf(jp), certain = true), suggest(france, Presence("JP", listOf(139.7))))
    }
}
