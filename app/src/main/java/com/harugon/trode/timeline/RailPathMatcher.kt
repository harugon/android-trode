package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 線路に乗せた経路の1点
 *
 * @property time 時刻。測った点はその点の時刻、線路の曲がり目に足した点（[isRecorded] が false）は前後の点の時刻を
 *                線路に沿った距離の割合で分けた時刻
 * @property isRecorded 測った点を線路に乗せたものか（false なら線路の形をなぞるために足した点）
 */
data class RailPathPoint(val time: Long, val latitude: Double, val longitude: Double, val isRecorded: Boolean)

/**
 * 電車の移動の点を、線路の上に乗せる（マップマッチング）純粋なロジック
 *
 * 地図との照合（TripRoutes）で取った線路の形を使い、端末の中だけで計算する（外へは何も送らない）。
 * 方法は隠れマルコフモデル（Newson & Krumm, 2009）:
 * 1. 各点から [CANDIDATE_RADIUS_M] 以内の線路の上の位置を候補にする（線路ごとに一番近い位置。近い順に [MAX_CANDIDATES] まで）
 * 2. 点と候補の離れ方は、点の精度を幅にした正規分布でもっともらしさを決める
 * 3. 隣の点の候補へ移るとき、線路をたどった距離が2点の直線距離に近いほどもっともらしいとする
 *    （並んで走る別の線路へ、渡り線もないのに飛び移るような並びは選ばれない）
 * 4. 全体として一番もっともらしい候補の並びを選び（ビタビ法）、候補の間を線路に沿ってつなぐ
 *
 * 決めきれないところは、もとの点のまま残す:
 * - 近くに線路のない点や精度の粗い点は、候補を作らない。前後の点を線路でつなげれば、その線の上に置く
 * - 線路をたどってもつながらない・大回りになる点の間では、ひと続き（run）を切る
 * - 短いひと続き（[MIN_RUN_POINTS] 点未満）は線路に乗せない
 * - 位置が取れずに前後を直線で結んだ区間（[isPositionGap]）は、どこを通ったか分からないので線路の形をなぞらない
 *
 * 間違った線路に乗せるより、乗せない方がよい。乗せられたのが移動の点の [MIN_COVERAGE] 未満なら、結果を出さない。
 */
object RailPathMatcher {

    /** この精度より粗い点は候補を作らない（線路の上のどこにいたかを決める手がかりにしない） */
    const val MAX_ACCURACY_M = 50f

    /** 点から候補を探す範囲（メートル） */
    const val CANDIDATE_RADIUS_M = 50.0

    /** 1つの点の候補の最大数（近い順） */
    const val MAX_CANDIDATES = 6

    /** 点と線路の離れ方のもっともらしさの幅（メートル。点の精度をこの範囲に収めて使う） */
    const val SIGMA_MIN_M = 5.0
    const val SIGMA_MAX_M = 25.0

    /**
     * 線路をたどった距離と直線距離の差の、許す目安（メートル。差がこれだけあると、もっともらしさが 1/e になる）
     *
     * 点の間が長いほど、線路の曲がりで差が出るので、直線距離の [BETA_RATIO] 倍まで広げる。
     */
    const val BETA_MIN_M = 15.0
    const val BETA_RATIO = 0.15

    /** 線路をたどった距離がこれ（直線距離の [MAX_DETOUR_RATIO] 倍 + [MAX_DETOUR_EXTRA_M]）を超える候補の並びは選ばない */
    const val MAX_DETOUR_RATIO = 2.0
    const val MAX_DETOUR_EXTRA_M = 300.0

    /**
     * 乗った路線（照合で分かった経由の名前）の線路が候補にあるとき、ほかの線路の候補を下げる度合い（対数）
     *
     * JR と私鉄が並んで走るところ・複々線で、乗った路線を選びやすくする。
     */
    val OTHER_LINE_PENALTY = ln(4.0)

    /** 線路に乗せるひと続きの最小の点の数 */
    const val MIN_RUN_POINTS = 5

