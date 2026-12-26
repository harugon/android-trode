package com.harugon.trode.timeline

import com.harugon.trode.data.local.ExternalPlaceRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Open Places API（施設名の手動検索）の URL・応答の解析のテスト
 *
 * 応答は https://openplacesapi.com/openapi.yaml の形に合わせたもの（カテゴリは実際の /v1/categories の一部）。
 */
class OpenPlacesApiTest {

    private fun category(slug: String, parent: String?, vararg hierarchy: String) =
        """{"category":"$slug","label":"${slug.replace('_', ' ').replaceFirstChar { it.uppercase() }}",""" +
                """"parent":${parent?.let { "\"$it\"" } ?: "null"},"hierarchy":[${hierarchy.joinToString(",") { "\"$it\"" }}]}"""

    /** 13の大カテゴリ（それぞれ配下を1つずつ）と、親のない詳細カテゴリ（baguette_shop など）を含む */
    private val categoriesJson: String = run {
        val tops = OpenPlacesApi.TOP_CATEGORIES.map { it.slug }
        val items = tops.map { category(it, null, it) } +
                tops.map { category("${it}_child", it, it, "${it}_child") } +
                listOf(
                    category("baguette_shop", null, "baguette_shop"),
                    category("milkshake_bar", null, "milkshake_bar"),
                    category("coffee_shop", "non_alcoholic_beverage_venue", "food_and_drink", "non_alcoholic_beverage_venue", "coffee_shop"),
                    category("udon_restaurant", "japanese_restaurant", "food_and_drink", "restaurant", "asian_restaurant", "east_asian_restaurant", "japanese_restaurant", "udon_restaurant"),
                    category("karaoke", "arts_and_entertainment", "arts_and_entertainment", "karaoke")
                )
        """{"categories":[${items.joinToString(",")}],"meta":{"request_id":"x","q":null,"count":${items.size},"total":${items.size}}}"""
    }

    @Test
    fun 大カテゴリは配下を持つ親のないものだけで全13を日本語で決まった順に出す() {
        val parsed = OpenPlacesApi.parseCategories(categoriesJson)
        assertEquals(13, parsed.top.size)
        assertEquals(OpenPlacesApi.TOP_CATEGORIES, parsed.top)
        assertEquals("飲食", parsed.top.first().label)
        assertTrue(parsed.top.none { it.slug == "baguette_shop" || it.slug == "milkshake_bar" })
    }

    @Test
    fun 日本語の名前がない新しい大カテゴリは英語のラベルで後ろに付ける() {
        val json = """{"categories":[${category("food_and_drink", null, "food_and_drink")},""" +
                """${category("cafe", "food_and_drink", "food_and_drink", "cafe")},""" +
                """${category("space_travel", null, "space_travel")},""" +
                """${category("launch_site", "space_travel", "space_travel", "launch_site")}]}"""
        val top = OpenPlacesApi.parseCategories(json).top
        assertEquals(listOf("food_and_drink", "space_travel"), top.map { it.slug })
        assertEquals("Space travel", top.last().label)
    }

    @Test
    fun カテゴリ一覧が壊れていたら組み込みの一覧を使う() {
        assertEquals(OpenPlacesApi.TOP_CATEGORIES, OpenPlacesApi.parseCategories("""{"categories":[]}""").top)
    }

    @Test
    fun 検索のURLは半径100mをマイルにして近い順で問い合わせる() {
        val url = OpenPlacesApi.searchUrl(35.681236, 139.767125, "food_and_drink")
        assertEquals(
            "https://api.openplacesapi.com/v1/places?category=food_and_drink&lat=35.681236&lon=139.767125" +
                    "&radius_mi=0.0621&sort=distance&limit=50",
            url
        )
    }

    private val placesJson = """
        {"results":[
          {"place_id":"b","name":"讃岐うどん 丸の内","lat":35.6815,"lon":139.7672,"distance_mi":0.03,
           "category":"udon_restaurant","categories":["udon_restaurant"],
           "category_hierarchy":["food_and_drink","restaurant","asian_restaurant","east_asian_restaurant","japanese_restaurant","udon_restaurant"],
           "address":{},"confidence":0.9},
          {"place_id":"a","name":"ブルーボトル","lat":35.6813,"lon":139.7671,"distance_mi":0.01,
           "category":"coffee_shop","categories":["coffee_shop","cafe"],
           "category_hierarchy":["food_and_drink","non_alcoholic_beverage_venue","coffee_shop"],
           "address":{},"confidence":0.95},
          {"place_id":"c","name":"カラオケ館","lat":35.6818,"lon":139.7675,"distance_mi":0.05,
           "category":"karaoke","categories":["karaoke"],"category_hierarchy":["arts_and_entertainment","karaoke"],
           "address":{},"confidence":0.8},
          {"place_id":"d","name":"","lat":35.6,"lon":139.7,"distance_mi":0.02,"categories":[],"address":{},"confidence":0.5},
          {"place_id":"e","name":"遠くの店","lat":35.69,"lon":139.77,"distance_mi":0.5,"categories":[],"address":{},"confidence":0.5}
        ],"meta":{}}
    """.trimIndent()

