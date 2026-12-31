package com.harugon.trode.timeline

import com.harugon.trode.R
import com.harugon.trode.data.local.ImportedSegmentEntity
import com.harugon.trode.data.local.RailDecisionEntity
import com.harugon.trode.data.local.RailDecisionEntity.Answer
import com.harugon.trode.data.local.TripRouteEntity
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import com.harugon.trode.i18n.txt
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.BitSet

/**
 * 線路と照らし合わせる、車・電車の1回の移動
 *
 * @property paths 実際に測った経路（位置が取れなかったところで分かれている。地下鉄では空のことがある）
 * @property stops 途中で止まった場所（緯度・経度。並んで走る路線を、駅の場所の違いで見分ける）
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
    val paths: List<MovementPath>,
    val stops: List<Pair<Double, Double>> = emptyList(),
    val isModeCorrected: Boolean = false
) {
    val averageKmh: Double get() = if (end > start) meters / (end - start) * 3_600 else 0.0

    /** 位置がほとんど取れなかった（地下鉄など） */
    val hidden: Boolean get() = paths.isEmpty()

    companion object {
        fun of(day: MovementLines.Day): List<RailTrip> {
            val paths = day.paths.groupBy { it.startTime }
            // 船の移動は、前に地図で「電車」と調べた結果が残っていても、鉄道に数えない（飛行機は airborne で除く）
            return day.vehicles.filter { it.craft != VehicleKind.SHIP }.map {
                RailTrip(
                    it.startTime, it.endTime, it.meters, it.startLatitude, it.startLongitude, it.endLatitude, it.endLongitude,
                    it.airborne, paths[it.startTime].orEmpty(), it.stops, it.isModeCorrected
                )
            }
        }
    }
}

/**
 * 「車/電車」の移動が電車か車かを、保存した記録から引く（手で直した乗り物 > Android Auto の接続 > 地図との照合 > 取り込み元の種類。[PassNames] と同じ順）
 *
 * 何年分もの移動を1つずつ調べるので、時刻の近いものだけを見られるように分けておく。
 */
class VehicleKinds(
    routes: List<TripRouteEntity>,
    corrections: List<VehicleKindCorrectionEntity>,
    imported: List<ImportedSegmentEntity>,
    private val carLinks: CarLinks = CarLinks.NONE
) {
    private val routes = SpanIndex(routes, { it.startTime }, { it.endTime })
    private val corrections = SpanIndex(corrections, { it.startTime }, { it.endTime })
    private val imported = SpanIndex(imported, { it.startTime }, { it.endTime })

    /** @param isModeCorrected 手段を手で直した移動か（取り込み元の種類を使わない） */
    fun of(start: Long, end: Long, isModeCorrected: Boolean = false): RailMatcher.Known {
        val type = if (isModeCorrected) null
        else imported.near(start, end).firstOrNull { it.startTime < end && it.endTime > start }?.let { ImportedTripTypes.of(it.sourceType) }
        val kind = TripRoutes.correctedKind(corrections.near(start, end), start, end)
            ?: carLinks.kindOf(start, end)
            ?: TripRoutes.findRecord(routes.near(start, end), start, end)?.let(TripRoutes::routeOf)?.kind
            ?: type?.vehicleKind
        return when {
            kind == VehicleKind.TRAIN -> RailMatcher.Known.TRAIN
            kind != null || type?.detail != null -> RailMatcher.Known.NOT_TRAIN
            else -> RailMatcher.Known.UNKNOWN
        }
    }
}

/**
 * 1回の移動と、線路と照らし合わせた結果
 *
 * @property from 移動が始まった場所（緯度・経度。分からなければ null）
 * @property to 移動が終わった場所
 */
