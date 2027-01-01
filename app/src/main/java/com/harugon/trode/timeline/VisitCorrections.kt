package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.VisitCorrectionEntity
import kotlin.math.max
import kotlin.math.min

/**
 * ユーザーによる滞在の修正をタイムラインに重ねる
 *
 * 修正は「[startTime]〜[endTime] は1つの滞在」という時刻の範囲で持つ（VisitCorrectionEntity）。
 * 分ける・つなげる・時刻を直す・別の場所にする、はすべてこの形になる。
 * 判定（TimelineEngine）の出力から修正の範囲をくり抜き、そこに1つの滞在を置く:
 * - 範囲に入る移動・記録なしは消え、はみ出した部分だけ残る（移動の経路と距離は残った部分で測り直す）
 * - 直した滞在（範囲が丸ごと覆う滞在がなければ、範囲と最も重なる滞在）は「修正した滞在になった」とみなし、
 *   はみ出した部分は隣の移動・記録なしに含める（到着を 9:00 → 9:10 に直したら、9:00〜9:10 は前の移動になる）
 * - 範囲が丸ごと覆う滞在があるとき、一部だけ覆われた隣の滞在は、はみ出した部分を滞在として残す
 *   （前の滞在の終わりを延ばしたら、次の滞在の始まりが遅れる。延ばした分が次の滞在の大半でも、次の滞在は消えない）
 * - 今いる滞在の切れ端は、どこにも含められなくても記録なしにしない（今いる場所が分からなくなるため）
 * - 修正した滞在の中心は、範囲に入る滞在の点から求める（なければ範囲内のすべての点から）
 * - 置き換わった滞在の切れ端は、すべての修正を当て終えてから隣の移動・記録なしに含める
 *   （分けたときの後半のように、切れ端が次の修正の範囲に入ることがある。先に記録なしにすると点が失われる）
 *
 * 「この範囲は移動」とした修正（asTrip）では、範囲の滞在をやめて移動の一部にする（移動・記録なしはそのまま）:
 * - 前後のどちらかの移動に含める。乗り物とそうでない移動に挟まれていれば、乗り物でない方（乗る前・降りた後の待ち時間とみなす）
 * - どちらの隣も移動でなければ、徒歩の移動にする（移動だと分かっているので、記録なしにはしない）。推定した移動（地下など）には含めない
 * - 移動の距離には、滞在の始めと終わりの位置の差だけを足す（止まっていた間の GPS の揺れを、歩いた距離にしない）
 * - 判定が変わって長い滞在の一部になっていたら、範囲の外は滞在のまま残す。今いる滞在も、範囲の後ろは残す
 * - 滞在がなくなって同じ手段の移動が並んだら、1つの移動として表示する（[finishTrips]）
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object VisitCorrections {

    /** これより短い切れ端は残さない */
    const val MIN_FRAGMENT_MS = 60 * 1000L

    /** 保存した日を読むとき、滞在が修正の範囲とこれ以上重なれば、直した滞在の印を付ける（flag） */
    const val REPLACE_RATIO = 0.5

    /** 中心を求めるのに使う点の精度の上限（メートル） */
    private const val CENTER_MAX_ACCURACY_M = 100f

    /**
     * @param segments エンジンの出力（時刻順）
     * @param rangeStart / rangeEnd 表示する日の範囲（修正はこの範囲に切り詰める）
     */
    fun apply(
        segments: List<TimelineSegment>,
        corrections: List<VisitCorrectionEntity>,
        rangeStart: Long,
        rangeEnd: Long
    ): List<TimelineSegment> {
        if (corrections.isEmpty()) return segments
        var parts: List<Part> = segments.sortedBy { it.startTime }.map { Part.Seg(it) }
        for (range in resolve(segments, corrections, rangeStart, rangeEnd)) {
            parts = if (range.asTrip) parts.flatMap { release(it, range) } else carve(parts, range)
        }
        return absorbFillers(moveIntoTrips(parts))
    }

    /**
     * 移動の一部にした滞在の前後の、同じ手段の移動をつなぎ、滞在を含む移動に印を付ける
     *
     * 移動手段の修正（ModeCorrections）を重ねた後に行う。先につなぐと、片方だけにした修正がもう片方にも当てはまってしまう。
     * まとめるのは表示だけで、保存する判定は別々のままにする。推定した移動（地下など）は、推定の表示を消さないようまとめない。
     */
    fun finishTrips(entries: List<TimelineEntry>, corrections: List<VisitCorrectionEntity>): List<TimelineEntry> {
        val ranges = corrections.filter { it.asTrip }
        if (ranges.isEmpty()) return entries
        val result = mutableListOf<TimelineEntry>()
        for (entry in entries) {
            val trip = (entry.segment as? TripSegment)?.let { t ->
                t.copy(hasFormerStay = ranges.any { min(t.endTime, it.endTime) - max(t.startTime, it.startTime) >= MIN_FRAGMENT_MS })
            }
            val last = result.lastOrNull()?.segment as? TripSegment
            when {
                trip == null -> result += entry
                last != null && isOneTrip(last, trip, ranges) -> result[result.lastIndex] = entry.copy(
                    segment = ModeCorrections.merge(last, trip).copy(isCorrected = last.isCorrected || trip.isCorrected, hasFormerStay = true)
                )
                else -> result += entry.copy(segment = trip)
            }
        }
        return result
    }

    /** 間にあった滞在をやめたので、続いた1つの移動とみなせるか（判定し直して滞在の端がずれると、境目が範囲の外に出る。[release] で含めるのは範囲の長さまで） */
    private fun isOneTrip(a: TripSegment, b: TripSegment, ranges: List<VisitCorrectionEntity>): Boolean =
        a.isSameRide(b) && !isCarAndBus(a, b) && a.inference == null && b.inference == null && b.startTime - a.endTime < MIN_FRAGMENT_MS &&
                ranges.any {
                    val slack = max(MIN_FRAGMENT_MS, it.endTime - it.startTime)
                    a.endTime >= it.startTime - slack && b.startTime <= it.endTime + slack
                }

    /** 車とバスに直し分けた移動か（統計ではどちらも車なので、[TripSegment.isSameRide] では分かれない） */
    private fun isCarAndBus(a: TripSegment, b: TripSegment): Boolean =
        a.correctedKind != null && b.correctedKind != null && a.correctedDetail != b.correctedDetail

    /**
     * 保存した日を読むとき、修正した滞在に印を付ける（保存した判定には修正が反映済み。印と、ユーザーが選んだ滞在先かどうかは保存しない）
     */
    fun flag(entries: List<TimelineEntry>, corrections: List<VisitCorrectionEntity>): List<TimelineEntry> {
        val stays = corrections.filterNot { it.asTrip }
        if (stays.isEmpty()) return entries
        return entries.map { entry ->
            val visit = entry.segment as? VisitSegment ?: return@map entry
            val correction = stays.firstOrNull { c ->
                val overlap = min(visit.endTime, c.endTime) - max(visit.startTime, c.startTime)
                overlap > 0 && overlap >= min(visit.durationMs, c.endTime - c.startTime) * REPLACE_RATIO ||
                        (c.openEnd && visit.startTime == c.startTime)
            }
            if (correction != null) entry.copy(segment = visit.copy(isCorrected = true, placeId = correction.placeId)) else entry
        }
    }

    /** 修正の範囲（進行中の滞在の修正は、滞在が続いている分だけ伸ばす。重なりは先の修正を優先） */
    private data class Range(val start: Long, val end: Long, val placeId: Long?, val asTrip: Boolean)

    private fun resolve(
        segments: List<TimelineSegment>,
        corrections: List<VisitCorrectionEntity>,
        rangeStart: Long,
        rangeEnd: Long
    ): List<Range> {
        val ranges = mutableListOf<Range>()
        var lastEnd = Long.MIN_VALUE
        for (c in corrections.sortedBy { it.startTime }) {
            var end = c.endTime
            if (c.openEnd) {
                // 修正したときに続いていた滞在が、まだ続いていれば終わりを伸ばす
                segments.filterIsInstance<VisitSegment>()
                    .firstOrNull { it.startTime <= end && it.endTime >= end }
                    ?.let { end = max(end, it.endTime) }
            }
            val start = max(max(c.startTime, rangeStart), lastEnd)
            end = min(end, rangeEnd)
            if (end - start < MIN_FRAGMENT_MS) continue
            ranges += Range(start, end, c.placeId, c.asTrip)
            lastEnd = end
        }
        return ranges
    }

    /**
     * くり抜いている途中の区間: 判定の区間か、置き換わった滞在の切れ端
     * （切れ端はすべての修正を当て終えてから、隣の移動・記録なしに含める。含められなければ記録なしにする）
     *
     * @property ongoing 切れ端が進行中の滞在の終わりの部分か（次の修正で滞在に戻ったとき、進行中の印を引き継ぐ）
     * @property moved ユーザーが移動の一部にした滞在か（記録なしに含めず、必ず移動にする）
     */
    private sealed interface Part {
        val startTime: Long
        val endTime: Long

        data class Seg(val segment: TimelineSegment) : Part {
            override val startTime get() = segment.startTime
            override val endTime get() = segment.endTime
        }

        data class Filler(
            override val startTime: Long,
            override val endTime: Long,
            val points: List<LocationEntity>,
            val ongoing: Boolean = false,
            val moved: Boolean = false
        ) : Part
    }

    /** [p] のうち、移動の一部にする範囲 [range] に入る滞在を、切れ端にする（移動・記録なしは変えない） */
    private fun release(p: Part, range: Range): List<Part> {
        val from = max(p.startTime, range.start)
        val to = min(p.endTime, range.end)
        val visit = (p as? Part.Seg)?.segment as? VisitSegment
        if (to - from < MIN_FRAGMENT_MS || (visit == null && p !is Part.Filler)) return listOf(p)
        val ongoing = visit?.isOngoing ?: (p as Part.Filler).ongoing
        // 今いる場所が分からなくなるので、続いている滞在の終わりまでは移動にしない
        if (ongoing && p.endTime - to < MIN_FRAGMENT_MS) return listOf(p)
        val points = visit?.points ?: (p as Part.Filler).points
        // 滞在の大半が範囲に入れば、判定し直して境目がずれただけなので、はみ出した分も含めて移動にする
        val whole = visit != null && !ongoing && to - from >= visit.durationMs * REPLACE_RATIO
        val start = if (whole || from - p.startTime < MIN_FRAGMENT_MS) p.startTime else from
        val end = if (whole || p.endTime - to < MIN_FRAGMENT_MS) p.endTime else to
        return listOfNotNull(
            pieceOf(p, p.startTime, start, replaced = false),
            Part.Filler(start, end, points.filter { it.fixTime in start..end }, moved = true),
            pieceOf(p, end, p.endTime, replaced = false)
        )
    }

    /** 移動の一部にした滞在を、隣の移動に含める（どちらの隣も移動でなければ、徒歩の移動にする） */
    private fun moveIntoTrips(parts: List<Part>): List<Part> {
        if (parts.none { it is Part.Filler && it.moved }) return parts
        // 続いた切れ端は1つにしてから、行き先を決める
        val joined = mutableListOf<Part>()
        for (p in parts) {
            val last = joined.lastOrNull()
            if (p is Part.Filler && last is Part.Filler && !p.ongoing && (p.moved || last.moved)) {
                joined[joined.lastIndex] = last.copy(endTime = p.endTime, points = last.points + p.points, moved = true)
            } else joined += p
        }
        val result = mutableListOf<Part>()
        var i = 0
        while (i < joined.size) {
            val p = joined[i++]
            if (p !is Part.Filler || !p.moved) {
                result += p
                continue
            }
            val before = measuredTrip(result.lastOrNull())
            val after = measuredTrip(joined.getOrNull(i))
            when {
                before != null && !(after != null && before.mode == MovementMode.VEHICLE && after.mode != MovementMode.VEHICLE) -> {
                    val lastTime = before.points.lastOrNull()?.fixTime ?: Long.MIN_VALUE
                    result[result.lastIndex] = Part.Seg(
                        before.copy(
                            endTime = p.endTime, points = before.points + p.points.filter { it.fixTime > lastTime },
                            distanceMeters = before.distanceMeters + advanced(p.points), isOngoing = false
                        )
                    )
                }
                after != null -> {
                    val firstTime = after.points.firstOrNull()?.fixTime ?: Long.MAX_VALUE
                    result += Part.Seg(
                        after.copy(
                            startTime = p.startTime, points = p.points.filter { it.fixTime < firstTime } + after.points,
                            distanceMeters = after.distanceMeters + advanced(p.points)
                        )
                    )
                    i++
                }
                else -> {
                    val distance = advanced(p.points)
                    val speed = distance / ((p.endTime - p.startTime) / 1000.0)
                    result += Part.Seg(TripSegment(p.startTime, p.endTime, MovementMode.WALKING, p.points, distance, speed, speed))
                }
            }
        }
        return result
    }

    /** 測った移動か（推定した移動に含めると、待っていた時間まで推定になる） */
    private fun measuredTrip(p: Part?): TripSegment? = ((p as? Part.Seg)?.segment as? TripSegment)?.takeIf { it.inference == null }

    /**
     * 滞在としていた間に進んだ距離（始めと終わりの位置を結んだ長さ）
     *
     * 移動と同じように経路の長さで測ると、止まっていた間の GPS の揺れがたまる（街中の50分で1kmを超える）。
     */
    private fun advanced(points: List<LocationEntity>): Double =
        if (points.isEmpty()) 0.0 else points.first().let { a -> points.last().let { b -> GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude) } }

    private fun carve(parts: List<Part>, range: Range): List<Part> {
        val before = mutableListOf<Part>()
        val after = mutableListOf<Part>()
        val covered = mutableListOf<Part>()
        for (p in parts) {
            when {
                p.endTime <= range.start -> before += p
                p.startTime >= range.end -> after += p
                else -> covered += p
            }
        }

        val replaced = replacedVisit(covered, range)

        // くり抜いた残り（範囲の前と後）
        val leftPieces = mutableListOf<Part>()
        val rightPieces = mutableListOf<Part>()
        for (p in covered) {
            val isReplaced = p is Part.Seg && p.segment === replaced
            if (p.startTime < range.start) pieceOf(p, p.startTime, range.start, isReplaced)?.let { leftPieces += it }
            if (p.endTime > range.end) pieceOf(p, range.end, p.endTime, isReplaced)?.let { rightPieces += it }
        }
        return before + leftPieces + Part.Seg(correctedVisit(range, covered)) + rightPieces + after
    }

    /**
     * 修正した滞在に置き換わる滞在（はみ出した部分を滞在として残さない滞在）
     *
     * 範囲が丸ごと覆う滞在があれば、それが直した滞在（つなげた・延ばした）で、一部だけ覆われた滞在は隣の滞在にすぎない。
     * 丸ごと覆う滞在がなければ（到着を遅らせた・分けた）、範囲と最も重なる滞在を直した。
     */
    private fun replacedVisit(covered: List<Part>, range: Range): VisitSegment? {
        val visits = covered.filterIsInstance<Part.Seg>().map { it.segment }.filterIsInstance<VisitSegment>()
        if (visits.any { it.startTime >= range.start && it.endTime <= range.end }) return null
        return visits.maxByOrNull { overlap(it, range) }
    }

    /** [p] の [start]〜[end] の部分（置き換わった滞在は切れ端にする。短すぎれば null） */
    private fun pieceOf(p: Part, start: Long, end: Long, replaced: Boolean): Part? {
        if (end - start < MIN_FRAGMENT_MS) return null
        return when (p) {
            is Part.Filler -> p.copy(
                startTime = start,
                endTime = end,
                points = p.points.filter { it.fixTime in start..end },
                ongoing = p.ongoing && end == p.endTime
            )
            is Part.Seg -> {
                val piece = piece(p.segment, start, end) ?: return null
                if (replaced && piece is VisitSegment) Part.Filler(piece.startTime, piece.endTime, piece.points, piece.isOngoing)
                else Part.Seg(piece)
            }
        }
    }

    /**
     * 残った切れ端を隣の移動・記録なしに含め、含められなければ記録なしにする
     *
     * ただし今いる滞在の切れ端は、点があれば進行中の滞在に戻す（今いる場所を記録なしにしない）。
     */
    private fun absorbFillers(parts: List<Part>): List<TimelineSegment> {
        val result = mutableListOf<Part>()
        parts.forEach { appendAbsorbing(result, it) }
        return result.map {
            when (it) {
                is Part.Seg -> it.segment
                is Part.Filler -> {
                    val c = if (it.ongoing) center(it.points) else null
                    if (c != null) {
                        VisitSegment(it.startTime, it.endTime, c.first, c.second, radius(c, it.points), it.points, isOngoing = true)
                    } else {
                        GapSegment(it.startTime, it.endTime)
                    }
                }
            }
        }
    }

    /** 末尾に足す。切れ端は隣の移動・記録なしに含める */
    private fun appendAbsorbing(result: MutableList<Part>, p: Part) {
        val last = result.lastOrNull()
        val lastSeg = (last as? Part.Seg)?.segment
        when {
            p is Part.Filler && lastSeg is TripSegment -> {
                val lastTime = lastSeg.points.lastOrNull()?.fixTime ?: Long.MIN_VALUE
                result[result.lastIndex] = Part.Seg(
                    lastSeg.copy(endTime = p.endTime, points = lastSeg.points + p.points.filter { it.fixTime > lastTime }, isOngoing = false)
                )
            }
            p is Part.Filler && lastSeg is GapSegment ->
                result[result.lastIndex] = Part.Seg(lastSeg.copy(endTime = p.endTime))
            p is Part.Filler && last is Part.Filler ->
                result[result.lastIndex] = last.copy(endTime = p.endTime, points = last.points + p.points)
            p is Part.Seg && last is Part.Filler && p.segment is TripSegment -> {
                val trip = p.segment
                val firstTime = trip.points.firstOrNull()?.fixTime ?: Long.MAX_VALUE
                result[result.lastIndex] = Part.Seg(
                    trip.copy(startTime = last.startTime, points = last.points.filter { it.fixTime < firstTime } + trip.points)
                )
            }
            p is Part.Seg && last is Part.Filler && p.segment is GapSegment ->
                result[result.lastIndex] = Part.Seg(p.segment.copy(startTime = last.startTime))
            else -> result += p
        }
    }

    /** [s] の [start]〜[end] の部分（短すぎれば null） */
    private fun piece(s: TimelineSegment, start: Long, end: Long): TimelineSegment? {
        if (end - start < MIN_FRAGMENT_MS) return null
        return when (s) {
            is VisitSegment -> {
                val points = s.points.filter { it.fixTime in start..end }
                s.copy(startTime = start, endTime = end, points = points, isOngoing = s.isOngoing && end == s.endTime)
            }
            is TripSegment -> {
                val points = s.points.filter { it.fixTime in start..end }
                val distance = if (points.size >= 2) pathLength(points) else s.distanceMeters * (end - start) / max(1L, s.durationMs)
                s.copy(
                    startTime = start,
                    endTime = end,
                    points = points,
                    distanceMeters = distance,
                    maxSpeedMps = s.maxSpeedMps,
                    isOngoing = s.isOngoing && end == s.endTime
                )
            }
            is GapSegment -> s.copy(startTime = start, endTime = end)
        }
    }

    /** 修正の範囲を1つの滞在にする（置き換わった滞在の切れ端の点も、滞在の点として使う） */
    private fun correctedVisit(range: Range, coveredParts: List<Part>): VisitSegment {
        val covered = coveredParts.filterIsInstance<Part.Seg>().map { it.segment }
        val fillers = coveredParts.filterIsInstance<Part.Filler>()
        val inRange = { p: LocationEntity -> p.fixTime in range.start..range.end }
        val visitPoints = (covered.filterIsInstance<VisitSegment>().flatMap { it.points } + fillers.flatMap { it.points })
            .filter(inRange)
        val allPoints = (visitPoints + covered.filterIsInstance<TripSegment>().flatMap { it.points.filter(inRange) })
            .distinctBy { it.fixTime }
            .sortedBy { it.fixTime }
        val centerSource = visitPoints.ifEmpty { allPoints }
        val center = center(centerSource)
            // 点がない（記録なしの範囲だけを直した）ときは、重なる滞在の中心を使う
            ?: covered.filterIsInstance<VisitSegment>().maxByOrNull { overlap(it, range) }?.let { it.latitude to it.longitude }
            ?: allPoints.lastOrNull()?.let { it.latitude to it.longitude }
            ?: (Double.NaN to Double.NaN)
        val radius = if (center.first.isNaN()) 0.0 else radius(center, centerSource)
        val ongoing = covered.any { it.isOngoingAt(range.end) } || fillers.any { it.ongoing && it.endTime == range.end }
        return VisitSegment(
            startTime = range.start,
            endTime = range.end,
            latitude = center.first,
            longitude = center.second,
            radiusMeters = radius,
            points = allPoints,
            isOngoing = ongoing,
            placeId = range.placeId,
            isCorrected = true
        )
    }

    private fun TimelineSegment.isOngoingAt(end: Long): Boolean = when (this) {
        is VisitSegment -> isOngoing && endTime == end
        is TripSegment -> isOngoing && endTime == end
        else -> false
    }

    /** 精度の良い点の平均（なければ null） */
    private fun center(points: List<LocationEntity>): Pair<Double, Double>? {
        val good = points.filter { (it.accuracy ?: 0f) <= CENTER_MAX_ACCURACY_M }.ifEmpty { points }
        if (good.isEmpty()) return null
        return good.sumOf { it.latitude } / good.size to GeoMath.meanLongitude(good.map { it.longitude })
    }

    /** 中心から点までの距離の80パーセンタイル（点の広がり） */
    private fun radius(center: Pair<Double, Double>, points: List<LocationEntity>): Double {
        val distances = points.map { GeoMath.distance(center.first, center.second, it.latitude, it.longitude) }.sorted()
        return if (distances.isEmpty()) 0.0 else GeoMath.percentile(distances, 0.8)
    }

    private fun pathLength(points: List<LocationEntity>): Double =
        points.zipWithNext { a, b -> GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude) }.sum()

    private fun overlap(s: TimelineSegment, range: Range): Long =
        max(0L, min(s.endTime, range.end) - max(s.startTime, range.start))
}
