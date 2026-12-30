package com.harugon.trode.timeline

import com.harugon.trode.data.local.ExternalPlaceRef
import com.harugon.trode.data.local.PlaceEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverpassPoiTest {

    private val lat = 35.681200
    private val lon = 139.767100

    @Test
    fun `クエリは半径と座標を含み、名前付きの施設と駅を探す`() {
        val query = OverpassPoi.buildQuery(lat, lon, 50.4)

        assertTrue(query.startsWith("[out:json]"))
        assertTrue(query.contains("nwr(around:50,35.681200,139.767100)[\"name\"][\"amenity\"];"))
        assertTrue(query.contains("[\"name\"][\"shop\"]"))
        assertTrue(query.contains("[\"name\"][\"railway\"=\"station\"]"))
        assertTrue(query.trimEnd().endsWith("out tags center ${OverpassPoi.MAX_RESULTS};"))
    }

    @Test
    fun `広い範囲を探すときは受け取る件数を増やせる`() {
        val query = OverpassPoi.buildQuery(lat, lon, 1_000.0, limit = 200)

        assertTrue(query.contains("around:1000,35.681200,139.767100"))
        assertTrue(query.trimEnd().endsWith("out tags center 200;"))
    }

    @Test
    fun `近い順に並び、日本語名を優先する`() {
        val json = """
            {"elements": [
              {"type": "node", "id": 1, "lat": 35.6815, "lon": 139.7671,
               "tags": {"name": "Far Cafe", "amenity": "cafe"}},
              {"type": "node", "id": 2, "lat": 35.6812, "lon": 139.7672,
               "tags": {"name": "Starbucks", "name:ja": "スターバックス", "amenity": "cafe"}}
            ]}
        """.trimIndent()

        val result = OverpassPoi.parse(json, lat, lon, 50.0)

        assertEquals(listOf("スターバックス", "Far Cafe"), result.map { it.name })
        assertEquals("amenity=cafe", result[0].type)
    }

    @Test
    fun `建物や敷地は中心が遠くても検索半径で頭打ちにし、中にある店の点を優先する`() {
        val json = """
            {"elements": [
              {"type": "way", "id": 10, "center": {"lat": 35.6830, "lon": 139.7671},
               "tags": {"name": "大きな公園", "leisure": "park"}},
              {"type": "node", "id": 11, "lat": 35.6814, "lon": 139.7671,
               "tags": {"name": "売店", "shop": "convenience"}}
            ]}
        """.trimIndent()

        val result = OverpassPoi.parse(json, lat, lon, 50.0)

        assertEquals(listOf("売店", "大きな公園"), result.map { it.name })
        assertEquals(50.0, result[1].distanceM, 0.001)
        assertFalse(result[0].isArea)
        assertTrue(result[1].isArea)
    }

    @Test
    fun `候補には要素の種類と番号を ID として持ち、選んだときは OpenStreetMap の施設として保存する`() {
        val json = """
            {"elements": [
              {"type": "way", "id": 10, "center": {"lat": 35.6830, "lon": 139.7671},
               "tags": {"name": "大きな公園", "leisure": "park"}},
              {"type": "node", "id": 123456789, "lat": 35.6814, "lon": 139.7671,
               "tags": {"name": "売店", "shop": "convenience"}}
            ]}
        """.trimIndent()

        val result = OverpassPoi.parse(json, lat, lon, 50.0)

        assertEquals(listOf("node/123456789", "way/10"), result.map { it.externalId })
        assertEquals(
            ExternalPlaceRef(ExternalPlaceRef.SOURCE_OPEN_STREET_MAP, "node/123456789", attribution = null, facilityType = "shop=convenience"),
            result[0].externalRef(PoiSource.OPEN_STREET_MAP)
        )
    }

    @Test
    fun `駐輪場や自販機など滞在先として不自然なものと名前のないものは除く`() {
        val json = """
            {"elements": [
              {"type": "node", "id": 1, "lat": 35.6812, "lon": 139.7671,
               "tags": {"name": "駐輪場", "amenity": "bicycle_parking"}},
              {"type": "node", "id": 2, "lat": 35.6812, "lon": 139.7671,
               "tags": {"name": "自販機", "amenity": "vending_machine"}},
              {"type": "node", "id": 3, "lat": 35.6812, "lon": 139.7671,
               "tags": {"amenity": "restaurant"}},
              {"type": "node", "id": 4, "lat": 35.6812, "lon": 139.7671,
               "tags": {"name": "看板", "highway": "bus_stop"}},
              {"type": "node", "id": 5, "lat": 35.6813, "lon": 139.7671,
               "tags": {"name": "東京", "railway": "station"}}
            ]}
        """.trimIndent()

        val result = OverpassPoi.parse(json, lat, lon, 50.0)

        assertEquals(listOf("東京駅"), result.map { it.name })
        assertEquals("railway=station", result[0].type)
    }

    @Test
    fun `駅は構内の店より少し優先するが、すぐ近くの店には譲る`() {
        // 東京駅丸の内口の実データ: 構内の売店 28m、駅 33m → 駅を選ぶ
        val atStation = OverpassPoi.parse(
            stationJson(shopLat = 35.68145, stationLat = 35.68150),
            lat, lon, 50.0
        )
        assertEquals("東京駅", atStation.first().name)

        // 店 10m、駅 45m → 店を選ぶ
        val nextToShop = OverpassPoi.parse(
            stationJson(shopLat = 35.68129, stationLat = 35.68160),
            lat, lon, 50.0
        )
        assertEquals("駅弁屋", nextToShop.first().name)
    }

    @Test
    fun `すでに駅で終わる名前や日本語以外の駅名には駅を付けない`() {
        val json = """
            {"elements": [
              {"type": "node", "id": 1, "lat": 35.6812, "lon": 139.7671,
               "tags": {"name": "東京駅", "public_transport": "station"}},
              {"type": "node", "id": 2, "lat": 35.6813, "lon": 139.7671,
               "tags": {"name": "Gare du Nord", "railway": "station"}}
            ]}
        """.trimIndent()

        assertEquals(listOf("東京駅", "Gare du Nord"), OverpassPoi.parse(json, lat, lon, 50.0).map { it.name })
    }

    private fun stationJson(shopLat: Double, stationLat: Double) = """
        {"elements": [
          {"type": "node", "id": 1, "lat": $shopLat, "lon": $lon,
           "tags": {"name": "駅弁屋", "shop": "convenience"}},
          {"type": "node", "id": 2, "lat": $stationLat, "lon": $lon,
           "tags": {"name": "東京", "name:en": "Tokyo", "railway": "station"}}
        ]}
    """.trimIndent()

    @Test
    fun `同じ名前が点と建物で重複したら近い方だけ残す`() {
        val json = """
            {"elements": [
              {"type": "way", "id": 1, "center": {"lat": 35.6812, "lon": 139.7671},
               "tags": {"name": "図書館", "amenity": "library"}},
              {"type": "node", "id": 2, "lat": 35.6812, "lon": 139.7671,
               "tags": {"name": "図書館", "amenity": "library"}}
            ]}
        """.trimIndent()

        assertEquals(1, OverpassPoi.parse(json, lat, lon, 50.0).size)
    }

    @Test
    fun `種類の表示名は代表的なものを日本語にし、知らない種類はキーで大まかに分ける`() {
        assertEquals("カフェ", OverpassPoi.typeLabel("amenity=cafe"))
        assertEquals("コンビニ", OverpassPoi.typeLabel("shop=convenience"))
        assertEquals("駅", OverpassPoi.typeLabel("railway=station"))
        assertEquals("お店", OverpassPoi.typeLabel("shop=bicycle"))
        assertEquals("オフィス", OverpassPoi.typeLabel("office=company"))
        assertEquals("施設", OverpassPoi.typeLabel("amenity=something_new"))
    }

    @Test
    fun `該当がなければ空`() {
        assertTrue(OverpassPoi.parse("""{"elements": []}""", lat, lon, 50.0).isEmpty())
        assertTrue(OverpassPoi.parse("""{"remark": "runtime error"}""", lat, lon, 50.0).isEmpty())
    }

    @Test
    fun `命名済み・取得済み・自宅・できたばかりの場所は問い合わせず、見つからなかった場所は30日後に再び問い合わせる`() {
        val now = 100L * 24 * 60 * 60 * 1000L
        val day = 24 * 60 * 60 * 1000L
        val base = PlaceEntity(latitude = lat, longitude = lon, radiusMeters = 50.0, createdAt = 0, updatedAt = 0)

        assertTrue(PlacePoiNamer.needsLookup(base, now))
        assertFalse(PlacePoiNamer.needsLookup(base.copy(name = "行きつけ"), now))
        assertFalse(PlacePoiNamer.needsLookup(base.copy(poiName = "カフェ"), now))
        assertFalse(PlacePoiNamer.needsLookup(base.copy(category = PlaceEntity.CATEGORY_HOME), now))
        assertFalse(PlacePoiNamer.needsLookup(base.copy(autoCategory = PlaceEntity.CATEGORY_HOME), now))
        assertFalse(PlacePoiNamer.needsLookup(base.copy(poiAttemptedAt = now - 10 * day), now))
        assertTrue(PlacePoiNamer.needsLookup(base.copy(poiAttemptedAt = now - 31 * day), now))
        // できたばかりの場所は、夜の滞在で自宅の候補か見分けられるよう1日待つ
        assertFalse(PlacePoiNamer.needsLookup(base.copy(createdAt = now - 23 * 60 * 60 * 1000L), now))
        assertTrue(PlacePoiNamer.needsLookup(base.copy(createdAt = now - 25 * 60 * 60 * 1000L), now))
        // 離れた場所を端末の中で探すときは待たない（ほかの条件は変わらない）
        assertTrue(PlacePoiNamer.needsLookup(base.copy(createdAt = now), now, skipsWait = true))
        assertFalse(PlacePoiNamer.needsLookup(base.copy(createdAt = now, name = "行きつけ"), now, skipsWait = true))
        assertFalse(PlacePoiNamer.needsLookup(base.copy(createdAt = now, poiAttemptedAt = now), now, skipsWait = true))
    }

    @Test
    fun `自動の施設名を使わないにした場所は、何日たっても検索先を切り替えても問い合わせない`() {
        val now = 100L * 24 * 60 * 60 * 1000L
        val day = 24 * 60 * 60 * 1000L
        val dismissed = PlaceEntity(
            latitude = lat, longitude = lon, radiusMeters = 50.0, createdAt = 0, updatedAt = 0,
            poiAttemptedAt = now - 60 * day, poiDismissedAt = now - 60 * day
        )

        assertFalse(PlacePoiNamer.needsLookup(dismissed, now))
        assertFalse(PlacePoiNamer.needsLookup(dismissed.copy(poiAttemptedAt = null), now, sourceChangedAt = now - day))
    }

    @Test
    fun `検索先を切り替えると、それより前に見つからなかった場所を待たずに調べ直す`() {
        val now = 100L * 24 * 60 * 60 * 1000L
        val day = 24 * 60 * 60 * 1000L
        val notFound = PlaceEntity(
            latitude = lat, longitude = lon, radiusMeters = 50.0, createdAt = 0, updatedAt = 0,
            poiAttemptedAt = now - 10 * day
        )

        assertTrue(PlacePoiNamer.needsLookup(notFound, now, sourceChangedAt = now - day))
        // 切り替えた後に新しい検索先でも見つからなかった場所は、30日待つ
        assertFalse(PlacePoiNamer.needsLookup(notFound.copy(poiAttemptedAt = now - day / 2), now, sourceChangedAt = now - day))
        // 取得済みの施設名は切り替えても残す
        assertFalse(PlacePoiNamer.needsLookup(notFound.copy(poiName = "カフェ"), now, sourceChangedAt = now - day))
    }

    @Test
    fun `表示名はユーザー命名・自宅職場を優先し、施設名は住所より優先する`() {
        val base = PlaceEntity(
            latitude = lat, longitude = lon, radiusMeters = 50.0,
            addressShort = "千代田区丸の内1丁目", poiName = "スターバックス",
            createdAt = 0, updatedAt = 0
        )

        assertEquals("スターバックス", base.displayName)
        assertEquals("行きつけ", base.copy(name = "行きつけ").displayName)
        assertEquals("職場", base.copy(autoCategory = PlaceEntity.CATEGORY_WORK).displayName)
        assertEquals("千代田区丸の内1丁目", base.copy(poiName = null).displayName)
    }

    @Test
    fun `Wikidata の ID があれば一緒に読み、形の違うものは捨てる`() {
        val json = """
            {"elements": [
              {"type": "node", "id": 1, "lat": 35.6812, "lon": 139.7671,
               "tags": {"name": "東京駅", "railway": "station", "wikidata": "Q801124"}},
              {"type": "node", "id": 2, "lat": 35.6813, "lon": 139.7672,
               "tags": {"name": "Cafe", "amenity": "cafe", "wikidata": "not-an-id"}}
            ]}
        """.trimIndent()

        val result = OverpassPoi.parse(json, lat, lon, 50.0).associateBy { it.type }

        assertEquals("Q801124", result["railway=station"]?.wikidata)
        assertEquals(null, result["amenity=cafe"]?.wikidata)
    }

    @Test
    fun `施設に Wikidata の ID がなければ、チェーン店のブランドの ID を brand の形で読む`() {
        val json = """
            {"elements": [
              {"type": "node", "id": 1, "lat": 35.6812, "lon": 139.7671,
               "tags": {"name": "モスバーガー 岐阜駅前店", "amenity": "fast_food", "brand:wikidata": "Q1204169"}},
              {"type": "node", "id": 2, "lat": 35.6813, "lon": 139.7672,
               "tags": {"name": "岐阜城", "tourism": "attraction", "wikidata": "Q1195436", "brand:wikidata": "Q1"}}
            ]}
        """.trimIndent()

        val result = OverpassPoi.parse(json, lat, lon, 50.0).associateBy { it.type }

        assertEquals("brand:Q1204169", result["amenity=fast_food"]?.wikidata)
        // 施設そのものの ID を優先する
        assertEquals("Q1195436", result["tourism=attraction"]?.wikidata)
    }
}
