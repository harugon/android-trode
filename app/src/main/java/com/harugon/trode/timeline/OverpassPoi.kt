package com.harugon.trode.timeline

import com.harugon.trode.R
import com.harugon.trode.data.local.ExternalPlaceRef
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.txt
import com.harugon.trode.photos.WikidataRef
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 周辺施設（POI）の候補
 *
 * @property type 種類。OpenStreetMap はタグ（例: amenity=cafe）、OpenPOI は分類（例: openpoi:cafe）
 * @property distanceM 滞在の中心からの距離（メートル）。建物・敷地は検索半径で頭打ちにする
 * @property isArea 建物・敷地（way / relation）や住所の代表点か。距離は目安にならないので表示しない
 * @property attribution 施設ごとの出典（OpenPOI のライセンスと出典表示の JSON。OpenStreetMap は null）
 * @property wikidata Wikidata の ID（OpenStreetMap の wikidata タグ。例: Q801124。なければチェーン店のブランドの
 *                    brand:wikidata タグを brand:Q… の形で）。場所の画像を Wikimedia Commons から引くのに使う
 * @property externalId 検索先での施設の ID（OpenStreetMap は node/123456789 のような要素の種類と番号。
 *                      OpenPOI は ID を返さないので、データの出どころと座標。例: jff/35.681236,139.767124。
 *                      Wikipedia は記事の pageid。例: jawiki/12345。FSQ OS Places は fsq_place_id）
 * @property isHeld 自動では決められず、確かめてもらう候補か（保存した候補を読んだときだけ付ける。[FacilityChooser]）
 */
@Serializable
data class PoiCandidate(
    val name: String,
    val type: String,
    val latitude: Double,
    val longitude: Double,
    val distanceM: Double,
    val isArea: Boolean = false,
    val attribution: String? = null,
    val wikidata: String? = null,
    val externalId: String? = null,
    @Transient val isHeld: Boolean = false
) {
    /** ユーザーがこの候補を選んだときに、場所の名前と一緒に保存する出どころ（[source] は問い合わせた検索先） */
    fun externalRef(source: PoiSource): ExternalPlaceRef = ExternalPlaceRef(
        source = when (source) {
            PoiSource.OPEN_POI -> ExternalPlaceRef.SOURCE_OPEN_POI
            PoiSource.OPEN_STREET_MAP -> ExternalPlaceRef.SOURCE_OPEN_STREET_MAP
            PoiSource.WIKIPEDIA -> ExternalPlaceRef.SOURCE_WIKIPEDIA
            PoiSource.FSQ_OS_PLACES -> ExternalPlaceRef.SOURCE_FSQ
        },
        id = externalId,
        attribution = attribution,
        facilityType = type
    )
}

/**
 * OpenStreetMap の Overpass API で周辺施設を探すための純粋なロジック
 *
 * android.* に依存しないため、クエリ生成と結果の解析を JVM ユニットテストで検証できる。
 * 通信は PlacePoiNamer が担当する。
 */
object OverpassPoi {

    /** 施設として扱うタグのキー */
    private val POI_KEYS = listOf("amenity", "shop", "tourism", "leisure", "office", "healthcare")

    /** 駅（railway=station / public_transport=station） */
    private val STATION_TAGS = listOf("railway" to "station", "public_transport" to "station")

    /** 名前があっても滞在先としては不自然なもの（駐輪場・自販機・ベンチなど） */
    private val EXCLUDED_TYPES = setOf(
        "amenity=parking",
        "amenity=parking_space",
        "amenity=parking_entrance",
        "amenity=bicycle_parking",
        "amenity=motorcycle_parking",
        "amenity=vending_machine",
        "amenity=bench",
        "amenity=toilets",
        "amenity=waste_basket",
        "amenity=waste_disposal",
        "amenity=recycling",
        "amenity=post_box",
        "amenity=telephone",
        "amenity=atm",
        "amenity=shelter",
        "amenity=drinking_water",
        "tourism=information"
    )

    /**
     * 駅の距離に掛ける重み（駅を少し優先する）
     *
     * 駅は構内の店より中心が遠くなりがちだが、駅での滞在は駅名で表すほうが自然。
     * 駅前の店のすぐ近くにいるときは、店の方が勝つ程度にとどめる。
     */
    private const val STATION_DISTANCE_WEIGHT = 0.5

    /** 漢字・かな（日本語の駅名に「駅」を付けるかの判定） */
    private val JAPANESE_TEXT = Regex("[\\u3040-\\u30ff\\u4e00-\\u9fff]")

