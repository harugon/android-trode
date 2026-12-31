package com.harugon.trode.region

import com.harugon.trode.i18n.localized
import java.text.Normalizer
import java.util.Locale

/**
 * 地域データを、国や州・地方の名前で探す
 *
 * 国は、端末の言語の名前のほか、日本語・英語の名前と符号（例: USA）でも見つかる。ひらがな・カタカナ、大文字・小文字、記号の違いは区別しない。
 */
class RegionSearch(packs: List<RegionPack>) {
    /**
     * @property names 見つかった国や地方のうち、パックの名前（[RegionTexts.name]）に出ていないもの
     */
    data class Hit(val pack: RegionPack, val names: List<String>)

    private class Entry(val pack: RegionPack, val places: List<Place>)

    private val entries = packs.map { pack ->
        Entry(pack, pack.countries.map(::country) + pack.areas.map { Place(RegionAreas.name(it)) })
    }

    /** よく合うものから順に並べる（名前が同じ → 名前の初め → 名前の途中。同じなら一覧の順） */
    fun search(query: String): List<Hit> {
        val text = normalize(query)
        if (text.isEmpty()) return emptyList()
        return entries.mapNotNull { entry ->
            val found = entry.places.mapNotNull { place -> place.rank(text)?.let { place to it } }
            if (found.isEmpty()) return@mapNotNull null
            val shown = RegionTexts.shownCountries(entry.pack)
            Hit(entry.pack, found.sortedBy { it.second }.map { it.first.label }.distinct() - shown) to found.minOf { it.second }
        }.sortedBy { it.second }.map { it.first }
    }

    /** 国か地方。[label] は画面に出す名前 */
    private class Place(val label: String, others: List<String> = emptyList(), codes: List<String> = emptyList()) {
        private val names = (others + label).map(::normalize).distinct()
        private val codes = codes.map(::normalize)

        fun rank(text: String): Int? = when {
            text in names || text in codes -> 0
            names.any { it.startsWith(text) } -> 1
            names.any { text in it } -> 2
            else -> null
        }
    }

    companion object {
        /** 端末の持つ国の名前にない、よく使う呼び方 */
        private val ALIASES = mapOf("US" to listOf("米国"), "GB" to listOf("英国", "UK"))

        private fun country(code: String) = Place(
            countryName(code),
            others = listOf(countryName(code, Locale.JAPANESE), countryName(code, Locale.ENGLISH)),
            codes = ALIASES[code].orEmpty() + iso3(code)
        )

        /** 3文字の符号（決まっていない地域は空） */
        private fun iso3(code: String): String = runCatching { Locale.Builder().setRegion(code).build().isO3Country }.getOrDefault("")

        private val places by localized { Locale.getISOCountries().map(::country) + RegionAreas.codes.map { Place(RegionAreas.name(it)) } }

        /** 国や地方の名前を（途中まででも）入れているか。1文字だけでは決めない */
        fun isPlaceName(query: String): Boolean {
            val text = normalize(query)
            // 英字2文字は、ほかの言葉の書き出しと重なりやすい
            if (text.length < if (text.all { it in 'a'..'z' }) 3 else 2) return false
            return places.any { place -> place.rank(text).let { it != null && it <= 1 } }
        }

        internal fun normalize(text: String): String =
            Normalizer.normalize(Normalizer.normalize(text, Normalizer.Form.NFKD).filter { it !in '\u0300'..'\u036f' }, Normalizer.Form.NFC)
                .lowercase(Locale.ROOT)
                .map { if (it in 'ぁ'..'ゖ') it + 0x60 else it }
                .filter { it.isLetterOrDigit() || it == 'ー' }
                .joinToString("")
    }
}
