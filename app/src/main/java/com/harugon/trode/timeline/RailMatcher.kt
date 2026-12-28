package com.harugon.trode.timeline

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max

/**
 * 1つの路線に乗った区間
 *
 * @property line [RailNetwork.lines] の番号
 * @property edges 乗った駅間（順番どおり）
 * @property from 乗った駅（分からなければ null）
 * @property to 降りた駅
 */
data class RailLeg(val line: Int, val edges: List<Int>, val from: String?, val to: String?)

/**
 * 乗ったかもしれない道のり（確認を待つときの選択肢）
 *
 * @property score もっともらしさ（対数。いちばんもっともらしい道のりを 0 とし、低いほどありそうにない）
 */
data class RailOption(val legs: List<RailLeg>, val score: Double = 0.0)

/**
 * 移動の経路を線路と照らし合わせた結果
 *
 * @property legs 乗ったとみなせる区間（路線ごと）
 * @property options 乗ったかもしれないが、決めきれない道のり（ユーザーに確かめる。いちばんありそうな順）
 * @property rivals 並んで走る、ほかの路線の道のり（[legs] や [options] よりありそうにないもの。ありそうな順）。
 *                  自動で選んだ路線が違ったときの選び直しと、ユーザーが前に答えた路線を選ぶのに使う
 * @property elsewhere 通った道からは離れているが、両端の駅を1本で結ぶほかの路線の道のり（近い順）。選び直しにだけ使う
 * @property isRail 鉄道に乗ったことは確かで、迷っているのは路線だけか
 */
class RailMatch(
    val legs: List<RailLeg>,
    val options: List<RailOption> = emptyList(),
    val rivals: List<RailOption> = emptyList(),
    val elsewhere: List<RailOption> = emptyList(),
    val isRail: Boolean = legs.isNotEmpty()
) {
    companion object {
        val NONE = RailMatch(emptyList())
    }
}

/**
 * 車・電車の移動の経路を、線路に乗せて、どの路線のどの駅間に乗ったかを調べる純粋なロジック
 *
 * 地図との照合（TripRoutes / RailPathMatcher）は OpenStreetMap へ問い合わせて線路の形を取るが、こちらは同梱した線路だけを使い、
 * 何も送らない。方法は同じ隠れマルコフモデル（近い線路ほど・線路をたどった距離が直線に近いほど、もっともらしい）で、
 * 結果は点の位置ではなく駅間で出す。
 *
 * 並んで走る路線（JR と私鉄など）は、点ごとの近さでは見分けられない。線路のデータと測位のずれは何 km も同じ向きに続くので、
 * 隣の線路のほうがいつも少し近い、ということが起きる。そこで、いちばんもっともらしい道のりの路線を外してもう一度求め
 * （[hypotheses]）、道のりどうしを移動全体で比べる（[score]）: 線路からのずれ・乗った駅と降りた駅・途中で止まった駅・乗り換えの数。
 * 差が小さければ（[SURE_MARGIN]）、選ばずに両方を [RailMatch.options] に入れる。
 *
 * 間違って塗るより、塗らないほうがよい。電車だと分かっている移動（[Known.TRAIN]）のほかは、経路のほとんどが線路の上にあり、
 * 両端が駅のそばのときだけ決める。はっきりしないものは [RailMatch.options] に入れて、ユーザーに確かめる。
 */
class RailMatcher(private val network: RailNetwork) {

    /** 経路から分かる前から知っていること（ユーザーの修正・地図との照合・取り込み元の種類） */
    enum class Known { TRAIN, NOT_TRAIN, UNKNOWN }

    /** @property gap 前の点との間で位置が取れていない（地下・トンネル） */
    private class Point(val latitude: Double, val longitude: Double, val gap: Boolean)

    private class Step(val index: Int, val spot: RailNetwork.Spot)

    /**
     * 通った駅間
     *
     * @property enter 入った点と、出た点（途中から始まる・途中で終わるときは、走った向きから決める）
     * @property guessed 位置が取れなかった間に通ったとみなした
     */
    private class Passed(val edge: Int, var enter: Int, var min: Double, var max: Double, var guessed: Boolean) {
        var exit = -1

        /** 入る前に最後に通った駅と、出た後に最初に通る駅（分岐の途中で路線が替わるところでも、駅の名前で示す。なければ -1） */
        var before = -1
        var after = -1
    }

