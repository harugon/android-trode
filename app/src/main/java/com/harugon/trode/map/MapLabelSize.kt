package com.harugon.trode.map

/**
 * 地図のラベルの文字を、端末の文字サイズの設定に合わせて大きくする（android.* に依存しない部分）
 *
 * 設定の選択肢は増やさず、端末で文字を大きくしている人には地図の地名も大きく見えるようにする。
 * 小さくする方向には合わせない（地図の文字はもともと小さく、詰まって読めなくなるため）。
 */
object MapLabelSize {
    /** これより小さい倍率は合わせない（端末の「標準」付近のぶれを無視する） */
    private const val MIN_SCALE = 1.05f

    /** 大きくしすぎると地名が重なって間引かれ、かえって読めなくなるので止める */
    private const val MAX_SCALE = 1.6f

    /** 端末の fontScale から、ラベルに掛ける倍率（合わせないときは null） */
    fun scale(fontScale: Float): Float? =
        fontScale.takeIf { it.isFinite() && it >= MIN_SCALE }?.coerceAtMost(MAX_SCALE)

    /**
     * text-size の式に倍率を掛けた式（MapLibre の式の配列）
     *
     * ズームの interpolate・step はいちばん外側にしか置けないので、外側の式は保ったまま各段の値に掛ける。
     * それ以外の式は ["*", 倍率, 式] で包む。
     */
    fun scaledExpression(expression: Array<*>, scale: Float): Array<Any?> {
        val head = expression.firstOrNull()
        val factor = scale.toDouble()
        fun scaled(value: Any?): Any? = when (value) {
            is Number -> value.toDouble() * factor
            else -> arrayOf("*", factor, value)
        }
        return when (head) {
            "interpolate", "interpolate-hcl", "interpolate-lab" ->
                Array(expression.size) { i -> if (i >= 4 && i % 2 == 0) scaled(expression[i]) else expression[i] }
            "step" ->
                Array(expression.size) { i -> if (i >= 2 && i % 2 == 0) scaled(expression[i]) else expression[i] }
            else -> arrayOf("*", factor, expression)
        }
    }

    /** 式の配列を JSON にする（MapLibre の Expression.raw に渡す） */
    fun toJson(value: Any?): String = when (value) {
        null -> "null"
        is String -> buildString {
            append('"')
            value.forEach { c ->
                when {
                    c == '"' -> append("\\\"")
                    c == '\\' -> append("\\\\")
                    c < ' ' -> append("\\u%04x".format(c.code))
                    else -> append(c)
                }
            }
            append('"')
        }
        is Boolean -> value.toString()
        is Number -> value.toDouble().let { d ->
            if (d == Math.floor(d) && kotlin.math.abs(d) < 1e15) d.toLong().toString() else d.toString()
        }
        is Array<*> -> value.joinToString(",", "[", "]") { toJson(it) }
        is List<*> -> value.joinToString(",", "[", "]") { toJson(it) }
        is Map<*, *> -> value.entries.joinToString(",", "{", "}") { (k, v) -> toJson(k.toString()) + ":" + toJson(v) }
        else -> toJson(value.toString())
    }
}
