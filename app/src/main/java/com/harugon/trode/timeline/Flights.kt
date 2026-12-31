package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import kotlin.math.abs

/**
 * 飛行機での移動を見分ける
 *
 * 機内モードにしたかは手がかりにしない（切らずに乗る人も、いつも切っている人もいる）。飛んでいる間は位置が取れないことが多いので、
 * 位置の途切れた前後の2点が、地上の乗り物では届かない離れ方をしているかを見る。窓側の席などで飛行中の位置が取れたときも、同じ速さで見分ける。
 *
 * 飛んだとみなすのは、[MIN_DISTANCE_M] 以上離れた2点の間を、次のどれかで進んだとき（速さは直線距離で測るので、実際より遅めに出る）。
 * - 時速 [FLIGHT_KMH] km 以上（いちばん速い新幹線でも、駅の間の平均は 270km ほど）
 * - 両端が空港で、飛ぶ時間（時速 [AIRPORT_AIR_KMH] km）に地上の時間（[AIRPORT_GROUND_MS]）を足した長さに収まる（短い国内線は、搭乗や
 *   待ち時間を含めると平均が 350km に届かない）。平均の速さだけで決めると、羽田から新幹線で博多（福岡空港から約3km）へ行き、
 *   途中の位置がまったく取れなかった移動（平均 154km）と、近い離島への便が見分けられない
 * - 途切れている間の気圧が、前後の地上よりずっと低く（[CABIN_DROP_HPA]。機内の気圧は高さ2000m ほど）、時速 [SUPPORTED_KMH] km 以上
 * - [LONG_DISTANCE_M] 以上離れていて、時速 [SUPPORTED_KMH] km 以上（端末の電源を長く切っていた長距離便。この距離を、この速さで走り続ける列車はない）
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object Flights {
    /** 飛行機とみなす平均の速さ（リプレイ・地図の集計でも同じ値を使う） */
    const val FLIGHT_KMH = 350.0

    /** 両端が空港のときに見込む、飛んでいる間の速さ（上昇・下降を含む） */
    const val AIRPORT_AIR_KMH = 500.0

    /** 両端が空港のときに見込む、位置の取れない地上の時間（搭乗してから離陸するまでと、着陸してから降りるまで） */
    const val AIRPORT_GROUND_MS = 75 * 60_000L

    /** 気圧か距離の裏付けがあるときに、飛行機とみなす速さ */
    const val SUPPORTED_KMH = 100.0

    /** これより速い2点は、位置の誤り（超音速の旅客機は飛んでいない。追い風の強い日でも時速1200km ほど） */
    const val MAX_KMH = 1_300.0

    const val MIN_DISTANCE_M = 100_000.0
    const val LONG_DISTANCE_M = 3_000_000.0

    /** 空港にいるとみなす、空港の中心からの距離（大きな空港の端の滑走路・ターミナルまで。博多駅と福岡空港の中心が約 2.9km なので、これだけでは決めない） */
    const val AIRPORT_RADIUS_M = 5_000.0

    /** 機内とみなす、前後の地上からの気圧の下がり方（hPa。高さで約 900m） */
    const val CABIN_DROP_HPA = 100.0

    /** 位置の取れている間に、続けて飛んでいるとみなす速さ（新幹線もこの速さで走るので、これだけでは飛行機にしない） */
    private const val CRUISE_KMH = 250.0

    /** 離陸の直後・着陸の前とみなす速さ（旅客機が離着陸するのは時速 220〜300km） */
    private const val APPROACH_KMH = 150.0

    /** 着陸してから（離陸する前に）空港の中を走る時間の上限 */
    private const val TAXI_MS = 30 * 60_000L

    /** 飛び立ってから・降りる前の、位置の取れなかった区間の長さの上限 */
    private const val CLIMB_MS = 60 * 60_000L

    /** 止まったとみなす速さ */
    private const val STILL_KMH = 7.0

    /** 行ってすぐ同じ所に戻る「往復」を、位置の跳びとみなす時間（折り返しの便でも、これより長く地上にいる） */
    private const val BOUNCE_MS = 30 * 60_000L

    /** 1回の飛行（[from]〜[to] 番目の点） */
    data class Leg(val from: Int, val to: Int)

    /** [a] から [b] への平均の速さ（km/h。直線距離） */
    private fun speed(a: LocationEntity, b: LocationEntity): Double =
        if (b.fixTime <= a.fixTime) 0.0 else distance(a, b) / (b.fixTime - a.fixTime) * 3_600.0

    private fun distance(a: LocationEntity, b: LocationEntity) = GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude)

    private fun airport(p: LocationEntity): Airport? = Airports.bundled.near(p.latitude, p.longitude, AIRPORT_RADIUS_M)

    /**
     * 位置の途切れた [a] と [b] の間に飛んだかもしれないか（日の外にある続きの点を読むかを決める。飛んだと決めるのは [isFlight]）
     */
    fun mayBeFlight(a: LocationEntity, b: LocationEntity): Boolean =
        distance(a, b) >= MIN_DISTANCE_M && speed(a, b) in SUPPORTED_KMH..MAX_KMH

    /** 飛んでいる間の時間の見込み（両端が空港のとき） */
    private fun airTime(a: LocationEntity, b: LocationEntity): Double = distance(a, b) / 1_000 / AIRPORT_AIR_KMH * 3_600_000

    /** 位置の途切れた [a] と [b] の間を飛んだとみなすか */
    internal fun isFlight(a: LocationEntity, b: LocationEntity, pressure: PressureEvidence?): Boolean {
        if (b.fixTime - a.fixTime < TimelineConfig.INFER_MIN_GAP_MS || !mayBeFlight(a, b)) return false
        val kmh = speed(a, b)
        return kmh >= FLIGHT_KMH ||
            distance(a, b) >= LONG_DISTANCE_M ||
            pressure?.dropDuring(a.fixTime, b.fixTime)?.let { it >= CABIN_DROP_HPA } == true ||
            (b.fixTime - a.fixTime <= airTime(a, b) + AIRPORT_GROUND_MS && airport(a) != null && airport(b) != null)
    }

    /** 飛んだと分かった区間（離着陸の前後は含まない。重ならず、時刻順） */
    private fun cores(points: List<LocationEntity>, pressure: PressureEvidence?): List<Leg> {
        val cores = mutableListOf<Leg>()
        var i = 0
        while (i < points.lastIndex) {
            var to = i
            var certain = false
            while (to < points.lastIndex) {
                val flown = isFlight(points[to], points[to + 1], pressure)
                if (!flown && speed(points[to], points[to + 1]) !in CRUISE_KMH..MAX_KMH) break
                certain = certain || flown
                to++
            }
            if (to == i) {
                i++
                continue
            }
            if (distance(points[i], points[to]) >= MIN_DISTANCE_M && (certain || speed(points[i], points[to]) >= FLIGHT_KMH)) cores += Leg(i, to)
            i = to
        }
        return cores
    }

    /**
     * 遠くへ跳んですぐ戻った「往復」の時間（飛んだのではなく、位置の誤り）
     *
     * 跳んだ先に数分いると滞在として分かれ、行きと帰りが別の移動になる。滞在で分ける前の、1日分の点 [points] で調べて [legs] に渡す。
     */
    fun bounces(points: List<LocationEntity>, pressure: PressureEvidence?): List<LongRange> =
        cores(points, pressure).zipWithNext().filter { (a, b) ->
            points[b.from].fixTime - points[a.to].fixTime <= BOUNCE_MS && distance(points[a.from], points[b.to]) < AIRPORT_RADIUS_M
        }.map { (a, b) -> points[a.from].fixTime..points[b.to].fixTime }

    /** 時刻順の点 [points] の中の飛行（重ならず、時刻順）。[bounces] は位置の誤りとみなす時間 */
    fun legs(points: List<LocationEntity>, pressure: PressureEvidence?, bounces: List<LongRange> = emptyList()): List<Leg> {
        val cores = cores(points, pressure)
        if (cores.isEmpty()) return cores
        val legs = mutableListOf<Leg>()
        for (core in cores) {
            if (bounces.any { points[core.from].fixTime >= it.first && points[core.to].fixTime <= it.last }) continue
            // 前の飛行の範囲には重ねない（乗り継ぎ）
            val first = legs.lastOrNull()?.to ?: 0
            val from = extend(points, core.from, first, -1)
            val to = extend(points, core.to, points.lastIndex, 1)
            legs += Leg(from, to)
        }
        return legs
    }

    /**
     * 飛んだと分かった区間の端 [edge] を、離陸・着陸の前後まで広げる（[step] が 1 なら着陸の側、-1 なら離陸の側。[limit] まで）
     *
     * 1. 離着陸の速さで動いている間（着陸の前は、機内でも位置が取れることが多い）
     * 2. 空港の中を走っている間。移動がそのまま空港の外へ続くとき（空港の滞在が見つからなかったとき）は、止まったところまでにして、
     *    空港からの電車や車を飛行機に含めない
     */
    private fun extend(points: List<LocationEntity>, edge: Int, limit: Int, step: Int): Int {
        fun speedTo(k: Int): Double = if (step > 0) speed(points[k], points[k + 1]) else speed(points[k - 1], points[k])
        fun gapTo(k: Int): Long = abs(points[k + step].fixTime - points[k].fixTime)
        var at = edge
        while (at != limit) {
            val next = points[at + step]
            val flown = speedTo(at) in APPROACH_KMH..MAX_KMH
            // 空の上の点と空港との間が途切れていれば、その間も飛んでいた（上昇・下降と、空港の中の移動で平均は遅くなる）
            val reachesAirport = gapTo(at) in TimelineConfig.INFER_MIN_GAP_MS..CLIMB_MS &&
                distance(points[at], next) > AIRPORT_RADIUS_M && airport(points[at]) == null && airport(next) != null
            if (!flown && !reachesAirport) break
            at += step
        }
        val ground = at
        fun nearby(k: Int) = distance(points[ground], points[k]) <= AIRPORT_RADIUS_M && abs(points[k].fixTime - points[ground].fixTime) <= TAXI_MS
        var last = ground
        while (last != limit && nearby(last + step)) last += step
        if (last == limit) return limit
        // 空港の外へ続く移動は、最初に止まったところで切る
        var k = ground
        while (k != last) {
            if (speedTo(k) < STILL_KMH) return k
            k += step
        }
        return ground
    }

    /**
     * 1日の計算のために読んだ位置 [locations]（[loadStart]〜[loadEnd]）に、その外で飛行機・船に乗っていた続きの点を足す
     *
     * 日の前後の余裕（TimelineConfig.DAY_LOOKBACK_MS・DAY_LOOKAHEAD_MS）より長い便では、離陸の前か着陸の後の点が範囲に入らず、
     * 飛んだことが分からない。範囲のすぐ外の点を1つだけ見て、飛んだかもしれない離れ方のときだけ足す（ふだんの日の計算は変えない）。
     *
     * @param before その時刻より前の、いちばん新しい点を読む
     * @param after その時刻より後の、いちばん古い点を読む
     */
    suspend fun withEdges(
        locations: List<LocationEntity>,
        loadStart: Long,
        loadEnd: Long,
        before: suspend (Long) -> LocationEntity?,
        after: suspend (Long) -> LocationEntity?
    ): List<LocationEntity> {
        val recorded = locations.filter { !it.isImported }
        val first = recorded.minByOrNull { it.fixTime } ?: return locations
        val last = recorded.maxBy { it.fixTime }
        val previous = before(loadStart).takeIf { it != null && (mayBeFlight(it, first) || Voyages.mayBeAtSea(it, first)) }
        val next = after(loadEnd).takeIf { it != null && (mayBeFlight(last, it) || Voyages.mayBeAtSea(last, it)) }
        return if (previous == null && next == null) locations else listOfNotNull(previous) + locations + listOfNotNull(next)
    }
}