    /** 1回の問い合わせで受け取る最大件数 */
    const val MAX_RESULTS = 30

    /**
     * 中心から半径 radiusM 以内にある名前付きの施設を探すクエリ
     *
     * Overpass は近い順ではなく要素の順に [limit] 件で打ち切るので、広い範囲を探すときは多めに受け取る。
     */
    fun buildQuery(latitude: Double, longitude: Double, radiusM: Double, limit: Int = MAX_RESULTS): String {
        val around = String.format(Locale.US, "around:%d,%.6f,%.6f", radiusM.roundToInt(), latitude, longitude)
        val filters = POI_KEYS.map { "[\"name\"][\"$it\"]" } +
                STATION_TAGS.map { (key, value) -> "[\"name\"][\"$key\"=\"$value\"]" }
        return buildString {
            append("[out:json][timeout:15];\n(\n")
            filters.forEach { append("  nwr(").append(around).append(")").append(it).append(";\n") }
            append(");\nout tags center ").append(limit).append(";")
        }
    }

    /** Wikidata の ID の形（Q と数字） */
    private val WIKIDATA_ID = Regex("Q[1-9][0-9]*")

    /**
     * 画像を引くための Wikidata の ID
     *
     * 施設そのものの ID（wikidata タグ）を優先し、なければチェーン店のブランドの ID（brand:wikidata タグ）を
     * [WikidataRef] の形（brand:Q…）で返す。ブランドからはロゴだけを引く。
     */
    private fun wikidataOf(tags: JSONObject): String? {
        tags.optString("wikidata").trim().takeIf { WIKIDATA_ID.matches(it) }?.let { return it }
        return tags.optString("brand:wikidata").trim().takeIf { WIKIDATA_ID.matches(it) }
            ?.let { WikidataRef.brand(it).encoded }
    }

    /**
     * Overpass の JSON 応答を候補一覧（近い順）に変換する
     *
     * - 日本語名（name:ja）があれば優先する
     * - 駅は少し優先し、日本語の駅名には「駅」を付ける（OSM では「東京」のように登録されている）
     * - 店などの点（node）は実際の距離、建物・敷地（way / relation）は中心までの距離を
     *   検索半径で頭打ちにする（範囲内に入っているのに中心が遠い大きな敷地を不利にしない一方、
     *   その中にある店の点を優先する）
     */
    fun parse(json: String, latitude: Double, longitude: Double, radiusM: Double): List<PoiCandidate> {
        val elements = JSONObject(json).optJSONArray("elements") ?: return emptyList()
        val candidates = mutableListOf<PoiCandidate>()
        for (i in 0 until elements.length()) {
            val element = elements.optJSONObject(i) ?: continue
            val tags = element.optJSONObject("tags") ?: continue
            val rawName = tags.optString("name:ja").trim().ifEmpty { tags.optString("name").trim() }
            if (rawName.isEmpty()) continue
            val type = typeOf(tags) ?: continue
            if (type in EXCLUDED_TYPES) continue
            val isStation = type.endsWith("=station")
            val name = if (isStation) stationName(rawName) else rawName

            val point = element.takeIf { it.has("lat") && it.has("lon") } ?: element.optJSONObject("center") ?: continue
            val lat = point.optDouble("lat")
            val lon = point.optDouble("lon")
            if (lat.isNaN() || lon.isNaN()) continue

            val distance = GeoMath.distance(latitude, longitude, lat, lon)
            val elementType = element.optString("type")
            val isNode = elementType == "node"
            val elementId = element.optLong("id", -1L)
            candidates.add(
                PoiCandidate(
                    name = name,
                    type = type,
                    latitude = lat,
                    longitude = lon,
                    distanceM = if (isNode) distance else minOf(distance, radiusM),
                    isArea = !isNode,
                    wikidata = wikidataOf(tags),
                    externalId = if (elementType.isNotEmpty() && elementId > 0) "$elementType/$elementId" else null
                )
            )
        }
        return candidates
            .sortedBy { if (it.type.endsWith("=station")) it.distanceM * STATION_DISTANCE_WEIGHT else it.distanceM }
            .distinctBy { it.name }
    }

    /**
     * 施設の種類の表示名（例: amenity=cafe → カフェ）
     */
    fun typeLabel(type: String): String {
        TYPE_LABELS[type]?.let { return it }
        return when (type.substringBefore('=')) {
            "shop" -> txt(R.string.shop)
            "office" -> txt(R.string.office)
            "healthcare" -> txt(R.string.medical_facility)
            "tourism" -> txt(R.string.sightseeing)
            "leisure" -> txt(R.string.leisure)
            else -> txt(R.string.venue)
        }
    }

