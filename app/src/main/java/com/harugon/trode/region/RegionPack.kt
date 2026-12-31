package com.harugon.trode.region

import android.content.Context
import com.harugon.trode.timeline.CountryMap
import com.harugon.trode.timeline.CountrySpot
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 地域ごとの施設データ（FSQ OS Places を tools/fsq で切り出したもの）
 *
 * @property id 名前（例: jp・us-west）。ファイル名と、Play の Asset Pack の名前（[assetPackName]）になる。
 *   端末に入っているデータや、勧めに答えたかも、この名前で見分ける。入っている範囲を変えるときは、新しい名前にする
 * @property countries 入っている国（ISO 3166-1 の2文字）
 * @property west 1つの国を経度で分けたときの範囲（分けていなければ null）。日付変更線をまたぐ国は -180 より小さい値で持つ
 * @property east 東の端（含まない）
 * @property part 国の中のどこか（west・midwest など。経度で4つ以上に分けたら「1/4」のような西からの番号。分けていなければ null）
 * @property areas 地方で分けたときの、入っている地方（例: US-CA。名前は [RegionAreas]。分けていなければ空）
 * @property tag 置いてある GitHub Releases のタグ
 * @property size ファイルの大きさ（バイト）
 * @property places 施設の数
 * @property release FSQ OS Places の版（日付）
 */
@Serializable
data class RegionPack(
    val id: String,
    val countries: List<String>,
    val west: Double? = null,
    val east: Double? = null,
    val part: String? = null,
    val areas: List<String> = emptyList(),
    val tag: String,
    val sha256: String,
    val size: Long,
    val places: Long,
    val release: String
) {
    val fileName: String get() = "$id.fsqp"

    /** Asset Pack の名前には英数字と _ だけが使える */
    val assetPackName: String get() = "region_" + id.replace('-', '_')

    /** その場所が入っているか（地方で分けたパックでは、地方の分からない場所は入っているとみなさない。[mayCover]） */
    fun covers(spot: CountrySpot): Boolean {
        if (spot.country !in countries) return false
        if (areas.isNotEmpty()) return spot.area in areas
        if (west == null || east == null) return true
        return sequenceOf(spot.longitude, spot.longitude - 360, spot.longitude + 360).any { it >= west && it < east }
    }

    /** その場所が入っているかもしれないか（地方で分けた国で、場所の地方が分からないときは、その国のどのパックもありうる） */
    fun mayCover(spot: CountrySpot): Boolean = covers(spot) || unsure(spot)

    /** 国は合うが、場所の地方が分からないので、入っているか決められない */
    fun unsure(spot: CountrySpot): Boolean = areas.isNotEmpty() && spot.area == null && spot.country in countries
}

/** 用意している地域データの一覧（assets/regions.json） */
@Singleton
class RegionCatalog(val packs: List<RegionPack>) {
    @Inject constructor(@ApplicationContext context: Context) : this(load(context))

    /** その国のパック（分けた国は全部）。用意していなければ空 */
    fun packsFor(country: String): List<RegionPack> = packs.filter { country in it.countries }

    /** その場所が入っている（地方が分からなければ、入っているかもしれない）パック */
    fun packsFor(spot: CountrySpot): List<RegionPack> = packs.filter { it.mayCover(spot) }

    /**
     * ある国で行った場所に要るパック
     *
     * 地方の分からない場所は、ほかに分かる場所があれば数えない。どこも分からなければ、その国のパックを全部返し、[Needed.certain] を false にする。
     */
    fun packsFor(country: String, spots: List<CountrySpot>): Needed {
        val available = packsFor(country)
        val located = spots.filter { spot -> available.none { it.unsure(spot) } }
        if (located.isEmpty()) return Needed(available, certain = available.size == 1)
        return Needed(available.filter { pack -> located.any(pack::covers) }, certain = true)
    }

    /** @property certain どれが要るか分かっているか（false なら、選んでもらう） */
    data class Needed(val packs: List<RegionPack>, val certain: Boolean)

    companion object {
        @Serializable
        private data class Content(val packs: List<RegionPack>)

        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): RegionCatalog = RegionCatalog(json.decodeFromString(Content.serializer(), text).packs)

        private fun load(context: Context): List<RegionPack> =
            parse(context.assets.open("regions.json").bufferedReader().use { it.readText() }).packs
    }
}

/** 端末に入っているパック */
data class InstalledRegion(val pack: RegionPack, val file: File)

/** 端末に入っているパックを、施設データを引く側（FsqPlacesStore）に渡す口 */
interface RegionFiles {
    val installed: List<InstalledRegion>

    /** パックを1つも入れていない（テストなど） */
    object None : RegionFiles {
        override val installed: List<InstalledRegion> = emptyList()
    }
}

/** 国の名前（端末の言語。例: 日本） */
fun countryName(country: String, locale: Locale = Locale.getDefault()): String =
    Locale.Builder().setRegion(country).build().getDisplayCountry(locale)

/** 日本か（鉄道・市区町村は日本だけ） */
fun isJapan(country: String?): Boolean = country == CountryMap.JAPAN