    /** 1つの道のり（[lines] を使わないとして求めたもの）と、そのもっともらしさ（[score]） */
    private class Hypothesis(val runs: List<List<Step>>, val passed: List<List<Passed>>, val legs: List<RailLeg>, val score: Double) {
        val lines: Set<Int> = legs.mapTo(LinkedHashSet()) { it.line }
        val edges: Set<Int> = legs.flatMapTo(HashSet()) { it.edges }
    }

    fun match(trip: RailTrip, known: Known): RailMatch {
        if (known == Known.NOT_TRAIN || trip.airborne) return RailMatch.NONE
        val points = observe(trip)
        val first = hypothesis(points, trip, emptySet())
        if (first.runs.sumOf { it.size } < MIN_STEPS) return RailMatch(emptyList(), hidden(trip, known))

        val found = hypotheses(points, trip, first)
        val best = found.first()
        val legs = best.legs
        val others = found.drop(1).map { RailOption(it.legs, it.score - best.score) }
        val certain = if (legs.isEmpty()) emptyList() else best.passed.flatMap { legs(confirmed(it.filter(::isRidden), points, trip)) }
        val elsewhere by lazy { elsewhere(trip, found.flatMapTo(HashSet()) { it.lines }) }
        return when (judge(trip, points, best.runs, best.passed.flatten(), known)) {
            Verdict.YES -> {
                val (close, rivals) = others.partition { it.score > -SURE_MARGIN }
                when {
                    // 並んで走る路線のどちらとも言えない。間違って塗らずに確かめる
                    close.isNotEmpty() -> RailMatch(emptyList(), (listOf(RailOption(legs)) + close).take(MAX_OPTIONS), rivals, elsewhere, isRail = true)
                    certain.sumOf { it.edges.size } < legs.sumOf { it.edges.size } -> RailMatch(certain, listOf(RailOption(legs)), rivals, elsewhere)
                    else -> RailMatch(certain, rivals = rivals, elsewhere = elsewhere)
                }
            }
            Verdict.MAYBE -> {
                val (close, rivals) = others.partition { it.score > -SURE_MARGIN }
                RailMatch(emptyList(), if (legs.isEmpty()) emptyList() else (listOf(RailOption(legs)) + close).take(MAX_OPTIONS), rivals, elsewhere)
            }
            Verdict.NO -> RailMatch.NONE
        }
    }

    /** [without] の路線には乗っていないとして、いちばんもっともらしい道のりを求める */
    private fun hypothesis(points: List<Point>, trip: RailTrip, without: Set<Int>): Hypothesis {
        val runs = runs(points, trip.averageKmh, without)
        val passed = runs.map { passed(points, it) }
        passed.forEach(::findStations)
        val legs = passed.flatMap { legs(it.filter(::isRidden)) }
        return Hypothesis(runs, passed, legs, score(points, trip, runs, passed, legs))
    }

    /**
     * もっともらしい順に並べた、違う線路を通る道のり（[first] を含む）
     *
     * 選ばれた路線を1つずつ外して求め直す。並んで走る路線がなければ、線路の候補がなくなるので増えない。
     */
    private fun hypotheses(points: List<Point>, trip: RailTrip, first: Hypothesis): List<Hypothesis> {
        val found = mutableListOf(first)
        val queue = ArrayDeque<Set<Int>>()
        val tried = HashSet<Set<Int>>()
        fun expand(h: Hypothesis, without: Set<Int>) = h.lines.forEach { line -> (without + line).let { if (tried.add(it)) queue += it } }
        expand(first, emptySet())
        var tries = 0
        while (queue.isNotEmpty() && tries++ < MAX_TRIES) {
            val without = queue.removeFirst()
            val next = hypothesis(points, trip, without)
            if (next.legs.isEmpty() || next.score < found.maxOf { it.score } - RIVAL_MARGIN) continue
            if (found.none { it.edges == next.edges }) found += next
            expand(next, without)
        }
        val best = found.maxOf { it.score }
        return found.filter { it.score >= best - RIVAL_MARGIN }.sortedByDescending { it.score }.take(MAX_RIVALS)
    }

