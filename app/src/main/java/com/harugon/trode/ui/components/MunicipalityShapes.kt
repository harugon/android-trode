package com.harugon.trode.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import com.harugon.trode.timeline.Municipality
import com.harugon.trode.timeline.MunicipalityArea
import com.harugon.trode.timeline.MunicipalityMap
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.tan

/**
 * 画面の大きさに合わせて組み立てた市区町村の形（国の塗り分けでは、国を1つの市区町村として扱う）
 *
 * 縦横の比が場所によらず正しいメルカトル図法で描く。境目の線は画面で見える細かさまで間引き、隣どうしで同じ線を使うので隙間はできない。
 *
 * @property prefecture 都道府県（全国なら null）
 * @property borders 市区町村の境と海岸線
 * @property prefectureBorders 都道府県の境と海岸線
 * @property extent 離島まで含めた全体の範囲
 */
internal class MunicipalityShapes private constructor(
    private val map: MunicipalityMap,
    val prefecture: Int?,
    val shapes: List<Shape>,
    val borders: Path,
    val prefectureBorders: Path,
    val extent: Rect,
    private val projection: Projection
) {
    /** @property labelRadius 名前を置く点から縁までの距離（px） */
    class Shape(val municipality: Municipality, val path: Path, val label: Offset, val labelRadius: Float)

    val byLabelSize: List<Shape> = shapes.sortedByDescending { it.labelRadius }

    /** [key] が同じ市区町村を1つの形にまとめる（[key] の小さい順。null が先） */
    fun <T : Comparable<T>> merge(key: (Municipality) -> T?): List<Pair<T?, Path>> =
        shapes.groupBy { key(it.municipality) }.toSortedMap(nullsFirst(naturalOrder<T>())).map { (value, own) ->
            value to Path().apply {
                fillType = PathFillType.EvenOdd
                own.forEach { addPath(it.path) }
            }
        }

    /** その位置の市区町村（描いていない都道府県・海なら null） */
    fun at(position: Offset): Municipality? {
        val (longitude, latitude) = projection.toDegrees(position)
        return map.at(latitude, longitude)?.takeIf { prefecture == null || it.prefecture == prefecture }
    }

    /** 経度・緯度から画面の位置への変換（[left]・[top] は範囲の左上のメルカトルの座標、[scale] は px への倍率） */
    class Projection(private val left: Double, private val top: Double, private val scale: Double, private val origin: Offset) {
        fun x(value: Int): Float = ((mercatorX(value) - left) * scale).toFloat() + origin.x
        fun y(value: Int): Float = ((top - mercatorY(value)) * scale).toFloat() + origin.y

        /** 緯度の1目盛り（[MunicipalityMap.SCALE] 分の1度）が、緯度 [at] で何 px か */
        fun unit(at: Int): Float = (Math.toRadians(1.0 / MunicipalityMap.SCALE) / cos(Math.toRadians(at / SCALE)) * scale).toFloat()

        fun toDegrees(position: Offset): Pair<Double, Double> {
            val mx = left + (position.x - origin.x) / scale
            val my = top - (position.y - origin.y) / scale
            return Math.toDegrees(mx) to Math.toDegrees(2 * atan(exp(my)) - PI / 2)
        }
    }

    companion object {
        private const val SCALE = MunicipalityMap.SCALE.toDouble()

        /** 線を間引くときの許容誤差（px）。拡大しても角張って見えない細かさにする */
        private const val TOLERANCE_PX = 0.3f

        /** 世界の地図は大きく拡大するので、細かめに残す */
        private const val WORLD_TOLERANCE_PX = 0.05f

        /** 地図を寄せる範囲で、つながっているとみなす隙間（約60km。0.55度） */
        private const val CLUSTER_GAP = 5_500

        /** 全国の範囲（択捉島から沖縄本島まで。それより南と西の島は、動かすと見える） */
        private val NATION = intArrayOf(1_276_000, 260_000, 1_461_000, 456_000)

        /** 世界の範囲（極に近い所は、メルカトル図法では大きく伸びるので、動かすと見えるようにする） */
        private val WORLD = intArrayOf(-1_800_000, -560_000, 1_800_000, 780_000)

        private fun mercatorX(value: Int): Double = Math.toRadians(value / SCALE)
        private fun mercatorY(value: Int): Double = ln(tan(PI / 4 + Math.toRadians(value / SCALE) / 2))

        /** @param world [map] は国の境界（[prefecture] は null） */
        fun build(map: MunicipalityMap, prefecture: Int?, frame: Rect, world: Boolean = false): MunicipalityShapes {
            val targets = map.of(prefecture)
            val bounds = if (world) WORLD else if (prefecture == null) NATION else mainBounds(targets)
            val tolerance = if (world) WORLD_TOLERANCE_PX else TOLERANCE_PX
            val left = mercatorX(bounds[0])
            val right = mercatorX(bounds[2])
            val bottom = mercatorY(bounds[1])
            val top = mercatorY(bounds[3])
            val scale = minOf(frame.width / (right - left), frame.height / (top - bottom))
            val origin = Offset(
                frame.left + ((frame.width - (right - left) * scale) / 2).toFloat(),
                frame.top + ((frame.height - (top - bottom) * scale) / 2).toFloat()
            )
            val projection = Projection(left, top, scale, origin)
            val lines = arrayOfNulls<FloatArray>(map.lines.size)
            fun line(index: Int): FloatArray = lines[index] ?: project(map, index, projection, tolerance).also { lines[index] = it }

            val shapes = targets.map { municipality ->
                Shape(
                    municipality,
                    path(municipality.areas, ::line),
                    Offset(projection.x(municipality.labelX), projection.y(municipality.labelY)),
                    municipality.labelRadius * projection.unit(municipality.labelY)
                )
            }
            val all = targets.map { it.mainArea }
            val extent = Rect(
                projection.x(all.minOf { it.minX }), projection.y(all.maxOf { it.maxY }), projection.x(all.maxOf { it.maxX }), projection.y(all.minOf { it.minY })
            )
            // 線は隣の市区町村と共有しているので、1本ずつ1回だけ引く
            val used = BooleanArray(map.lines.size)
            targets.forEach { it.areas.forEach { area -> area.forEachLine { i -> used[i] = true } } }
            val outer = outerLines(map)
            return MunicipalityShapes(
                map, prefecture, shapes,
                borders = linesPath({ used[it] }, map.lines.size, ::line),
                prefectureBorders = linesPath({ used[it] && outer[it] }, map.lines.size, ::line),
                extent = extent,
                projection = projection
            )
        }

        /**
         * 都道府県を収める範囲（[西, 南, 東, 北]）
         *
         * 離島まで入れると本土が小さくなる（東京都の小笠原諸島は1000km 南にある）ので、面がいちばん広く続いているまとまりに寄せる。
         * 離島は、縮めると見える。
         */
        internal fun mainBounds(targets: List<Municipality>): IntArray {
            val rest = targets.toMutableList()
            var main = emptyList<Municipality>()
            var mainSize = -1L
            while (rest.isNotEmpty()) {
                val cluster = mutableListOf(rest.removeAt(rest.lastIndex))
                var i = 0
                while (i < cluster.size) {
                    val a = cluster[i++].mainArea
                    val near = rest.filter { val b = it.mainArea; gap(a.minX, a.maxX, b.minX, b.maxX) <= CLUSTER_GAP && gap(a.minY, a.maxY, b.minY, b.maxY) <= CLUSTER_GAP }
                    cluster += near
                    rest -= near.toSet()
                }
                val size = cluster.sumOf { val a = it.mainArea; (a.maxX - a.minX).toLong() * (a.maxY - a.minY) }
                if (size > mainSize) { main = cluster; mainSize = size }
            }
            val shown = main.map { it.mainArea }
            return intArrayOf(shown.minOf { it.minX }, shown.minOf { it.minY }, shown.maxOf { it.maxX }, shown.maxOf { it.maxY })
        }

        private fun gap(min1: Int, max1: Int, min2: Int, max2: Int): Int = maxOf(min1 - max2, min2 - max1, 0)

        private fun path(areas: List<MunicipalityArea>, line: (Int) -> FloatArray): Path = Path().apply {
            fillType = PathFillType.EvenOdd
            for (area in areas) for (ring in area.rings) {
                var started = false
                for (ref in ring) {
                    val points = line(if (ref >= 0) ref else ref.inv())
                    val count = points.size / 2
                    for (k in 0 until count) {
                        val i = if (ref >= 0) k else count - 1 - k
                        if (!started) { moveTo(points[i * 2], points[i * 2 + 1]); started = true }
                        // 線の始まりは、前の線の終わりと同じ点
                        else if (k > 0) lineTo(points[i * 2], points[i * 2 + 1])
                    }
                }
                close()
            }
        }

        /** 都道府県の境と海岸線（同じ都道府県の市区町村が両側にある線を除く） */
        private fun outerLines(map: MunicipalityMap): BooleanArray {
            val side = IntArray(map.lines.size)
            val outer = BooleanArray(map.lines.size)
            for (municipality in map.municipalities) for (area in municipality.areas) area.forEachLine { i ->
                outer[i] = side[i] != municipality.prefecture
                side[i] = municipality.prefecture
            }
            return outer
        }

        private fun linesPath(include: (Int) -> Boolean, size: Int, line: (Int) -> FloatArray): Path = Path().apply {
            for (i in 0 until size) {
                if (!include(i)) continue
                val points = line(i)
                moveTo(points[0], points[1])
                for (k in 1 until points.size / 2) lineTo(points[k * 2], points[k * 2 + 1])
            }
        }

        /** 線を画面の座標にし、見えない細かさの曲がりを間引く（両端は残すので、つながりは変わらない） */
        private fun project(map: MunicipalityMap, index: Int, projection: Projection, tolerance: Float): FloatArray {
            val start = map.lines.start(index)
            val count = map.lines.end(index) - start
            val x = FloatArray(count) { projection.x(map.lines.x[start + it]) }
            val y = FloatArray(count) { projection.y(map.lines.y[start + it]) }
            val keep = BooleanArray(count).also { it[0] = true; it[count - 1] = true }
            val stack = ArrayDeque<IntArray>().apply { add(intArrayOf(0, count - 1)) }
            while (stack.isNotEmpty()) {
                val (from, to) = stack.removeLast()
                val dx = x[to] - x[from]
                val dy = y[to] - y[from]
                val length = dx * dx + dy * dy
                var far = -1
                var farthest = tolerance
                for (i in from + 1 until to) {
                    // 輪になった線は両端が同じ点なので、その点からの距離で見る
                    val t = if (length == 0f) 0f else (((x[i] - x[from]) * dx + (y[i] - y[from]) * dy) / length).coerceIn(0f, 1f)
                    val distance = hypot(x[from] + dx * t - x[i], y[from] + dy * t - y[i])
                    if (distance > farthest) { farthest = distance; far = i }
                }
                if (far >= 0) {
                    keep[far] = true
                    stack.add(intArrayOf(from, far))
                    stack.add(intArrayOf(far, to))
                }
            }
            val kept = keep.count { it }
            val result = FloatArray(kept * 2)
            var k = 0
            for (i in 0 until count) if (keep[i]) { result[k++] = x[i]; result[k++] = y[i] }
            return result
        }
    }
}
