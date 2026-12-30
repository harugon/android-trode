package com.harugon.trode.timeline

/** 住所の部分（広い順）を1つの文にする */
object AddressText {
    /**
     * 漢字・かなの住所は広い順に続けて書き（例: 千代田区丸の内1丁目）、それ以外は狭い順に区切る（例: 5th Ave, New York）
     *
     * @return 部分がなければ null
     */
    fun join(parts: List<String?>): String? {
        val present = parts.filterNotNull().filter { it.isNotBlank() }.distinct()
        if (present.isEmpty()) return null
        val eastAsian = present.any { part -> part.any { Character.UnicodeScript.of(it.code) in EAST_ASIAN } }
        return if (eastAsian) present.joinToString("") else present.reversed().joinToString(", ")
    }

    private val EAST_ASIAN = setOf(Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA)
}
