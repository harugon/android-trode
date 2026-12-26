package com.harugon.trode.timeline

import com.harugon.trode.data.local.ImportedSegmentEntity
import com.harugon.trode.data.local.RailDecisionEntity
import com.harugon.trode.data.local.TripRouteEntity
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.BitSet

/**
 * 線路と照らし合わせる、車・電車の1回の移動
 *
 * @property paths 実際に測った経路（位置が取れなかったところで分かれている。地下鉄では空のことがある）
 */
class RailTrip(
    val start: Long,
    val end: Long,
    val meters: Double,
    val startLatitude: Double,
    val startLongitude: Double,
    val endLatitude: Double,
    val endLongitude: Double,
    val airborne: Boolean,
    val paths: List<MovementPath>
) {
    val averageKmh: Double get() = if (end > start) meters / (end - start) * 3_600 else 0.0

    /** 位置がほとんど取れなかった（地下鉄など） */
    val hidden: Boolean get() = paths.isEmpty()

    companion object {
        fun of(day: MovementLines.Day): List<RailTrip> {
            val paths = day.paths.groupBy { it.startTime }
            return day.vehicles.map {
                RailTrip(
                    it.startTime, it.endTime, it.meters, it.startLatitude, it.startLongitude, it.endLatitude, it.endLongitude,
                    it.airborne, paths[it.startTime].orEmpty()
                )
            }
        }
    }
}

/**
 * 「車/電車」の移動が電車か車かを、保存した記録から引く（手で直した乗り物 > 地図との照合 > 取り込み元の種類。[PassNames] と同じ順）
 *
 * 何年分もの移動を1つずつ調べるので、時刻の近いものだけを見られるように分けておく。
 */
class VehicleKinds(
    routes: List<TripRouteEntity>,
    corrections: List<VehicleKindCorrectionEntity>,
    imported: List<ImportedSegmentEntity>
) {
    private val routes = SpanIndex(routes, { it.startTime }, { it.endTime })
    private val corrections = SpanIndex(corrections, { it.startTime }, { it.endTime })
    private val imported = SpanIndex(imported, { it.startTime }, { it.endTime })

    fun of(start: Long, end: Long): RailMatcher.Known {
        val type = imported.near(start, end).firstOrNull { it.startTime < end && it.endTime > start }?.let { ImportedTripTypes.of(it.sourceType) }
        val kind = TripRoutes.correctedKind(corrections.near(start, end), start, end)
            ?: TripRoutes.findRecord(routes.near(start, end), start, end)?.let(TripRoutes::routeOf)?.kind
            ?: type?.vehicleKind
        return when {
            kind == VehicleKind.TRAIN -> RailMatcher.Known.TRAIN
            kind != null || type?.detail != null -> RailMatcher.Known.NOT_TRAIN
            else -> RailMatcher.Known.UNKNOWN
        }
    }
}

/** 1回の移動と、線路と照らし合わせた結果 */
class RailTripMatch(val date: LocalDate, val start: Long, val end: Long, val match: RailMatch) {
    companion object {
        /** 1日の移動のうち、鉄道に乗ったか、乗ったかもしれないもの */
        fun of(day: MovementLines.Day, matcher: RailMatcher, kinds: VehicleKinds, zone: ZoneId): List<RailTripMatch> =
            RailTrip.of(day).mapNotNull { trip ->
                val match = matcher.match(trip, kinds.of(trip.start, trip.end))
                if (match.legs.isEmpty() && match.options.isEmpty()) null
                else RailTripMatch(Instant.ofEpochMilli(trip.start).atZone(zone).toLocalDate(), trip.start, trip.end, match)
            }
    }
}

/**
 * 鉄道に乗った1回の移動
 *
 * @property decisionIds この路線に乗ったと確かめた決定（空なら自動で塗った）
 */
data class RailRide(
    val date: LocalDate,
    val start: Long,
    val end: Long,
    val legs: List<RailLeg>,
    val decisionIds: List<Long> = emptyList()
) {
    val confirmed: Boolean get() = decisionIds.isNotEmpty()
}

