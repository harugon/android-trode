package com.harugon.trode.timeline

import java.io.DataInputStream
import java.io.InputStream
import java.util.PriorityQueue
import java.util.zip.InflaterInputStream
import kotlin.math.cos
import kotlin.math.hypot

/**
 * 鉄道の路線
 *
 * @property id [RailNetwork.lines] の番号
 * @property operator 会社の名前（ふだんの呼び方。例: JR東日本）
 */
data class RailLine(val id: Int, val name: String, val operator: String, val shinkansen: Boolean) {
    /** 会社名を添えないところで出す名前（「本線」だけでは分からないので、会社名を付ける） */
    val title: String get() = if (name == "本線") operator + name else name
}

/**
 * 全国の鉄道の線路と駅（国土数値情報「鉄道」を約5m の誤差で間引いて同梱したもの。作り方は tools/railways）
 *
 * 線路は、駅と分岐で区切った「駅間」に分けてある。複数の路線が同じ線路を使うところは、1つの駅間に複数の路線が付く。
 * 上りと下り・急行線と緩行線のように、同じ区間に線路が何本もあるところは、1本だけを路線の長さに数える（[counted]）。
 * 乗った区間を端末の中だけで調べるために使う（移動の経路を外へ送らない）。
 *
 * 点・駅間・駅は番号で扱う。android.* に依存しないため、JVMユニットテストで検証できる。
 */
