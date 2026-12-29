package com.harugon.trode.timeline

import com.harugon.trode.data.local.ExternalPlaceRef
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
    val TOP_CATEGORIES: List<OpenPlacesCategory> = listOf(
        OpenPlacesCategory("food_and_drink", "飲食"),
        OpenPlacesCategory("shopping", "買い物"),
        OpenPlacesCategory("lodging", "宿泊"),
        OpenPlacesCategory("travel_and_transportation", "旅行・交通"),
        OpenPlacesCategory("health_care", "医療・健康"),
        OpenPlacesCategory("education", "教育"),
        OpenPlacesCategory("services_and_business", "サービス・ビジネス"),
        OpenPlacesCategory("lifestyle_services", "生活サービス"),
        OpenPlacesCategory("community_and_government", "公共・行政"),
        OpenPlacesCategory("cultural_and_historic", "文化・歴史"),
        OpenPlacesCategory("arts_and_entertainment", "芸術・エンタメ"),
        OpenPlacesCategory("sports_and_recreation", "スポーツ・レジャー"),
        OpenPlacesCategory("geographic_entities", "地形・自然")
    )

    private val TOP_LABELS = TOP_CATEGORIES.associate { it.slug to it.label }

    /** よく見る詳細カテゴリの日本語の表示名（ないものは英語のラベルか大カテゴリで出す） */
    private val DETAIL_LABELS = mapOf(
        "restaurant" to "飲食店",
        "japanese_restaurant" to "和食店",
        "ramen_restaurant" to "ラーメン店",
        "sushi_restaurant" to "寿司店",
        "cafe" to "カフェ",
        "coffee_shop" to "コーヒーショップ",
        "bakery" to "パン屋",
        "fast_food_restaurant" to "ファストフード",
        "bar" to "バー",
        "pub" to "パブ",
        "convenience_store" to "コンビニ",
        "grocery_store" to "食料品店",
        "department_store" to "百貨店",
        "clothing_store" to "衣料品店",
        "bookstore" to "書店",
        "hardware_store" to "ホームセンター",
        "drugstore" to "ドラッグストア",
        "pharmacy" to "薬局",
        "hospital" to "病院",
        "hotel" to "ホテル",
        "hostel" to "ホステル",
        "ryokan" to "旅館",
        "train_station" to "駅",
        "bus_station" to "バスターミナル",
        "airport" to "空港",
        "parking" to "駐車場",
        "gas_station" to "ガソリンスタンド",
        "park" to "公園",
        "gym" to "ジム",
        "school" to "学校",
        "college_university" to "大学",
        "library" to "図書館",
        "post_office" to "郵便局",
        "bank" to "銀行",
        "atm" to "ATM",
        "coworking_space" to "コワーキングスペース",
        "laundromat" to "コインランドリー",
        "dry_cleaning" to "クリーニング",
        "real_estate_agent" to "不動産",
        "beauty_salon" to "美容サロン",
        "hair_salon" to "美容室",
        "town_hall" to "役所",
        "museum" to "博物館・美術館",
        "movie_theater" to "映画館",
        "shinto_shrine" to "神社",
        "buddhist_place_of_worship" to "寺",
        "barber" to "理容室",
        "nail_salon" to "ネイルサロン",
        "child_care_and_day_care" to "保育園・幼稚園",
        "kindergarten" to "保育園・幼稚園",
        "veterinarian" to "動物病院",
        "animal_hospital" to "動物病院",
        "public_bath_house" to "銭湯",
        "onsen" to "温泉",
        "hot_springs" to "温泉",
        "sauna" to "サウナ",
        "stadium" to "スタジアム",
        "bowling_alley" to "ボウリング場",
        "campground" to "キャンプ場",
        "automotive_repair" to "車の修理",
        "car_wash" to "洗車場",
        "place_of_worship" to "宗教施設"
    )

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
        DETAIL_LABELS[detailCategoryOf(type)] ?: TOP_LABELS[topCategoryOf(type)] ?: "施設"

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
            ?: primary.replace('_', ' ').ifEmpty { "施設" }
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