/**
 * どの路線に乗ったか（そもそも鉄道か）を、ユーザーに確かめる移動
 *
 * 同じ区間の移動は1つにまとめて、1回答えれば済むようにする（毎日の通勤を1回ずつ聞かない）。
 *
 * @property options 考えられる道のり（ありそうな順）
 * @property rides 同じ区間の移動（新しい順。[RailRide.legs] はいちばんありそうな道のり）
 * @property partial 途中までは自動で塗れていて、残りの区間だけを確かめる
 */
data class RailQuestion(val key: String, val options: List<RailOption>, val rides: List<RailRide>, val partial: Boolean = false)

/**
 * 鉄道ではない・この路線ではないとした移動
 *
 * @property decisionIds 元に戻すときに消す決定
 * @property ride もとの移動（同じ区間をまとめて外したときは、いちばん新しいもの）
 * @property count 外した移動の数
 */
data class RailRejection(val decisionIds: List<Long>, val ride: RailRide, val count: Int)

/**
 * 1つの路線の、乗った区間
 *
 * @property edges 乗った駅間（路線の長さに数えるもの。[RailNetwork.counted]）
 * @property complete すべての駅間に乗った
 * @property rides 乗った移動（新しい順）
 */
data class RailLineRecord(
    val line: RailLine,
    val edges: Set<Int>,
    val riddenMeters: Long,
    val totalMeters: Long,
    val complete: Boolean,
    val rides: List<RailRide>
) {
    val share: Float get() = if (totalMeters == 0L) 0f else (riddenMeters.toFloat() / totalMeters).coerceIn(0f, 1f)
}

/**
 * 鉄道の乗りつぶしのまとめ
 *
 * @property lines 乗った路線（最後に乗った日の新しい順）
 * @property newest 自動で新しい区間を塗った、いちばん新しい移動と、その路線
 */
data class RailRecords(
    val lines: List<RailLineRecord> = emptyList(),
    val questions: List<RailQuestion> = emptyList(),
    val rejections: List<RailRejection> = emptyList(),
    val totalMeters: Long = 0,
    val newest: Pair<RailRide, List<RailLine>>? = null
) {
    val riddenMeters: Long = lines.sumOf { it.riddenMeters }
    val completed: Int get() = lines.count { it.complete }
}

/**
 * 1つの路線の、一続きの区間
 *
 * @property ends 端の駅（ふつうは2つ。枝分かれしていれば3つ以上、ぐるりと回る路線の全部なら1つ）
 */
data class RailSection(val ends: List<String>, val meters: Long)

/** 照らし合わせた結果とユーザーの決定から、乗った路線をまとめる純粋なロジック */
object RailRides {
    /** 分岐のそばの短い線（駅の構内・スイッチバックの引き込み線）とみなす長さ（メートル）と、路線の長さに対する割合 */
    private const val YARD_METERS = 500L
    private const val YARD_SHARE = 0.02

    /**
     * 路線と区間を表す文字列（決定に残す。線路のデータを新しくしても変わらないよう、番号ではなく名前で表す）
     *
     * 行きと帰りは同じ区間とみなす。
     */
    fun key(network: RailNetwork, option: RailOption): String = option.legs.map { leg ->
        val line = network.lines[leg.line]
        (listOf(line.operator, line.name) + listOf(leg.from.orEmpty(), leg.to.orEmpty()).sorted()).joinToString("\t")
    }.sorted().joinToString("\n")