    /** 結果を出すのに要る、線路に乗せられた点の割合 */
    const val MIN_COVERAGE = 0.5

    /** 緯度1度の長さ（メートル） */
    private const val M_PER_DEG_LAT = 111_320.0

    /**
     * 移動の点 [points] を線路 [rails] の上に乗せる
     *
     * @param rails 点を乗せてよい線路（地上の線路）
     * @param preferredLines 乗った路線の名前（線路の名前か、運行系統の名前。TripRoute.names）
     * @param connectingRails 点は乗せず、線路どうしをつなぐためだけに使う線路（地下の線路。地上の電車の点が、
     *   真下や隣の地下鉄に乗らないように分ける）
     * @return 線路に乗せたひと続きごとの点（時刻順）。乗せられなければ null
     */
    fun match(
        points: List<LocationEntity>,
        rails: List<RouteWay>,
        preferredLines: Collection<String> = emptyList(),
        connectingRails: List<RouteWay> = emptyList()
    ): List<List<RailPathPoint>>? {
        if (points.size < MIN_RUN_POINTS || rails.isEmpty()) return null
        val graph = RailGraph(rails + connectingRails, preferredLines.toSet(), candidateWays = rails.size)
        val candidates = points.map { p ->
            if ((p.accuracy ?: Float.MAX_VALUE) > MAX_ACCURACY_M) emptyList() else graph.candidates(p)
        }
        val runs = viterbiRuns(points, candidates, graph)
            .filter { it.size >= MIN_RUN_POINTS }
        if (runs.isEmpty()) return null
        val paths = runs.map { buildPath(points, it, graph) }
        // 線路の候補が実際に見つかった点の割合で決める（ひと続きの両端の間にある点の数では、途中の離れた点まで数えてしまう）
        val measured = points.count { (it.accuracy ?: Float.MAX_VALUE) <= MAX_ACCURACY_M }
        val covered = runs.sumOf { it.size }
        if (measured == 0 || covered < measured * MIN_COVERAGE) return null
        return paths
    }

    /** ひと続きの中で選んだ、点 [index] の候補 */
    private data class Chosen(val index: Int, val candidate: Candidate)

    /**
     * 候補のある点をつないで、ひと続きごとに一番もっともらしい候補の並びを選ぶ
     *
     * 前の点のどの候補からも、今の点のどの候補へも移れないところで、ひと続きを切る。
     */
    private fun viterbiRuns(points: List<LocationEntity>, candidates: List<List<Candidate>>, graph: RailGraph): List<List<Chosen>> {
        val runs = mutableListOf<List<Chosen>>()
        // 今のひと続きの、点ごとの候補・その候補までの一番よい対数のもっともらしさ・その一つ前の候補の番号
        val runIndices = mutableListOf<Int>()
        val runScores = mutableListOf<DoubleArray>()
        val runBack = mutableListOf<IntArray>()

        fun finish() {
            if (runIndices.isEmpty()) return
            val last = runScores.last()
            var best = last.indices.maxByOrNull { last[it] } ?: 0
            val chosen = ArrayList<Chosen>(runIndices.size)
            for (k in runIndices.indices.reversed()) {
                val index = runIndices[k]
                chosen += Chosen(index, candidates[index][best])
                best = runBack[k][best]
            }
            runs += chosen.reversed()
            runIndices.clear()
            runScores.clear()
            runBack.clear()
        }

        for (i in points.indices) {
            val current = candidates[i]
            if (current.isEmpty()) {
                // 精度のよい点が線路から離れていたら、線路の上にいなかった。ここで切り、その点を線路へ動かさない
                // （精度の粗い点は、線路の上の時刻の割合の位置に置く）
                if ((points[i].accuracy ?: Float.MAX_VALUE) <= MAX_ACCURACY_M) finish()
                continue
            }
            val emissions = DoubleArray(current.size) { current[it].logEmission }
            if (runIndices.isEmpty()) {
                runIndices += i
                runScores += emissions
                runBack += IntArray(current.size) { -1 }
                continue
            }
            val prevIndex = runIndices.last()
            val prev = candidates[prevIndex]
            val prevScores = runScores.last()
            val straight = GeoMath.distance(
                points[prevIndex].latitude, points[prevIndex].longitude, points[i].latitude, points[i].longitude
            )
            val maxRoute = straight * MAX_DETOUR_RATIO + MAX_DETOUR_EXTRA_M
            val beta = max(BETA_MIN_M, straight * BETA_RATIO)
            val scores = DoubleArray(current.size) { Double.NEGATIVE_INFINITY }
            val back = IntArray(current.size) { -1 }
            for (a in prev.indices) {
                val distances = graph.routeDistances(prev[a], current, maxRoute)
                for (b in current.indices) {
                    val route = distances[b]
                    if (route.isInfinite()) continue
                    val score = prevScores[a] - abs(route - straight) / beta + emissions[b]
                    if (score > scores[b]) {
                        scores[b] = score
                        back[b] = a
                    }
                }
            }
            if (scores.all { it.isInfinite() }) {
                // 線路をたどってつながらない。ここで切って、この点から新しいひと続きを始める
                finish()
                runIndices += i
                runScores += emissions
                runBack += IntArray(current.size) { -1 }
            } else {
                runIndices += i
                runScores += scores
                runBack += back
            }
        }
        finish()
        return runs
    }