    /**
     * 道のりのもっともらしさ（対数。並んで走る路線どうしの差だけに意味がある）
     *
     * - 線路からのずれ: 平均を使う。線路のデータと測位のずれは [CORRELATION_METERS] くらいは同じ向きに続くので、点の数だけ重ねて数えない
     * - 両端: 乗った駅・降りた駅が、移動の始まりと終わりに近いほどよい
     * - 停車: 途中で止まった場所に、その路線の駅があるほどよい（並んで走る路線でも、駅の場所は違うことが多い）。
     *   通過する列車もあるので、止まらなかった駅は数えない
     * - 路線が替わる数: 並んで走る路線へ飛び移っては戻る道のりを選ばない
     */
    private fun score(points: List<Point>, trip: RailTrip, runs: List<List<Step>>, passed: List<List<Passed>>, legs: List<RailLeg>): Double {
        val ridden = passed.flatten().filter(::isRidden)
        if (ridden.isEmpty()) return Double.NEGATIVE_INFINITY
        val offsets = HashMap<Int, Double>()
        for (run in runs) for (step in run) offsets[step.index] = step.spot.distance
        var total = 0.0
        var squares = 0.0
        for (i in 1 until points.size) {
            if (points[i].gap) continue
            val length = distance(points[i - 1], points[i])
            for (k in intArrayOf(i - 1, i)) {
                val offset = minOf(offsets[k] ?: MISSING_OFFSET, MISSING_OFFSET)
                total += length / 2
                squares += length / 2 * offset * offset
            }
        }
        val independent = (total / CORRELATION_METERS).coerceIn(1.0, MAX_INDEPENDENT)
        val fit = if (total == 0.0) 0.0 else -0.5 * independent * squares / total / (LINE_SIGMA * LINE_SIGMA)

        val stations = ridden.flatMapTo(HashSet()) { listOf(network.startOf(it.edge), network.endOf(it.edge)) }.filter(network::isStation)
        fun near(latitude: Double, longitude: Double, nodes: Collection<Int>, sigma: Double, cap: Double): Double {
            val meters = nodes.minOfOrNull { GeoMath.distance(latitude, longitude, network.latitude(it), network.longitude(it)) } ?: return -cap
            return -minOf(0.5 * (meters / sigma) * (meters / sigma), cap)
        }
        fun ends(p: Passed, outside: Int) = (listOf(p.enter, p.exit) + outside).filter(::isStation)
        val ends = near(points.first().latitude, points.first().longitude, ends(ridden.first(), ridden.first().before), END_SIGMA, END_CAP) +
            near(points.last().latitude, points.last().longitude, ends(ridden.last(), ridden.last().after), END_SIGMA, END_CAP)
        val stops = trip.stops.sumOf { (latitude, longitude) -> near(latitude, longitude, stations, STOP_SIGMA, STOP_CAP) }.coerceAtLeast(-MAX_STOPS_PENALTY)
        // 同じ線路を走る路線（どちらにも乗ったとみなす）は、乗り換えに数えない
        val changes = legs.zipWithNext().count { (a, b) -> a.line != b.line && a.edges != b.edges }
        return fit + ends + stops - changes * LINE_CHANGE
    }

    private enum class Verdict { YES, MAYBE, NO }

