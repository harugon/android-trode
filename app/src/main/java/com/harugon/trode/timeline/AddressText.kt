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

    /**
     * 一覧に出す、短くした住所（例: 岐阜県岐阜市市橋４丁目１４−２０ → 岐阜市市橋4丁目14-20）
     *
     * 都道府県を省き、全角の英数字と番地の間の線を半角にする。全文は詳細に出す。
     */
    fun compact(address: String): String = narrow(address).let { it.replaceFirst(PREFECTURE, "").ifBlank { it } }

    /** 全角の英数字と、数字の間の線を半角にする（ビルの名前の長音などは変えない） */
    fun narrow(address: String): String =
        address.map { if (it in '０'..'９' || it in 'Ａ'..'Ｚ' || it in 'ａ'..'ｚ') it - FULL_WIDTH_OFFSET else it }.joinToString("")
            .replace(NUMBER_DASH, "-")

    private const val FULL_WIDTH_OFFSET = 0xFEE0

    private val NUMBER_DASH = Regex("(?<=\\d)[-－−‐‑–—―ー](?=\\d)")

    /** 頭の都道府県（「山県市」のような市町村を取り違えないよう、名前をすべて並べる） */
    private val PREFECTURE = Regex(
        "^(?:北海道|東京都|京都府|大阪府|(?:青森|岩手|宮城|秋田|山形|福島|茨城|栃木|群馬|埼玉|千葉|神奈川|新潟|富山|石川|福井|山梨|長野|岐阜|静岡|愛知|三重|" +
                "滋賀|兵庫|奈良|和歌山|鳥取|島根|岡山|広島|山口|徳島|香川|愛媛|高知|福岡|佐賀|長崎|熊本|大分|宮崎|鹿児島|沖縄)県)\\s*"
    )

    private val EAST_ASIAN = setOf(Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA)
}
