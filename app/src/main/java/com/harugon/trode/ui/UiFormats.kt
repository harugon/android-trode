package com.harugon.trode.ui

import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 画面に出す時間の長さ・距離の書式（タイムライン・区間の詳細・統計・場所の詳細で共通）
 *
 * 書き方をここでそろえる（60分ちょうどは「1時間0分」ではなく「1時間」）。
 * android.* に依存しないので、JVM のテストで確かめる（UiFormatsTest）。
 */
object UiFormats {

    /** 1分に満たない長さの言い方（区間の詳細・場所の詳細） */
    val UNDER_A_MINUTE: String get() = txt(R.string.under_1_min)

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
            minutes < 60 -> txt(R.string.min, minutes)
            minutes % 60 == 0L -> txt(R.string.h, minutes / 60)
            else -> txt(R.string.h_min, minutes / 60, minutes % 60)
        }
    }

    /** 速さの数字（km/h。10 未満は小数1桁、それより速ければ整数に四捨五入。例: 5.6、64） */
    fun speed(kmh: Double): String =
        // 四捨五入して 10.0 になる速さは、10 と書く
        if (kmh < 9.95) String.format(Locale.US, "%.1f", kmh) else kmh.roundToInt().toString()

    /**
     * 距離（1km 未満は m の整数、それより長ければ km の小数1桁。例: 850m、4.2km）
     *
     * 小数点は端末の言語に関係なく「.」にする（言語によっては「,」になり、単位を小さくする処理とずれるため）
     */
    fun distance(meters: Double): String =
        if (meters < 1000) meters(meters.toInt()) else kilometers(meters / 1000)

    fun meters(meters: Int): String = txt(R.string.distance_in_meters, meters)

    /** km の小数1桁（小数点は [distance] と同じくいつも「.」） */
    fun kilometers(km: Double): String = txt(R.string.distance_in_kilometers, String.format(Locale.US, "%.1f", km))

    /** km の整数（桁の区切りあり。例: 8,222km。飛行機の距離など、1km より細かくは分からないもの） */
    fun wholeKilometers(km: Double): String = txt(R.string.distance_in_kilometers, String.format(Locale.US, "%,d", Math.round(km)))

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