    /** 経路が線路の上を走ったと言えるか */
    private fun judge(trip: RailTrip, points: List<Point>, runs: List<List<Step>>, passed: List<Passed>, known: Known): Verdict {
        if (passed.none(::isRidden)) return Verdict.NO
        val steps = runs.flatten().associate { it.index to it.spot }
        var total = 0.0
        var on = 0.0
        val offsets = mutableListOf<Double>()
        for (i in 1 until points.size) {
            if (points[i].gap) continue
            val length = distance(points[i - 1], points[i])
            total += length
            if (i in steps && i - 1 in steps) on += length
            steps[i]?.let { offsets += it.distance }
        }
        val share = if (total == 0.0) 1.0 else on / total
        if (known == Known.TRAIN) return if (share >= TRAIN_SHARE) Verdict.YES else if (share >= TRAIN_SHARE / 2) Verdict.MAYBE else Verdict.NO

        val ridden = passed.filter(::isRidden)
        // 線路沿いの道を車で走ると、駅ではないところ（信号）で何度も止まる
        val stations = ridden.flatMap { listOf(network.startOf(it.edge), network.endOf(it.edge)) }.distinct().filter(network::isStation)
            .map { network.latitude(it) to network.longitude(it) }
        val stopped = TripRoutes.stopEvidence(trip.stops, stations)
        val offset = offsets.sorted().let { if (it.isEmpty()) 0.0 else it[it.size / 2] }
        // 路面電車や地下鉄は道路と重なる。地下鉄なら測れないはずのところを測れているなら、上の道路を車で走ったのかもしれない
        val ambiguous = ridden.none { it.guessed && network.isOnRoad(it.edge) } &&
            ridden.filter { network.isOnRoad(it.edge) }.sumOf { network.lengthOfEdge(it.edge) } * 2 > ridden.sumOf { network.lengthOfEdge(it.edge) }
        val ends = listOf(points.first(), points.last()).count { p ->
            ridden.any { r -> listOf(network.startOf(r.edge), network.endOf(r.edge)).any { network.isStation(it) && distance(p, it) <= STATION_METERS } }
        }
        return when {
            trip.meters < MIN_METERS || ends == 0 -> Verdict.NO
            ambiguous -> if (share >= SURE_SHARE && offset <= SURE_OFFSET && ends == 2) Verdict.MAYBE else Verdict.NO
            share >= SURE_SHARE && offset <= (if (trip.meters < SHORT_METERS) SHORT_OFFSET else SURE_OFFSET) && ends == 2 ->
                if (stopped == VehicleKind.ROAD_VEHICLE) Verdict.MAYBE else Verdict.YES
            share >= MAYBE_SHARE && offset <= MAYBE_OFFSET -> Verdict.MAYBE
            else -> Verdict.NO
        }
    }

    /** 経路の点を間引いて並べる（移動の始まりと終わりの点も、経路につながっていなければ足す） */
    private fun observe(trip: RailTrip): List<Point> {
        val spacing = (trip.meters / MAX_POINTS).coerceAtLeast(MIN_SPACING)
        val points = mutableListOf<Point>()
        fun add(latitude: Double, longitude: Double, gap: Boolean, force: Boolean) {
            val last = points.lastOrNull()
            if (last != null && !gap && !force && GeoMath.distance(last.latitude, last.longitude, latitude, longitude) < spacing) return
            points += Point(latitude, longitude, gap && last != null)
        }
        add(trip.startLatitude, trip.startLongitude, gap = false, force = true)
        for (path in trip.paths) for (i in 0 until path.size) {
            val joined = i > 0 || points.last().let { GeoMath.distance(it.latitude, it.longitude, path.latitude(0), path.longitude(0)) < JOINED_METERS }
            add(path.latitude(i), path.longitude(i), gap = !joined, force = i == path.size - 1)
        }
        val last = points.last()
        if (GeoMath.distance(last.latitude, last.longitude, trip.endLatitude, trip.endLongitude) >= JOINED_METERS) {
            add(trip.endLatitude, trip.endLongitude, gap = true, force = true)
        }
        return points
    }