    /**
     * 選んだ候補の並びを、線路に沿った点の並びにする
     *
     * 候補のなかった点（精度の粗い点・線路から離れた点）は、前後の候補をつないだ線路の上に、時刻の割合の位置で置く。
     * 前後の候補の間で位置が取れなかった（[isPositionGap]）ときは、線路の形をなぞらず、候補のなかった点もそのまま残す。
     */
    private fun buildPath(points: List<LocationEntity>, run: List<Chosen>, graph: RailGraph): List<RailPathPoint> {
        val out = ArrayList<RailPathPoint>(run.size * 2)
        val first = run.first()
        out += RailPathPoint(points[first.index].fixTime, first.candidate.latitude, first.candidate.longitude, isRecorded = true)
        for ((a, b) in run.zipWithNext()) {
            val pa = points[a.index]
            val pb = points[b.index]
            val skipped = (a.index + 1 until b.index).map { points[it] }
            val hasGap = (a.index until b.index).any { isPositionGap(points[it], points[it + 1]) }
            val line = if (hasGap) null else graph.route(a.candidate, b.candidate)
            if (line == null) {
                skipped.forEach { out += RailPathPoint(it.fixTime, it.latitude, it.longitude, isRecorded = true) }
            } else {
                placeAlong(line, pa.fixTime, pb.fixTime, skipped, out)
            }
            out += RailPathPoint(pb.fixTime, b.candidate.latitude, b.candidate.longitude, isRecorded = true)
        }
        return out
    }