    @Test
    fun 検索結果は施設名と日本語の種類と距離を近い順に出す() {
        val labels = OpenPlacesApi.parseCategories(categoriesJson).labels
        val places = OpenPlacesApi.parsePlaces(placesJson, labels = labels)

        assertEquals(listOf("ブルーボトル", "讃岐うどん 丸の内", "カラオケ館"), places.map { it.name })
        assertEquals("コーヒーショップ", places[0].categoryLabel)
        // 日本語の名前がない詳細カテゴリは、より大きな分類（和食店）で出す
        assertEquals("和食店", places[1].categoryLabel)
        // それもなければ英語のラベル
        assertEquals("Karaoke", places[2].categoryLabel)
        assertEquals(16.0, places[0].distanceM, 0.5)
    }

    @Test
    fun 検索結果は施設の_place_id_を持ち選んだときは_Open_Places_の施設として保存する() {
        val places = OpenPlacesApi.parsePlaces(placesJson)

        assertEquals(listOf("a", "b", "c"), places.map { it.placeId })
        assertEquals(
            ExternalPlaceRef(ExternalPlaceRef.SOURCE_OPEN_PLACES, "a", facilityType = "openplaces:food_and_drink/coffee_shop"),
            places[0].externalRef()
        )
    }

    @Test
    fun 施設の種類は大カテゴリと詳細カテゴリを残し_表示名は詳細カテゴリで出す() {
        val places = OpenPlacesApi.parsePlaces(placesJson)

        assertEquals(
            listOf("openplaces:food_and_drink/coffee_shop", "openplaces:food_and_drink/udon_restaurant", "openplaces:arts_and_entertainment/karaoke"),
            places.map { it.type }
        )
        assertEquals("food_and_drink", OpenPlacesApi.topCategoryOf("openplaces:food_and_drink/coffee_shop"))
        assertEquals("coffee_shop", OpenPlacesApi.detailCategoryOf("openplaces:food_and_drink/coffee_shop"))
        assertEquals("コーヒーショップ", PoiSource.typeLabel("openplaces:food_and_drink/coffee_shop"))
        // 日本語の名前のない詳細カテゴリは大カテゴリの名前、大カテゴリも分からなければ「施設」
        assertEquals("芸術・エンタメ", PoiSource.typeLabel("openplaces:arts_and_entertainment/karaoke"))
        assertEquals("施設", PoiSource.typeLabel("openplaces:unknown"))
    }

    @Test
    fun 階層のない施設は分かるカテゴリだけ_カテゴリがなければ種類なし() {
        val json = """
            {"results":[
              {"place_id":"x","name":"公園","lat":35.6813,"lon":139.7671,"distance_mi":0.01,"category":"park","categories":["park"],"address":{}},
              {"place_id":"y","name":"何か","lat":35.6813,"lon":139.7671,"distance_mi":0.01,"categories":[],"address":{}}
            ],"meta":{}}
        """.trimIndent()
        val places = OpenPlacesApi.parsePlaces(json).associateBy { it.name }
        assertEquals("openplaces:park", places.getValue("公園").type)
        assertEquals(null, places.getValue("何か").type)
    }

    @Test
    fun 名前のない施設と半径の外の施設は出さない() {
        val places = OpenPlacesApi.parsePlaces(placesJson)
        assertTrue(places.none { it.name.isEmpty() || it.name == "遠くの店" })
    }

    @Test
    fun 結果がなければ空() {
        assertTrue(OpenPlacesApi.parsePlaces("""{"results":[],"meta":{}}""").isEmpty())
    }

    @Test
    fun 認証エラーと利用制限エラーを区別する() {
        fun body(code: String) = """{"error":{"code":"$code","message":"m","request_id":"x","docs_url":"u"}}"""
        assertEquals(OpenPlacesError.AUTH, OpenPlacesApi.errorOf(401, body("unauthenticated")))
        assertEquals(OpenPlacesError.AUTH, OpenPlacesApi.errorOf(401, body("invalid_api_key")))
        assertEquals(OpenPlacesError.LIMIT, OpenPlacesApi.errorOf(402, body("quota_exhausted")))
        assertEquals(OpenPlacesError.LIMIT, OpenPlacesApi.errorOf(429, body("rate_limited")))
        assertEquals(OpenPlacesError.NETWORK, OpenPlacesApi.errorOf(500, body("internal_error")))
        assertEquals(OpenPlacesError.NETWORK, OpenPlacesApi.errorOf(0, null))
        assertEquals(OpenPlacesError.LIMIT, OpenPlacesApi.errorOf(429, "<html>"))
    }
}
