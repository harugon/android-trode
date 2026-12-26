package com.harugon.trode.timeline

/**
 * 市区町村（例: 岐阜県の岐阜市、東京都の千代田区）
 *
 * @property prefecture 都道府県（同じ名前の市を見分ける。例: 府中市は東京都と広島県にある）
 * @property name 市区町村の名前（政令指定都市は市まで。例: 名古屋市）
 */
data class City(val prefecture: String, val name: String) {
    /** 一意な名前（例: 岐阜県岐阜市） */
    val key: String get() = prefecture + name
}

/**
 * 訪れた市区町村（場所タブの「都市」）
 *
 * @property placeCount 期間に訪れた、この市区町村の場所の数
 * @property visitCount 訪問の回数の合計
 */
data class CityListing(
    val city: City,
    val placeCount: Int,
    val visitCount: Int,
    val totalDurationMs: Long,
    val lastVisitAt: Long
)

/**
 * 場所の住所から市区町村を読み、訪れた市区町村ごとにまとめる
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object PlaceCities {

    // 国土地理院「地理院地図」muni.js を都道府県別に加工（政令指定都市の区は除外）。
    // https://github.com/gsi-cyberjapan/gsimaps/blob/gh-pages/js/muni.js
    private val municipalities by lazy {
        checkNotNull(PlaceCities::class.java.getResourceAsStream("/municipalities.txt"))
            .bufferedReader().useLines { lines ->
                lines.associate { line ->
                    val names = line.split(' ')
                    names.first() to names.drop(1).sortedByDescending { it.length }
                }
            }
    }

    /** 都道府県に続く正式名を最長一致で読む。郡が付く住所では郡を除いて町村を探す。 */
    fun cityOf(address: String?): City? {
        val text = address
            ?.replace(Regex("^日本[、,]?\\s*"), "")
            ?.replace(Regex("^〒?\\s*\\d{3}-?\\d{4}\\s*"), "")
            ?.trim()
            ?: return null
        val prefecture = municipalities.keys.firstOrNull { text.startsWith(it) } ?: return null
        val names = municipalities.getValue(prefecture)
        val rest = text.substring(prefecture.length)
        val name = names.firstOrNull { rest.startsWith(it) } ?: run {
            val town = rest.substringAfter('郡', "")
            names.firstOrNull { (it.endsWith("町") || it.endsWith("村")) && town.startsWith(it) }
        }
        return name?.let { City(prefecture, it) }
    }

    /** 期間に訪れた市区町村（訪問の多い順。住所の分からない場所は入れない） */
    fun cities(listings: List<PlaceListing>): List<CityListing> =
        listings.mapNotNull { l -> cityOf(l.place.address)?.let { it to l } }
            .groupBy({ it.first }, { it.second })
            .map { (city, own) ->
                CityListing(
                    city = city,
                    placeCount = own.size,
                    visitCount = own.sumOf { it.visitCount },
                    totalDurationMs = own.sumOf { it.totalDurationMs },
                    lastVisitAt = own.maxOf { it.lastVisitAt }
                )
            }
            .sortedWith(
                compareByDescending<CityListing> { it.visitCount }
                    .thenByDescending { it.totalDurationMs }
                    .thenBy { it.city.key }
            )
}