    /** 線路の上の位置の、いちばんもっともらしい並び（線路をたどれないところで区切る。[without] の路線だけが走る線路は使わない） */
    private fun runs(points: List<Point>, averageKmh: Double, without: Set<Int>): List<List<Step>> {
        val runs = mutableListOf<List<Step>>()
        val indices = mutableListOf<Int>()
        val spots = mutableListOf<List<RailNetwork.Spot>>()
        val scores = mutableListOf<DoubleArray>()
        val back = mutableListOf<IntArray>()

        fun finish() {
            if (indices.isNotEmpty()) {
                var best = scores.last().indices.maxBy { scores.last()[it] }
                val run = ArrayList<Step>(indices.size)
                for (k in indices.indices.reversed()) {
                    run += Step(indices[k], spots[k][best])
                    best = back[k][best]
                }
                runs += run.asReversed().toList()
            }
            indices.clear(); spots.clear(); scores.clear(); back.clear()
        }

        val fast = averageKmh >= SHINKANSEN_KMH
        for (i in points.indices) {
            val p = points[i]
            val near = if (without.isEmpty()) network.near(p.latitude, p.longitude, RADIUS, CANDIDATES)
            else network.near(p.latitude, p.longitude, RADIUS, Int.MAX_VALUE).filter { spot -> network.linesOf(spot.edge).any { it !in without } }.take(CANDIDATES)
            if (near.isEmpty()) continue
            val emission = DoubleArray(near.size) {
                val spot = near[it]
                val shinkansen = network.linesOf(spot.edge).any { line -> network.lines[line].shinkansen }
                // 新幹線と在来線が並ぶところは、移動全体の速さで見分ける。両端は、駅から遠い線路に乗った・降りたとはみなさない
                val end = if (i != 0 && i != points.lastIndex) 0.0 else stationMeters(spot).let { d -> if (d > STATION_METERS) -END_PENALTY else 0.0 }
                -0.5 * (spot.distance / SIGMA).let { z -> z * z } - (if (shinkansen != fast) SPEED_PENALTY else 0.0) + end
            }
            if (indices.isNotEmpty()) {
                val previous = points[indices.last()]
                val straight = distance(previous, p)
                val gap = (indices.last() + 1..i).any { points[it].gap }
                val limit = straight * DETOUR + if (gap) GAP_EXTRA else EXTRA
                val beta = max(BETA, straight * if (gap) GAP_BETA_RATIO else BETA_RATIO)
                val score = DoubleArray(near.size) { Double.NEGATIVE_INFINITY }
                val from = IntArray(near.size)
                for ((a, start) in spots.last().withIndex()) for ((b, end) in near.withIndex()) {
                    val route = meters(start, end, limit)
                    if (route < 0) continue
                    val change = if (network.linesOf(start.edge).any { it in network.linesOf(end.edge) }) 0.0 else CHANGE_PENALTY
                    val s = scores.last()[a] - abs(route - straight) / beta - change + emission[b]
                    if (s > score[b]) { score[b] = s; from[b] = a }
                }
                if (score.any { it > Double.NEGATIVE_INFINITY }) {
                    indices += i; spots += near; scores += score; back += from
                    continue
                }
                finish()
            }
            indices += i; spots += near; scores += emission; back += IntArray(near.size)
        }
        finish()
        return runs.filter { it.size >= 2 }
    }

    /** 線路をたどった距離（たどれなければ -1）。隣の点はほとんど同じか隣の駅間なので、そのときは探さずに求める */
    private fun meters(a: RailNetwork.Spot, b: RailNetwork.Spot, limit: Double): Double {
        if (a.edge == b.edge) return abs(a.position - b.position)
        val shared = network.sharedNode(a.edge, b.edge)
        val d = if (shared >= 0) abs(a.position - network.positionOf(a.edge, shared)) + abs(b.position - network.positionOf(b.edge, shared))
        else network.route(a, b, limit)?.meters ?: return -1.0
        return if (d > limit) -1.0 else d
    }

    private fun stationMeters(spot: RailNetwork.Spot): Double = listOf(network.startOf(spot.edge), network.endOf(spot.edge))
        .filter(network::isStation).minOfOrNull { abs(network.positionOf(spot.edge, it) - spot.position) } ?: Double.MAX_VALUE

    /** 線路の上の位置の並びから、通った駅間を順に並べる */
    private fun passed(points: List<Point>, run: List<Step>): List<Passed> {
        val passed = mutableListOf<Passed>()
        fun touch(edge: Int, enter: Int, a: Double, b: Double, guessed: Boolean) {
            val last = passed.lastOrNull()
            val now = if (last?.edge == edge) {
                last.min = minOf(last.min, a, b); last.max = maxOf(last.max, a, b)
                last.guessed = last.guessed && guessed
                last
            } else Passed(edge, enter, minOf(a, b), maxOf(a, b), guessed).also(passed::add)
            if (now.enter < 0 && a != b) now.enter = if (a < b) network.startOf(edge) else network.endOf(edge)
            if (a != b) now.exit = if (a < b) network.endOf(edge) else network.startOf(edge)
        }
        for ((a, b) in run.zipWithNext()) {
            val guessed = (a.index + 1..b.index).any { points[it].gap }
            if (a.spot.edge == b.spot.edge) {
                touch(a.spot.edge, -1, a.spot.position, b.spot.position, guessed)
                continue
            }
            val shared = network.sharedNode(a.spot.edge, b.spot.edge)
            val route = if (shared >= 0) RailNetwork.Route(0.0, listOf(shared), emptyList()) else network.route(a.spot, b.spot, Double.MAX_VALUE) ?: continue
            touch(a.spot.edge, -1, a.spot.position, network.positionOf(a.spot.edge, route.nodes.first()), guessed)
            route.edges.forEachIndexed { i, edge -> if (edge >= 0) touch(edge, route.nodes[i], 0.0, network.lengthOfEdge(edge).toDouble(), guessed) }
            touch(b.spot.edge, route.nodes.last(), network.positionOf(b.spot.edge, route.nodes.last()), b.spot.position, guessed)
        }
        return passed
    }

