package com.harugon.trode.timeline

import com.harugon.trode.R
import com.harugon.trode.data.local.ExternalPlaceRef
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.txt
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/**
 * Open Places API の大カテゴリ（例: food_and_drink → 飲食）
 *
 * @property slug /v1/places の category に渡す値。親カテゴリを渡すと配下の詳細カテゴリも対象になる
 * @property label 表示名（日本語）
 */
data class OpenPlacesCategory(val slug: String, val label: String)

/**
 * Open Places API で見つかった施設
 *
 * @property categoryLabel 種類の表示名（日本語。分からなければ英語のラベル）
 * @property distanceM 検索の中心からの距離（メートル）
 * @property placeId 施設の ID（応答の place_id。ユーザーが選んだら場所に保存する）
 * @property type 施設の種類（`openplaces:大カテゴリ/詳細カテゴリ`。[OpenPlacesApi.typeOf]）。ユーザーが選んだら場所に保存する
 */
data class OpenPlace(
    val name: String,
    val categoryLabel: String,
    val distanceM: Double,
    val latitude: Double,
    val longitude: Double,
    val placeId: String? = null,
    val type: String? = null
) {
    /** ユーザーがこの施設を選んだときに、場所の名前と一緒に保存する出どころ（施設の種類も） */
    fun externalRef(): ExternalPlaceRef =
        ExternalPlaceRef(ExternalPlaceRef.SOURCE_OPEN_PLACES, placeId, facilityType = type)
}

/**
 * Open Places API の失敗の種類
 */
enum class OpenPlacesError {
    /** APIキーがない・無効（401） */
    AUTH,

    /** 利用制限（月の上限 402・回数の制限 429） */
    LIMIT,

    /** 通信の失敗・サーバーのエラー・解析の失敗 */
    NETWORK
}

/**
 * Open Places API（https://openplacesapi.com。Overture Maps の施設データ）で、
 * 施設名を手動で選ぶための周辺検索の純粋なロジック
 *
 * android.* に依存しないため、URL の生成と結果の解析を JVM ユニットテストで検証できる。
 * 通信は OpenPlacesClient が担当する。自動の命名（OpenPOI API / Overpass API）には使わない。
 *
 * - カテゴリ一覧: GET /v1/categories（キー不要・課金されない）。親のないグループのうち、配下を持つものが大カテゴリ
 * - 検索: GET /v1/places?category=…&lat=…&lon=…&radius_mi=…&sort=distance（Authorization: Bearer キー）
 */
object OpenPlacesApi {

    const val BASE_URL = "https://api.openplacesapi.com"

    /** 保存する施設の種類の頭（例: openplaces:food_and_drink/cafe） */
    const val TYPE_PREFIX = "openplaces:"

    /** 検索半径（滞在場所の中心から100m） */
    const val SEARCH_RADIUS_M = 100.0

    /** 1回の検索で受け取る最大件数（カテゴリでの一覧の上限） */
    const val MAX_RESULTS = 50

    private const val METERS_PER_MILE = 1609.344

    /** 出典の表示 */
    const val CREDIT = "Open Places API（Overture Maps Foundation）"
    const val CREDIT_URL = "https://openplacesapi.com"

    /**
     * 大カテゴリの日本語の表示名（Overture の13の大分類）
     *
     * /v1/categories が取れないときも、この順で選べるようにする。
     */
    val TOP_CATEGORIES: List<OpenPlacesCategory> by localized {
        listOf(
            OpenPlacesCategory("food_and_drink", txt(R.string.food_and_drink)),
            OpenPlacesCategory("shopping", txt(R.string.shopping)),
            OpenPlacesCategory("lodging", txt(R.string.lodging_2)),
            OpenPlacesCategory("travel_and_transportation", txt(R.string.travel_and_transport)),
            OpenPlacesCategory("health_care", txt(R.string.health)),
            OpenPlacesCategory("education", txt(R.string.education)),
            OpenPlacesCategory("services_and_business", txt(R.string.services_and_business)),
            OpenPlacesCategory("lifestyle_services", txt(R.string.lifestyle_services)),
            OpenPlacesCategory("community_and_government", txt(R.string.government_and_community)),
            OpenPlacesCategory("cultural_and_historic", txt(R.string.culture_and_history)),
            OpenPlacesCategory("arts_and_entertainment", txt(R.string.arts_and_entertainment)),
            OpenPlacesCategory("sports_and_recreation", txt(R.string.sports_and_recreation_2)),
            OpenPlacesCategory("geographic_entities", txt(R.string.geography_and_nature))
        )
    }

    private val TOP_LABELS = TOP_CATEGORIES.associate { it.slug to it.label }

