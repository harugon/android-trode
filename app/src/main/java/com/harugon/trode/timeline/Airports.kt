package com.harugon.trode.timeline

import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.math.cos

/**
 * 空港
 *
 * @property country ISO 3166-1 の2文字の符号
 * @property zone タイムゾーンの名前（例: Asia/Tokyo）
 */
data class Airport(val iata: String, val country: String, val latitude: Double, val longitude: Double, val zone: String)

/**
 * 世界の空港の位置とタイムゾーン（IATA の符号のある空港だけ。作り方は tools/airports）
 *
 * 端末の中だけで調べる（場所を外へ送らない）。android.* に依存しないため、JVMユニットテストで検証できる。
 */
class Airports internal constructor(val all: List<Airport>) {
    private val byCountry = all.groupBy { it.country }

    /** 緯度1度ごとの空港（近くの空港を探すとき、離れた緯度を見ない） */
    private val byLatitude = all.groupBy { Math.floorDiv((it.latitude * 1_000).toInt(), 1_000) }

    /** [meters] 以内でいちばん近い空港（なければ null） */
    fun near(latitude: Double, longitude: Double, meters: Double): Airport? {
        val row = kotlin.math.floor(latitude).toInt()
        val rows = (meters / METERS_PER_DEGREE).toInt() + 1
        return nearest((row - rows..row + rows).flatMap { byLatitude[it].orEmpty() }, latitude, longitude)
            ?.takeIf { GeoMath.distance(latitude, longitude, it.latitude, it.longitude) <= meters }
    }

    /** 国を問わず、[meters] 以内にあるすべての空港 */
    fun within(latitude: Double, longitude: Double, meters: Double): List<Airport> =
        all.filter { abs(it.latitude - latitude) <= meters / 110_000 && GeoMath.distance(latitude, longitude, it.latitude, it.longitude) <= meters }

    /** [country] の中で、いちばん近い空港（その国の空港がなければ null） */
    fun nearestIn(country: String, latitude: Double, longitude: Double): Airport? = nearest(byCountry[country].orEmpty(), latitude, longitude)

    private fun nearest(airports: List<Airport>, latitude: Double, longitude: Double): Airport? {
        val scale = cos(Math.toRadians(latitude))
        // 近さの順だけが要るので、三角関数を使わない近似で比べる
        return airports.minByOrNull {
            val x = abs(GeoMath.longitudeDelta(longitude, it.longitude)) * scale
            val y = it.latitude - latitude
            x * x + y * y
        }
    }

    companion object {
        private const val METERS_PER_DEGREE = 111_195.0

        /** 同梱した一覧（初めて使うときに読んで持ち続ける。読むのは数十ミリ秒かかるので、メインスレッドでは使わない） */
        val bundled: Airports by lazy {
            checkNotNull(Airports::class.java.getResourceAsStream("/airports.bin")) { "空港の一覧がない" }.use(::read)
        }

        /** 形式は tools/airports/pack.py の説明を参照 */
        internal fun read(input: InputStream): Airports {
            val lines = GZIPInputStream(input).bufferedReader().readLines()
            require(lines[0] == "1") { "知らない形式の空港のファイル" }
            val zones = lines[1].split(' ')
            return Airports(lines.drop(2).map { line ->
                val (country, latitude, longitude, zone, iata) = line.split(' ')
                Airport(iata, country, latitude.toInt() / 1_000.0, longitude.toInt() / 1_000.0, zones[zone.toInt()])
            })
        }
    }
}
