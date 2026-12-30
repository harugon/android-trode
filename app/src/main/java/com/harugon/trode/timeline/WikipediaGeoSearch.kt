package com.harugon.trode.timeline

import com.harugon.trode.R
import com.harugon.trode.i18n.isJapaneseText
import com.harugon.trode.i18n.txt
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Wikipedia（日本語の画面では日本語版、それ以外は英語版）の GeoSearch で、周辺のランドマーク（駅・観光名所・公共施設・著名な建物など）を探すための純粋なロジック
 *
 * MediaWiki Action API の list=geosearch を使う（無料・APIキー不要）。android.* に依存しないため、
 * URL の生成と結果の解析を JVM ユニットテストで検証できる。通信は PlacePoiNamer が担当する。
 *
 * 店舗・コンビニの代わりにはならない（記事のある施設だけ）。記事の座標は代表点で、施設の入口とは限らないので、
 * 自動命名には使わず、ユーザーが候補から選ぶときだけ使う（[PoiSource.autoLookup]）。
 */
object WikipediaGeoSearch {

    private const val JAPANESE = "ja"
    private const val ENGLISH = "en"

    /** 探す版の言語 */
    private val language: String get() = if (isJapaneseText()) JAPANESE else ENGLISH

    private val endpoint: String get() = "https://$language.wikipedia.org/w/api.php"

    /** 保存する種類の接頭辞（例: wikipedia:station） */
    const val TYPE_PREFIX = "wikipedia:"

    /** 駅の記事（題名が「駅」か「station」で終わる） */
    const val TYPE_STATION = TYPE_PREFIX + "station"

    /** そのほかの記事 */
    const val TYPE_ARTICLE = TYPE_PREFIX + "article"

    /** 1回の問い合わせで受け取る最大件数（API の上限は 500） */
    const val MAX_RESULTS = 50

    /** API が受け付ける検索半径（メートル） */
    private const val MIN_RADIUS_M = 10
    private const val MAX_RADIUS_M = 10_000

    /** 駅の距離に掛ける重み（OpenPoiApi・OverpassPoi と同じく駅を少し優先する） */
    private const val STATION_DISTANCE_WEIGHT = 0.5

    /** 記事の ID（どの言語の版の pageid かを付ける。例: jawiki/12345、enwiki/12345） */
    private val ID = Regex("($JAPANESE|$ENGLISH)wiki/(\\d+)")

    /**
     * 中心から半径 radiusM 以内に座標がある記事を探す URL
     *
     * 記事の主な座標（gsprimary=primary）だけを対象にする（記事の中で触れているだけの場所を拾わない）。
     */
    fun buildUrl(latitude: Double, longitude: Double, radiusM: Double, limit: Int = MAX_RESULTS): String =
        String.format(
            Locale.US,
            "%s?action=query&list=geosearch&gscoord=%.6f%%7C%.6f&gsradius=%d&gslimit=%d&gsprimary=primary&gsnamespace=0" +
                    "&format=json&formatversion=2",
            endpoint, latitude, longitude, radiusM.roundToInt().coerceIn(MIN_RADIUS_M, MAX_RADIUS_M), limit
        )

    /**
     * GeoSearch の JSON 応答を候補一覧（近い順。駅は少し優先）に変換する
     *
     * @throws JSONException 応答がエラー（error）や想定外の形のとき
     */
    fun parse(json: String, latitude: Double, longitude: Double, radiusM: Double): List<PoiCandidate> {
        val root = JSONObject(json)
        root.optJSONObject("error")?.let { throw JSONException(txt(R.string.wikipedia_returned_an_error, it.optString("code"))) }
        val results = root.optJSONObject("query")?.optJSONArray("geosearch") ?: return emptyList()
        val candidates = mutableListOf<PoiCandidate>()
        for (i in 0 until results.length()) {
            val element = results.optJSONObject(i) ?: continue
            val title = element.optString("title").trim()
            if (title.isEmpty()) continue
            val lat = element.optDouble("lat")
            val lon = element.optDouble("lon")
            if (lat.isNaN() || lon.isNaN()) continue
            val distance = GeoMath.distance(latitude, longitude, lat, lon)
            if (distance > radiusM) continue
            val pageId = element.optLong("pageid", -1L)
            candidates.add(
                PoiCandidate(
                    name = displayName(title),
                    type = if (isStation(title)) TYPE_STATION else TYPE_ARTICLE,
                    latitude = lat,
                    longitude = lon,
                    distanceM = distance,
                    externalId = if (pageId > 0) "${language}wiki/$pageId" else null
                )
            )
        }
        return candidates
            .sortedBy { if (it.type == TYPE_STATION) it.distanceM * STATION_DISTANCE_WEIGHT else it.distanceM }
            .distinctBy { it.name }
    }

    /** 記事のページ（[PoiCandidate.externalId] から。形が違えば null） */
    fun articleUrl(externalId: String?): String? =
        externalId?.let(ID::matchEntire)?.destructured?.let { (language, pageId) -> "https://$language.wikipedia.org/?curid=$pageId" }

    /** 施設の種類の表示名 */
    fun typeLabel(type: String): String = if (type == TYPE_STATION) txt(R.string.station) else txt(R.string.wikipedia_article)

    /** 例: 東京駅 (JR東日本) のような曖昧さ回避の括弧を外す（題名だけで区別できるものはそのまま） */
    private fun displayName(title: String): String = title.replace(DISAMBIGUATION, "").trim().ifEmpty { title }

    private fun isStation(title: String): Boolean =
        displayName(title).let { it.endsWith("駅") || it.endsWith(" station", ignoreCase = true) }

    /** 題名の末尾の曖昧さ回避（例: 「 (東京都)」） */
    private val DISAMBIGUATION = Regex("\\s*[（(][^（）()]*[）)]$")
}
