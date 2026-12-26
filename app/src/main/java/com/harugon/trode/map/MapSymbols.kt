package com.harugon.trode.map

/**
 * 国土地理院の地図から地図記号（学校・神社・病院・田畑・三角点などのアイコン）を消す判断（android.* に依存しない部分）
 *
 * 地理院のスタイルでは、記号は SymbolLayer の icon-image で描かれる。
 * - 記号だけのレイヤー（学校・神社・田・広葉樹林・IC など）はレイヤーごと隠す
 * - 記号と地名を一緒に描くレイヤー（県庁所在地・市役所の点と都市名など）は記号だけを消し、地名は残す
 * - 記号と数字を一緒に描くレイヤー（標高点・三角点の高さ、国道番号の盾）は、記号がないと数字だけが
 *   浮いて意味が分からないのでレイヤーごと隠す
 *
 * 地図への適用は ui/components/MapLabelScale.kt の hideMapSymbols が担当する。
 */
object MapSymbols {

    enum class Action {
        /** そのまま（記号を描かないレイヤー） */
        KEEP,

        /** レイヤーごと隠す */
        HIDE_LAYER,

        /** 記号だけを消し、文字は残す */
        HIDE_ICON
    }

    /** 地名として残す文字の属性（地理院のベクタータイルの name と、小縮尺の都市名 knj） */
    private val NAME_FIELDS = setOf("name", "knj")

    /** 古い書き方の text-field（"{alti}" のような属性名の埋め込み） */
    private val TOKEN = Regex("""\{([^{}]+)\}""")

    /**
     * レイヤーをどう扱うか
     *
     * @param hasIcon icon-image が設定されているか
     * @param textField text-field の式（MapLibre の式の配列）か文字列。文字を描かないレイヤーは null
     */
    fun action(hasIcon: Boolean, textField: Any?): Action = when {
        !hasIcon -> Action.KEEP
        textField == null || textField == "" -> Action.HIDE_LAYER
        readFields(textField).any { it in NAME_FIELDS } -> Action.HIDE_ICON
        else -> Action.HIDE_LAYER
    }

    /** 式の中で ["get", 属性名] が読む属性名と、文字列に埋め込まれた {属性名}（入れ子の式もたどる） */
    fun readFields(value: Any?): Set<String> {
        val fields = mutableSetOf<String>()
        fun visit(node: Any?) {
            when (node) {
                is Array<*> -> {
                    if (node.size >= 2 && node[0] == "get" && node[1] is String) fields += node[1] as String
                    node.forEach(::visit)
                }
                is List<*> -> visit(node.toTypedArray())
                is String -> TOKEN.findAll(node).forEach { fields += it.groupValues[1] }
            }
        }
        visit(value)
        return fields
    }
}
