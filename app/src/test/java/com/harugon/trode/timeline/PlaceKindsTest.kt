package com.harugon.trode.timeline

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.ui.PlaceLook
import com.harugon.trode.ui.placeKindText
import com.harugon.trode.ui.placeLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class PlaceKindsTest {

    private val base = PlaceEntity(placeId = 1, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, createdAt = 0, updatedAt = 0)
    private val hour = 60 * 60 * 1000L

    @Test
    fun `OpenStreetMap のタグから種類を決める`() {
        assertEquals(PlaceKind.FOOD, PlaceKinds.ofType("amenity=cafe"))
        assertEquals(PlaceKind.FOOD, PlaceKinds.ofType("shop=bakery"))
        assertEquals(PlaceKind.SHOPPING, PlaceKinds.ofType("shop=convenience"))
        assertEquals(PlaceKind.TRANSIT, PlaceKinds.ofType("railway=station"))
        assertEquals(PlaceKind.LEARNING, PlaceKinds.ofType("amenity=library"))
        assertEquals(PlaceKind.MEDICAL, PlaceKinds.ofType("amenity=dentist"))
        assertEquals(PlaceKind.SPORTS, PlaceKinds.ofType("leisure=fitness_centre"))
        assertEquals(PlaceKind.OUTING, PlaceKinds.ofType("leisure=park"))
        assertEquals(PlaceKind.OUTING, PlaceKinds.ofType("amenity=cinema"))
        assertEquals(PlaceKind.LODGING, PlaceKinds.ofType("tourism=hotel"))
        assertEquals(PlaceKind.PUBLIC, PlaceKinds.ofType("amenity=post_office"))
    }

    @Test
    fun `対応表にないタグはキーで大まかに決める`() {
        assertEquals("店はどれも買い物", PlaceKind.SHOPPING, PlaceKinds.ofType("shop=hardware"))
        assertEquals(PlaceKind.MEDICAL, PlaceKinds.ofType("healthcare=physiotherapist"))
        assertEquals(PlaceKind.OUTING, PlaceKinds.ofType("tourism=viewpoint"))
        assertEquals("運動の施設は運動", PlaceKind.SPORTS, PlaceKinds.ofType("leisure=swimming_pool"))
        assertEquals("ほかのレジャーは公園・観光", PlaceKind.OUTING, PlaceKinds.ofType("leisure=amusement_arcade"))
        assertNull("知らないキー", PlaceKinds.ofType("building=yes"))
    }

    @Test
    fun `OpenPOI と Wikipedia の種類から決める`() {
        assertEquals(PlaceKind.FOOD, PlaceKinds.ofType("openpoi:bar_izakaya"))
        assertEquals(PlaceKind.SHOPPING, PlaceKinds.ofType("openpoi:convenience_store"))
        assertEquals(PlaceKind.TRANSIT, PlaceKinds.ofType("openpoi:station"))
        assertNull("知らない分類", PlaceKinds.ofType("openpoi:unknown"))
        assertEquals(PlaceKind.TRANSIT, PlaceKinds.ofType(WikipediaGeoSearch.TYPE_STATION))
        assertEquals(PlaceKind.OUTING, PlaceKinds.ofType("wikipedia:article"))
        assertNull(PlaceKinds.ofType(null))
        assertNull(PlaceKinds.ofType(" "))
    }

    @Test
    fun `自動取得した施設と違う名前を自分で付けたら、その名前の種類を先に使う`() {
        fun named(name: String, poi: String? = "見本マート", type: String? = "shop=convenience") = base.copy(name = name, poiName = poi, poiType = type)
        for ((name, kind, label) in listOf(
            Triple("見本歯科医院", PlaceKind.MEDICAL, "歯科"), Triple("見本歯科 駅前院", PlaceKind.MEDICAL, "歯科"), Triple("見本ﾃﾞﾝﾀﾙｸﾘﾆｯｸ", PlaceKind.MEDICAL, "歯科"),
            Triple("見本動物病院", PlaceKind.MEDICAL, "動物病院"), Triple("見本大学病院", PlaceKind.MEDICAL, null), Triple("見本珈琲", PlaceKind.FOOD, "カフェ"),
            Triple("見本公園", PlaceKind.OUTING, "公園"), Triple("見本美容室", PlaceKind.SHOPPING, "美容院・理髪店")
        )) {
            assertEquals(name, kind, PlaceKinds.of(named(name)))
            assertEquals(name, label, PlaceKinds.ownNameLabel(named(name)))
            assertEquals("種類の記録がなくても: $name", kind, PlaceKinds.of(named(name, null, null)))
        }
        assertNull("隣の店の種類は使わない", PlaceKinds.typeOf(named("見本歯科医院")))
        for (name in listOf("いつもの店", "公園前の店", "病院の隣", "会社のそば")) {
            assertNull("名前から分からなくても、隣の店の種類は使わない: $name", PlaceKinds.of(named(name)))
            assertNull(PlaceKinds.typeOf(named(name)))
            assertEquals("言葉で探すときは手がかりに残す: $name", PlaceKind.SHOPPING, PlaceKinds.searchKindOf(named(name)))
            assertEquals("shop=convenience", PlaceKinds.searchTypeOf(named(name)))
        }
    }

    @Test
    fun `友人の家に、隣のガソリンスタンドのラベル・絵を付けない`() {
        val station = base.copy(poiName = "見本石油 森のSS", poiType = "fsq:travel_and_transportation/fuel_station")
        assertEquals("ガソリンスタンド", placeLabel(station))
        val friend = station.copy(name = "見本さんの家")
        assertNull(placeLabel(friend))
        assertNull(placeKindText(friend))
        assertEquals(PlaceLook.PLACE, PlaceLook.of(friend))
        // 「呼び方だけ変える」と答えた場所には、どんな名前でも種類を残す
        val facility = PlaceKinds.autoFacility(station)!!
        assertEquals("fsq", facility.source)
        val renamed = station.copy(name = "いつもの店", externalPlaceSource = facility.source, externalPlaceType = facility.facilityType)
        assertEquals("ガソリンスタンド", placeLabel(renamed))
        assertEquals("保存した答えを見分けられる", facility, renamed.externalPlace)
        assertNull("自動取得した施設がない", PlaceKinds.autoFacility(base))
        // 候補から選び直した施設の種類は使う
        assertEquals("カフェ", placeLabel(friend.copy(externalPlaceSource = "osm", externalPlaceType = "amenity=cafe")))
    }

    @Test
    fun `同じ施設を指す名前なら、空白・記号・大文字と小文字が違っても種類を残す`() {
        val shop = base.copy(poiName = "MIHON マート 駅前店", poiType = "shop=convenience")
        for (name in listOf("mihonマート", "ＭＩＨＯＮマート駅前", "MIHON・マート 駅前店 2階")) {
            assertEquals(name, "コンビニ", placeLabel(shop.copy(name = name)))
        }
        assertNull("記号だけの名前は、同じ施設とみなさない", placeLabel(shop.copy(name = "★")))
    }

    @Test
    fun `施設と同じ名前・候補から選んだ名前では、施設の種類を信じる`() {
        val same = base.copy(name = "見本ホテル", poiName = "見本ホテル レストラン", poiType = "amenity=restaurant")
        assertEquals(PlaceKind.FOOD, PlaceKinds.of(same))
        val picked = base.copy(name = "見本駅", poiName = "見本マート", poiType = "shop=convenience", externalPlaceSource = "osm", externalPlaceType = "amenity=cafe")
        assertEquals(PlaceKind.FOOD, PlaceKinds.of(picked))
        assertNull(PlaceKinds.of(base.copy(name = "見本歯科", category = PlaceEntity.CATEGORY_WORK)))
    }

    @Test
    fun `タイムラインのラベルは細かい種類を出し、名前と同じなら出さない`() {
        assertEquals("コンビニ", placeLabel(base.copy(poiName = "見本マート", poiType = "openpoi:convenience_store")))
        assertEquals("歯科", placeLabel(base.copy(name = "見本歯科医院", poiName = "見本マート", poiType = "openpoi:convenience_store")))
        assertEquals("医療・歯科", placeKindText(base.copy(name = "見本歯科医院", poiName = "見本マート", poiType = "openpoi:convenience_store")))
        assertEquals("医療", placeLabel(base.copy(name = "見本病院")))
        assertEquals("職場", placeLabel(base.copy(name = "見本オフィス", category = PlaceEntity.CATEGORY_WORK, poiType = "amenity=cafe")))
        assertNull("名前が「自宅」の自宅", placeLabel(base.copy(category = PlaceEntity.CATEGORY_HOME)))
        assertNull("種類が分からない", placeLabel(base.copy(name = "いつもの場所")))
    }

    @Test
    fun `大分類までしか分からない施設は、種類を言い換えて重ねない`() {
        val transit = base.copy(name = "見本ターミナル", externalPlaceSource = "fsq", externalPlaceType = "fsq:travel_and_transportation")
        assertEquals("駅・交通", placeKindText(transit))
        assertEquals("駅・交通", placeLabel(transit))
        assertEquals(PlaceLook.TRANSIT, PlaceLook.of(transit))
        assertEquals("駅・交通", placeKindText(transit.copy(externalPlaceType = "openplaces:travel_and_transportation")))
    }

    @Test
    fun `ガソリンスタンドは、どの検索先のものも駅とは書かず、給油の絵にする`() {
        for (type in listOf("fsq:travel_and_transportation/fuel_station", "fsq:travel_and_transportation/gas_station", "openplaces:travel_and_transportation/gas_station", "amenity=fuel")) {
            val station = base.copy(poiName = "見本石油", poiType = type)
            assertEquals(type, "ガソリンスタンド", placeKindText(station))
            assertEquals(type, "ガソリンスタンド", placeLabel(station))
            assertEquals(type, PlaceLook.FUEL, PlaceLook.of(station))
            assertEquals(type, PlaceKind.TRANSIT, PlaceKinds.of(station))
        }
        assertEquals("自宅の絵を優先する", PlaceLook.HOME, PlaceLook.of(base.copy(category = PlaceEntity.CATEGORY_HOME, poiType = "amenity=fuel")))
    }

    @Test
    fun `同じ場所は、どの検索先のものでも同じ種類になる`() {
        val community = "fsq:community_and_government"
        val business = "fsq:business_and_professional_services"
        val outdoors = "fsq:landmarks_and_outdoors"
        val sports = "openplaces:sports_and_recreation"
        val lifestyle = "openplaces:lifestyle_services"
        for ((kind, types) in listOf(
            PlaceKind.OUTING to listOf("$community/spiritual_center/shrine", "amenity=place_of_worship", "openplaces:cultural_and_historic/shinto_shrine", "wikipedia:article"),
            PlaceKind.OUTING to listOf("$community/spiritual_center/buddhist_temple", "openplaces:cultural_and_historic/buddhist_place_of_worship"),
            PlaceKind.OUTING to listOf("$business/health_and_beauty_service/bath_house", "amenity=public_bath", "$lifestyle/public_bath_house"),
            PlaceKind.OUTING to listOf("$outdoors/hot_spring", "$lifestyle/onsen", "openplaces:geographic_entities/hot_springs"),
            PlaceKind.OUTING to listOf("fsq:sports_and_recreation/sauna", "leisure=sauna", "$lifestyle/sauna"),
            PlaceKind.OUTING to listOf("$outdoors/park/playground", "leisure=playground", "$sports/playground"),
            PlaceKind.OUTING to listOf("$outdoors/park/national_park", "leisure=nature_reserve", "$sports/national_park"),
            PlaceKind.SHOPPING to listOf("$business/health_and_beauty_service/hair_salon", "shop=hairdresser", "$lifestyle/hair_salon"),
            PlaceKind.SHOPPING to listOf("$business/health_and_beauty_service/barbershop", "$lifestyle/barber"),
            PlaceKind.SHOPPING to listOf("$business/health_and_beauty_service/nail_salon", "shop=beauty", "$lifestyle/nail_salon"),
            PlaceKind.LEARNING to listOf("$business/child_care_service/daycare", "$community/education/nursery_school", "amenity=childcare", "amenity=kindergarten", "openplaces:services_and_business/child_care_and_day_care"),
            PlaceKind.SPORTS to listOf("fsq:arts_and_entertainment/stadium/baseball_stadium", "leisure=stadium", "openplaces:arts_and_entertainment/baseball_stadium"),
            PlaceKind.SPORTS to listOf("fsq:arts_and_entertainment/bowling_alley", "leisure=bowling_alley", "$sports/bowling_alley"),
            PlaceKind.LODGING to listOf("$outdoors/campground", "tourism=camp_site", "openplaces:lodging/campground"),
            PlaceKind.MEDICAL to listOf("fsq:health_and_medicine/veterinarian", "amenity=veterinary", "$lifestyle/veterinarian"),
            PlaceKind.PUBLIC to listOf("$business/automotive_service/automotive_repair_shop", "shop=car_repair", "openplaces:travel_and_transportation/automotive_repair"),
            PlaceKind.PUBLIC to listOf("$business/automotive_service/car_wash_and_detail", "amenity=car_wash", "openplaces:travel_and_transportation/car_wash"),
            PlaceKind.PUBLIC to listOf("$business/laundromat", "shop=laundry", "openplaces:services_and_business/laundromat"),
            PlaceKind.MEDICAL to listOf("fsq:retail/pharmacy", "amenity=pharmacy", "openplaces:shopping/pharmacy"),
            PlaceKind.SHOPPING to listOf("fsq:retail/drugstore", "shop=chemist", "openplaces:shopping/drugstore"),
            PlaceKind.TRANSIT to listOf("fsq:travel_and_transportation/fuel_station", "amenity=fuel", "openplaces:travel_and_transportation/gas_station"),
            PlaceKind.PUBLIC to listOf("$community/government_building/city_hall", "amenity=townhall", "openplaces:community_and_government/town_hall", "openpoi:public_facility")
        )) for (type in types) assertEquals(type, kind, PlaceKinds.ofType(type))
    }

    @Test
    fun `自宅・職場と、自動取得の施設名を使わない場所には種類を付けない`() {
        val cafe = base.copy(poiType = "amenity=cafe")
        assertEquals(PlaceKind.FOOD, PlaceKinds.of(cafe))
        assertNull(PlaceKinds.of(cafe.copy(category = PlaceEntity.CATEGORY_HOME)))
        assertNull("自動推定の職場も", PlaceKinds.of(cafe.copy(autoCategory = PlaceEntity.CATEGORY_WORK)))
        assertNull(PlaceKinds.of(cafe.copy(poiDismissedAt = 1L)))
        assertEquals("「その他」は種類を変えない", PlaceKind.FOOD, PlaceKinds.of(cafe.copy(category = PlaceEntity.CATEGORY_OTHER)))
    }

    @Test
    fun `期間の集計に種類ごとの時間・回数・場所の数を出す`() {
        val cafe = base.copy(placeId = 2, poiType = "amenity=cafe")
        val ramen = base.copy(placeId = 3, poiType = "openpoi:restaurant")
        val gym = base.copy(placeId = 4, poiType = "leisure=fitness_centre")
        val home = base.copy(placeId = 5, category = PlaceEntity.CATEGORY_HOME, poiType = "amenity=cafe")
        fun visit(start: Long, end: Long, place: PlaceEntity) =
            TimelineEntry(VisitSegment(start, end, 35.0, 139.0, 30.0, emptyList()), place)
        val days = listOf(
            LocalDate.of(2026, 10, 19) to listOf(
                visit(0, 8 * hour, home),
                visit(9 * hour, 10 * hour, cafe),
                visit(12 * hour, 13 * hour, ramen),
                visit(18 * hour, 21 * hour, gym)
            ),
            LocalDate.of(2026, 10, 20) to listOf(visit(24 * hour + 9 * hour, 24 * hour + 11 * hour, cafe))
        )

        val kinds = PeriodStats.summarize(StatsPeriod.WEEK, days).kinds

        assertEquals("時間の長い順。自宅は含めない", listOf(PlaceKind.FOOD, PlaceKind.SPORTS), kinds.map { it.kind })
        assertEquals(4 * hour, kinds[0].durationMs)
        assertEquals(3, kinds[0].visits)
        assertEquals("カフェとラーメン", 2, kinds[0].places)
        assertEquals(1, kinds[1].visits)
    }

    @Test
    fun `Open Places は大カテゴリで決め、決めにくい詳細カテゴリは先に見る`() {
        assertEquals(PlaceKind.FOOD, PlaceKinds.ofType("openplaces:food_and_drink/coffee_shop"))
        assertEquals(PlaceKind.SHOPPING, PlaceKinds.ofType("openplaces:shopping/convenience_store"))
        assertEquals(PlaceKind.LODGING, PlaceKinds.ofType("openplaces:lodging/ryokan"))
        assertEquals(PlaceKind.TRANSIT, PlaceKinds.ofType("openplaces:travel_and_transportation/train_station"))
        assertEquals(PlaceKind.MEDICAL, PlaceKinds.ofType("openplaces:health_care/hospital"))
        assertEquals(PlaceKind.LEARNING, PlaceKinds.ofType("openplaces:education/school"))
        assertEquals(PlaceKind.PUBLIC, PlaceKinds.ofType("openplaces:lifestyle_services/tattoo_and_piercing"))
        assertEquals(PlaceKind.OUTING, PlaceKinds.ofType("openplaces:arts_and_entertainment/karaoke"))
        assertEquals(PlaceKind.SPORTS, PlaceKinds.ofType("openplaces:sports_and_recreation/gym"))
        // 詳細カテゴリの方が先（OSM の対応表とそろえる）
        assertEquals("公園は公園・観光", PlaceKind.OUTING, PlaceKinds.ofType("openplaces:sports_and_recreation/park"))
        assertEquals("薬局は医療", PlaceKind.MEDICAL, PlaceKinds.ofType("openplaces:shopping/pharmacy"))
        assertEquals("大カテゴリだけ", PlaceKind.FOOD, PlaceKinds.ofType("openplaces:food_and_drink"))
        assertEquals("階層がなくても詳細カテゴリで分かる", PlaceKind.OUTING, PlaceKinds.ofType("openplaces:park"))
        assertNull("知らない大カテゴリ", PlaceKinds.ofType("openplaces:something_new/thing"))
    }

    @Test
    fun `候補から選んだ施設の種類を、自動取得の施設の種類より先に使う`() {
        val auto = base.copy(poiName = "近くの銀行", poiType = "amenity=bank")
        assertEquals(PlaceKind.PUBLIC, PlaceKinds.of(auto))
        // ユーザーが別の施設（カフェ）を選んで名前を付けた
        val picked = auto.copy(name = "ブルーボトル", externalPlaceSource = "openplaces", externalPlaceType = "openplaces:food_and_drink/coffee_shop")
        assertEquals(PlaceKind.FOOD, PlaceKinds.of(picked))
        assertEquals("openplaces:food_and_drink/coffee_shop", PlaceKinds.typeOf(picked))
        // 自動の施設名を断っていても、選んだ施設の種類は使う
        assertEquals(PlaceKind.FOOD, PlaceKinds.of(picked.copy(poiDismissedAt = 1L)))
        // 種類を保存する前に選んだ名前（種類が null）は、これまでどおり自動取得の種類
        assertEquals(PlaceKind.PUBLIC, PlaceKinds.of(auto.copy(name = "銀行", externalPlaceSource = "osm")))
        // 出どころのない種類は使わない（自由入力に変えたとき）
        assertEquals(PlaceKind.PUBLIC, PlaceKinds.of(auto.copy(name = "銀行", externalPlaceType = "amenity=cafe")))
        // 自宅・職場は、選んだ施設でも種類を付けない
        assertNull(PlaceKinds.of(picked.copy(category = PlaceEntity.CATEGORY_WORK)))
    }
}
