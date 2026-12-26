package com.harugon.trode.ui

import java.util.Locale

/**
 * 画面に出す時間の長さ・距離の書式（タイムライン・区間の詳細・統計・場所の詳細で共通）
 *
 * 書き方をここでそろえる（60分ちょうどは「1時間0分」ではなく「1時間」）。
 * android.* に依存しないので、JVM のテストで確かめる（UiFormatsTest）。
 */
object UiFormats {

    /** 1分に満たない長さの言い方（区間の詳細・場所の詳細） */
    const val UNDER_A_MINUTE = "1分未満"

    /**
     * 時間の長さ（例: 1時間5分、2時間、10分）
     *
     * @param underMinute 1分に満たないときの言い方。タイムラインの札は空（札を出さない）、
     *   統計の合計は「0分」、区間の詳細は「1分未満」
     */
    fun duration(ms: Long, underMinute: String = UNDER_A_MINUTE): String {
        val minutes = ms / 60_000
        return when {
            minutes < 1 -> underMinute
            minutes < 60 -> "${minutes}分"
            minutes % 60 == 0L -> "${minutes / 60}時間"
            else -> "${minutes / 60}時間${minutes % 60}分"
        }
    }

    /**
     * 距離（1km 未満は m の整数、それより長ければ km の小数1桁。例: 850m、4.2km）
     *
     * 小数点は端末の言語に関係なく「.」にする（言語によっては「,」になり、単位を小さくする処理とずれるため）
     */
    fun distance(meters: Double): String =
        if (meters < 1000) "${meters.toInt()}m" else String.format(Locale.US, "%.1fkm", meters / 1000)

    /**
     * 全体に占める割合（例: 42%）。全体が0なら null
     *
     * 0%にはしない（ごく短い区間でも、あったことは伝える）
     */
    fun percent(part: Long, total: Long): String? {
        if (total <= 0 || part <= 0) return null
        val p = (part * 100.0 / total).let { kotlin.math.round(it).toInt() }
        return "${p.coerceAtLeast(1)}%"
    }
}