    private val TYPE_LABELS by localized {
        mapOf(
            "amenity=cafe" to txt(R.string.cafe),
            "amenity=restaurant" to txt(R.string.restaurant),
            "amenity=fast_food" to txt(R.string.fast_food),
            "amenity=food_court" to txt(R.string.food_court),
            "amenity=bar" to txt(R.string.bar),
            "amenity=pub" to txt(R.string.pub_2),
            "amenity=school" to txt(R.string.school),
            "amenity=kindergarten" to txt(R.string.kindergarten_or_nursery),
            "amenity=university" to txt(R.string.university),
            "amenity=college" to txt(R.string.college),
            "amenity=library" to txt(R.string.library),
            "amenity=hospital" to txt(R.string.hospital),
            "amenity=clinic" to txt(R.string.clinic_2),
            "amenity=doctors" to txt(R.string.clinic),
            "amenity=dentist" to txt(R.string.dentist),
            "amenity=pharmacy" to txt(R.string.pharmacy),
            "amenity=bank" to txt(R.string.bank),
            "amenity=post_office" to txt(R.string.post_office),
            "amenity=townhall" to txt(R.string.government_office),
            "amenity=police" to txt(R.string.police),
            "amenity=place_of_worship" to txt(R.string.place_of_worship_2),
            "amenity=cinema" to txt(R.string.movie_theater),
            "amenity=theatre" to txt(R.string.theater),
            "amenity=fuel" to txt(R.string.gas_station),
            "amenity=community_centre" to txt(R.string.community_center),
            "amenity=childcare" to txt(R.string.nursery_or_kindergarten),
            "amenity=veterinary" to txt(R.string.vet),
            "amenity=public_bath" to txt(R.string.public_bath_2),
            "amenity=car_wash" to txt(R.string.car_wash),
            "shop=car_repair" to txt(R.string.car_repair),
            "shop=laundry" to txt(R.string.laundromat),
            "shop=dry_cleaning" to txt(R.string.dry_cleaner),
            "shop=convenience" to txt(R.string.convenience_store),
            "shop=supermarket" to txt(R.string.supermarket),
            "shop=department_store" to txt(R.string.department_store),
            "shop=mall" to txt(R.string.shopping_mall),
            "shop=bakery" to txt(R.string.bakery),
            "shop=books" to txt(R.string.bookstore),
            "shop=clothes" to txt(R.string.clothing_store),
            "shop=hairdresser" to txt(R.string.hairdresser),
            "shop=chemist" to txt(R.string.drugstore),
            "shop=electronics" to txt(R.string.electronics_store),
            "tourism=hotel" to txt(R.string.hotel),
            "tourism=museum" to txt(R.string.museum),
            "tourism=gallery" to txt(R.string.gallery),
            "tourism=attraction" to txt(R.string.attraction),
            "tourism=zoo" to txt(R.string.zoo),
            "tourism=theme_park" to txt(R.string.theme_park),
            "leisure=park" to txt(R.string.park),
            "leisure=garden" to txt(R.string.garden),
            "leisure=fitness_centre" to txt(R.string.gym),
            "leisure=sports_centre" to txt(R.string.sports_facility),
            "leisure=stadium" to txt(R.string.stadium),
            "leisure=bowling_alley" to txt(R.string.bowling_alley),
            "leisure=sauna" to txt(R.string.sauna),
            "tourism=camp_site" to txt(R.string.campground),
            "railway=station" to txt(R.string.station),
            "public_transport=station" to txt(R.string.station)
        )
    }

    /** 例: 東京 → 東京駅（すでに「駅」で終わる名前や日本語以外の名前はそのまま） */
    private fun stationName(name: String): String =
        if (name.endsWith("駅") || !JAPANESE_TEXT.containsMatchIn(name)) name else name + "駅"

    /**
     * 施設の種類を「キー=値」で返す（施設として扱わないものは null）
     */
    private fun typeOf(tags: JSONObject): String? {
        POI_KEYS.forEach { key ->
            val value = tags.optString(key)
            if (value.isNotEmpty() && value != "no") return "$key=$value"
        }
        STATION_TAGS.forEach { (key, value) ->
            if (tags.optString(key) == value) return "$key=$value"
        }
        return null
    }
}
