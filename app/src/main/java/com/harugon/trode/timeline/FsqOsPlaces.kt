package com.harugon.trode.timeline

import com.harugon.trode.R
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.txt
import java.text.Normalizer
import kotlin.math.cos

/**
 * Foursquare の公開データ FSQ OS Places（Apache 2.0）を端末内で引くための純粋なロジック
 *
 * データは配布元（Foursquare の Places Portal）から各自で取得し、tools/fsq の手順で日本の分だけを SQLite に変換して、
 * 地域データとして入れるか、自分で作って取り込む（[FsqPlacesStore]）。問い合わせは端末の中で完結し、位置は外に送らない。
 *
 * android.* に依存しないため、検索範囲・種類の書式・候補への変換を JVM ユニットテストで検証できる。
 *
 * 端末用ファイルの形（tools/fsq/build_jp_sqlite.py が作る）:
 * - places(fsq_place_id TEXT PRIMARY KEY, name, lat, lng, category, address, locality, tel, website, date_refreshed)
 *   category は fsq_category_labels の先頭（例: `Dining and Drinking > Cafe, Coffee, and Tea House > Café`）
 * - places_lat_lng: (lat, lng) の索引（緯度の範囲で絞り、経度は索引の中で絞る）
 * - meta(key TEXT PRIMARY KEY, value TEXT): release・built_at・schema_version・row_count
 */
object FsqOsPlaces {

    /** 保存する種類の接頭辞（例: fsq:dining_and_drinking/cafe_coffee_and_tea_house/cafe） */
    const val TYPE_PREFIX = "fsq:"

    /** 端末用ファイルの形の版（変わったら古いファイルは取り込まない） */
    const val SCHEMA_VERSION = "1"

    /** 1回の検索で受け取る最大件数（範囲の四角から円の外を除いて並べ替える前） */
    const val MAX_ROWS = 300

    /** 施設に添える出典（OpenPOI と同じ {"licenses": [...], "attributions": [...]} の形） */
    const val ATTRIBUTION = """{"licenses":["Apache-2.0"],"attributions":["Foursquare OS Places"]}"""

    /** 必要なテーブルと列（取り込むときに確かめる） */
    val REQUIRED_COLUMNS: Map<String, Set<String>> = mapOf(
        "places" to setOf("fsq_place_id", "name", "lat", "lng", "category"),
        "meta" to setOf("key", "value")
    )

    /** 近くの施設を引く SQL（引数は [BoundingBox.args] の順） */
    const val NEARBY_SQL =
        "SELECT fsq_place_id, name, lat, lng, category FROM places " +
                "WHERE lat BETWEEN ? AND ? AND lng BETWEEN ? AND ? LIMIT $MAX_ROWS"

    private const val METERS_PER_DEGREE_LAT = 111_320.0

    /** 検索範囲の四角（緯度・経度） */
    data class BoundingBox(val minLat: Double, val maxLat: Double, val minLng: Double, val maxLng: Double) {
        /** [NEARBY_SQL] の引数 */
        val args: Array<String>
            get() = arrayOf(minLat.toString(), maxLat.toString(), minLng.toString(), maxLng.toString())
    }

    /** 端末用ファイルの1行 */
    data class Row(
        val fsqPlaceId: String,
        val name: String,
        val latitude: Double,
        val longitude: Double,
        val category: String?
    )

    /** 中心から半径 radiusM の円を囲む四角 */
    fun boundingBox(latitude: Double, longitude: Double, radiusM: Double): BoundingBox {
        val dLat = radiusM / METERS_PER_DEGREE_LAT
        val cosLat = cos(Math.toRadians(latitude)).coerceAtLeast(0.01)
        val dLng = radiusM / (METERS_PER_DEGREE_LAT * cosLat)
        return BoundingBox(latitude - dLat, latitude + dLat, longitude - dLng, longitude + dLng)
    }

