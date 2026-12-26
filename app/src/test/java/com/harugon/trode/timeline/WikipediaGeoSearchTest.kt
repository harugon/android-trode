package com.harugon.trode.timeline

import com.harugon.trode.data.local.ExternalPlaceRef
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WikipediaGeoSearchTest {

    /** 東京駅の丸の内口あたり */
    private val lat = 35.681200
    private val lon = 139.767100

    private fun article(pageId: Long, title: String, lat: Double, lon: Double) =
        """{"pageid": $pageId, "ns": 0, "title": "$title", "lat": $lat, "lon": $lon, "dist": 0, "primary": true}"""

    private fun response(vararg articles: String) =
        """{"batchcomplete": true, "query": {"geosearch": [${articles.joinToString(",")}]}}"""

    @Test
    fun `URL は日本語版の GeoSearch に座標と半径と件数を渡し、記事の主な座標だけを探す`() {
        val url = WikipediaGeoSearch.buildUrl(lat, lon, 300.4)

        assertTrue(url.startsWith("https://ja.wikipedia.org/w/api.php?action=query&list=geosearch"))
        assertTrue(url.contains("gscoord=35.681200%7C139.767100"))
        assertTrue(url.contains("gsradius=300"))
        assertTrue(url.contains("gslimit=${WikipediaGeoSearch.MAX_RESULTS}"))
        assertTrue(url.contains("gsprimary=primary"))
        assertTrue(url.contains("gsnamespace=0"))
        assertTrue(url.contains("format=json"))
    }

    @Test
    fun `半径は API が受け付ける範囲に収める`() {
        assertTrue(WikipediaGeoSearch.buildUrl(lat, lon, 1.0).contains("gsradius=10&"))
        assertTrue(WikipediaGeoSearch.buildUrl(lat, lon, 50_000.0).contains("gsradius=10000&"))
    }

    @Test
    fun `記事を近い順に並べ、駅は少し優先する`() {
        val json = response(
            // 約110m
            article(1, "丸ビル", 35.6822, 139.7671),
            // 約170m（駅は距離を半分として並べる）
            article(2, "東京駅", 35.6812, 139.7690),
            // 約40m
            article(3, "東京中央郵便局", 35.6812, 139.7666)
        )

        val result = WikipediaGeoSearch.parse(json, lat, lon, 500.0)

        assertEquals(listOf("東京中央郵便局", "東京駅", "丸ビル"), result.map { it.name })
        assertEquals(WikipediaGeoSearch.TYPE_STATION, result[1].type)
        assertEquals(WikipediaGeoSearch.TYPE_ARTICLE, result[0].type)
        assertEquals("jawiki/2", result[1].externalId)
        assertFalse("記事の座標は代表点なので、距離を出す", result[0].isArea)
    }

    @Test
    fun `題名の曖昧さ回避の括弧を外し、駅かどうかは外した名前で見分ける`() {
        val json = response(article(10, "府中駅 (東京都)", 35.6813, 139.7672), article(11, "日本橋 (東京都中央区)", 35.6814, 139.7672))

        val result = WikipediaGeoSearch.parse(json, lat, lon, 100.0)

        assertEquals(listOf("府中駅", "日本橋"), result.map { it.name })
        assertEquals(WikipediaGeoSearch.TYPE_STATION, result[0].type)
    }

    @Test
    fun `半径の外・座標や題名のない記事は除く`() {
        val json = """
            {"query": {"geosearch": [
              ${article(1, "遠い記事", 35.6900, 139.7671)},
              {"pageid": 2, "ns": 0, "title": "座標なし"},
              {"pageid": 3, "ns": 0, "title": "", "lat": 35.6812, "lon": 139.7671}
            ]}}
        """.trimIndent()

        assertTrue(WikipediaGeoSearch.parse(json, lat, lon, 300.0).isEmpty())
    }

    @Test
    fun `結果がなければ空の一覧、エラー応答は失敗として扱う`() {
        assertTrue(WikipediaGeoSearch.parse(response(), lat, lon, 100.0).isEmpty())
        assertTrue(WikipediaGeoSearch.parse("""{"batchcomplete": true}""", lat, lon, 100.0).isEmpty())
        try {
            WikipediaGeoSearch.parse("""{"error": {"code": "invalid-coord", "info": "Invalid coordinate"}}""", lat, lon, 100.0)
            throw AssertionError("エラー応答を空の結果として扱った")
        } catch (e: JSONException) {
            assertTrue(e.message!!.contains("invalid-coord"))
        }
    }

    @Test
    fun `記事のページの URL を ID から作る`() {
        assertEquals("https://ja.wikipedia.org/?curid=12345", WikipediaGeoSearch.articleUrl("jawiki/12345"))
        assertNull(WikipediaGeoSearch.articleUrl("node/1"))
        assertNull(WikipediaGeoSearch.articleUrl("jawiki/abc"))
        assertNull(WikipediaGeoSearch.articleUrl(null))
    }

    @Test
    fun `選んだ記事は Wikipedia の施設として保存する`() {
        val candidate = WikipediaGeoSearch.parse(response(article(2, "東京駅", 35.6812, 139.7672)), lat, lon, 100.0).single()

        // 施設の種類も一緒に保存する（場所の種類を決めるのに使う）
        assertEquals(ExternalPlaceRef("wikipedia", "jawiki/2", facilityType = WikipediaGeoSearch.TYPE_STATION), candidate.externalRef(PoiSource.WIKIPEDIA))
        assertEquals("駅", PoiSource.typeLabel(candidate.type))
        assertEquals("Wikipedia の記事", PoiSource.typeLabel(WikipediaGeoSearch.TYPE_ARTICLE))
    }

    @Test
    fun `Wikipedia は自動取得の検索先として選べない`() {
        assertFalse(PoiSource.WIKIPEDIA.autoLookup)
        assertFalse(PoiSource.WIKIPEDIA in PoiSource.AUTO_LOOKUP)
        assertEquals(listOf(PoiSource.FSQ_OS_PLACES, PoiSource.OPEN_POI, PoiSource.OPEN_STREET_MAP), PoiSource.AUTO_LOOKUP)
        // 何かの拍子に保存されていても、自動取得は既定の検索先で行う
        assertEquals(PoiSource.DEFAULT, PoiSource.fromKey("wikipedia"))
    }
}
