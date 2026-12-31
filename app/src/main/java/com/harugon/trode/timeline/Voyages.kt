package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity

/**
 * 船での移動を見分ける
 *
 * 船は自転車や車と同じくらいの速さなので、速さでは分からない。岸から離れた海の上（[Shoreline]）を続けて通ったことで見分ける。
 * 橋と海底トンネルは [Shoreline] が除き、数え漏れた橋があっても渡りきる時間では足りないように、[MIN_SEA_MS] より長く続くことを求める。
 *
 * - 沖で位置が途切れても、途切れる前か後が海の上で、船で進める速さなら、1件の船にまとめる（沖には電波が届かないので、「記録なし」に分かれていた）
 * - 港を出てから着くまでを船にする。海の上の点から、陸に上がる点まで広げる
 * - 迷うときは船にしない（岸に近い航路・湖や川の船・位置が一度も取れなかった船は、手で直す）
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object Voyages {
    /** 船とみなすのに要る、海の上にいた時間（桜島のフェリーは15分で、沖にいるのは7分ほど） */
    const val MIN_SEA_MS = 5 * 60 * 1000L

    /** 船とみなすのに要る、海の上の点の数 */
    const val MIN_SEA_POINTS = 3

    /** 船とみなすのに要る、海の上での広がり（日本と、海岸線のデータの粗いほかの国。データにない小さな島の散歩を除く） */
    const val MIN_SPREAD_JAPAN_M = 800.0
    const val MIN_SPREAD_M = 3_000.0

    /** 船の速さの上限（いちばん速い高速船で 80〜90km/h） */
    const val MAX_KMH = 100.0

    /** 途切れた区間を、船が進んだとみなす最低の速さ（陸にいた長い空白を、船に含めない） */
    private const val MIN_GAP_KMH = 8.0

    /** 途中の港に寄ったときなどに、陸の上の点をはさんでも続きとみなす時間 */
    private const val MAX_CALL_MS = 5 * 60 * 1000L

    /** 船の前後に残る、これより短い切れ端は船に含める */
    private const val MIN_REST_MS = 3 * 60 * 1000L

    /** 港に入ってから着くまで（港を出るまで）とみなして船に含める、同じ移動の残りの長さ（海岸線のデータが粗く、港の中は陸に見えることがある） */
    private const val HARBOR_MS = 10 * 60 * 1000L
    private const val HARBOR_M = 3_000.0

    /** 海の上にいた日かを、この間隔で先に確かめる（陸の上だけの移動で、すべての点を調べない） */
    private const val SCAN_MS = 60 * 1000L

    /** 位置が途切れていた、日の外の点までの時間の上限（2泊の航路まで） */
    private const val MAX_SILENCE_MS = 48 * 60 * 60 * 1000L

    /** 滞在と滞在の間の移動・記録なしから、船の区間を取り出す（飛行機とみなした移動には触れない） */
    fun apply(segments: List<TimelineSegment>, shore: Shoreline = Shoreline.bundled): List<TimelineSegment> {
        val result = ArrayList<TimelineSegment>(segments.size)
        var i = 0
        while (i < segments.size) {
            if (!isGround(segments[i])) {
                result += segments[i++]
                continue
            }
            var end = i
            while (end < segments.size && isGround(segments[end])) end++
            result += split(segments.subList(i, end), segments.getOrNull(i - 1), segments.getOrNull(end), shore)
            i = end
        }
        return result
    }

    private fun isGround(segment: TimelineSegment) =
        segment is GapSegment || segment is TripSegment && segment.inference != TripInference.FLIGHT

    private fun split(group: List<TimelineSegment>, before: TimelineSegment?, after: TimelineSegment?, shore: Shoreline): List<TimelineSegment> {
        val points = ArrayList<LocationEntity>()
        fun add(p: LocationEntity?) {
            if (p != null && (points.isEmpty() || p.fixTime > points.last().fixTime)) points += p
        }
        // 記録なしから始まる・終わるときは、隣の区間の端の点も使う
        if (group.first() is GapSegment) add(before?.points?.lastOrNull())
        for (segment in group) segment.points.forEach(::add)
        if (group.last() is GapSegment) add(after?.points?.firstOrNull())

        val legs = legs(points, shore)
        if (legs.isEmpty()) return group
        val start = group.first().startTime
        val end = group.last().endTime
        val result = mutableListOf<TimelineSegment>()
        var time = start
        for ((index, leg) in legs.withIndex()) {
            var from = points[leg.first].fixTime.coerceIn(start, end)
            var to = points[leg.last].fixTime.coerceIn(start, end)
            harbor(group, from)?.let { if (from - it.startTime <= HARBOR_MS && length(it.points.filter { p -> p.fixTime <= from }) <= HARBOR_M) from = maxOf(it.startTime, time) }
            harbor(group, to)?.let { if (it.endTime - to <= HARBOR_MS && length(it.points.filter { p -> p.fixTime >= to }) <= HARBOR_M) to = it.endTime }
            if (from - time < MIN_REST_MS) from = time
            if (index == legs.lastIndex && end - to < MIN_REST_MS) to = end
            if (to <= time) continue
            result += cut(group, time, from)
            result += voyage(points.filter { it.fixTime in from..to }, from, to)
            time = to
        }
        return result + cut(group, time, end)
    }

    private val TimelineSegment.points: List<LocationEntity>
        get() = when (this) {
            is VisitSegment -> points
            is TripSegment -> points
            is GapSegment -> emptyList()
        }

    /** 船の端の時刻 [time] を途中に含む移動（端がもとの移動の境目なら null。船を降りて歩き出した移動などは、船に含めない） */
    private fun harbor(group: List<TimelineSegment>, time: Long): TripSegment? =
        group.firstNotNullOfOrNull { s -> (s as? TripSegment)?.takeIf { time > it.startTime && time < it.endTime } }

    /** [group] のうち [from]〜[to] の部分 */
    private fun cut(group: List<TimelineSegment>, from: Long, to: Long): List<TimelineSegment> = group.mapNotNull { segment ->
        val start = maxOf(segment.startTime, from)
        val end = minOf(segment.endTime, to)
        when {
            end <= start -> null
            segment is GapSegment -> GapSegment(start, end)
            segment !is TripSegment || start == segment.startTime && end == segment.endTime -> segment
            else -> {
                val points = segment.points.filter { it.fixTime in start..end }
                segment.copy(startTime = start, endTime = end, points = points, distanceMeters = length(points))
            }
        }
    }

    private fun voyage(points: List<LocationEntity>, from: Long, to: Long): TripSegment {
        val speeds = points.zipWithNext { a, b -> distance(a, b) / (maxOf(b.fixTime - a.fixTime, 1L) / 1000.0) }
        return TripSegment(
            startTime = from, endTime = to, mode = MovementMode.VEHICLE, points = points, distanceMeters = length(points),
            medianSpeedMps = if (speeds.isEmpty()) 0.0 else GeoMath.median(speeds), maxSpeedMps = speeds.maxOrNull() ?: 0.0,
            inference = TripInference.SHIP
        )
    }

    /** [points]（時刻順）のうち、船に乗っていた範囲（両端は、陸の点か範囲の端） */
    internal fun legs(points: List<LocationEntity>, shore: Shoreline): List<IntRange> {
        val sea = arrayOfNulls<Boolean>(points.size)
        fun offshore(i: Int): Boolean = sea[i] ?: shore.isOffshore(points[i].latitude, points[i].longitude).also { sea[i] = it }

        // 海の上の点が1つもない移動（ふだんの移動）は、まばらに調べただけで終える
        var checked = Long.MIN_VALUE / 2
        val any = points.indices.any { i ->
            (points[i].fixTime - checked >= SCAN_MS || i == points.lastIndex) && run { checked = points[i].fixTime; offshore(i) }
        }
        if (!any) return emptyList()

        fun ashore(i: Int) = !offshore(i) && shore.isAshore(points[i].latitude, points[i].longitude)
        /** 位置の途切れた2点の間を、船で進んだとみなせるか */
        fun sailed(i: Int): Boolean {
            val ms = points[i + 1].fixTime - points[i].fixTime
            return ms < TimelineConfig.INFER_MIN_GAP_MS || kmh(points[i], points[i + 1]) in MIN_GAP_KMH..MAX_KMH
        }

        val legs = mutableListOf<IntRange>()
        var i = 0
        while (i < points.size) {
            if (!offshore(i)) {
                i++
                continue
            }
            var first = i
            while (first > 0 && !ashore(first) && sailed(first - 1)) first--
            var last = i
            while (last < points.lastIndex) {
                val next = last + 1
                if (offshore(last) && offshore(next) && kmh(points[last], points[next]) <= MAX_KMH) last = next
                else if (!sailed(last)) break
                else if (!ashore(last) || last == i) last = next
                else {
                    // 陸に上がった。すぐまた海へ出たら、途中の港に寄っただけとみなす
                    val again = (next..points.lastIndex).firstOrNull { !ashore(it) || points[it].fixTime - points[last].fixTime > MAX_CALL_MS }
                    if (again == null || ashore(again) || (again..points.lastIndex).takeWhile { !ashore(it) }.none(::offshore)) break
                    last = again
                }
            }
            // 前の船とつながっていれば1つにする
            val joined = legs.lastOrNull()?.takeIf { it.last >= first }
            if (joined != null) legs.removeAt(legs.lastIndex)
            legs += (joined?.first ?: first)..last
            i = last + 1
        }
        return legs.filter { isVoyage(points, it, shore, ::offshore) }
    }

    private fun isVoyage(points: List<LocationEntity>, leg: IntRange, shore: Shoreline, offshore: (Int) -> Boolean): Boolean {
        val sea = leg.filter(offshore)
        if (sea.size < MIN_SEA_POINTS) return false
        var ms = 0L
        var meters = 0.0
        for (i in leg.first until leg.last) {
            val silent = points[i + 1].fixTime - points[i].fixTime >= TimelineConfig.INFER_MIN_GAP_MS
            // 沖で途切れ、次は港だったときも、その間は海の上にいた
            if (if (silent) offshore(i) || offshore(i + 1) else offshore(i) && offshore(i + 1)) {
                ms += points[i + 1].fixTime - points[i].fixTime
                meters += distance(points[i], points[i + 1])
            }
        }
        val origin = points[sea.first()]
        val spread = sea.maxOf { distance(origin, points[it]) }
        val enough = if (shore.aroundJapan(origin.latitude, origin.longitude)) MIN_SPREAD_JAPAN_M else MIN_SPREAD_M
        return ms >= MIN_SEA_MS && spread >= enough && meters / ms * 3_600 <= MAX_KMH
    }

    /**
     * 位置の途切れた2点の間を、船で進んでいたかもしれないか（1日の計算に、日の外の点を足すかを決める。[Flights.withEdges]）
     *
     * 夜のフェリーでは、沖で途切れた位置が、次の日の港まで取れないことがある。
     */
    fun mayBeAtSea(a: LocationEntity, b: LocationEntity, shore: Shoreline = Shoreline.bundled): Boolean =
        b.fixTime - a.fixTime in TimelineConfig.INFER_MIN_GAP_MS..MAX_SILENCE_MS && kmh(a, b) in MIN_GAP_KMH..MAX_KMH &&
            (shore.isOffshore(a.latitude, a.longitude) || shore.isOffshore(b.latitude, b.longitude))

    private fun length(points: List<LocationEntity>): Double = points.zipWithNext(::distance).sum()
    private fun distance(a: LocationEntity, b: LocationEntity) = GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude)
    private fun kmh(a: LocationEntity, b: LocationEntity) = distance(a, b) / maxOf(b.fixTime - a.fixTime, 1L) * 3_600
}
