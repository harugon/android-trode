package com.harugon.trode.region

import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import java.text.Collator

/** 地域データを画面と通知に出すときの文 */
object RegionTexts {
    /** 例: 日本・アメリカ合衆国（西部）。国が多ければ、施設の多い [MAX_NAMES] か国だけを出す */
    fun name(pack: RegionPack): String {
        val names = pack.countries.take(MAX_NAMES).joinToString(txt(R.string.dot_separator)) { countryName(it) }
        val shown = if (hasMore(pack)) txt(R.string.names_and_others, names) else names
        return when (pack.part) {
            "west" -> txt(R.string.west, shown)
            "central" -> txt(R.string.central, shown)
            "east" -> txt(R.string.east, shown)
            null -> shown
            // 4つ以上に分けたとき（例: 1/4）
            else -> txt(R.string.part_from_the_west, shown, pack.part)
        }
    }

    /** [name] に出していない国があるか */
    fun hasMore(pack: RegionPack): Boolean = pack.countries.size > MAX_NAMES

    /** 入っている国の全部（探しやすいよう、名前の順） */
    fun countries(pack: RegionPack): String =
        pack.countries.map { countryName(it) }.sortedWith(Collator.getInstance()).joinToString(txt(R.string.dot_separator))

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
