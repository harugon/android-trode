package com.harugon.trode.region

import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import java.text.Collator

/** 地域データを画面と通知に出すときの文 */
object RegionTexts {
    /** 例: 日本・アメリカ合衆国（西部）。国が多ければ、施設の多い [MAX_NAMES] か国だけを出す */
    fun name(pack: RegionPack): String {
        val names = shownCountries(pack).joinToString(txt(R.string.dot_separator))
        return withPart(if (hasMore(pack)) txt(R.string.names_and_others, names) else names, pack)
    }

    /** ある国に勧めるときの名前。国をまとめたパックでもその国だけを出し、国の一部なら、どこかも添える（例: アメリカ合衆国（西部）） */
    fun name(pack: RegionPack, country: String): String = withPart(countryName(country), pack)

    private fun withPart(shown: String, pack: RegionPack): String =
        when (pack.part) {
            // トルコの西部（マルマラ・エーゲ海）。前に経度で分けた tr-west とは範囲が違うので、名前を分けてある
            "west", "marmara-aegean" -> txt(R.string.west, shown)
            "central" -> txt(R.string.central, shown)
            "east" -> txt(R.string.east, shown)
            "midwest" -> txt(R.string.midwest, shown)
            "south" -> txt(R.string.south, shown)
            "southeast" -> txt(R.string.southeast, shown)
            "northeast" -> txt(R.string.northeast, shown)
            "central-east" -> txt(R.string.central_east, shown)
            "java" -> txt(R.string.java, shown)
            "outside-java" -> txt(R.string.outside_java, shown)
            null -> shown
            // 4つ以上に分けたとき（例: 1/4）
            else -> txt(R.string.part_from_the_west, shown, pack.part)
        }

    /** [name] に出す国の名前 */
    fun shownCountries(pack: RegionPack): List<String> = pack.countries.take(MAX_NAMES).map { countryName(it) }

    /** [name] に出していない国があるか */
    fun hasMore(pack: RegionPack): Boolean = pack.countries.size > MAX_NAMES

    /** 入っている国の全部（探しやすいよう、名前の順） */
    fun countries(pack: RegionPack): String =
        pack.countries.map { countryName(it) }.sortedWith(Collator.getInstance()).joinToString(txt(R.string.dot_separator))

    /** 地方で分けたパックに入っている地方の全部（一覧の順。分けていなければ null）。どれを選べばよいか分かるように、名前に添える */
    fun areas(pack: RegionPack): String? =
        pack.areas.takeIf { it.isNotEmpty() }?.joinToString(txt(R.string.dot_separator), transform = RegionAreas::name)

    /** 主な地方だけ（例: カリフォルニア・ワシントン州・ネバダ・ハワイなど） */
    fun mainAreas(pack: RegionPack): String? {
        if (pack.areas.size <= MAX_NAMES) return areas(pack)
        return txt(R.string.names_and_others, pack.areas.take(MAX_NAMES).joinToString(txt(R.string.dot_separator), transform = RegionAreas::name))
    }

    /** [mainAreas] に出していない地方があるか */
    fun hasMoreAreas(pack: RegionPack): Boolean = pack.areas.size > MAX_NAMES

    /** 検索で見つかった国や地方（例: キプロスが入っています）。多ければ先頭の [MAX_NAMES] つだけを出す */
    fun found(names: List<String>): String {
        val shown = names.take(MAX_NAMES).joinToString(txt(R.string.dot_separator))
        return txt(R.string.region_includes, if (names.size > MAX_NAMES) txt(R.string.names_and_others, shown) else shown)
    }

    /** 例: 147MB */
    fun size(bytes: Long): String = "${((bytes + 500_000) / 1_000_000).coerceAtLeast(1)}MB"

    fun failure(reason: RegionFailure): String = when (reason) {
        RegionFailure.NETWORK -> txt(R.string.couldnt_download_check_your_connection)
        RegionFailure.STORAGE -> txt(R.string.there_isnt_enough_free_space_on_the)
        RegionFailure.BROKEN -> txt(R.string.the_downloaded_data_was_damaged_try)
        RegionFailure.UNAVAILABLE -> txt(R.string.cant_download_right_now_try_again_later)
    }

    private const val MAX_NAMES = 4
}