    /** よく見る詳細カテゴリの日本語の表示名（ないものは英語のラベルか大カテゴリで出す） */
    private val DETAIL_LABELS by localized {
        mapOf(
            "restaurant" to txt(R.string.restaurant),
            "japanese_restaurant" to txt(R.string.japanese_restaurant),
            "ramen_restaurant" to txt(R.string.ramen_restaurant),
            "sushi_restaurant" to txt(R.string.sushi_restaurant),
            "cafe" to txt(R.string.cafe),
            "coffee_shop" to txt(R.string.coffee_shop),
            "bakery" to txt(R.string.bakery),
            "fast_food_restaurant" to txt(R.string.fast_food),
            "bar" to txt(R.string.bar),
            "pub" to txt(R.string.pub),
            "convenience_store" to txt(R.string.convenience_store),
            "grocery_store" to txt(R.string.grocery_store),
            "department_store" to txt(R.string.department_store),
            "clothing_store" to txt(R.string.clothing_store),
            "bookstore" to txt(R.string.bookstore),
            "hardware_store" to txt(R.string.home_improvement_store),
            "drugstore" to txt(R.string.drugstore),
            "pharmacy" to txt(R.string.pharmacy),
            "hospital" to txt(R.string.hospital),
            "hotel" to txt(R.string.hotel),
            "hostel" to txt(R.string.hostel),
            "ryokan" to txt(R.string.ryokan),
            "train_station" to txt(R.string.station),
            "bus_station" to txt(R.string.bus_terminal),
            "airport" to txt(R.string.airport),
            "parking" to txt(R.string.parking_lot),
            "gas_station" to txt(R.string.gas_station),
            "park" to txt(R.string.park),
            "gym" to txt(R.string.gym),
            "school" to txt(R.string.school),
            "college_university" to txt(R.string.university),
            "library" to txt(R.string.library),
            "post_office" to txt(R.string.post_office),
            "bank" to txt(R.string.bank),
            "atm" to "ATM",
            "coworking_space" to txt(R.string.coworking_space),
            "laundromat" to txt(R.string.laundromat),
            "dry_cleaning" to txt(R.string.dry_cleaner),
            "real_estate_agent" to txt(R.string.real_estate),
            "beauty_salon" to txt(R.string.beauty_salon),
            "hair_salon" to txt(R.string.hair_salon),
            "town_hall" to txt(R.string.government_office),
            "museum" to txt(R.string.museum),
            "movie_theater" to txt(R.string.movie_theater),
            "shinto_shrine" to txt(R.string.shrine),
            "buddhist_place_of_worship" to txt(R.string.temple),
            "barber" to txt(R.string.barber),
            "nail_salon" to txt(R.string.nail_salon),
            "child_care_and_day_care" to txt(R.string.nursery_or_kindergarten),
            "kindergarten" to txt(R.string.nursery_or_kindergarten),
            "veterinarian" to txt(R.string.vet),
            "animal_hospital" to txt(R.string.vet),
            "public_bath_house" to txt(R.string.public_bath),
            "onsen" to txt(R.string.hot_spring),
            "hot_springs" to txt(R.string.hot_spring),
            "sauna" to txt(R.string.sauna),
            "stadium" to txt(R.string.stadium),
            "bowling_alley" to txt(R.string.bowling_alley),
            "campground" to txt(R.string.campground),
            "automotive_repair" to txt(R.string.car_repair),
            "car_wash" to txt(R.string.car_wash),
            "place_of_worship" to txt(R.string.place_of_worship)
        )
    }

    fun categoriesUrl(): String = "$BASE_URL/v1/categories"

    /**
     * 中心から [radiusM] 以内で、[category]（大カテゴリなら配下も）の施設を近い順に返す URL
     */
    fun searchUrl(latitude: Double, longitude: Double, category: String, radiusM: Double = SEARCH_RADIUS_M): String =
        String.format(
            Locale.US,
            "%s/v1/places?category=%s&lat=%.6f&lon=%.6f&radius_mi=%.4f&sort=distance&limit=%d",
            BASE_URL, URLEncoder.encode(category, "UTF-8"), latitude, longitude, radiusM / METERS_PER_MILE, MAX_RESULTS
        )

    /**
     * /v1/categories の応答から大カテゴリを取り出す（日本語の表示名・決まった順）
     *
     * 親のないものでも、配下を持たないもの（分類の途中に置かれていない詳細カテゴリ）は大カテゴリにしない。
     * 日本語の名前を用意していない新しい大カテゴリは、英語のラベルで後ろに付ける。
     *
     * @return 英語のラベルの対応表（詳細カテゴリの表示名に使う）と、大カテゴリ
     */
    fun parseCategories(json: String): ParsedCategories {
        val array = JSONObject(json).optJSONArray("categories") ?: JSONArray()
        val items = (0 until array.length()).mapNotNull { array.optJSONObject(it) }
        val labels = items.associate { it.optString("category") to it.optString("label") }
        val parents = items.mapNotNull { item -> item.optString("parent").takeIf { !item.isNull("parent") && it.isNotEmpty() } }.toSet()
        val roots = items.filter { it.isNull("parent") && it.optString("category") in parents }.map { it.optString("category") }.toSet()
        val known = TOP_CATEGORIES.filter { it.slug in roots }
        val extra = roots.filter { it !in TOP_LABELS }.sorted().map { OpenPlacesCategory(it, labels[it] ?: it) }
        return ParsedCategories(top = (known + extra).ifEmpty { TOP_CATEGORIES }, labels = labels)
    }

