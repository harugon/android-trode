package com.harugon.trode.photos

import com.harugon.trode.timeline.City
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CityImagesTest {

    @Test
    fun `同じ名前の市を見分けるため、都道府県を付けた記事から探す`() {
        assertEquals(listOf("府中市 (東京都)", "府中市"), CityImageCache.articleTitles(City("東京都", "府中市")))
    }

    @Test
    fun `Wikipedia の記事の代表画像を読み、記事がない・曖昧さ回避なら null`() {
        assertEquals(
            WikipediaPage("Gifu.jpg"),
            WikimediaImages.wikipediaPage("""{"query":{"pages":[{"pageid":1,"title":"岐阜市","pageimage":"Gifu.jpg","pageprops":{"wikibase_item":"Q45798"}}]}}""")
        )
        // 記事はあるが画像がない（別の同じ名前の市は探さない）
        assertEquals(WikipediaPage(null), WikimediaImages.wikipediaPage("""{"query":{"pages":[{"pageid":1,"title":"某村"}]}}"""))
        assertNull(WikimediaImages.wikipediaPage("""{"query":{"pages":[{"ns":0,"title":"岐阜市 (岐阜県)","missing":true}]}}"""))
        assertNull(WikimediaImages.wikipediaPage("""{"query":{"pages":[{"pageid":7304,"title":"府中市","pageprops":{"disambiguation":""}}]}}"""))
        assertNull(WikimediaImages.wikipediaPage("not json"))
    }

    @Test
    fun `控えを書いて読み戻す（見つからなかった市も控える）`() {
        val entries = mapOf(
            "岐阜県岐阜市" to CityImageEntry(CommonsImage("https://u/gifu.jpg", "Taro / CC BY-SA 4.0 / Wikimedia Commons"), 10L),
            "岐阜県白川村" to CityImageEntry(null, 20L)
        )
        assertEquals(entries, CityImageCache.decode(CityImageCache.encode(entries)))
        assertEquals(emptyMap<String, CityImageEntry>(), CityImageCache.decode("broken"))
    }

    @Test
    fun `施設は写真、チェーン店のブランドはロゴを引く`() {
        val place = WikidataRef.parse("Q801124")!!
        assertFalse(place.isBrand)
        assertEquals("P18", place.imageProperty)
        val brand = WikidataRef.parse("brand:Q1204169")!!
        assertTrue(brand.isBrand)
        assertEquals("Q1204169", brand.id)
        assertEquals("P154", brand.imageProperty)
        assertEquals("brand:Q1204169", brand.encoded)
        assertNull(WikidataRef.parse("brand:abc"))
        assertNull(WikidataRef.parse(null))

        val entity = """{"entities":{"Q1204169":{"claims":{
            "P18":[{"mainsnak":{"datavalue":{"value":"ThinkPark.JPG"}}}],
            "P154":[{"mainsnak":{"datavalue":{"value":"MOS-Burger-Logo.svg"}}}]}}}}"""
        assertEquals("MOS-Burger-Logo.svg", WikimediaImages.imageFileName(entity, brand.id, brand.imageProperty))
        assertEquals("ThinkPark.JPG", WikimediaImages.imageFileName(entity, brand.id))
    }
}
