package com.harugon.trode.timeline

import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import java.io.DataInputStream
import java.io.InputStream
import java.util.zip.InflaterInputStream
import kotlin.math.cos
import kotlin.math.hypot

/**
 * 市区町村（政令指定都市は市まで、東京23区は区ごと）
 *
 * @property code 全国地方公共団体コードの上5桁（例: 14204 鎌倉市）
 * @property labelX 名前を置く点の経度（いちばん広い面の、縁からいちばん遠い点。[MunicipalityMap.SCALE] 分の1度）
 * @property labelY 同じく緯度
 * @property labelRadius その点から縁までの距離（緯度の [MunicipalityMap.SCALE] 分の1度）
 */
class Municipality internal constructor(
    val code: Int,
    val name: String,
    val labelX: Int,
    val labelY: Int,
    val labelRadius: Int,
    internal val areas: List<MunicipalityArea>
) {
    /** 都道府県の番号（1 北海道 〜 47 沖縄県） */
    val prefecture: Int get() = code / 1000

    /** 数に入れるか（訪れることのできない北方領土の6村は、地図には描くが数えない。全国は1,741） */
    val counted: Boolean get() = code !in NORTHERN_TERRITORIES

    /** いちばん広い面（離れた島を含めずに、地図を寄せる範囲を決める） */
    internal val mainArea: MunicipalityArea get() = areas.first { it.contains(labelX.toDouble(), labelY.toDouble()) }

    private companion object {
        val NORTHERN_TERRITORIES = 1695..1700
    }
}

/** 1つの面（外側の輪と穴）。[rings] は輪ごとの線の番号（負なら ~番号 の線を逆向きにたどる） */
internal class MunicipalityArea(val rings: List<IntArray>, private val lines: MunicipalityLines) {
    val minX: Int
    val minY: Int
    val maxX: Int
    val maxY: Int

    init {
        var left = Int.MAX_VALUE
        var bottom = Int.MAX_VALUE
        var right = Int.MIN_VALUE
        var top = Int.MIN_VALUE
        forEachLine { line ->
            for (i in lines.start(line) until lines.end(line)) {
                left = minOf(left, lines.x[i]); right = maxOf(right, lines.x[i])
                bottom = minOf(bottom, lines.y[i]); top = maxOf(top, lines.y[i])
            }
        }
        minX = left; minY = bottom; maxX = right; maxY = top
    }

    inline fun forEachLine(action: (Int) -> Unit) {
        for (ring in rings) for (ref in ring) action(if (ref >= 0) ref else ref.inv())
    }

    /**
     * 点が面の中にあるか（右へ伸ばした線が縁を横切る回数の奇数・偶数で見る。向きは関係しないので、輪にはつながない）
     *
     * 線はいつも同じ向きに見るので、隣り合う市区町村の境目の点も、どちらか一方だけに入る。
     */
    fun contains(px: Double, py: Double): Boolean {
        if (px < minX || px > maxX || py < minY || py > maxY) return false
        var inside = false
        val x = lines.x
        val y = lines.y
        forEachLine { line ->
            for (i in lines.start(line) + 1 until lines.end(line)) {
                val y1 = y[i - 1]
                val y2 = y[i]
                if ((y1 > py) != (y2 > py) && px < (x[i] - x[i - 1]).toDouble() * (py - y1) / (y2 - y1) + x[i - 1]) inside = !inside
            }
        }
        return inside
    }

    /** 点から縁までの距離（メートル） */
    fun distanceToEdge(px: Double, py: Double): Double {
        val metersY = METERS_PER_DEGREE / MunicipalityMap.SCALE
        val metersX = metersY * cos(Math.toRadians(py / MunicipalityMap.SCALE))
        var best = Double.MAX_VALUE
        forEachLine { line ->
            for (i in lines.start(line) + 1 until lines.end(line)) {
                val ax = (lines.x[i - 1] - px) * metersX
                val ay = (lines.y[i - 1] - py) * metersY
                val dx = (lines.x[i] - px) * metersX - ax
                val dy = (lines.y[i] - py) * metersY - ay
                val length = dx * dx + dy * dy
                val t = if (length == 0.0) 0.0 else (-(ax * dx + ay * dy) / length).coerceIn(0.0, 1.0)
                best = minOf(best, hypot(ax + dx * t, ay + dy * t))
            }
        }
        return best
    }

    private companion object {
        const val METERS_PER_DEGREE = 111_195.0
    }
}

/** 市区町村の境目の線（隣り合う市区町村で共有する。点は [x]・[y] に続けて入れ、線ごとの始まりを [starts] に持つ） */
internal class MunicipalityLines(private val starts: IntArray, val x: IntArray, val y: IntArray) {
    val size: Int get() = starts.size - 1
    fun start(line: Int): Int = starts[line]
    fun end(line: Int): Int = starts[line + 1]
}

/**
 * 全国の市区町村の境界（国土数値情報「行政区域」を約70m の誤差で間引いて同梱したもの。作り方は tools/municipalities）
 *
 * 点がどの市区町村にあるかを端末の中だけで調べる（場所を外へ送らない）。間引いてあるので、境目のすぐ近くでは隣と取り違えることがある。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 *
 * 国の境界（[CountryMap]）も同じ形式で持ち、点の調べ方を共有する。
 *
 * @property prefectures 都道府県の名前（番号の順。[prefectureName] で引く）
 * @param cell 面を探すための区画の大きさ（広い国は区画を大きくして、区画の数を抑える）
 */
