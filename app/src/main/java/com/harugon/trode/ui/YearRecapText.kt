package com.harugon.trode.ui

import com.harugon.trode.timeline.RecordSource
import com.harugon.trode.R
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
import com.harugon.trode.i18n.txtCount
import com.harugon.trode.timeline.YearRecap
import java.text.NumberFormat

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
        val format = NumberFormat.getNumberInstance(textLocale()).apply {
            maximumFractionDigits = if (km >= 100) 0 else 1
            minimumFractionDigits = 0
        }
        return format.format(km)
    }

    /** 時間（1時間以上は「◯時間」、それより短ければ「◯分」） */
    fun hours(ms: Long): String {
        val minutes = ms / 60_000
        return if (minutes >= 60) txt(R.string.h, NumberFormat.getNumberInstance(textLocale()).format(minutes / 60)) else txt(R.string.min, minutes)
    }

    /** [hours] を、大きく出す数字と、小さく添える単位に分けたもの */
    fun hoursWithUnit(ms: Long): Pair<String, String> {
        val minutes = ms / 60_000
        return if (minutes >= 60) NumberFormat.getNumberInstance(textLocale()).format(minutes / 60) to txt(R.string.unit_hours)
        else "$minutes" to txt(R.string.unit_minutes)
    }

    /** 回数・か所などの数（3桁ごとに区切る） */
    fun count(n: Int): String = NumberFormat.getNumberInstance(textLocale()).format(n)

    /** 1回の移動の長さ（「2時間15分」「45分」。1時間ちょうどなら「1時間」） */
    fun duration(ms: Long): String {
        val minutes = ms / 60_000
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h == 0L -> txt(R.string.min, m)
            m == 0L -> txt(R.string.h, h)
            else -> txt(R.string.h_min, h, m)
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
            laps >= 0.1 -> txt(R.string.times_around_the_earth, oneDecimal(laps))
            meters >= TOKYO_OSAKA_M -> txt(R.string.trips_between_tokyo_and_shin_osaka, oneDecimal(meters / TOKYO_OSAKA_M))
            meters >= MARATHON_M -> txt(R.string.marathons, oneDecimal(meters / MARATHON_M))
            else -> null
        }
    }

    /**
     * 共有する文（距離・場所の数・記録した日数だけ。場所の名前・住所は入れない）
     */
    fun shareText(recap: YearRecap, sourceNote: String? = null): String = buildString {
        append(txt(R.string.in_you_traveled_km, recap.year, km(recap.total.distanceMeters)))
        comparison(recap.total.distanceMeters)?.let { append(txt(R.string.in_parentheses, it)) }
        append(txt(R.string.sentence_end_newline))
        append(txtCount(R.plurals.places_visited, recap.visitedPlaces, count(recap.visitedPlaces)))
        if (recap.newPlaces.isNotEmpty()) append(txt(R.string.of_them_for_the_first_time, count(recap.newPlaces.size)))
        append(txt(R.string.sentence_end_newline))
        if (recap.onFootMeters >= 1000) append(txt(R.string.km_on_foot, km(recap.onFootMeters)))
        append(txtCount(R.plurals.from_recorded_days, recap.recordedDays, recap.recordedDays))
        sourceNote?.let { append("\n").append(it) }
    }

    /**
     * どちらの記録のまとめかと、入れていない日数（取り込んだ記録がない年は null）
     *
     * 一部の日だけの数字を1年の全部だと思わせないよう、画面と共有する文の両方に書く。
     */
    fun sourceNote(source: RecordSource, otherDays: Int): String? = when {
        source == RecordSource.TRODE ->
            if (otherDays > 0) txtCount(R.plurals.imported_days_not_included, otherDays, count(otherDays)) else null
        otherDays > 0 -> txtCount(R.plurals.imported_records_without_trode_days, otherDays, count(otherDays))
        else -> txt(R.string.records_imported_from_google_timeline)
    }

    private fun oneDecimal(value: Double): String = String.format(textLocale(), "%.1f", value)
}