    /** 電車は駅から駅まで走るので、半分より長く通った駅間は全部に乗ったとみなす */
    private fun isRidden(p: Passed): Boolean = p.max - p.min >= network.lengthOfEdge(p.edge) * RIDDEN_SHARE

    /**
     * 位置が取れなかった間に通ったとみなした駅間のうち、確かなものだけを残す
     *
     * 前後の実測と同じ路線でつながるところ（トンネル）と、移動の始まり・終わりが同じ路線の駅のそばにあるところ（地下の駅）は残す。
     */
    private fun confirmed(passed: List<Passed>, points: List<Point>, trip: RailTrip): List<Passed> {
        val lines = assign(passed)
        return passed.filterIndexed { i, p ->
            if (!p.guessed) return@filterIndexed true
            fun same(range: IntProgression): Boolean? {
                val at = range.firstOrNull { !passed[it].guessed } ?: return null
                return range.takeWhile { it != at }.all { lines[it] == lines[i] } && lines[at] == lines[i]
            }
            val before = same(i - 1 downTo 0)
            val after = same(i + 1..passed.lastIndex)
            when {
                before != null && after != null -> before && after
                before == null && after == null -> false
                before == null -> after == true && nearStation(passed.first(), points.first())
                else -> before && nearStation(passed.last(), points.last())
            } && trip.paths.isNotEmpty()
        }
    }

    private fun nearStation(p: Passed, point: Point): Boolean =
        listOf(network.startOf(p.edge), network.endOf(p.edge)).any { network.isStation(it) && distance(point, it) <= STATION_METERS }

    /** 駅間ごとに、乗り換えがいちばん少なくなる路線を選ぶ（同じ線路を使う路線が並ぶところ） */
    private fun assign(passed: List<Passed>): List<Int> {
        if (passed.isEmpty()) return emptyList()
        val costs = ArrayList<IntArray>(passed.size)
        val back = ArrayList<IntArray>(passed.size)
        for ((i, p) in passed.withIndex()) {
            val lines = network.linesOf(p.edge)
            val previous = if (i == 0) null else network.linesOf(passed[i - 1].edge)
            val from = IntArray(lines.size)
            costs += IntArray(lines.size) { l ->
                if (previous == null) 0 else previous.indices.minOf { costs[i - 1][it] + if (previous[it] == lines[l]) 0 else 1 }.also { best ->
                    // 同じ回数なら、前と同じ路線に乗り続けたとみなす
                    from[l] = previous.indices.filter { costs[i - 1][it] + (if (previous[it] == lines[l]) 0 else 1) == best }
                        .let { ties -> ties.firstOrNull { previous[it] == lines[l] } ?: ties.first() }
                }
            }
            back += from
        }
        var best = costs.last().indices.minBy { costs.last()[it] }
        val chosen = IntArray(passed.size)
        for (i in passed.indices.reversed()) {
            chosen[i] = network.linesOf(passed[i].edge)[best]
            best = back[i][best]
        }
        return chosen.toList()
    }

    /** 駅間ごとに、前後の駅を付ける */
    private fun findStations(passed: List<Passed>) {
        var last = -1
        for (p in passed) {
            if (isStation(p.enter)) last = p.enter
            p.before = last
            if (isStation(p.exit)) last = p.exit
        }
        last = -1
        for (p in passed.asReversed()) {
            if (isStation(p.exit)) last = p.exit
            p.after = last
            if (isStation(p.enter)) last = p.enter
        }
    }

    private fun isStation(node: Int) = node >= 0 && network.isStation(node)