    /** 日付変更線をまたぐ検索は、両側の経度範囲を別々に引く。 */
    fun boundingBoxes(latitude: Double, longitude: Double, radiusM: Double): List<BoundingBox> {
        val box = boundingBox(latitude, longitude, radiusM)
        return GeoMath.longitudeRanges(box.minLng, box.maxLng).map {
            box.copy(minLat = box.minLat.coerceAtLeast(-90.0), maxLat = box.maxLat.coerceAtMost(90.0),
                minLng = it.start, maxLng = it.endInclusive)
        }
    }

    /**
     * 四角の中の行を、円の中の候補（近い順）に変換する
     *
     * - 名前が空・円の外は除く
     * - 種類は分類の階層を英小文字のスラッグにしてつなぐ（[typeOf]）
     * - ID は fsq_place_id。同じ名前が並んだら近い方だけ残す（ほかの検索先と同じ）
     */
    fun toCandidates(rows: List<Row>, latitude: Double, longitude: Double, radiusM: Double): List<PoiCandidate> =
        rows.mapNotNull { row ->
            val name = row.name.trim()
            if (name.isEmpty() || row.fsqPlaceId.isBlank()) return@mapNotNull null
            val distance = GeoMath.distance(latitude, longitude, row.latitude, row.longitude)
            if (distance > radiusM) return@mapNotNull null
            PoiCandidate(
                name = name,
                type = typeOf(row.category),
                latitude = row.latitude,
                longitude = row.longitude,
                distanceM = distance,
                attribution = ATTRIBUTION,
                externalId = row.fsqPlaceId
            )
        }
            .sortedBy { if (isStation(it.type)) it.distanceM * STATION_DISTANCE_WEIGHT else it.distanceM }
            .distinctBy { it.name }

    /** 駅の距離に掛ける重み（ほかの検索先と同じく駅を少し優先する） */
    private const val STATION_DISTANCE_WEIGHT = 0.5

    internal fun isStation(type: String): Boolean = detailCategoryOf(type) in STATION_SLUGS

    private val STATION_SLUGS = setOf("train_station", "metro_station", "rail_station", "light_rail_station")

    /**
     * 分類のラベル（例: `Dining and Drinking > Cafe, Coffee, and Tea House > Café`）を保存する種類にする
     * （例: `fsq:dining_and_drinking/cafe_coffee_and_tea_house/cafe`）。分類がなければ `fsq:unknown`
     */
    fun typeOf(category: String?): String {
        val slugs = category.orEmpty().split('>').map { slug(it) }.filter { it.isNotEmpty() }
        return TYPE_PREFIX + slugs.ifEmpty { listOf("unknown") }.joinToString("/")
    }

