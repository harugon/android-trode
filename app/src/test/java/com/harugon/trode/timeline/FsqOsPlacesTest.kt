package com.harugon.trode.timeline

import com.harugon.trode.data.local.ExternalPlaceRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FsqOsPlacesTest {

    private val lat = 35.681200
    private val lon = 139.767100

    private fun row(id: String, name: String, dLatM: Double, category: String?) = FsqOsPlaces.Row(
        fsqPlaceId = id,
        name = name,
        latitude = lat + dLatM / 111_320.0,
        longitude = lon,
        category = category
    )

    @Test
    fun `分類のラベルを英小文字のスラッグの階層にする`() {
        assertEquals(
            "fsq:dining_and_drinking/cafe_coffee_and_tea_house/cafe",
            FsqOsPlaces.typeOf("Dining and Drinking > Cafe, Coffee, and Tea House > Café")
        )
        assertEquals("fsq:arts_and_entertainment", FsqOsPlaces.typeOf("Arts & Entertainment"))
        assertEquals("fsq:unknown", FsqOsPlaces.typeOf(null))
        assertEquals("fsq:unknown", FsqOsPlaces.typeOf("  "))
    }

    @Test
    fun `種類の表示名は細かい分類から探し、なければ大分類`() {
        assertEquals("カフェ", PoiSource.typeLabel("fsq:dining_and_drinking/cafe_coffee_and_tea_house/cafe"))
        assertEquals("駅", PoiSource.typeLabel("fsq:travel_and_transportation/transport_hub/rail_station"))
        assertEquals("飲食店", PoiSource.typeLabel("fsq:dining_and_drinking/restaurant/peruvian_restaurant"))
        assertEquals("施設", PoiSource.typeLabel("fsq:unknown"))
        val japanese = "fsq:dining_and_drinking/restaurant/asian_restaurant/japanese_restaurant"
        assertEquals("うどん店", PoiSource.typeLabel("$japanese/udon_restaurant"))
        assertEquals("ファミレス", PoiSource.typeLabel("$japanese/japanese_family_restaurant"))
        assertEquals("名前のない細かい分類は、1つ上の名前", "和食店", PoiSource.typeLabel("$japanese/kaiseki_restaurant"))
        assertEquals("診療所", PoiSource.typeLabel(FsqOsPlaces.typeOf("Health and Medicine > Physician > Doctor's Office")))
    }

    @Test
    fun `場所の種類は階層の途中も見て決める`() {
        assertEquals(PlaceKind.FOOD, PlaceKinds.ofType("fsq:dining_and_drinking/restaurant/japanese_restaurant"))
        assertEquals(PlaceKind.LODGING, PlaceKinds.ofType("fsq:travel_and_transportation/lodging/hotel"))
        assertEquals(PlaceKind.TRANSIT, PlaceKinds.ofType("fsq:travel_and_transportation/transport_hub/rail_station"))
        assertEquals(PlaceKind.LEARNING, PlaceKinds.ofType("fsq:community_and_government/education/primary_and_secondary_school"))
        assertEquals(PlaceKind.SHOPPING, PlaceKinds.ofType("fsq:retail/convenience_store"))
        assertEquals(null, PlaceKinds.ofType("fsq:unknown"))
    }

    @Test
    fun `円の外と名前のない行を除き、近い順に並べて同じ名前は近い方だけ残す`() {
        val rows = listOf(
            row("far", "遠い店", 120.0, "Retail"),
            row("b", "ローソン", 40.0, "Retail > Convenience Store"),
            row("a", "スターバックス", 10.0, "Dining and Drinking > Café"),
            row("dup", "ローソン", 60.0, "Retail > Convenience Store"),
            row("noname", "  ", 5.0, "Retail")
        )

        val candidates = FsqOsPlaces.toCandidates(rows, lat, lon, 100.0)

        assertEquals(listOf("スターバックス", "ローソン"), candidates.map { it.name })
        assertEquals(listOf("a", "b"), candidates.map { it.externalId })
        assertEquals("fsq:dining_and_drinking/cafe", candidates[0].type)
        assertEquals(FsqOsPlaces.ATTRIBUTION, candidates[0].attribution)
        assertEquals(10.0, candidates[0].distanceM, 0.5)
    }

    @Test
    fun `駅は少し優先する`() {
        val rows = listOf(
            row("shop", "売店", 30.0, "Retail"),
            row("st", "東京駅", 50.0, "Travel and Transportation > Transport Hub > Rail Station")
        )

        val candidates = FsqOsPlaces.toCandidates(rows, lat, lon, 100.0)

        assertEquals(listOf("東京駅", "売店"), candidates.map { it.name })
    }

    @Test
    fun `検索範囲の四角は半径の円を囲む`() {
        val box = FsqOsPlaces.boundingBox(lat, lon, 100.0)
        val north = GeoMath.distance(lat, lon, box.maxLat, lon)
        val east = GeoMath.distance(lat, lon, lat, box.maxLng)

        assertTrue(north in 99.0..101.0)
        assertTrue(east in 99.0..101.0)
        assertEquals(4, box.args.size)
    }

    @Test
    fun `候補を選んだときの出どころは fsq と fsq_place_id`() {
        val candidate = FsqOsPlaces.toCandidates(listOf(row("4b0587e9f964a520", "カフェ", 5.0, "Dining and Drinking")), lat, lon, 50.0)
            .single()

        val ref = candidate.externalRef(PoiSource.FSQ_OS_PLACES)

        assertEquals(ExternalPlaceRef.SOURCE_FSQ, ref.source)
        assertEquals("4b0587e9f964a520", ref.id)
        assertEquals("fsq:dining_and_drinking", ref.facilityType)
    }

    @Test
    fun `自動取得の検索先として設定で選べる`() {
        assertTrue(PoiSource.FSQ_OS_PLACES in PoiSource.AUTO_LOOKUP)
        assertEquals(PoiSource.FSQ_OS_PLACES, PoiSource.fromKey("fsq"))
    }

    @Test
    fun `日付変更線の反対側の施設も検索範囲に入る`() {
        val boxes = FsqOsPlaces.boundingBoxes(0.0, 179.9999, 100.0)
        assertEquals(2, boxes.size)
        assertTrue(boxes.any { 179.9998 in it.minLng..it.maxLng })
        assertTrue(boxes.any { -179.9998 in it.minLng..it.maxLng })
        assertTrue(boxes.none { 0.0 in it.minLng..it.maxLng })
        val rows = listOf(
            FsqOsPlaces.Row("a", "東", 0.0, 179.9998, null),
            FsqOsPlaces.Row("b", "西", 0.0, -179.9998, null)
        )
        assertEquals(2, FsqOsPlaces.toCandidates(rows, 0.0, 179.9999, 100.0).size)
        assertEquals(listOf(FsqOsPlaces.boundingBox(lat, lon, 100.0)), FsqOsPlaces.boundingBoxes(lat, lon, 100.0))
    }

}