class RailTripMatch(
    val date: LocalDate, val start: Long, val end: Long, val match: RailMatch,
    private val from: Pair<Double, Double>? = null, private val to: Pair<Double, Double>? = null
) {
    /**
     * [legs] の両端の駅が、移動の始まりと終わりの駅か
     *
     * 電車と分かっている移動は、経路の一部が線路から離れていても路線を決める（[RailMatcher.TRAIN_SHARE]）。そのとき [legs] の端は、
     * 線路と合い始めた途中の駅のことがある。隣の駅が近い路線でも取り違えないよう、その路線でいちばん近い駅と比べる。
     */
    fun reachesEnds(network: RailNetwork, legs: List<RailLeg>): Boolean {
        fun isNearest(place: Pair<Double, Double>?, line: Int, name: String?): Boolean {
            val near = network.stationsNear((place ?: return false).first, place.second, RailMatcher.STATION_METERS).map { it.first }
            return name != null && (near.firstOrNull { network.touches(it, line) } ?: near.firstOrNull())?.let(network::stationName) == name
        }
        return legs.isNotEmpty() && isNearest(from, legs.first().line, legs.first().from) && isNearest(to, legs.last().line, legs.last().to)
    }

    companion object {
        /** 1日の移動のうち、鉄道に乗ったか、乗ったかもしれないもの */
        fun of(day: MovementLines.Day, matcher: RailMatcher, kinds: VehicleKinds, zone: ZoneId): List<RailTripMatch> =
            RailTrip.of(day).mapNotNull { trip ->
                val match = matcher.match(trip, kinds.of(trip.start, trip.end, trip.isModeCorrected))
                if (match.legs.isEmpty() && match.options.isEmpty()) null
                else RailTripMatch(
                    Instant.ofEpochMilli(trip.start).atZone(zone).toLocalDate(), trip.start, trip.end, match,
                    trip.startLatitude to trip.startLongitude, trip.endLatitude to trip.endLongitude
                )
            }
    }
}

/**
 * 鉄道に乗った1回の移動
 *
 * @property decisionIds この路線に乗ったと確かめた決定と、この移動の「正しくない」（消すと自動の判定に戻る。空なら自動で塗った）
 * @property alternatives 並んで走る、ほかの路線の道のり（この路線が正しくないときの選択肢。ありそうな順）
 */
data class RailRide(
    val date: LocalDate,
    val start: Long,
    val end: Long,
    val legs: List<RailLeg>,
    val decisionIds: List<Long> = emptyList(),
    val alternatives: List<RailOption> = emptyList()
) {
    val confirmed: Boolean get() = decisionIds.isNotEmpty()
}

/**
 * どの路線に乗ったか（そもそも鉄道か）を、ユーザーに確かめる移動
 *
 * 同じ区間の移動は1つにまとめて、1回答えれば済むようにする（毎日の通勤を1回ずつ聞かない）。
 *
 * @property key 「鉄道ではない」と答えたときに残す、路線と区間
 * @property id 一覧の中で1つに決まる名前（同じ区間でも、路線を選び直している移動は分けて聞く）
 * @property options 考えられる道のり（ありそうな順）
 * @property rides 同じ区間の移動（新しい順。[RailRide.legs] はいちばんありそうな道のり）
 * @property partial 途中までは自動で塗れていて、残りの区間だけを確かめる
 */
data class RailQuestion(
    val key: String,
    val options: List<RailOption>,
    val rides: List<RailRide>,
    val partial: Boolean = false,
    val id: String = key
)

/** 1つの移動に付ける、路線についての答え（rail_decisions の1行になる。[route] の形は RailDecisionEntity） */
data class RailVerdict(val accepted: Boolean, val route: String)

/**
 * 1回の移動の路線と、「正しい」「正しくない」を付けるための選択肢（タイムラインの移動の詳細に出す）
 *
 * @property ride 答えを付ける移動（決めきれないときの [RailRide.legs] は、いちばんありそうな道のり）
 * @property current 選んだ路線の名前（決めきれない・外したなら null）
 * @property confirmed ユーザーが確かめた路線か（false なら自動）
 * @property removed 鉄道ではない・この路線ではないとして外した
 * @property choices 選べるほかの路線（名前と道のり。ありそうな順）
 * @property clearIds 自動の判定に戻すときに消す決定
 * @property wrong この移動の路線を「正しくない」とした
 * @property wrongBefore ほかの移動で「正しくない」とした路線なので、塗らずに確かめている
 * @property reasons [current] を選んだ理由（画面に出す短い文。決めていなければ空）
 * @property span 乗った駅と降りた駅（例: 藤沢 → 鎌倉）。路線を決めていない・途中の区間しか分からない・移動の始まりか終わりの駅ではない・片方の駅が分からないなら null
 */