    /** 英小文字・数字と _ だけにする（アクセントは外す。例: Café → cafe） */
    fun slug(label: String): String =
        Normalizer.normalize(label, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase()
            .replace("&", " and ")
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')

    /** 保存した種類の大分類（例: dining_and_drinking） */
    fun topCategoryOf(type: String): String = type.removePrefix(TYPE_PREFIX).substringBefore('/')

    /** 保存した種類のいちばん細かい分類（大分類だけなら大分類） */
    fun detailCategoryOf(type: String): String = type.removePrefix(TYPE_PREFIX).substringAfterLast('/')

    /** 保存した種類の階層（大分類から順に） */
    fun categoryPath(type: String): List<String> = type.removePrefix(TYPE_PREFIX).split('/').filter { it.isNotEmpty() }

    /** 施設の種類の表示名（細かい分類から順に日本語の名前を探し、なければ大分類、それもなければ「施設」） */
    fun typeLabel(type: String): String {
        val path = categoryPath(type)
        path.asReversed().forEach { slug -> DETAIL_LABELS[slug]?.let { return it } }
        return path.firstOrNull()?.let { TOP_LABELS[it] } ?: txt(R.string.venue)
    }

    /** 大分類の日本語の名前（FSQ OS Places の最上位の分類） */
    val TOP_LABELS: Map<String, String> by localized {
        mapOf(
            "arts_and_entertainment" to txt(R.string.entertainment_and_culture),
            "business_and_professional_services" to txt(R.string.service),
            "community_and_government" to txt(R.string.public_facility),
            "dining_and_drinking" to txt(R.string.restaurant),
            "event" to txt(R.string.event),
            "health_and_medicine" to txt(R.string.medical_facility),
            "landmarks_and_outdoors" to txt(R.string.landmark_or_outdoors),
            "retail" to txt(R.string.shop),
            "sports_and_recreation" to txt(R.string.sports_and_recreation),
            "travel_and_transportation" to txt(R.string.travel_and_transport)
        )
    }

    /** よく見る細かい分類の日本語の名前 */
    private val DETAIL_LABELS: Map<String, String> by localized {
        mapOf(
            "cafe" to txt(R.string.cafe),
            "coffee_shop" to txt(R.string.cafe),
            "cafe_coffee_and_tea_house" to txt(R.string.cafe),
            "japanese_restaurant" to txt(R.string.japanese_restaurant),
            "ramen_restaurant" to txt(R.string.ramen_restaurant),
            "sushi_restaurant" to txt(R.string.sushi_restaurant),
            "japanese_family_restaurant" to txt(R.string.family_restaurant),
            "udon_restaurant" to txt(R.string.udon_restaurant),
            "soba_restaurant" to txt(R.string.soba_restaurant),
            "tonkatsu_restaurant" to txt(R.string.tonkatsu_restaurant),
            "tempura_restaurant" to txt(R.string.tempura_restaurant),
            "yakitori_restaurant" to txt(R.string.yakitori_restaurant),
            "kushikatsu_restaurant" to txt(R.string.kushikatsu_restaurant),
            "japanese_curry_restaurant" to txt(R.string.curry_restaurant),
            "donburi_restaurant" to txt(R.string.donburi_restaurant),
            "teishoku_restaurant" to txt(R.string.set_meal_restaurant),
            "unagi_restaurant" to txt(R.string.eel_restaurant),
            "okonomiyaki_restaurant" to txt(R.string.okonomiyaki_restaurant),
            "monjayaki_restaurant" to txt(R.string.monjayaki_restaurant),
            "takoyaki_place" to txt(R.string.takoyaki_shop),
            "shabu_shabu_restaurant" to txt(R.string.shabu_shabu_restaurant),
            "sukiyaki_restaurant" to txt(R.string.sukiyaki_restaurant),
            "nabe_restaurant" to txt(R.string.hot_pot_restaurant),
            "yoshoku_restaurant" to txt(R.string.western_style_japanese_restaurant),
            "wagashi_place" to txt(R.string.japanese_sweets_shop),
            "bbq_joint" to txt(R.string.bbq),
            "chinese_restaurant" to txt(R.string.chinese_restaurant),
            "dumpling_restaurant" to txt(R.string.dumpling_restaurant),
            "korean_restaurant" to txt(R.string.korean_restaurant),
            "thai_restaurant" to txt(R.string.thai_restaurant),
            "indian_restaurant" to txt(R.string.indian_restaurant),
            "italian_restaurant" to txt(R.string.italian_restaurant),
            "pizzeria" to txt(R.string.pizza_place),
            "french_restaurant" to txt(R.string.french_restaurant),
            "burger_joint" to txt(R.string.burger_place),
            "steakhouse" to txt(R.string.steakhouse),
            "buffet" to txt(R.string.buffet),
            "dessert_shop" to txt(R.string.desserts),
            "donut_shop" to txt(R.string.donut_shop),
            "food_court" to txt(R.string.food_court),
            "pub" to txt(R.string.pub),
            "fast_food_restaurant" to txt(R.string.fast_food),
            "bakery" to txt(R.string.bakery),
            "bar" to txt(R.string.bar),
            "izakaya" to txt(R.string.izakaya),
            "restaurant" to txt(R.string.restaurant),
            "convenience_store" to txt(R.string.convenience_store),
            "supermarket" to txt(R.string.supermarket),
            "grocery_store" to txt(R.string.grocery_store),
            "drugstore" to txt(R.string.drugstore),
            "pharmacy" to txt(R.string.pharmacy),
            "bookstore" to txt(R.string.bookstore),
            "department_store" to txt(R.string.department_store),
            "shopping_mall" to txt(R.string.shopping_mall),
            "train_station" to txt(R.string.station),
            "metro_station" to txt(R.string.station),
            "rail_station" to txt(R.string.station),
            "light_rail_station" to txt(R.string.station),
            "bus_station" to txt(R.string.bus_terminal),
            "airport" to txt(R.string.airport),
            "hotel" to txt(R.string.hotel),
            "lodging" to txt(R.string.lodging),
            "park" to txt(R.string.park),
            "hospital" to txt(R.string.hospital),
            "dentist" to txt(R.string.dentist),
            "doctor_s_office" to txt(R.string.clinic),
            "physician" to txt(R.string.clinic),
            "dermatologist" to txt(R.string.dermatologist),
            "ophthalmologist" to txt(R.string.eye_clinic),
            "ear_nose_and_throat_doctor" to txt(R.string.ent_clinic),
            "pediatrician" to txt(R.string.pediatrician),
            "internal_medicine_doctor" to txt(R.string.internal_medicine),
            "orthopedic_surgeon" to txt(R.string.orthopedic_clinic),
            "veterinarian" to txt(R.string.vet),
            "elementary_school" to txt(R.string.elementary_school),
            "middle_school" to txt(R.string.middle_school),
            "high_school" to txt(R.string.high_school),
            "primary_and_secondary_school" to txt(R.string.school),
            "nursery_school" to txt(R.string.nursery_or_kindergarten),
            "preschool" to txt(R.string.nursery_or_kindergarten),
            "daycare" to txt(R.string.nursery_or_kindergarten),
            "driving_school" to txt(R.string.driving_school),
            "city_hall" to txt(R.string.government_office),
            "town_hall" to txt(R.string.government_office),
            "community_center" to txt(R.string.community_center),
            "buddhist_temple" to txt(R.string.temple),
            "church" to txt(R.string.church),
            "hair_salon" to txt(R.string.hair_salon),
            "barbershop" to txt(R.string.barber),
            "nail_salon" to txt(R.string.nail_salon),
            "bath_house" to txt(R.string.public_bath),
            "hot_spring" to txt(R.string.hot_spring),
            "sauna" to txt(R.string.sauna),
            "laundromat" to txt(R.string.laundromat),
            "dry_cleaner" to txt(R.string.dry_cleaner),
            "automotive_repair_shop" to txt(R.string.car_repair),
            "car_wash_and_detail" to txt(R.string.car_wash),
            "pachinko_parlor" to txt(R.string.pachinko_parlor),
            "arcade" to txt(R.string.arcade),
            "bowling_alley" to txt(R.string.bowling_alley),
            "stadium" to txt(R.string.stadium),
            "amusement_park" to txt(R.string.amusement_park),
            "aquarium" to txt(R.string.aquarium),
            "zoo" to txt(R.string.zoo),
            "campground" to txt(R.string.campground),
            "electronics_store" to txt(R.string.electronics_store),
            "clothing_store" to txt(R.string.clothing_store),
            "hardware_store" to txt(R.string.home_improvement_store),
            "discount_store" to txt(R.string.discount_store),
            "bus_stop" to txt(R.string.bus_stop),
            "rest_area" to txt(R.string.rest_area),
            "school" to txt(R.string.school),
            "university" to txt(R.string.university),
            "college_and_university" to txt(R.string.university),
            "library" to txt(R.string.library),
            "gym" to txt(R.string.gym),
            "gym_and_studio" to txt(R.string.gym),
            "bank" to txt(R.string.bank),
            "post_office" to txt(R.string.post_office),
            "temple" to txt(R.string.temple),
            "shrine" to txt(R.string.shrine),
            "museum" to txt(R.string.museum),
            "movie_theater" to txt(R.string.movie_theater),
            "karaoke_box" to txt(R.string.karaoke),
            "gas_station" to txt(R.string.gas_station),
            "fuel_station" to txt(R.string.gas_station),
            "electric_vehicle_charging_station" to txt(R.string.ev_charging_station),
            "parking" to txt(R.string.parking_lot)
        )
    }
}
