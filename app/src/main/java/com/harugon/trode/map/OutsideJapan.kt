package com.harugon.trode.map

import com.harugon.trode.timeline.CountryMap
import com.harugon.trode.timeline.GeoMath
import kotlin.math.floor

/**
 * 地図に描くものに、日本の外が含まれるか（国土地理院の地図は日本だけなので、含まれるときは世界の地図にする）
 *
 * 今いる場所や見ている範囲ではなく、その地図に描く経路・場所で決める。旅行から帰ったあとに見返しても、
 * 出国した日のように日本と外国が混ざっても、描くものの全部が地図のある所に載る。見ている間に地図が替わることもない。
 *
 * 国は、同梱した国境（[CountryMap]）で調べる（場所を外へ送らない）。海の上は、どの国にも数えない（国内の船や飛行機のため）。
 */
internal object OutsideJapan {

    /** 近い点はまとめて1度だけ調べる（度。約5km） */
    private const val CELL = 0.05

    private class Box(val south: Double, val north: Double, val west: Double, val east: Double) {
        fun contains(latitude: Double, longitude: Double) = latitude in south..north && longitude in west..east
    }

    /** 日本のほかに国のない範囲（ここだけなら国境を読まずに済み、日本にいる人の地図を待たせない） */
    private val japanOnly = listOf(
        // 本州・四国・北海道の南と、太平洋の島
        Box(24.0, 42.0, 131.5, 150.0),
        // 北海道
        Box(42.0, 45.6, 139.0, 146.0),
        // 九州・対馬
        Box(30.0, 34.6, 128.8, 131.5),
        // 南西諸島
        Box(24.0, 30.0, 122.9, 131.5)
    )

    internal fun isSurelyJapan(latitude: Double, longitude: Double): Boolean = japanOnly.any { it.contains(latitude, longitude) }

    /**
     * 国境を読むことがあるので、メインスレッドでは呼ばない
     *
     * @param points 緯度と経度
     */
    fun includedIn(points: Sequence<Pair<Double, Double>>, countries: () -> CountryMap = { CountryMap.bundled }): Boolean =
        points.filter { (latitude, longitude) -> latitude in -90.0..90.0 && longitude.isFinite() }
            .map { (latitude, longitude) -> latitude to GeoMath.normalizeLongitude(longitude) }
            .filterNot { (latitude, longitude) -> isSurelyJapan(latitude, longitude) }
            .distinctBy { (latitude, longitude) -> floor(latitude / CELL).toInt() to floor(longitude / CELL).toInt() }
            .any { (latitude, longitude) -> countries().at(latitude, longitude).let { it != null && it != CountryMap.JAPAN } }
}
