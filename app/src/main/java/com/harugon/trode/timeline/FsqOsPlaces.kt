package com.harugon.trode.timeline

import java.text.Normalizer
import kotlin.math.cos

/**
 * Foursquare の公開データ FSQ OS Places（Apache 2.0）を端末内で引くための純粋なロジック
 *
 * データは配布元（Foursquare の Places Portal）から各自で取得し、tools/fsq の手順で日本の分だけを SQLite に変換して、
 * APK に同梱するか設定から取り込む（[FsqPlacesStore]）。問い合わせは端末の中で完結し、位置は外に送らない。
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
        return path.firstOrNull()?.let { TOP_LABELS[it] } ?: "施設"
    }

    /** 大分類の日本語の名前（FSQ OS Places の最上位の分類） */
    val TOP_LABELS: Map<String, String> = mapOf(
        "arts_and_entertainment" to "娯楽・文化",
        "business_and_professional_services" to "サービス",
        "community_and_government" to "公共施設",
        "dining_and_drinking" to "飲食店",
        "event" to "イベント",
        "health_and_medicine" to "医療機関",
        "landmarks_and_outdoors" to "名所・屋外",
        "retail" to "お店",
        "sports_and_recreation" to "運動・レジャー",
        "travel_and_transportation" to "旅行・交通"
    )

    /** よく見る細かい分類の日本語の名前 */
    private val DETAIL_LABELS: Map<String, String> = mapOf(
        "cafe" to "カフェ",
        "coffee_shop" to "カフェ",
        "cafe_coffee_and_tea_house" to "カフェ",
        "japanese_restaurant" to "和食店",
        "ramen_restaurant" to "ラーメン店",
        "sushi_restaurant" to "寿司店",
        "japanese_family_restaurant" to "ファミレス",
        "udon_restaurant" to "うどん店",
        "soba_restaurant" to "そば店",
        "tonkatsu_restaurant" to "とんかつ店",
        "tempura_restaurant" to "天ぷら店",
        "yakitori_restaurant" to "焼き鳥店",
        "kushikatsu_restaurant" to "串カツ店",
        "japanese_curry_restaurant" to "カレー店",
        "donburi_restaurant" to "丼もの店",
        "teishoku_restaurant" to "定食店",
        "unagi_restaurant" to "うなぎ店",
        "okonomiyaki_restaurant" to "お好み焼き店",
        "monjayaki_restaurant" to "もんじゃ焼き店",
        "takoyaki_place" to "たこ焼き店",
        "shabu_shabu_restaurant" to "しゃぶしゃぶ店",
        "sukiyaki_restaurant" to "すき焼き店",
        "nabe_restaurant" to "鍋料理店",
        "yoshoku_restaurant" to "洋食店",
        "wagashi_place" to "和菓子店",
        "bbq_joint" to "焼肉・BBQ",
        "chinese_restaurant" to "中華料理店",
        "dumpling_restaurant" to "餃子店",
        "korean_restaurant" to "韓国料理店",
        "thai_restaurant" to "タイ料理店",
        "indian_restaurant" to "インド料理店",
        "italian_restaurant" to "イタリア料理店",
        "pizzeria" to "ピザ店",
        "french_restaurant" to "フランス料理店",
        "burger_joint" to "ハンバーガー店",
        "steakhouse" to "ステーキ店",
        "buffet" to "ビュッフェ",
        "dessert_shop" to "スイーツ",
        "donut_shop" to "ドーナツ店",
        "food_court" to "フードコート",
        "pub" to "パブ",
        "fast_food_restaurant" to "ファストフード",
        "bakery" to "パン屋",
        "bar" to "バー",
        "izakaya" to "居酒屋",
        "restaurant" to "飲食店",
        "convenience_store" to "コンビニ",
        "supermarket" to "スーパー",
        "grocery_store" to "食料品店",
        "drugstore" to "ドラッグストア",
        "pharmacy" to "薬局",
        "bookstore" to "書店",
        "department_store" to "百貨店",
        "shopping_mall" to "ショッピングモール",
        "train_station" to "駅",
        "metro_station" to "駅",
        "rail_station" to "駅",
        "light_rail_station" to "駅",
        "bus_station" to "バスターミナル",
        "airport" to "空港",
        "hotel" to "ホテル",
        "lodging" to "宿泊施設",
        "park" to "公園",
        "hospital" to "病院",
        "dentist" to "歯科",
        "doctor_s_office" to "診療所",
        "physician" to "診療所",
        "dermatologist" to "皮膚科",
        "ophthalmologist" to "眼科",
        "ear_nose_and_throat_doctor" to "耳鼻科",
        "pediatrician" to "小児科",
        "internal_medicine_doctor" to "内科",
        "orthopedic_surgeon" to "整形外科",
        "veterinarian" to "動物病院",
        "elementary_school" to "小学校",
        "middle_school" to "中学校",
        "high_school" to "高校",
        "primary_and_secondary_school" to "学校",
        "nursery_school" to "保育園・幼稚園",
        "preschool" to "保育園・幼稚園",
        "daycare" to "保育園・幼稚園",
        "driving_school" to "自動車教習所",
        "city_hall" to "役所",
        "town_hall" to "役所",
        "community_center" to "公民館",
        "buddhist_temple" to "寺",
        "church" to "教会",
        "hair_salon" to "美容室",
        "barbershop" to "理容室",
        "nail_salon" to "ネイルサロン",
        "bath_house" to "銭湯",
        "hot_spring" to "温泉",
        "sauna" to "サウナ",
        "laundromat" to "コインランドリー",
        "dry_cleaner" to "クリーニング",
        "automotive_repair_shop" to "車の修理",
        "car_wash_and_detail" to "洗車場",
        "pachinko_parlor" to "パチンコ店",
        "arcade" to "ゲームセンター",
        "bowling_alley" to "ボウリング場",
        "stadium" to "スタジアム",
        "amusement_park" to "遊園地",
        "aquarium" to "水族館",
        "zoo" to "動物園",
        "campground" to "キャンプ場",
        "electronics_store" to "家電量販店",
        "clothing_store" to "衣料品店",
        "hardware_store" to "ホームセンター",
        "discount_store" to "ディスカウント店",
        "bus_stop" to "バス停",
        "rest_area" to "休憩所",
        "school" to "学校",
        "university" to "大学",
        "college_and_university" to "大学",
        "library" to "図書館",
        "gym" to "ジム",
        "gym_and_studio" to "ジム",
        "bank" to "銀行",
        "post_office" to "郵便局",
        "temple" to "寺",
        "shrine" to "神社",
        "museum" to "博物館・美術館",
        "movie_theater" to "映画館",
        "karaoke_box" to "カラオケ",
        "gas_station" to "ガソリンスタンド",
        "fuel_station" to "ガソリンスタンド",
        "electric_vehicle_charging_station" to "EV充電スタンド",
        "parking" to "駐車場"
    )
}
