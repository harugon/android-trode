package com.harugon.trode.timeline

import com.harugon.trode.data.local.VisitEntity

/**
 * 日付の変わり目で切った滞在の、前の日・次の日への続き
 *
 * @property from 前の日から続いているとき、本当の始まり（この日に始まったなら null）
 * @property to 次の日へ続いているとき、分かっている終わり（この日のうちに終わったなら null）
 * @property isEndKnown [to] が本当の終わりか。まだ記録が増える日・まだ読んでいない日に掛かっているときは false で、
 *   滞在はもっと続いているかもしれない（「出発」と言い切らない）
 */
data class ContinuedStay(val from: Long? = null, val to: Long? = null, val isEndKnown: Boolean = true)

/**
 * 日付の変わり目で切った滞在を、隣の日の訪問とつなげる
 *
 * タイムラインは日ごとに切って作り、保存もするので、その日の区間だけでは続きがあるか分からない。
 * 場所の訪問履歴（[PlaceHistories.join]）と同じく、同じ場所の訪問がほとんど間を空けずに続いていれば、1つの滞在とみなす。
 */
object ContinuedStays {

    /**
     * その日の端に接している滞在
     *
     * 端に接していない側の時刻は持たない（進行中の滞在が伸びるたびに、別のものとして調べ直さないため）。
     *
     * @property start 滞在の始まり（この日の中で。結果を区間に添えるときの目印にもする）
     * @property endAtMidnight その日の終わりに接しているときの、滞在の終わり
     */
    data class Edge(val placeId: Long, val start: Long, val atDayStart: Boolean, val endAtMidnight: Long?)

    /** [entries] のうち、[day] の始まりか終わりに接している滞在（場所の決まったものだけ） */
    fun edges(day: TimelineDay, entries: List<TimelineEntry>): List<Edge> = entries.mapNotNull { entry ->
        val visit = entry.segment as? VisitSegment ?: return@mapNotNull null
        val placeId = entry.place?.placeId ?: return@mapNotNull null
        val atStart = visit.startTime - day.start <= PlaceHistories.CONTINUOUS_GAP_MS
        val atEnd = day.end - visit.endTime <= PlaceHistories.CONTINUOUS_GAP_MS
        if (atStart || atEnd) Edge(placeId, visit.startTime, atStart, visit.endTime.takeIf { atEnd }) else null
    }

    /**
     * [edge] の続き（どちらの日にも続いていなければ null）
     *
     * @param visits 同じ場所の訪問（順不同。この日のものが入っていてもよい）
     * @param isEndKnown 続きの終わりが、もう変わらないか
     */
    suspend fun of(
        edge: Edge,
        day: TimelineDay,
        visits: List<VisitEntity>,
        isEndKnown: suspend (Long) -> Boolean
    ): ContinuedStay? {
        val valid = visits.filter { it.placeId == edge.placeId && it.endTime > it.startTime }
        val from = if (!edge.atDayStart) null else PlaceHistories.join(valid.filter { it.startTime < day.start }).lastOrNull()
            ?.takeIf { edge.start - it.endTime <= PlaceHistories.CONTINUOUS_GAP_MS }?.startTime
        val to = edge.endAtMidnight?.let { end ->
            PlaceHistories.join(valid.filter { it.startTime > day.end }).firstOrNull()
                ?.takeIf { it.startTime - end <= PlaceHistories.CONTINUOUS_GAP_MS }?.endTime
        }
        if (from == null && to == null) return null
        return ContinuedStay(from, to, isEndKnown = to == null || isEndKnown(to))
    }
}
