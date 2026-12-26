package com.harugon.trode.ui

import com.harugon.trode.timeline.YearRecap
import java.text.NumberFormat
import java.util.Locale

/**
 * 年間のまとめに出す文言（数字の書き方・身近なものとの比べ方・共有する文）
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object YearRecapText {

    /** 東京〜新大阪（東海道新幹線の営業キロ） */
    private const val TOKYO_OSAKA_M = 552_600.0

    /** フルマラソン */
    private const val MARATHON_M = 42_195.0

    /** km の数字（100 km 以上は整数、それより短ければ小数1桁。3桁ごとに区切る） */
    fun km(meters: Double): String {
        val km = meters / 1000
        val format = NumberFormat.getNumberInstance(Locale.JAPAN).apply {
            maximumFractionDigits = if (km >= 100) 0 else 1
            minimumFractionDigits = 0
        }
        return format.format(km)
    }

    /** 時間（1時間以上は「◯時間」、それより短ければ「◯分」） */
    fun hours(ms: Long): String {
        val minutes = ms / 60_000
        return if (minutes >= 60) "${NumberFormat.getNumberInstance(Locale.JAPAN).format(minutes / 60)}時間" else "${minutes}分"
    }

    /** 回数・か所などの数（3桁ごとに区切る） */
    fun count(n: Int): String = NumberFormat.getNumberInstance(Locale.JAPAN).format(n)

    /** 1回の移動の長さ（「2時間15分」「45分」。1時間ちょうどなら「1時間」） */
    fun duration(ms: Long): String {
        val minutes = ms / 60_000
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h == 0L -> "${m}分"
            m == 0L -> "${h}時間"
            else -> "${h}時間${m}分"
        }
    }

    /**
     * 移動した距離を、身近なものと比べた言い方（短すぎて比べるものがなければ null）
     *
     * 地球の1割（約4,000 km）以上なら地球を何周か、東京〜新大阪以上ならその何回分か、フルマラソン以上ならその何回分か。
     */
    fun comparison(meters: Double): String? {
        val laps = meters / YearRecap.EARTH_CIRCUMFERENCE_M
        return when {
            laps >= 0.1 -> "地球 ${oneDecimal(laps)} 周分"
            meters >= TOKYO_OSAKA_M -> "東京〜新大阪 ${oneDecimal(meters / TOKYO_OSAKA_M)} 回分"
            meters >= MARATHON_M -> "フルマラソン ${oneDecimal(meters / MARATHON_M)} 回分"
            else -> null
        }
    }

    /**
     * 共有する文（距離・場所の数・記録した日数だけ。場所の名前・住所は入れない）
     */
    fun shareText(recap: YearRecap): String = buildString {
        append("${recap.year}年は ${km(recap.total.distanceMeters)} km 移動しました")
        comparison(recap.total.distanceMeters)?.let { append("（$it）") }
        append("。\n")
        append("訪れた場所 ${count(recap.visitedPlaces)} か所")
        if (recap.newPlaces.isNotEmpty()) append("、そのうち初めて訪れた場所 ${count(recap.newPlaces.size)} か所")
        append("。\n")
        if (recap.onFootMeters >= 1000) append("歩いた・走った距離 ${km(recap.onFootMeters)} km。\n")
        append("（${recap.recordedDays}日分の記録から）")
    }

    private fun oneDecimal(value: Double): String = String.format(Locale.JAPAN, "%.1f", value)
}