    /**
     * 線路の線 [line]（両端は前後の候補）の途中の曲がり目と、候補のなかった点 [skipped] を、線に沿って置く
     *
     * 線に沿った位置と時刻は比例させる（曲がり目の時刻は距離の割合で決め、候補のなかった点は時刻の割合の距離に置く）。
     */
    private fun placeAlong(
        line: List<Pair<Double, Double>>,
        startTime: Long,
        endTime: Long,
        skipped: List<LocationEntity>,
        out: MutableList<RailPathPoint>
    ) {
        val cumulative = DoubleArray(line.size)
        for (k in 1 until line.size) {
            cumulative[k] = cumulative[k - 1] +
                    GeoMath.distance(line[k - 1].first, line[k - 1].second, line[k].first, line[k].second)
        }
        val total = cumulative.last()
        val duration = (endTime - startTime).toDouble()
        fun timeAt(s: Double): Long = if (total <= 0.0) startTime else startTime + (duration * s / total).toLong()
        fun positionAt(s: Double): Pair<Double, Double> {
            if (total <= 0.0) return line.first()
            var k = 1
            while (k < line.lastIndex && cumulative[k] < s) k++
            val span = cumulative[k] - cumulative[k - 1]
            val f = if (span <= 0.0) 0.0 else ((s - cumulative[k - 1]) / span).coerceIn(0.0, 1.0)
            val (lat0, lon0) = line[k - 1]
            val (lat1, lon1) = line[k]
            return lat0 + (lat1 - lat0) * f to GeoMath.interpolateLongitude(lon0, lon1, f)
        }
        // 途中の曲がり目（両端は前後の候補なので除く）と、候補のなかった点を、線に沿った距離の順に並べる
        val vertices = (1 until line.lastIndex).map { k -> cumulative[k] to null as LocationEntity? }
        val placed = skipped.map { p ->
            val f = if (duration <= 0.0) 0.0 else ((p.fixTime - startTime) / duration).coerceIn(0.0, 1.0)
            total * f to p
        }
        for ((s, recorded) in (vertices + placed).sortedBy { it.first }) {
            val (lat, lon) = positionAt(s)
            out += if (recorded != null) {
                RailPathPoint(recorded.fixTime, lat, lon, isRecorded = true)
            } else {
                RailPathPoint(timeAt(s), lat, lon, isRecorded = false)
            }
        }
    }

    /**
     * 線路の上の位置の候補
     *
     * @property edge 線路の区間（[RailGraph] の区間の番号）
     * @property fraction 区間の始点からの割合（0〜1）
     * @property logEmission 点からこの位置にいたことの対数のもっともらしさ
     */
    internal class Candidate(
        val edge: Int,
        val fraction: Double,
        val latitude: Double,
        val longitude: Double,
        val distance: Double,
        val logEmission: Double
    )

    /**
     * 線路のつながり（線路の点を頂点、隣り合う点の間を区間にしたグラフ）
     *
     * 線路どうしは OSM で同じ点を共有してつながっている。Overpass は同じ点を同じ座標で返すので、
     * 座標が一致する点を同じ頂点にする。線路は向きを問わずに通れるものとする。
     */
    /**
     * @param candidateWays [rails] のうち、先頭からこの数の線路だけを点の候補にする（残りは線路をつなぐためだけに使う）
     */
    internal class RailGraph(rails: List<RouteWay>, preferredLines: Set<String>, private val candidateWays: Int = rails.size) {
        private val nodeIds = HashMap<Long, Int>()
        private val nodeLat = ArrayList<Double>()
        private val nodeLon = ArrayList<Double>()
        private val adjacency = ArrayList<MutableList<Int>>()

        private val edgeFrom = ArrayList<Int>()
        private val edgeTo = ArrayList<Int>()
        private val edgeLength = ArrayList<Double>()
        private val edgeWay = ArrayList<Int>()
        private val edgePreferred = ArrayList<Boolean>()

        // 区間の範囲（度）。点から遠い区間を先に除く
        private val edgeMinLat = ArrayList<Double>()
        private val edgeMaxLat = ArrayList<Double>()
        private val edgeMinLon = ArrayList<Double>()
        private val edgeMaxLon = ArrayList<Double>()

        init {
            rails.forEachIndexed { wayIndex, way ->
                val preferred = preferredLines.isNotEmpty() && isOnLines(way, preferredLines)
                val ids = way.geometry.map { node(it.first, it.second) }
                for (k in 1 until ids.size) {
                    val from = ids[k - 1]
                    val to = ids[k]
                    if (from == to) continue
                    val edge = edgeFrom.size
                    edgeFrom += from
                    edgeTo += to
                    edgeLength += GeoMath.distance(nodeLat[from], nodeLon[from], nodeLat[to], nodeLon[to])
                    edgeWay += wayIndex
                    edgePreferred += preferred
                    edgeMinLat += min(nodeLat[from], nodeLat[to])
                    edgeMaxLat += max(nodeLat[from], nodeLat[to])
                    edgeMinLon += min(nodeLon[from], nodeLon[to])
                    edgeMaxLon += max(nodeLon[from], nodeLon[to])
                    adjacency[from] += edge
                    adjacency[to] += edge
                }
            }
        }