class RailNetwork internal constructor(
    val lines: List<RailLine>,
    private val stationNames: Array<String>,
    private val stationGroups: IntArray,
    private val nodeX: IntArray,
    private val nodeY: IntArray,
    private val nodeStation: IntArray,
    private val from: IntArray,
    private val to: IntArray,
    private val edgeLines: Array<IntArray>,
    private val lengths: IntArray,
    private val onRoad: BooleanArray,
    /** 駅間ごとの線の始まり（両端の点を含む。[xs]・[ys] の番号） */
    private val starts: IntArray,
    private val xs: IntArray,
    private val ys: IntArray,
    /** 路線の長さに数えない駅間（[uncountedKey]）と、そこに乗ったら乗ったとみなす、数える駅間 */
    private val uncounted: Map<Long, IntArray>
) {
    val edgeCount: Int get() = lengths.size

    /** 駅間の線に沿った、始点からの距離（メートル。間引く前の長さに合わせてある） */
    private val along = FloatArray(xs.size)

    /** 点につながる駅間（点の番号ごとに [incidentStart] から並べる） */
    private val incidentStart = IntArray(nodeX.size + 1)
    private val incident = IntArray(from.size * 2)

    /** 乗り換えられる駅のまとまりごとの点 */
    private val groupNodes: Map<Int, IntArray>

    /** 区画と、そこにかかる線の番号を並べたもの（区画が上位、線の始まりの点の番号が下位の32ビット） */
    private val grid: LongArray

    /** 路線ごとの、長さに数える駅間とその合計（メートル） */
    private val lineEdges: Array<IntArray>
    private val lineLengths = LongArray(lines.size)

    init {
        for (edge in from.indices) {
            for (i in starts[edge] + 1 until starts[edge + 1]) along[i] = along[i - 1] + meters(xs[i - 1], ys[i - 1], xs[i], ys[i]).toFloat()
            val drawn = along[starts[edge + 1] - 1]
            if (drawn > 0) for (i in starts[edge] until starts[edge + 1]) along[i] *= lengths[edge] / drawn
            incidentStart[from[edge] + 1]++
            incidentStart[to[edge] + 1]++
        }
        for (i in 1 until incidentStart.size) incidentStart[i] += incidentStart[i - 1]
        val next = incidentStart.copyOf()
        for (edge in from.indices) {
            incident[next[from[edge]]++] = edge
            incident[next[to[edge]]++] = edge
        }
        groupNodes = nodeStation.indices.filter { nodeStation[it] >= 0 }
            .groupBy { stationGroups[nodeStation[it]] }.filterValues { it.size > 1 }.mapValues { it.value.toIntArray() }

        var count = 0
        fun eachCell(action: (Long) -> Unit) {
            for (edge in from.indices) for (i in starts[edge] until starts[edge + 1] - 1) {
                for (cx in minOf(xs[i], xs[i + 1]).floorDiv(CELL)..maxOf(xs[i], xs[i + 1]).floorDiv(CELL)) {
                    for (cy in minOf(ys[i], ys[i + 1]).floorDiv(CELL)..maxOf(ys[i], ys[i + 1]).floorDiv(CELL)) action(cell(cx, cy) shl 32 or i.toLong())
                }
            }
        }
        eachCell { count++ }
        grid = LongArray(count)
        count = 0
        eachCell { grid[count++] = it }
        grid.sort()

        val byLine = Array(lines.size) { mutableListOf<Int>() }
        for (edge in from.indices) for (line in edgeLines[edge]) if (uncountedKey(line, edge) !in uncounted) {
            byLine[line] += edge
            lineLengths[line] += lengths[edge].toLong()
        }
        lineEdges = Array(lines.size) { byLine[it].toIntArray() }
    }

    /** すべての路線の長さの合計（メートル。同じ線路を使う路線は、それぞれ数える） */
    val totalMeters: Long = lineLengths.sum()

    /** 路線の長さに数える駅間 */
    fun edgesOf(line: Int): IntArray = lineEdges[line]
    fun lengthOf(line: Int): Long = lineLengths[line]

    /**
     * [line] で [edge] に乗ったとき、乗ったとみなす、長さに数える駅間
     *
     * 数える線路ならそれ自身、並んで走る別の線路なら同じ区間の数える線路、駅より先の行き止まりなら空。
     */
    fun counted(line: Int, edge: Int): IntArray = uncounted[uncountedKey(line, edge)] ?: intArrayOf(edge)

    fun lengthOfEdge(edge: Int): Int = lengths[edge]
    fun linesOf(edge: Int): IntArray = edgeLines[edge]

    /** 道路の上か下を走る（路面電車・モノレール・新交通・地下鉄）。車と経路が重なるので、経路だけでは電車と決められない */
    fun isOnRoad(edge: Int): Boolean = onRoad[edge]
    fun startOf(edge: Int): Int = from[edge]
    fun endOf(edge: Int): Int = to[edge]

    /** 点が駅ならその名前 */
    fun stationName(node: Int): String? = nodeStation[node].takeIf { it >= 0 }?.let { stationNames[it] }

    /** 点の数（駅と、線路の分かれ目） */
    val nodeCount: Int get() = nodeStation.size

    fun isStation(node: Int): Boolean = nodeStation[node] >= 0
    fun latitude(node: Int): Double = nodeY[node] / SCALE
    fun longitude(node: Int): Double = nodeX[node] / SCALE

    /** 駅間の線（経度・緯度を交互に並べる） */
    fun shape(edge: Int): DoubleArray {
        val first = starts[edge]
        return DoubleArray((starts[edge + 1] - first) * 2) { i -> (if (i % 2 == 0) xs[first + i / 2] else ys[first + i / 2]) / SCALE }
    }

    /**
     * 線路の上の位置
     *
     * @property position 駅間の始点からの距離（メートル）
     * @property distance もとの点から線路までの距離（メートル）
     */
    class Spot(val edge: Int, val position: Double, val distance: Double)

    /** 点から [radius] メートル以内の線路（駅間ごとにいちばん近い位置。近い順に [limit] まで） */
    fun near(latitude: Double, longitude: Double, radius: Double, limit: Int): List<Spot> {
        val x = longitude * SCALE
        val y = latitude * SCALE
        val yScale = METERS_PER_DEGREE / SCALE
        val xScale = yScale * cos(Math.toRadians(latitude))
        val rx = radius / xScale
        val ry = radius / yScale
        val best = HashMap<Int, Spot>()
        for (cx in Math.floorDiv((x - rx).toInt(), CELL)..Math.floorDiv((x + rx).toInt(), CELL)) {
            for (cy in Math.floorDiv((y - ry).toInt(), CELL)..Math.floorDiv((y + ry).toInt(), CELL)) {
                val key = cell(cx, cy)
                var at = grid.binarySearch(key shl 32).let { if (it >= 0) it else -it - 1 }
                while (at < grid.size && grid[at] ushr 32 == key) {
                    val i = grid[at++].toInt()
                    val ax = (xs[i] - x) * xScale
                    val ay = (ys[i] - y) * yScale
                    val dx = (xs[i + 1] - xs[i]) * xScale
                    val dy = (ys[i + 1] - ys[i]) * yScale
                    val size = dx * dx + dy * dy
                    val t = if (size == 0.0) 0.0 else ((-ax * dx - ay * dy) / size).coerceIn(0.0, 1.0)
                    val distance = hypot(ax + dx * t, ay + dy * t)
                    if (distance > radius) continue
                    val edge = edgeAt(i)
                    if (distance < (best[edge]?.distance ?: Double.MAX_VALUE)) {
                        best[edge] = Spot(edge, along[i] + (along[i + 1] - along[i]) * t, distance)
                    }
                }
            }
        }
        return best.values.sortedWith(compareBy({ it.distance }, { it.edge })).take(limit)
    }

    /** 点 [node] を、路線 [line] が通るか */
    fun touches(node: Int, line: Int): Boolean = edgesAt(node).any { line in linesOf(it) }

    /** 点から [radius] メートル以内の駅（点の番号と距離。近い順） */
    fun stationsNear(latitude: Double, longitude: Double, radius: Double): List<Pair<Int, Double>> =
        near(latitude, longitude, radius + PLATFORM_METERS, Int.MAX_VALUE).flatMap { listOf(from[it.edge], to[it.edge]) }.distinct()
            .filter(::isStation).map { it to GeoMath.distance(latitude, longitude, latitude(it), longitude(it)) }
            .filter { it.second <= radius }.sortedBy { it.second }

    /**
     * 線路をたどった道のり
     *
     * @property meters 距離（乗り換えの歩きを含む）
     * @property nodes 通る点（順番どおり。両端の駅間の途中から始まる道のりでは、初めの駅間を出た点から、終わりの駅間へ入った点まで）
     * @property edges 点から次の点へ通った駅間（乗り換えて歩いたところは -1）
     */
    class Route(val meters: Double, val nodes: List<Int>, val edges: List<Int>)

    /** [a] から [b] まで線路をたどった道のり（[limit] メートルを超えるか、たどれなければ null） */
    fun route(a: Spot, b: Spot, limit: Double): Route? {
        if (a.edge == b.edge) return Route(kotlin.math.abs(a.position - b.position), emptyList(), emptyList())
        val seeds = listOf(from[a.edge] to a.position, to[a.edge] to lengths[a.edge] - a.position)
        val goals = mapOf(from[b.edge] to b.position, to[b.edge] to lengths[b.edge] - b.position)
        return search(seeds, goals, limit)
    }

    /**
     * 駅 [a] から駅 [b] までの道のり
     *
     * @param line この路線だけを通る（null ならどの路線でもよく、乗り換えてもよい）
     */
    fun route(a: Int, b: Int, limit: Double, line: Int? = null): Route? = search(listOf(a to 0.0), mapOf(b to 0.0), limit, line)

    /** 駅間の端の点の、始点からの距離（[Spot.position] と同じ） */
    fun positionOf(edge: Int, node: Int): Double = if (from[edge] == node) 0.0 else lengths[edge].toDouble()

    /** 点につながる駅間 */
    fun edgesAt(node: Int): List<Int> = (incidentStart[node] until incidentStart[node + 1]).map { incident[it] }

    /** 2つの駅間がつながる点（つながっていなければ -1） */
    fun sharedNode(a: Int, b: Int): Int = when {
        from[a] == from[b] || from[a] == to[b] -> from[a]
        to[a] == from[b] || to[a] == to[b] -> to[a]
        else -> -1
    }

    private fun search(seeds: List<Pair<Int, Double>>, goals: Map<Int, Double>, limit: Double, line: Int? = null): Route? {
        val distance = HashMap<Int, Double>()
        // 点へ入ってきた駅間と、その手前の点（乗り換えは駅間を -1 にする）
        val cameBy = HashMap<Int, IntArray>()
        val queue = PriorityQueue<Pair<Double, Int>>(compareBy { it.first })
        for ((node, d) in seeds) if (d <= limit && d < (distance[node] ?: Double.MAX_VALUE)) { distance[node] = d; queue += d to node }
        var best = Double.MAX_VALUE
        var bestNode = -1
        fun relax(node: Int, d: Double, edge: Int, previous: Int) {
            if (d > limit || d >= (distance[node] ?: Double.MAX_VALUE)) return
            distance[node] = d
            cameBy[node] = intArrayOf(edge, previous)
            queue += d to node
        }
        while (queue.isNotEmpty()) {
            val (d, node) = queue.poll()!!
            if (d > distance.getValue(node)) continue
            if (d >= best) break
            goals[node]?.let { if (d + it < best) { best = d + it; bestNode = node } }
            for (i in incidentStart[node] until incidentStart[node + 1]) {
                val edge = incident[i]
                if (line != null && line !in edgeLines[edge]) continue
                relax(if (from[edge] == node) to[edge] else from[edge], d + lengths[edge], edge, node)
            }
            if (nodeStation[node] >= 0) groupNodes[stationGroups[nodeStation[node]]]?.forEach { other ->
                if (other != node) {
                    val walk = GeoMath.distance(latitude(node), longitude(node), latitude(other), longitude(other))
                    // 同じ路線の中（ホームが分かれている駅）は、乗り換えではなくそのまま続くとみなす
                    relax(other, d + walk + if (line == null) TRANSFER_METERS else 0.0, -1, node)
                }
            }
        }
        if (bestNode < 0 || best > limit) return null
        val nodes = mutableListOf(bestNode)
        val edges = mutableListOf<Int>()
        while (true) {
            val (edge, previous) = cameBy[nodes.last()] ?: break
            edges += edge
            nodes += previous
        }
        return Route(best, nodes.asReversed().toList(), edges.asReversed().toList())
    }

    /** 線の番号（始まりの点の番号）から駅間を求める */
    private fun edgeAt(point: Int): Int = starts.binarySearch(point).let { if (it >= 0) it else -it - 2 }

    companion object {
        /** 座標の細かさ（1度をこの数に分けた整数で持つ） */
        const val SCALE = 100_000.0

        /** 区画の大きさ（0.01度。約1km） */
        private const val CELL = 1_000
        private const val METERS_PER_DEGREE = 111_195.0

        /** 乗り換えの手間を、線路をたどった距離に直したもの */
        private const val TRANSFER_METERS = 500.0

        /** 駅の中心から、近くの線路を探すときに足す長さ（ホームの長さの半分より長く） */
        private const val PLATFORM_METERS = 50.0

        private fun uncountedKey(line: Int, edge: Int): Long = line.toLong() shl 32 or edge.toLong()

        /** 区画の番号（日本の範囲なら 0.01度の区画の数は 15 ビットに収まる） */
        private fun cell(x: Int, y: Int): Long = ((x and 0x7FFF).toLong() shl 15) or (y and 0x7FFF).toLong()

        private fun meters(x1: Int, y1: Int, x2: Int, y2: Int): Double {
            val scale = METERS_PER_DEGREE / SCALE
            return hypot((x2 - x1) * scale * cos(Math.toRadians((y1 + y2) / 2 / SCALE)), (y2 - y1) * scale)
        }

        /** 同梱したデータを読む（圧縮を解いて組み立てるので、メインスレッドでは呼ばない） */
        fun load(): RailNetwork = checkNotNull(RailNetwork::class.java.getResourceAsStream("/railways.bin")).use(::read)

        /** 形式は tools/railways/pack.py の説明を参照 */
        internal fun read(input: InputStream): RailNetwork {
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

            require(int() == 1) { "知らない形式の線路のファイル" }
            val lines = List(int()) { RailLine(it, text(), text(), int() == 1) }
            val nodes = int()
            val nodeX = IntArray(nodes)
            val nodeY = IntArray(nodes)
            val nodeStation = IntArray(nodes)
            var x = 0
            var y = 0
            for (i in 0 until nodes) {
                x += signed(); y += signed()
                nodeX[i] = x; nodeY[i] = y
                nodeStation[i] = int() - 1
            }
            val stations = int()
            val names = arrayOfNulls<String>(stations)
            val groups = IntArray(stations)
            for (i in 0 until stations) { names[i] = text(); groups[i] = int() }
            val edges = int()
            val from = IntArray(edges)
            val to = IntArray(edges)
            val lengths = IntArray(edges)
            val onRoad = BooleanArray(edges)
            val starts = IntArray(edges + 1)
            var xs = IntArray(1 shl 16)
            var ys = IntArray(1 shl 16)
            var count = 0
            fun add(px: Int, py: Int) {
                if (count == xs.size) { xs = xs.copyOf(count * 2); ys = ys.copyOf(count * 2) }
                xs[count] = px; ys[count] = py
                count++
            }
            val edgeLines = Array(edges) { e ->
                from[e] = int()
                to[e] = int()
                val own = IntArray(int()) { int() }
                lengths[e] = int()
                onRoad[e] = int() == 1
                x = nodeX[from[e]]; y = nodeY[from[e]]
                add(x, y)
                repeat(int()) { x += signed(); y += signed(); add(x, y) }
                add(nodeX[to[e]], nodeY[to[e]])
                starts[e + 1] = count
                own
            }
            val uncounted = HashMap<Long, IntArray>()
            repeat(int()) { uncounted[uncountedKey(int(), int())] = IntArray(int()) { int() } }
            return RailNetwork(
                lines, Array(stations) { names[it]!! }, groups, nodeX, nodeY, nodeStation,
                from, to, edgeLines, lengths, onRoad, starts, xs.copyOf(count), ys.copyOf(count), uncounted
            )
        }
    }
}