    /** 路線に乗った・降りた駅（その路線の駅を優先する。直通の境目が駅の手前にあるときは、区間の中の駅になる） */
    private fun leg(line: Int, part: List<Passed>): RailLeg {
        fun name(outside: Int, inside: List<Int>): String? =
            (outside.takeIf { it >= 0 && touches(it, line) } ?: inside.firstOrNull { isStation(it) } ?: outside.takeIf { it >= 0 })?.let(network::stationName)
        val from = name(part.first().before, part.flatMap { listOf(it.enter, it.exit) })
        val to = name(part.last().after, part.asReversed().flatMap { listOf(it.exit, it.enter) })
        val edges = part.map { it.edge }.distinct()
        // 駅と境目の間だけに乗ったときは、両側の駅の名前にする
        return if (from != to) RailLeg(line, edges, from, to)
        else RailLeg(line, edges, stationName(part.first().before) ?: from, stationName(part.last().after) ?: to)
    }

    private fun stationName(node: Int): String? = if (node >= 0) network.stationName(node) else null

    private fun legs(passed: List<Passed>): List<RailLeg> {
        val lines = assign(passed)
        val legs = mutableListOf<RailLeg>()
        var i = 0
        while (i < passed.size) {
            var end = i
            while (end + 1 < passed.size && lines[end + 1] == lines[i]) end++
            val leg = leg(lines[i], passed.subList(i, end + 1))
            i = end + 1
            // 駅の構内で別の線路へ渡っただけのところ
            if (leg.from == leg.to && leg.edges.sumOf(network::lengthOfEdge) < YARD_METERS) continue
            legs += leg
            // 乗った区間のすべてを、ほかの路線も同じ線路で走っている（有楽町線と副都心線など）。見分けられないので、どちらにも乗ったとみなす
            network.linesOf(leg.edges.first()).filter { other -> other != leg.line && leg.edges.all { other in network.linesOf(it) } }
                .forEach { legs += leg.copy(line = it) }
        }
        return legs
    }

    /** 位置がほとんど取れなかった移動（地下鉄）の、両端の駅から考えられる道のり */
    private fun hidden(trip: RailTrip, known: Known): List<RailOption> {
        if (known != Known.TRAIN && !trip.hidden) return emptyList()
        val straight = GeoMath.distance(trip.startLatitude, trip.startLongitude, trip.endLatitude, trip.endLongitude)
        if (straight < MIN_METERS) return emptyList()
        val starts = network.stationsNear(trip.startLatitude, trip.startLongitude, STATION_METERS)
        val ends = network.stationsNear(trip.endLatitude, trip.endLongitude, STATION_METERS)
        if (starts.isEmpty() || ends.isEmpty()) return emptyList()
        val options = direct(starts, ends, straight).ifEmpty {
            val route = network.route(starts.first().first, ends.first().first, straight * HIDDEN_DETOUR + GAP_EXTRA) ?: return emptyList()
            val passed = route.edges.mapIndexedNotNull { i, edge -> if (edge < 0) null else Passed(edge, route.nodes[i], 0.0, network.lengthOfEdge(edge).toDouble(), true).also { it.exit = route.nodes[i + 1] } }
            findStations(passed)
            listOf(RailOption(legs(passed)))
        }
        return options.filter { it.legs.isNotEmpty() }.take(MAX_OPTIONS)
    }

    /**
     * [known] のほかに、移動の両端の駅を1本で結ぶ路線の道のり（近い順）
     *
     * 通った道からは離れているので、自動では選ばない（[ELSEWHERE_SCORE]）。間違えて選んだときに、本当に乗った路線を選べるようにする。
     */
    private fun elsewhere(trip: RailTrip, known: Set<Int>): List<RailOption> {
        val straight = GeoMath.distance(trip.startLatitude, trip.startLongitude, trip.endLatitude, trip.endLongitude)
        if (straight < MIN_METERS) return emptyList()
        val fast = trip.averageKmh >= SHINKANSEN_KMH
        return direct(
            network.stationsNear(trip.startLatitude, trip.startLongitude, STATION_METERS),
            network.stationsNear(trip.endLatitude, trip.endLongitude, STATION_METERS), straight
        ) { it.id !in known && it.shinkansen == fast }.take(MAX_OPTIONS).map { it.copy(score = ELSEWHERE_SCORE) }
    }