        private fun node(lat: Double, lon: Double): Int {
            val key = (Math.round(lat * 1e7) shl 32) xor (Math.round(lon * 1e7) and 0xFFFFFFFFL)
            return nodeIds.getOrPut(key) {
                nodeLat += lat
                nodeLon += lon
                adjacency.add(mutableListOf())
                nodeLat.lastIndex
            }
        }

        /** 点 [p] の候補（線路ごとに一番近い位置を、近い順に [MAX_CANDIDATES] まで） */
        fun candidates(p: LocationEntity): List<Candidate> {
            val lat0 = p.latitude
            val lon0 = p.longitude
            val mPerDegLon = M_PER_DEG_LAT * cos(Math.toRadians(lat0))
            val marginLat = CANDIDATE_RADIUS_M / M_PER_DEG_LAT
            val marginLon = CANDIDATE_RADIUS_M / mPerDegLon
            val ranges = GeoMath.longitudeRanges(lon0 - marginLon, lon0 + marginLon)
            val sigma = (p.accuracy?.toDouble() ?: SIGMA_MAX_M).coerceIn(SIGMA_MIN_M, SIGMA_MAX_M)
            val bestByWay = HashMap<Int, Candidate>()
            for (e in edgeFrom.indices) {
                if (edgeMaxLat[e] < lat0 - marginLat || edgeMinLat[e] > lat0 + marginLat ||
                    (edgeMaxLon[e] - edgeMinLon[e] <= 180.0 && ranges.none {
                        edgeMaxLon[e] >= it.start && edgeMinLon[e] <= it.endInclusive
                    })
                ) continue
                val aLat = nodeLat[edgeFrom[e]]
                val aLon = nodeLon[edgeFrom[e]]
                val bLat = nodeLat[edgeTo[e]]
                val bLon = nodeLon[edgeTo[e]]
                val ax = GeoMath.longitudeDelta(lon0, aLon) * mPerDegLon
                val ay = (aLat - lat0) * M_PER_DEG_LAT
                val dx = GeoMath.longitudeDelta(aLon, bLon) * mPerDegLon
                val dy = (bLat - aLat) * M_PER_DEG_LAT
                val lengthSq = dx * dx + dy * dy
                val t = if (lengthSq == 0.0) 0.0 else ((-ax * dx - ay * dy) / lengthSq).coerceIn(0.0, 1.0)
                val px = ax + t * dx
                val py = ay + t * dy
                val d = sqrt(px * px + py * py)
                if (d > CANDIDATE_RADIUS_M) continue
                val way = edgeWay[e]
                if (way >= candidateWays) continue
                val known = bestByWay[way]
                if (known == null || d < known.distance) {
                    val z = d / sigma
                    bestByWay[way] = Candidate(
                        edge = e,
                        fraction = t,
                        latitude = aLat + (bLat - aLat) * t,
                        longitude = GeoMath.interpolateLongitude(aLon, bLon, t),
                        distance = d,
                        logEmission = -0.5 * z * z
                    )
                }
            }
            val nearest = bestByWay.values.sortedBy { it.distance }.take(MAX_CANDIDATES)
            // 乗った路線の線路が候補にあれば、ほかの線路の候補を下げる
            if (nearest.none { edgePreferred[it.edge] }) return nearest
            return nearest.map { c ->
                if (edgePreferred[c.edge]) c
                else Candidate(c.edge, c.fraction, c.latitude, c.longitude, c.distance, c.logEmission - OTHER_LINE_PENALTY)
            }
        }