data class RailCheck(
    val ride: RailRide,
    val current: String?,
    val confirmed: Boolean = false,
    val removed: Boolean = false,
    val choices: List<Pair<String, RailOption>> = emptyList(),
    val clearIds: List<Long> = emptyList(),
    val wrong: Boolean = false,
    val wrongBefore: Boolean = false,
    val reasons: List<String> = emptyList(),
    val span: String? = null
) {
    /**
     * 電車の移動の「経由」に出す文
     *
     * @param matched 地図との照合の名前。並んで走る路線が混ざることがあるので、決めきれないとき・「正しくない」とされた路線のときは出さない
     */
    fun via(matched: String?): String? = when {
        current != null -> txt(R.string.via, current)
        wrong || wrongBefore || removed || choices.size >= 2 -> null
        else -> matched
    }

    companion object {
        /** [rival] は、並んで走るほかの路線でいちばんありそうなものの名前（なければ null） */
        private fun reasons(ride: RailRide, rival: String?, learning: RailLearning): List<String> = when {
            // 前の答えで選び方が変わったかもしれないので、ほかの路線より合うとは言い切らない
            learning.prior(RailOption(ride.legs)) > 0 -> listOf(txt(R.string.you_chose_this_line_for_a_nearby_section), txt(R.string.the_path_you_took_follows_this_line))
            rival != null -> listOf(txt(R.string.fits_your_path_and_stops_better_than, rival))
            else -> listOf(txt(R.string.the_path_you_took_follows_this_line))
        }

        fun of(network: RailNetwork, m: RailTripMatch, learning: RailLearning): RailCheck {
            val answer = RailRides.answer(network, m, learning)
            val ride = answer.ride
            val key = ride?.let { RailRides.key(network, it) }
            val choices = (ride?.alternatives.orEmpty() + answer.options).distinctBy { RailRides.key(network, it) }.filter { RailRides.key(network, it) != key }
            val labels = RailRides.labels(network, listOfNotNull(ride?.let { RailOption(it.legs) }) + choices)
            val own = learning.own(m.start, m.end)
            // 一部の区間だけ塗れた移動では、塗った区間の端は、乗った駅・降りた駅とは限らない
            val isPart = m.match.options.isNotEmpty() && key == RailRides.key(network, RailOption(m.match.legs))
            return RailCheck(
                ride = ride ?: answer.rejectedBy?.first ?: RailRide(m.date, m.start, m.end, (choices.firstOrNull()?.legs ?: m.match.legs)),
                current = if (ride != null) labels.first() else null,
                confirmed = ride?.confirmed == true,
                removed = ride == null && answer.rejectedBy != null,
                choices = labels.takeLast(choices.size).zip(choices),
                clearIds = (ride?.decisionIds.orEmpty() + answer.rejectedBy?.second.orEmpty().filter { ride == null } + own.map { it.decisionId }).distinct(),
                wrong = own.any { it.answer == Answer.WRONG_LINE },
                wrongBefore = ride == null && (listOf(RailOption(m.match.legs)) + choices).any { learning.isWrongLine(RailRides.key(network, it)) },
                reasons = if (ride == null) emptyList() else reasons(ride, labels.drop(1).firstOrNull(), learning),
                span = ride?.takeIf { !isPart && m.reachesEnds(network, it.legs) }?.let { RailRides.ends(it.legs) }
            )
        }
    }
}

/**
 * 1回の移動についての答え（照らし合わせた結果に、ユーザーの決定と、決定から学んだことを重ねたもの）
 *
 * @property ride 塗る移動（決めきれない・鉄道ではないなら null）
 * @property options 確かめる道のり（空なら聞かない）
 * @property rejectedBy 外したときの、その決定（外していなければ null）
 */