class MunicipalityMap internal constructor(
    val prefectures: List<String>,
    val municipalities: List<Municipality>,
    internal val lines: MunicipalityLines,
    private val cell: Int = CELL
) {
    private class Entry(val municipality: Municipality, val area: MunicipalityArea)

    private val byCode = municipalities.associateBy { it.code }
    private val byPrefecture = municipalities.groupBy { it.prefecture }

    /** 四角い区画（[cell]）ごとの、そこにかかる面 */
    private val grid: Map<Long, List<Entry>> = buildMap<Long, MutableList<Entry>> {
        for (municipality in municipalities) for (area in municipality.areas) {
            val entry = Entry(municipality, area)
            for (cx in area.minX.floorDiv(cell)..area.maxX.floorDiv(cell)) {
                for (cy in area.minY.floorDiv(cell)..area.maxY.floorDiv(cell)) getOrPut(cellKey(cx, cy)) { mutableListOf() } += entry
            }
        }
    }

    operator fun get(code: Int): Municipality? = byCode[code]

    fun prefectureName(prefecture: Int): String = prefectures[prefecture - 1]

    /** 都道府県の市区町村（null なら全国） */
    fun of(prefecture: Int?): List<Municipality> = if (prefecture == null) municipalities else byPrefecture[prefecture].orEmpty()

    /** 点のある市区町村（海の上・国外なら null） */
    fun at(latitude: Double, longitude: Double): Municipality? {
        val x = longitude * SCALE
        val y = latitude * SCALE
        return grid[cellKey(Math.floorDiv(x.toInt(), cell), Math.floorDiv(y.toInt(), cell))]?.firstOrNull { it.area.contains(x, y) }?.municipality
    }

    /** 点のある市区町村。海の上なら、[meters] 以内でいちばん近い市区町村（間引いた海岸線の外に出た港や桟橋） */
    fun near(latitude: Double, longitude: Double, meters: Double): Municipality? {
        at(latitude, longitude)?.let { return it }
        val x = longitude * SCALE
        val y = latitude * SCALE
        val cx = Math.floorDiv(x.toInt(), cell)
        val cy = Math.floorDiv(y.toInt(), cell)
        return (cx - 1..cx + 1).flatMap { i -> (cy - 1..cy + 1).flatMap { j -> grid[cellKey(i, j)].orEmpty() } }.distinct()
            .map { it.municipality to it.area.distanceToEdge(x, y) }
            .filter { it.second <= meters }.minByOrNull { it.second }?.first
    }

    companion object {
        /** 座標の細かさ（1度をこの数に分けた整数で持つ） */
        const val SCALE = 10_000

        /** 区画の大きさ（0.1度。約10km） */
        private const val CELL = 1_000

        const val PREFECTURE_COUNT = 47

        private fun cellKey(x: Int, y: Int): Long = (x.toLong() shl 32) or (y.toLong() and 0xFFFFFFFFL)

        /** 都道府県ごとの呼び方（東京都には区があり、ほかは市町村。全国は市区町村） */
        fun unit(prefecture: Int?): String = when (prefecture) {
            null -> txt(R.string.municipalities)
            13 -> txt(R.string.municipalities_2)
            else -> txt(R.string.municipalities_3)
        }

        /** 同梱した境界を読む（圧縮を解いて組み立てるので、メインスレッドでは呼ばない） */
        fun load(): MunicipalityMap =
            checkNotNull(MunicipalityMap::class.java.getResourceAsStream("/municipality_borders.bin")).use(::read)

        /** 形式は tools/municipalities/pack.py の説明を参照 */
        internal fun read(input: InputStream, cell: Int = CELL): MunicipalityMap {
            val data = DataInputStream(InflaterInputStream(input).buffered(1 shl 16))
            fun int(): Int {
                var value = 0
                var shift = 0
                while (true) {
                    val b = data.readUnsignedByte()
                    value = value or ((b and 0x7F) shl shift)
                    if (b < 0x80) return value
                    shift += 7
                }
            }
            fun signed(): Int = int().let { (it ushr 1) xor -(it and 1) }
            fun text(): String = ByteArray(int()).also(data::readFully).decodeToString()

            require(int() == 1) { "知らない形式の境界のファイル" }
            val prefectures = List(int()) { text() }
            val starts = IntArray(int() + 1)
            var xs = IntArray(1 shl 16)
            var ys = IntArray(1 shl 16)
            var count = 0
            var x = 0
            var y = 0
            for (line in 0 until starts.size - 1) {
                repeat(int()) {
                    if (count == xs.size) { xs = xs.copyOf(count * 2); ys = ys.copyOf(count * 2) }
                    x += signed(); y += signed()
                    xs[count] = x; ys[count] = y
                    count++
                }
                starts[line + 1] = count
            }
            val lines = MunicipalityLines(starts, xs.copyOf(count), ys.copyOf(count))
            val municipalities = List(int()) {
                val code = int()
                val name = text()
                val labelX = signed()
                val labelY = signed()
                val radius = int()
                Municipality(code, name, labelX, labelY, radius, List(int()) {
                    MunicipalityArea(List(int()) { IntArray(int()) { signed() } }, lines)
                })
            }
            return MunicipalityMap(prefectures, municipalities, lines, cell)
        }
    }
}