    fun records(network: RailNetwork, matches: List<RailTripMatch>, decisions: List<RailDecisionEntity>): RailRecords {
        // 同じ区間のほかの移動にも当てはめる決定（区間ごとに、いちばん新しいもの）
        val learned = HashMap<String, RailDecisionEntity>()
        val sorted = decisions.sortedWith(compareBy({ it.createdAt }, { it.decisionId }))
        for (d in sorted) if (d.route.isNotEmpty()) learned[d.route] = d

        val rides = mutableListOf<RailRide>()
        val questions = LinkedHashMap<String, MutableList<RailTripMatch>>()
        val rejected = LinkedHashMap<String, MutableList<Pair<RailRide, List<Long>>>>()
        for (m in matches.sortedByDescending { it.start }) {
            val own = sorted.lastOrNull { TripRoutes.overlapsMostly(it.startTime, it.endTime, m.start, m.end) }
            val best = m.match.legs.ifEmpty { m.match.options.first().legs }
            fun ride(legs: List<RailLeg>, decisionIds: List<Long> = emptyList()) = RailRide(m.date, m.start, m.end, legs, decisionIds)
            if (own != null && !own.accepted && own.route.isEmpty()) {
                val ids = decisions.filter { !it.accepted && it.route.isEmpty() && TripRoutes.overlapsMostly(it.startTime, it.endTime, m.start, m.end) }
                rejected["ride-${m.start}"] = mutableListOf(ride(best) to ids.map { it.decisionId })
                continue
            }
            val options = m.match.options.map { it to key(network, it) }
            // この移動で選んだ道のり > 同じ区間で選んだ道のり（新しいもの）
            val chosen = options.firstOrNull { own?.accepted == true && it.second == own.route }
                ?: options.filter { learned[it.second]?.accepted == true }.maxByOrNull { learned.getValue(it.second).createdAt }
            if (chosen != null) {
                rides += ride(chosen.first.legs, decisions.filter { it.accepted && it.route == chosen.second }.map { it.decisionId })
                continue
            }
            if (m.match.legs.isNotEmpty()) rides += ride(m.match.legs)
            // はっきりしない区間が残っている（自動で塗れたのが一部だけのときも含む）
            val key = options.firstOrNull()?.second ?: continue
            if (learned[key]?.accepted != false) questions.getOrPut(key) { mutableListOf() } += m
            else rejected.getOrPut(key) { mutableListOf() } += ride(m.match.options.first().legs) to
                decisions.filter { !it.accepted && it.route == key }.map { it.decisionId }
        }
        return RailRecords(
            lines = lines(network, rides),
            questions = questions.map { (key, group) ->
                RailQuestion(
                    key, group.first().match.options,
                    group.map { RailRide(it.date, it.start, it.end, it.match.options.first().legs) },
                    partial = group.first().match.legs.isNotEmpty()
                )
            },
            rejections = rejected.values.map { group -> RailRejection(group.first().second, group.first().first, group.size) },
            totalMeters = network.totalMeters,
            newest = newest(network, rides)
        )
    }

    /**
     * [line] の、まだ乗っていない区間（長い順）
     *
     * 列車が通らない構内の短い線だけが残っていても、乗り残しとはみなさない。
     */
    fun rest(network: RailNetwork, line: Int, ridden: Set<Int>): List<RailSection> {
        val limit = minOf(YARD_METERS, (network.lengthOf(line) * YARD_SHARE).toLong())
        return sectionEdges(network, network.edgesOf(line).filter { it !in ridden }).filterNot { part ->
            part.sumOf { network.lengthOfEdge(it).toLong() } <= limit &&
                part.none { network.isStation(network.startOf(it)) && network.isStation(network.endOf(it)) }
        }.map { section(network, it) }.sortedByDescending { it.meters }
    }

    /** 駅間の集まり [edges] を、[line] の一続きの区間に分ける（長い順） */
    fun sections(network: RailNetwork, line: Int, edges: Set<Int>): List<RailSection> =
        sectionEdges(network, network.edgesOf(line).filter { it in edges }).map { section(network, it) }.sortedByDescending { it.meters }

    /** 路線の中の点（ホームが離れている駅は、同じ名前なら1つの点とみなす） */
    private fun point(network: RailNetwork, node: Int): String = network.stationName(node) ?: "#$node"

    /** 駅間を、つながっているものどうしにまとめる */
    private fun sectionEdges(network: RailNetwork, edges: List<Int>): Collection<List<Int>> {
        val joined = HashMap<String, String>()
        fun root(point: String): String { var p = point; while (true) p = joined[p]?.takeIf { it != p } ?: return p }
        for (e in edges) joined[root(point(network, network.startOf(e)))] = root(point(network, network.endOf(e)))
        return edges.groupBy { root(point(network, network.startOf(it))) }.values
    }