        /** 候補 [from] から各候補 [targets] まで、線路をたどった距離（[maxDistance] を超えれば無限大） */
        fun routeDistances(from: Candidate, targets: List<Candidate>, maxDistance: Double): DoubleArray {
            val search = search(from, maxDistance)
            return DoubleArray(targets.size) { i ->
                val d = arrival(from, targets[i], search)?.first ?: Double.POSITIVE_INFINITY
                if (d > maxDistance) Double.POSITIVE_INFINITY else d
            }
        }

        /** 候補 [from] から [to] まで、線路をたどった線（両端は候補の位置。たどれなければ null） */
        fun route(from: Candidate, to: Candidate): List<Pair<Double, Double>>? {
            val start = from.latitude to from.longitude
            val end = to.latitude to to.longitude
            if (from.edge == to.edge) return listOf(start, end)
            // 選んだ並びは、つながると分かっている。大回りの上限は、探す範囲を絞るためだけに使う
            val straight = GeoMath.distance(from.latitude, from.longitude, to.latitude, to.longitude)
            val search = search(from, straight * MAX_DETOUR_RATIO + MAX_DETOUR_EXTRA_M)
            val (_, entry) = arrival(from, to, search) ?: return null
            val nodes = ArrayList<Int>()
            var node: Int? = entry
            while (node != null) {
                nodes += node
                node = search.previous[node]
            }
            return listOf(start) + nodes.reversed().map { nodeLat[it] to nodeLon[it] } + listOf(end)
        }

        /** 頂点ごとの、候補からたどった距離と、一つ前の頂点（候補の区間の両端は一つ前がない） */
        private class Search(val distance: HashMap<Int, Double>, val previous: HashMap<Int, Int?>)

        private fun search(from: Candidate, maxDistance: Double): Search {
            val distance = HashMap<Int, Double>()
            val previous = HashMap<Int, Int?>()
            val queue = PriorityQueue<Pair<Double, Int>>(compareBy { it.first })
            val length = edgeLength[from.edge]
            fun seed(node: Int, d: Double) {
                if (d < (distance[node] ?: Double.POSITIVE_INFINITY)) {
                    distance[node] = d
                    previous[node] = null
                    queue += d to node
                }
            }
            seed(edgeFrom[from.edge], from.fraction * length)
            seed(edgeTo[from.edge], (1 - from.fraction) * length)
            while (queue.isNotEmpty()) {
                val (d, node) = queue.poll()
                if (d > (distance[node] ?: Double.POSITIVE_INFINITY)) continue
                if (d > maxDistance) break
                for (edge in adjacency[node]) {
                    val next = if (edgeFrom[edge] == node) edgeTo[edge] else edgeFrom[edge]
                    val nd = d + edgeLength[edge]
                    if (nd < (distance[next] ?: Double.POSITIVE_INFINITY)) {
                        distance[next] = nd
                        previous[next] = node
                        queue += nd to next
                    }
                }
            }
            return Search(distance, previous)
        }

        /** 候補 [to] までの距離と、[to] の区間に入る頂点（同じ区間なら区間の上を直接たどり、頂点は null） */
        private fun arrival(from: Candidate, to: Candidate, search: Search): Pair<Double, Int?>? {
            if (from.edge == to.edge) return abs(from.fraction - to.fraction) * edgeLength[from.edge] to null
            val length = edgeLength[to.edge]
            val viaFrom = search.distance[edgeFrom[to.edge]]?.let { it + to.fraction * length }
            val viaTo = search.distance[edgeTo[to.edge]]?.let { it + (1 - to.fraction) * length }
            return when {
                viaFrom == null && viaTo == null -> null
                viaTo == null || (viaFrom != null && viaFrom <= viaTo) -> viaFrom!! to edgeFrom[to.edge]
                else -> viaTo to edgeTo[to.edge]
            }
        }

        /** 線路 [way] が、路線 [lines] のどれかか（線路の名前か、そこを走る運行系統の名前で見る） */
        private fun isOnLines(way: RouteWay, lines: Set<String>): Boolean =
            way.name in lines || way.relations.any { TripRoutes.serviceName(it) in lines }
    }
}