    data class ParsedCategories(val top: List<OpenPlacesCategory>, val labels: Map<String, String>)

    /**
     * /v1/places の応答を施設の一覧（近い順）に変換する
     *
     * @param labels /v1/categories の英語のラベル（日本語の名前がない詳細カテゴリに使う）
     */
    fun parsePlaces(json: String, radiusM: Double = SEARCH_RADIUS_M, labels: Map<String, String> = emptyMap()): List<OpenPlace> {
        val results = JSONObject(json).optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).mapNotNull { results.optJSONObject(it) }.mapNotNull { place ->
            val name = place.optString("name").trim()
            val lat = place.optDouble("lat")
            val lon = place.optDouble("lon")
            if (name.isEmpty() || lat.isNaN() || lon.isNaN()) return@mapNotNull null
            val distanceM = place.optDouble("distance_mi").takeIf { !it.isNaN() }?.times(METERS_PER_MILE) ?: return@mapNotNull null
            if (distanceM > radiusM * 1.05) return@mapNotNull null
            OpenPlace(
                name = name,
                categoryLabel = categoryLabel(place, labels),
                distanceM = distanceM,
                latitude = lat,
                longitude = lon,
                placeId = place.optString("place_id").trim().takeIf { it.isNotEmpty() && !place.isNull("place_id") },
                type = typeOf(place)
            )
        }.sortedBy { it.distanceM }.distinctBy { it.name to it.categoryLabel }
    }

    /**
     * 保存する施設の種類（`openplaces:大カテゴリ/詳細カテゴリ`。大カテゴリが分からなければ `openplaces:詳細カテゴリ`）
     *
     * 場所の種類は大カテゴリで決め（PlaceKinds）、表示名は詳細カテゴリで出すので、両方を残す。
     * カテゴリのない施設は null。
     */
    internal fun typeOf(place: JSONObject): String? {
        val primary = place.optString("category").ifEmpty { place.optJSONArray("categories")?.optString(0).orEmpty() }
        val top = place.optJSONArray("category_hierarchy")?.optString(0).orEmpty()
        return when {
            top.isNotEmpty() && primary.isNotEmpty() && primary != top -> "$TYPE_PREFIX$top/$primary"
            top.isNotEmpty() -> "$TYPE_PREFIX$top"
            primary.isNotEmpty() -> "$TYPE_PREFIX$primary"
            else -> null
        }
    }

    /** 保存した種類（[typeOf]）の大カテゴリ（`openplaces:food_and_drink/cafe` なら food_and_drink） */
    fun topCategoryOf(type: String): String = type.removePrefix(TYPE_PREFIX).substringBefore('/')

    /** 保存した種類（[typeOf]）の詳細カテゴリ（大カテゴリだけなら大カテゴリ） */
    fun detailCategoryOf(type: String): String = type.removePrefix(TYPE_PREFIX).substringAfter('/')

    /** 保存した種類の表示名（詳細カテゴリの日本語の名前、なければ大カテゴリ、それもなければ「施設」） */
    fun typeLabel(type: String): String =
        DETAIL_LABELS[detailCategoryOf(type)] ?: TOP_LABELS[topCategoryOf(type)] ?: txt(R.string.venue)

    /**
     * 施設の種類の表示名: 詳細な方から日本語の名前を探し、なければ英語のラベル、それもなければ大カテゴリ
     */
    private fun categoryLabel(place: JSONObject, labels: Map<String, String>): String {
        val primary = place.optString("category").ifEmpty { place.optJSONArray("categories")?.optString(0).orEmpty() }
        val hierarchy = place.optJSONArray("category_hierarchy")?.let { h -> (0 until h.length()).map { h.optString(it) } }.orEmpty()
        val path = (listOf(primary) + hierarchy.reversed()).filter { it.isNotEmpty() }
        return path.firstNotNullOfOrNull { DETAIL_LABELS[it] }
            ?: labels[primary]?.takeIf { it.isNotEmpty() }
            ?: hierarchy.firstOrNull()?.let { TOP_LABELS[it] }
            ?: primary.replace('_', ' ').ifEmpty { txt(R.string.venue) }
    }

    /**
     * エラーの応答（HTTP の状態と error.code）を失敗の種類に分ける
     */
    fun errorOf(httpCode: Int, body: String?): OpenPlacesError {
        val code = body?.let { runCatching { JSONObject(it).optJSONObject("error")?.optString("code") }.getOrNull() }
        return when {
            httpCode == 401 || code == "unauthenticated" || code == "invalid_api_key" -> OpenPlacesError.AUTH
            httpCode == 402 || httpCode == 429 || code == "quota_exhausted" || code == "rate_limited" -> OpenPlacesError.LIMIT
            else -> OpenPlacesError.NETWORK
        }
    }
}