class RailAnswer internal constructor(
    val ride: RailRide? = null,
    val options: List<RailOption> = emptyList(),
    internal val questionKey: String = "",
    internal val questionId: String = questionKey,
    internal val rejectedBy: Pair<RailRide, List<Long>>? = null
)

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

    /** この路線で正しい */
    fun correct(network: RailNetwork, option: RailOption): List<RailVerdict> = listOf(RailVerdict(true, key(network, option)))

    /** この路線 [option] は正しくない（どの路線だったかが分かれば [instead]） */
    fun wrong(network: RailNetwork, option: RailOption, instead: RailOption? = null): List<RailVerdict> =
        listOf(RailVerdict(false, RailDecisionEntity.wrongLine(key(network, option)))) + instead?.let { correct(network, it) }.orEmpty()

    /** この移動だけを外す（鉄道ではない） */
    val NOT_RAIL = listOf(RailVerdict(false, ""))

    /** 乗った移動の、路線と区間 */
    fun key(network: RailNetwork, ride: RailRide): String = key(network, RailOption(ride.legs))

    /**
     * 照らし合わせた結果 [m] に、ユーザーの決定と、決定から学んだこと（[RailLearning]）を重ねて、塗るか・確かめるか・外すかを決める
     *
     * 1. この移動に付けた答えが、いちばん強い（この移動だけを外す > 正しい・正しくない）
     * 2. 道のりのもっともらしさに、学んだ重みを足して選び直す。前に「正しくない」とした路線は、同じ区間では黙って塗らない
     * 3. 次の道のりとの差が小さければ、塗らずに確かめる
     *
     * 一部だけを塗れた移動では、塗った一部への「正しい」と、残りの区間を含めた道のりへの答えを分けて扱う。
     */
    fun answer(network: RailNetwork, m: RailTripMatch, learning: RailLearning): RailAnswer {
        val own = learning.own(m.start, m.end)
        val match = m.match
        val best = match.legs.ifEmpty { match.options.first().legs }
        fun ride(legs: List<RailLeg>, ids: List<Long> = emptyList(), alternatives: List<RailOption> = emptyList()) =
            RailRide(m.date, m.start, m.end, legs, ids, alternatives)

        if (own.lastOrNull()?.answer == Answer.NOT_THIS_RIDE) {
            return RailAnswer(questionKey = "ride-${m.start}", rejectedBy = ride(best) to own.filter { it.answer == Answer.NOT_THIS_RIDE }.map { it.decisionId })
        }

        // この移動に付けた、路線ごとのいちばん新しい答え
        val ownAnswers = LinkedHashMap<String, RailDecisionEntity>()
        for (d in own) if (d.answer != Answer.NOT_THIS_RIDE) {
            // 「正しくない」としたあとで「鉄道ではない」と答えても、「正しくない」は消えない
            if (d.answer == Answer.NOT_RAIL && ownAnswers[d.line]?.answer != Answer.CORRECT) continue
            ownAnswers.remove(d.line)
            ownAnswers[d.line] = d
        }
        val wrong = ownAnswers.filterValues { it.answer == Answer.WRONG_LINE }

        // 自動で一部だけ塗れて、残りを確かめるとき（legs と options の両方がある）は、残りを含めた道のりを選択肢にする
        val partial = match.legs.isNotEmpty() && match.options.isNotEmpty()
        val auto = if (match.legs.isEmpty() || partial) emptyList() else listOf(RailOption(match.legs))
        val all = (auto + match.options + match.rivals + match.elsewhere).map { Candidate(it, key(network, it), it.score + learning.prior(it)) }.distinctBy { it.key }
        val left = all.filter { it.key !in wrong }.sortedByDescending { it.score }
        fun others(key: String) = left.filter { it.key != key }.map { it.option }

        fun confirmed(legs: List<RailLeg>, key: String) = ride(legs, (learning.correctIds(key) + wrong.values.map { it.decisionId }).distinct(), others(key))
        fun confirmed(c: Candidate) = RailAnswer(confirmed(c.option.legs, c.key))
        ownAnswers.entries.lastOrNull { it.value.answer == Answer.CORRECT }?.let { (key, _) -> left.firstOrNull { it.key == key } }?.let { return confirmed(it) }

        // 自動で塗れた一部だけを「正しい」とした（塗ったまま、残りの区間は確かめる）
        val partKey = if (partial) key(network, RailOption(match.legs)) else null
        val part = if (partKey != null && ownAnswers[partKey]?.answer == Answer.CORRECT) confirmed(match.legs, partKey) else null

        val questionKey = key(network, match.options.firstOrNull() ?: RailOption(best))
        if (left.isEmpty() && part != null) return RailAnswer(part)
        if (left.isEmpty()) return RailAnswer(questionKey = "wrong-${m.start}", rejectedBy = ride(best) to wrong.values.map { it.decisionId })

        val top = left.first()
        val clear = left.size < 2 || top.score - left[1].score >= RailMatcher.SURE_MARGIN
        if (learning.latest(top.key) == Answer.CORRECT && clear) return confirmed(top)

        val paint = when {
            part != null -> part
            wrong.isNotEmpty() || learning.isWrongLine(top.key) -> null
            partKey != null -> (if (learning.latest(partKey) == Answer.CORRECT) confirmed(match.legs, partKey) else ride(match.legs, alternatives = others(partKey)))
                .takeIf { !learning.isWrongLine(partKey) && top.key == all.first().key }
            // 自動の選び方と違う路線を選ぶのは、差がはっきりしているときだけ
            clear && match.isRail -> ride(top.option.legs, alternatives = others(top.key))
            else -> null
        }
        if (paint != null && !partial) return RailAnswer(paint)
        if (learning.latest(questionKey) == Answer.NOT_RAIL) return RailAnswer(
            paint, questionKey = questionKey,
            rejectedBy = ride(match.options.firstOrNull()?.legs ?: best) to learning.notRailIds(questionKey)
        )
        val asked = left.filter { !partial || paint == null || it.key == questionKey }
            // 通った道から離れた路線は、選び直すときだけ出す
            .filter { wrong.isNotEmpty() || learning.isWrongLine(top.key) || it.option !in match.elsewhere }
            // 前に間違いとした路線は出さない。ただし、それでもいちばんもっともらしいときは、初めに出す
            .let { found -> found.filter { it === found.first() || !learning.isWrongLine(it.key) } }
        return RailAnswer(paint, asked.take(RailMatcher.MAX_OPTIONS).map { it.option }, questionKey, if (wrong.isEmpty()) questionKey else "$questionKey-${m.start}")
    }

    /** @property score 学んだ重みを足した、もっともらしさ */
    private class Candidate(val option: RailOption, val key: String, val score: Double)

    fun records(network: RailNetwork, matches: List<RailTripMatch>, decisions: List<RailDecisionEntity>): RailRecords {
        val learning = RailLearning(network, decisions)
        val rides = mutableListOf<RailRide>()
        val questions = LinkedHashMap<String, MutableList<Pair<RailTripMatch, RailAnswer>>>()
        val rejected = LinkedHashMap<String, MutableList<Pair<RailRide, List<Long>>>>()
        for (m in matches.sortedByDescending { it.start }) {
            val answer = answer(network, m, learning)
            answer.ride?.let { rides += it }
            answer.rejectedBy?.let { rejected.getOrPut(answer.questionKey) { mutableListOf() } += it }
            if (answer.options.isNotEmpty()) questions.getOrPut(answer.questionId) { mutableListOf() } += m to answer
        }
        return RailRecords(
            lines = lines(network, rides),
            questions = questions.map { (id, group) ->
                RailQuestion(
                    group.first().second.questionKey, group.first().second.options,
                    group.map { (m, answer) -> RailRide(m.date, m.start, m.end, answer.options.first().legs) },
                    partial = group.first().second.ride != null, id = id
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
                else -> txt(R.string.label_with_description, short[i], span(options[i].legs))
            }
        }
    }

    /** 乗った駅と降りた駅（例: 藤沢 → 鎌倉）。[line] を渡すと、その路線の分だけにする */
    fun span(legs: List<RailLeg>, line: Int? = null): String {
        val own = legs.filter { line == null || it.line == line }
        return listOfNotNull(own.firstOrNull()?.from, own.lastOrNull()?.to).distinct().joinToString(" → ")
    }

    /** 乗った駅と降りた駅（[span] と同じ書き方）。両方とも分かり、違う駅のときだけ */
    fun ends(legs: List<RailLeg>): String? {
        val from = legs.firstOrNull()?.from
        val to = legs.lastOrNull()?.to
        return if (from == null || to == null || from == to) null else span(legs)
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
