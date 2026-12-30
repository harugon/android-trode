package com.harugon.trode.timeline

import com.harugon.trode.R
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.txt
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/**
 * OpenPOI API（日本国内の施設検索。無料・APIキー不要）で周辺施設を探すための純粋なロジック
 *
 * android.* に依存しないため、URL の生成と結果の解析を JVM ユニットテストで検証できる。
 * 通信は PlacePoiNamer が担当する。
 *
 * データは Overture Maps・食品営業施設のオープンデータ・国土数値情報などをまとめたもので、
 * 種類は大まかな分類（category）だけ、距離は返らない。
 */
object OpenPoiApi {

    const val ENDPOINT = "https://api.openpoiapi.com/v1/search"

    /** 保存する種類の接頭辞（例: openpoi:cafe。OpenStreetMap のタグと見分ける） */
    const val TYPE_PREFIX = "openpoi:"

    /** 1回の問い合わせで受け取る最大件数 */
    const val MAX_RESULTS = 50

    /** 駅の分類 */
    private const val STATION = "station"

    /**
     * 駅として信頼できる出どころ（国土数値情報の鉄道データ）
     *
     * Overture 由来の station には列車名や待合室（例: あさま601号）が混ざるので、施設として扱わない。
     */
    private const val STATION_SOURCE = "n02"

    /** 駅の距離に掛ける重み（OverpassPoi と同じく駅を少し優先する） */
    private const val STATION_DISTANCE_WEIGHT = 0.5

    /**
     * 中心から半径 radiusM 以内の施設を近い順に返す URL（キーワードなし）
     */
    fun buildUrl(latitude: Double, longitude: Double, radiusM: Double): String =
        String.format(
            Locale.US,
            "%s?center=%.6f,%.6f&radius=%d&limit=%d",
            ENDPOINT, longitude, latitude, radiusM.roundToInt().coerceAtLeast(1), MAX_RESULTS
        )

    /**
     * OpenPOI の JSON 応答を候補一覧（近い順）に変換する
     *
     * - 住所から位置を付けたデータは、同じ建物の店がまったく同じ座標に重なる。
     *   どれがその場にあるか分からないので、建物・敷地と同じく距離を検索半径で頭打ちにして、
     *   位置が個別に分かっている施設を優先する
     * - 結果を保存するときに一緒に保存するよう求められている licenses / attributions を
     *   候補の attribution（JSON）に残す
     * - 施設の ID は返らないので、データの出どころ（source）と応答の座標の文字列を ID の代わりにする（[externalIdOf]）
     */
    fun parse(json: String, latitude: Double, longitude: Double, radiusM: Double): List<PoiCandidate> {
        val results = JSONObject(json).optJSONArray("results") ?: return emptyList()
        val elements = (0 until results.length()).mapNotNull { results.optJSONObject(it) }
        val coordinateCounts = elements.groupingBy { it.optString("lat") to it.optString("lng") }.eachCount()

        val candidates = mutableListOf<PoiCandidate>()
        for (element in elements) {
            val name = element.optString("name").trim()
            if (name.isEmpty()) continue
            val category = element.optString("category").ifEmpty { "unknown" }
            if (category == STATION && element.optString("source") != STATION_SOURCE) continue

            // 座標のない施設は空文字で返る
            val lat = element.optDouble("lat")
            val lon = element.optDouble("lng")
            if (lat.isNaN() || lon.isNaN()) continue

            val distance = GeoMath.distance(latitude, longitude, lat, lon)
            if (distance > radiusM) continue
            val isShared = (coordinateCounts[element.optString("lat") to element.optString("lng")] ?: 0) > 1
            candidates.add(
                PoiCandidate(
                    name = name,
                    type = TYPE_PREFIX + category,
                    latitude = lat,
                    longitude = lon,
                    distanceM = if (isShared) radiusM else distance,
                    isArea = isShared,
                    attribution = attributionOf(element),
                    externalId = externalIdOf(element)
                )
            )
        }
        return candidates
            .sortedBy { if (it.type == TYPE_PREFIX + STATION) it.distanceM * STATION_DISTANCE_WEIGHT else it.distanceM }
            .distinctBy { it.name }
    }

    /**
     * 施設の種類の表示名（例: openpoi:cafe → カフェ）
     */
    fun typeLabel(type: String): String = TYPE_LABELS[type.removePrefix(TYPE_PREFIX)] ?: txt(R.string.venue)

    private val TYPE_LABELS by localized {
        mapOf(
            "restaurant" to txt(R.string.restaurant),
            "cafe" to txt(R.string.cafe),
            "fast_food" to txt(R.string.fast_food),
            "bakery" to txt(R.string.bakery),
            "bar_izakaya" to txt(R.string.bar_2),
            "grocery" to txt(R.string.grocery_store),
            "convenience_store" to txt(R.string.convenience_store),
            "retail_other" to txt(R.string.shop),
            "lodging" to txt(R.string.lodging),
            "tourism" to txt(R.string.sightseeing),
            "medical" to txt(R.string.medical_facility),
            "education" to txt(R.string.school),
            "public_facility" to txt(R.string.public_facility),
            "finance" to txt(R.string.bank_2),
            "service_other" to txt(R.string.service),
            "station" to txt(R.string.station)
        )
    }

    /**
     * 施設を後から見分ける手がかり（例: jff/35.681236,139.767124）
     *
     * 応答に施設の ID（id）があればそれを使う。今の応答にはないので、データの出どころ（jff・overture・n02 など）と
     * 応答の座標の文字列で代わりにする。同じ座標に重なる施設（同じ建物の店）は、一緒に保存する名前で見分ける。
     */
    private fun externalIdOf(element: JSONObject): String? {
        element.optString("id").trim().takeIf { it.isNotEmpty() && !element.isNull("id") }?.let { return it }
        val lat = element.optString("lat").trim()
        val lng = element.optString("lng").trim()
        if (lat.isEmpty() || lng.isEmpty()) return null
        return "${element.optString("source").trim().ifEmpty { "unknown" }}/$lat,$lng"
    }

    /** {"licenses": [...], "attributions": [...]}（どちらもなければ null） */
    private fun attributionOf(element: JSONObject): String? {
        val licenses = element.optJSONArray("licenses") ?: JSONArray()
        val attributions = element.optJSONArray("attributions") ?: JSONArray()
        if (licenses.length() == 0 && attributions.length() == 0) return null
        return JSONObject().put("licenses", licenses).put("attributions", attributions).toString()
    }
}