    private fun section(network: RailNetwork, part: List<Int>): RailSection {
        val degree = part.map { point(network, network.startOf(it)) to point(network, network.endOf(it)) }
            .filter { it.first != it.second }.flatMap { listOf(it.first, it.second) }.groupingBy { it }.eachCount()
        // 駅の手前の分岐で終わっているときは、その駅間の駅で表す
        val ends = part.flatMap { e -> listOf(network.startOf(e) to network.endOf(e), network.endOf(e) to network.startOf(e)) }
            .filter { (node, _) -> degree[point(network, node)] == 1 }
            .mapNotNull { (node, other) -> network.stationName(node) ?: network.stationName(other) }.distinct()
        return RailSection(
            ends.ifEmpty { listOfNotNull(part.firstNotNullOfOrNull { network.stationName(network.startOf(it)) ?: network.stationName(network.endOf(it)) }) },
            part.sumOf { network.lengthOfEdge(it).toLong() }
        )
    }

    /**
     * 道のりごとの短い呼び方（例: 千代田線 → 銀座線）。同じ呼び方になるものには、会社名か区間を添えて見分ける
     */
    fun labels(network: RailNetwork, options: List<RailOption>): List<String> {
        fun names(withOperator: Boolean) = options.map { option ->
            option.legs.map { network.lines[it.line] }.distinct().joinToString(" → ") { if (withOperator) "${it.operator} ${it.name}" else it.title }
        }
        val short = names(false)
        val long = names(true)
        return options.indices.map { i ->
            when {
                short.count { it == short[i] } == 1 -> short[i]
                long.count { it == long[i] } == 1 -> long[i]
                else -> "${short[i]}（${span(options[i].legs)}）"
            }
        }
    }

    /** 乗った駅と降りた駅（例: 藤沢 → 鎌倉）。[line] を渡すと、その路線の分だけにする */
    fun span(legs: List<RailLeg>, line: Int? = null): String {
        val own = legs.filter { line == null || it.line == line }
        return listOfNotNull(own.firstOrNull()?.from, own.lastOrNull()?.to).distinct().joinToString(" → ")
    }

    /** @param rides 新しい順 */
    private fun lines(network: RailNetwork, rides: List<RailRide>): List<RailLineRecord> {
        val edges = LinkedHashMap<Int, LinkedHashSet<Int>>()
        val byLine = HashMap<Int, LinkedHashSet<RailRide>>()
        for (ride in rides) for (leg in ride.legs) {
            val counted = counted(network, leg).ifEmpty { continue }
            edges.getOrPut(leg.line) { LinkedHashSet() } += counted
            byLine.getOrPut(leg.line) { LinkedHashSet() } += ride
        }
        return edges.map { (line, ridden) ->
            val total = network.lengthOf(line)
            val meters = ridden.sumOf { network.lengthOfEdge(it).toLong() }
            RailLineRecord(network.lines[line], ridden, meters, total, rest(network, line, ridden).isEmpty(), byLine.getValue(line).toList())
        }
    }

    /** 乗った駅間のうち、路線の長さに数えるもの（並んで走る別の線路は、数える線路に置き換える） */
    private fun counted(network: RailNetwork, leg: RailLeg): List<Int> = leg.edges.flatMap { network.counted(leg.line, it).asIterable() }.distinct()

    private fun newest(network: RailNetwork, rides: List<RailRide>): Pair<RailRide, List<RailLine>>? {
        val ridden = HashMap<Int, BitSet>()
        var newest: Pair<RailRide, List<RailLine>>? = null
        for (ride in rides.asReversed()) {
            val lines = ride.legs.filter { leg ->
                val before = ridden.getOrPut(leg.line) { BitSet(network.edgeCount) }
                val added = counted(network, leg).filterNot(before::get)
                added.forEach(before::set)
                added.isNotEmpty()
            }.map { network.lines[it.line] }.distinct()
            if (lines.isNotEmpty() && !ride.confirmed) newest = ride to lines
        }
        return newest
    }
}