    /** 駅 [starts] のどれかから [ends] のどれかまで、乗り換えずに行ける道のり（駅までの歩きも含めて近い順） */
    private fun direct(
        starts: List<Pair<Int, Double>>, ends: List<Pair<Int, Double>>, straight: Double, isWanted: (RailLine) -> Boolean = { true }
    ): List<RailOption> = network.lines.filter(isWanted).mapNotNull { line ->
        val start = starts.firstOrNull { touches(it.first, line.id) } ?: return@mapNotNull null
        val end = ends.firstOrNull { touches(it.first, line.id) } ?: return@mapNotNull null
        val route = network.route(start.first, end.first, straight * HIDDEN_DETOUR + GAP_EXTRA, line.id)?.takeIf { it.edges.any { e -> e >= 0 } }
            ?: return@mapNotNull null
        route.meters + (start.second + end.second) * WALK_COST to RailOption(listOf(leg(line.id, route)))
    }.sortedBy { it.first }.map { it.second }.distinct()

    private fun touches(node: Int, line: Int): Boolean = network.edgesAt(node).any { line in network.linesOf(it) }

    private fun leg(line: Int, route: RailNetwork.Route): RailLeg =
        RailLeg(line, route.edges.filter { it >= 0 }, network.stationName(route.nodes.first()), network.stationName(route.nodes.last()))

    private fun distance(a: Point, b: Point): Double = GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude)
    private fun distance(a: Point, node: Int): Double = GeoMath.distance(a.latitude, a.longitude, network.latitude(node), network.longitude(node))

    internal companion object {
        /** 線路の候補を探す範囲と数（地図の線路のずれと測位の誤差を合わせた大きさ） */
        const val RADIUS = 120.0
        const val CANDIDATES = 8
        const val SIGMA = 30.0

        /** 線路をたどった距離と直線距離の差の、許す目安（位置が取れなかった間は、線路の曲がりが分からないので広げる） */
        const val BETA = 40.0
        const val BETA_RATIO = 0.1
        const val GAP_BETA_RATIO = 0.3
        const val DETOUR = 1.6
        const val EXTRA = 500.0
        const val GAP_EXTRA = 2_000.0

        /** 並んで走る別の路線へ飛び移りにくくする度合い（対数） */
        val CHANGE_PENALTY = ln(5.0)
        val SPEED_PENALTY = ln(1.3)
        const val END_PENALTY = 4.0
        const val SHINKANSEN_KMH = 100.0

        /** 経路の点の間隔（長い移動は、点の数がこれくらいに収まるまで広げる） */
        const val MIN_SPACING = 120.0
        const val MAX_POINTS = 400
        const val JOINED_METERS = 60.0
        const val MIN_STEPS = 3

        const val RIDDEN_SHARE = 0.5
        const val YARD_METERS = 1_500
        const val STATION_METERS = 450.0
        const val MIN_METERS = 1_000.0

        const val TRAIN_SHARE = 0.6
        const val SURE_SHARE = 0.92
        const val SURE_OFFSET = 25.0

        /** 短い移動は、線路に沿った道を車で走っただけのことがあるので、線路の真上でなければ決めない */
        const val SHORT_METERS = 3_000.0
        const val SHORT_OFFSET = 15.0
        const val MAYBE_SHARE = 0.8
        const val MAYBE_OFFSET = 35.0

        /** 道のりどうしを比べる重み（[score]）。[Bench 相当のテスト]: 全国の並走区間に乗った移動で決めた */
        const val LINE_SIGMA = 20.0
        const val MISSING_OFFSET = 100.0
        const val CORRELATION_METERS = 2_000.0
        const val MAX_INDEPENDENT = 8.0
        const val END_SIGMA = 150.0
        const val END_CAP = 3.0
        const val STOP_SIGMA = 100.0
        const val STOP_CAP = 2.0
        const val MAX_STOPS_PENALTY = 10.0
        const val LINE_CHANGE = 2.5

        /** 次にもっともらしい道のりとの差がこれより小さければ、決めずに確かめる */
        const val SURE_MARGIN = 2.0

        /** ほかの路線の道のりとして残す差と数、求め直す回数の上限 */
        const val RIVAL_MARGIN = 12.0
        const val MAX_RIVALS = 4
        const val MAX_TRIES = 6

        /** 通った道から離れた路線の、もっともらしさ（学んだ重みを足しても、通った道に沿う路線を超えない） */
        const val ELSEWHERE_SCORE = -RIVAL_MARGIN

        const val HIDDEN_DETOUR = 1.8
        const val WALK_COST = 3.0
        const val MAX_OPTIONS = 3
    }
}
