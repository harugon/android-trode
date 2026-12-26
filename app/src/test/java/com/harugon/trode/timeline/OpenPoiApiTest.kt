package com.harugon.trode.timeline

import com.harugon.trode.data.local.ExternalPlaceRef
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenPoiApiTest {

    private val lat = 35.681200
    private val lon = 139.767100

    /** OpenPOI の施設1件（実際の応答の形） */
    private fun facility(
        name: String,
        category: String,
        lat: Any,
        lng: Any,
        source: String = "overture",
        licenses: String = "[\"CDLA-Permissive-2.0\"]",
        attributions: String = "[\"Overture Maps Foundation, overturemaps.org\"]"
    ) = """
        {"name": "$name", "name_kana": "", "prefecture": "東京都", "city": "千代田区", "address": "",
         "category": "$category", "business_type": "$category", "lat": ${if (lat is String) "\"$lat\"" else lat},
         "lng": ${if (lng is String) "\"$lng\"" else lng}, "level": "", "source": "$source",
         "licenses": $licenses, "attributions": $attributions}
    """.trimIndent()

    private fun response(vararg facilities: String) =
        """{"count": ${facilities.size}, "scope": "view", "results": [${facilities.joinToString(",")}]}"""

    @Test
    fun `URL は経度・緯度の順の中心と半径を含み、キーワードを付けない`() {
        val url = OpenPoiApi.buildUrl(lat, lon, 50.4)

        assertEquals(
            "https://api.openpoiapi.com/v1/search?center=139.767100,35.681200&radius=50&limit=${OpenPoiApi.MAX_RESULTS}",
            url
        )
    }

    @Test
    fun `近い順に並び、種類に接頭辞を付け、出典を残す`() {
        val json = response(
            facility("遠いカフェ", "cafe", 35.6815, 139.7671),
            facility("近いコンビニ", "convenience_store", 35.6812, 139.7672)
        )

        val result = OpenPoiApi.parse(json, lat, lon, 50.0)

        assertEquals(listOf("近いコンビニ", "遠いカフェ"), result.map { it.name })
        assertEquals("openpoi:convenience_store", result[0].type)
        assertFalse(result[0].isArea)
        val attribution = JSONObject(result[0].attribution!!)
        assertEquals("CDLA-Permissive-2.0", attribution.getJSONArray("licenses").getString(0))
        assertEquals("Overture Maps Foundation, overturemaps.org", attribution.getJSONArray("attributions").getString(0))
    }

    @Test
    fun `ID を返さないので、データの出どころと座標を ID の代わりにし、選んだときは出典も一緒に保存する`() {
        val json = response(facility("近いコンビニ", "convenience_store", 35.681236, 139.767124, source = "jff"))

        val candidate = OpenPoiApi.parse(json, lat, lon, 50.0).single()

        assertEquals("jff/35.681236,139.767124", candidate.externalId)
        val ref = candidate.externalRef(PoiSource.OPEN_POI)
        assertEquals(ExternalPlaceRef.SOURCE_OPEN_POI, ref.source)
        assertEquals("jff/35.681236,139.767124", ref.id)
        assertEquals(candidate.attribution, ref.attribution)
        assertEquals("openpoi:convenience_store", ref.facilityType)
    }

    @Test
    fun `応答に施設の ID があればそれを使う`() {
        val withId = facility("近いコンビニ", "convenience_store", 35.6812, 139.7672).replaceFirst("{", "{\"id\": \"poi-42\", ")

        val candidate = OpenPoiApi.parse(response(withId), lat, lon, 50.0).single()

        assertEquals("poi-42", candidate.externalId)
    }

    @Test
    fun `住所から位置を付けて同じ座標に重なった施設は、位置が個別に分かる施設より後ろにする`() {
        val json = response(
            facility("構内の店A", "grocery", 35.681236, 139.767124, source = "jff"),
            facility("構内の店B", "convenience_store", 35.681236, 139.767124, source = "jff"),
            facility("少し離れたカフェ", "cafe", 35.6815, 139.7671)
        )

        val result = OpenPoiApi.parse(json, lat, lon, 50.0)

        assertEquals("少し離れたカフェ", result[0].name)
        assertTrue(result.drop(1).all { it.isArea && it.distanceM == 50.0 })
    }

    @Test
    fun `駅は国土数値情報のものだけを使い、少し優先する`() {
        val json = response(
            facility("近くの店", "retail_other", 35.68125, 139.7671),
            facility("あさま601号", "station", 35.68121, 139.7671),
            facility("東京駅", "station", 35.68150, 139.7671, source = "n02")
        )

        val result = OpenPoiApi.parse(json, lat, lon, 50.0)

        assertEquals(listOf("近くの店", "東京駅"), result.map { it.name })

        val farShop = response(
            facility("駅から離れた店", "retail_other", 35.68140, 139.7671),
            facility("東京駅", "station", 35.68150, 139.7671, source = "n02")
        )
        assertEquals("東京駅", OpenPoiApi.parse(farShop, lat, lon, 50.0).first().name)
    }

    @Test
    fun `座標がない施設と半径の外の施設は除く`() {
        val json = response(
            facility("座標なし", "cafe", "", ""),
            facility("遠くの店", "cafe", 35.6900, 139.7671),
            facility("名前なし", "cafe", 35.6812, 139.7671).replace("\"name\": \"名前なし\"", "\"name\": \"\"")
        )

        assertTrue(OpenPoiApi.parse(json, lat, lon, 50.0).isEmpty())
    }

    @Test
    fun `出典の配列がなければ attribution は null`() {
        val json = response(facility("店", "cafe", 35.6812, 139.7671, licenses = "[]", attributions = "[]"))

        assertNull(OpenPoiApi.parse(json, lat, lon, 50.0).single().attribution)
    }

    @Test
    fun `空の結果やエラー応答は空の一覧にする`() {
        assertTrue(OpenPoiApi.parse(response(), lat, lon, 50.0).isEmpty())
        assertTrue(OpenPoiApi.parse("""{"error": "invalid center"}""", lat, lon, 50.0).isEmpty())
    }

    @Test
    fun `種類の表示名は検索先の書式で見分ける`() {
        assertEquals("カフェ", PoiSource.typeLabel("openpoi:cafe"))
        assertEquals("コンビニ", PoiSource.typeLabel("openpoi:convenience_store"))
        assertEquals("施設", PoiSource.typeLabel("openpoi:unknown"))
        assertEquals("カフェ", PoiSource.typeLabel("amenity=cafe"))
        assertEquals("駅", PoiSource.typeLabel("railway=station"))
    }

    @Test
    fun `保存した検索先の値を読み、知らない値は既定に戻す`() {
        assertEquals(PoiSource.OPEN_STREET_MAP, PoiSource.fromKey("osm"))
        assertEquals(PoiSource.OPEN_POI, PoiSource.fromKey("openpoi"))
        assertEquals(PoiSource.DEFAULT, PoiSource.fromKey(null))
        assertEquals(PoiSource.DEFAULT, PoiSource.fromKey("something"))
    }
}
