package com.harugon.trode.timeline

import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlin.math.cos
import kotlin.math.hypot

/**
 * 点が、岸から離れた海の上かを調べる
 *
 * 端末の中のデータだけで調べる（場所を外へ送らない）。海岸線は国の境界（約500m の誤差）を使い、日本では、もっと細かい市区町村の境界
 * （約70m の誤差）で確かめる。橋・海底トンネルと、国境のデータにない陸地は [SeaRoads] で除く。
 *
 * 湖は、どちらのデータでもほとんどが陸に入っているので、湖や川の船は分からない（手で直す）。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
class Shoreline internal constructor(
    countries: () -> CountryMap, municipalities: () -> MunicipalityMap, roads: () -> SeaRoads, private val airports: () -> Airports
) {
    private val countries by lazy { countries().borders }
    private val japan by lazy(municipalities)
    private val roads by lazy(roads)

    /**
     * 岸から離れた海の上か（日本では [JAPAN_MARGIN_M]、ほかの国では [MARGIN_M] より沖）
     *
     * ふだんの日（陸の上だけの日）には、日本の細かい境界を読まずに済むよう、国の境界で陸と分かる点は先に外す。
     */
    fun isOffshore(latitude: Double, longitude: Double): Boolean {
        if (countries.at(latitude, longitude) != null) return false
        val nearest = countries.near(latitude, longitude, MARGIN_M)?.name
        if (nearest != null && nearest != JAPAN) return false
        if (nearest == JAPAN || aroundJapan(latitude, longitude)) {
            if (japan.near(latitude, longitude, JAPAN_MARGIN_M) != null) return false
        } else if (airports().near(latitude, longitude, AIRPORT_M) != null) {
            // 海の上の空港は、国境のデータにない埋め立て地・小さな島のことがある
            return false
        }
        return !roads.isRoad(latitude, longitude) && !roads.isLand(latitude, longitude)
    }

    /** 陸の上か（港に着いた所を決めるのに使う） */
    fun isAshore(latitude: Double, longitude: Double): Boolean {
        val country = countries.at(latitude, longitude)?.name
        return if (aroundJapan(latitude, longitude) && (country == null || country == JAPAN)) japan.at(latitude, longitude) != null
        else country != null || roads.isLand(latitude, longitude)
    }

    /** 日本の細かい境界で確かめる範囲か */
    fun aroundJapan(latitude: Double, longitude: Double): Boolean = latitude in 20.0..46.0 && longitude in 122.0..154.0

    companion object {
        private const val JAPAN = "JP"

        /** 岸から離れているとみなす距離。境界の誤差（約500m）と、岸壁・埋め立て地を見込む */
        const val MARGIN_M = 1_500.0

        /** 日本での同じ距離（境界の誤差は約70m） */
        const val JAPAN_MARGIN_M = 500.0

        /** 空港の中心からこの距離までは、陸とみなす */
        private const val AIRPORT_M = 2_500.0

        /** 同梱したデータ（初めて使うときに読んで持ち続ける。メインスレッドでは使わない） */
        val bundled: Shoreline by lazy { Shoreline({ CountryMap.bundled }, MunicipalityMap::load, { SeaRoads.bundled }, { Airports.bundled }) }
    }
}

/**
 * 海の上を通る橋・海底トンネルと、国境のデータにない陸地（作り方は tools/searoads）
 */
class SeaRoads private constructor(roads: List<Road>, lands: List<DoubleArray>) {
    /** @property path 緯度と経度を交互に並べた線 */
    private class Road(val radiusM: Double, val path: DoubleArray)

    /** 1度の升ごとの、そこにかかる線と面 */
    private val roadCells = cells(roads) { it.path }
    private val landCells = cells(lands) { it }

    /** 橋・海底トンネルのそばか */
    fun isRoad(latitude: Double, longitude: Double): Boolean =
        roadCells[key(latitude, longitude)].orEmpty().any { distance(it.path, latitude, longitude) <= it.radiusM }

    /** 国境のデータにない陸地の中か */
    fun isLand(latitude: Double, longitude: Double): Boolean = landCells[key(latitude, longitude)].orEmpty().any { contains(it, latitude, longitude) }

    companion object {
        /** 線の半径（最大 8km）が隣の升にはみ出す分 */
        private const val PAD = 0.2

        val bundled: SeaRoads by lazy {
            checkNotNull(SeaRoads::class.java.getResourceAsStream("/sea_roads.bin")) { "海の上の道路のデータがない" }.use(::read)
        }

        /** 形式は tools/searoads/pack.py の説明を参照 */
        internal fun read(input: InputStream): SeaRoads {
            val lines = GZIPInputStream(input).bufferedReader().readLines()
            require(lines[0] == "1") { "知らない形式の海の上の道路のファイル" }
            val roads = ArrayList<Road>()
            val lands = ArrayList<DoubleArray>()
            for (line in lines.drop(1)) {
                val numbers = line.split(' ')
                fun path(from: Int) = DoubleArray(numbers.size - from) { numbers[from + it].toInt() / 1_000.0 }
                if (numbers[0] == "R") roads += Road(numbers[1].toInt() * 100.0, path(2)) else lands += path(1)
            }
            return SeaRoads(roads, lands)
        }

        private fun key(latitude: Double, longitude: Double): Int = key(kotlin.math.floor(latitude).toInt(), kotlin.math.floor(longitude).toInt())
        private fun key(row: Int, column: Int): Int = row * 1_000 + column

        private fun <T> cells(items: List<T>, path: (T) -> DoubleArray): Map<Int, List<T>> = buildMap<Int, MutableList<T>> {
            for (item in items) {
                val p = path(item)
                fun cellsOf(first: Int): IntRange {
                    val values = (first until p.size step 2).map { p[it] }
                    return kotlin.math.floor(values.min() - PAD).toInt()..kotlin.math.floor(values.max() + PAD).toInt()
                }
                for (row in cellsOf(0)) for (column in cellsOf(1)) getOrPut(key(row, column)) { mutableListOf() } += item
            }
        }

        private fun distance(path: DoubleArray, latitude: Double, longitude: Double): Double {
            val metersY = 111_195.0
            val metersX = metersY * cos(Math.toRadians(latitude))
            var best = Double.MAX_VALUE
            for (i in 2 until path.size step 2) {
                val ax = (path[i - 1] - longitude) * metersX
                val ay = (path[i - 2] - latitude) * metersY
                val dx = (path[i + 1] - path[i - 1]) * metersX
                val dy = (path[i] - path[i - 2]) * metersY
                val length = dx * dx + dy * dy
                val t = if (length == 0.0) 0.0 else (-(ax * dx + ay * dy) / length).coerceIn(0.0, 1.0)
                best = minOf(best, hypot(ax + dx * t, ay + dy * t))
            }
            return best
        }

        private fun contains(ring: DoubleArray, latitude: Double, longitude: Double): Boolean {
            var inside = false
            for (i in 2 until ring.size step 2) {
                val y1 = ring[i - 2]
                val y2 = ring[i]
                if ((y1 > latitude) != (y2 > latitude) && longitude < (ring[i + 1] - ring[i - 1]) * (latitude - y1) / (y2 - y1) + ring[i - 1]) inside = !inside
            }
            return inside
        }
    }
}
