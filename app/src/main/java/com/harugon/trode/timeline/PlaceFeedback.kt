package com.harugon.trode.timeline

import com.harugon.trode.data.local.ConfirmationEntity
import com.harugon.trode.data.local.VisitCorrectionEntity
import com.harugon.trode.data.local.VisitEntity
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * 滞在の場所を「正しくない」とした控え
 *
 * @property ids 「正しくない」の印
 * @property replaced 代わりに外した「正しい」の印
 */
data class PlaceRejection(val range: TimeRange, val ids: List<Long>, val replaced: List<ConfirmationEntity> = emptyList())

/**
 * ユーザーが「正しい」「正しくない」とした滞在から、次の場所の選び方を学ぶ純粋なロジック
 *
 * 決めたこと（confirmations の VISIT / VISIT_NOT・滞在先を選び直した visit_corrections・名前を付けた場所）だけを根拠にする。学んだ結果は保存せず、
 * 毎回ここから求めるので、付け直し・取り消し・記録の削除はそのまますぐ反映する。
 *
 * - その滞在そのもの: 「正しくない」とした場所は選ばず（[isRejected]）、「正しい」とした場所のままにする（[confirmedPlace]）
 * - ほかの滞在: 正誤を付けた滞在の近くなら、付けた場所を選びやすく・選びにくくする（[score]）。同じ場所でも、
 *   建物の中でよくいる位置が違えば別に学ぶ（隣り合う店を見分ける）
 *
 * 1日まとめて確かめた滞在（DAY_VISIT）は、その滞在の場所を変えないことにだけ使い、ほかの滞在には使わない（1つずつ見たとは限らないため）。
 *
 * @param marks 滞在の場所の「正しい」「正しくない」・1日まとめての確認（付けた順）
 * @param corrections ユーザーが滞在先を選んだ滞在
 * @param named ユーザーが名前を付けた場所の、ただ1つの訪問（店を手動で選んだ滞在。「正しい」と同じに扱う）
 * @param visits 訪問の履歴（正誤を付けた滞在の位置を引くのに使う）
 */
class PlaceFeedback(
    marks: List<ConfirmationEntity>,
    corrections: List<VisitCorrectionEntity>,
    visits: List<VisitEntity>,
    named: List<VisitEntity> = emptyList()
) {

    private class Sample(val placeId: Long, val latitude: Double, val longitude: Double, val correct: Boolean, val stay: TimeRange)

    // 「正しい」としたあとで別の場所に直した滞在・「正しくない」としたあとで同じ場所に選び直した滞在では、直したほうを使う
    private val marks = (named.map(::implied) + marks).filter { mark ->
        mark.placeId != null && corrections.none {
            it.placeId != null && covers(mark, it.startTime, it.endTime) &&
                    if (mark.target != ConfirmationEntity.VISIT_NOT) it.placeId != mark.placeId else it.placeId == mark.placeId && it.createdAt > mark.createdAt
        }
    }
    private val samples: List<Sample>

    init {
        val sorted = visits.sortedBy { it.startTime }
        fun sample(start: Long, end: Long, placeId: Long, correct: Boolean): Sample? {
            // 訪問は重ならないので、始まりの時刻の近くだけを見る
            var i = sorted.binarySearchBy(end) { it.startTime }.let { if (it < 0) -it - 2 else it }
            var best: VisitEntity? = null
            var bestOverlap = 0L
            while (i >= 0 && sorted[i].endTime > start) {
                val visit = sorted[i--]
                val overlap = min(visit.endTime, end) - max(visit.startTime, start)
                if (overlap > bestOverlap) { best = visit; bestOverlap = overlap }
            }
            return best?.let { Sample(placeId, it.latitude, it.longitude, correct, TimeRange(it.startTime, it.endTime)) }
        }
        // 選んだあとで「正しくない」とした滞在では、「正しくない」のほうを使う
        val chosen = corrections.filterNot { c ->
            this.marks.any { it.target == ConfirmationEntity.VISIT_NOT && it.placeId == c.placeId && it.createdAt > c.createdAt && covers(it, c.startTime, c.endTime) }
        }
        // 1つの滞在に名前を付け、「正しい」とし、選び直していても、1回と数える
        samples = (this.marks.filter { it.target != ConfirmationEntity.DAY_VISIT }.mapNotNull { sample(it.startTime, it.endTime, it.placeId!!, it.target == ConfirmationEntity.VISIT) } +
                chosen.mapNotNull { c -> c.placeId?.let { sample(c.startTime, c.endTime, it, true) } })
            .distinctBy { Triple(it.placeId, it.correct, it.stay) }
    }

    val isEmpty: Boolean get() = marks.isEmpty() && samples.isEmpty()

    /** ユーザーが場所 [placeId] と決めた滞在 */
    fun chosen(placeId: Long): List<TimeRange> = samples.filter { it.correct && it.placeId == placeId }.map { it.stay }.distinct()

    /** 滞在 [start]〜[end] について、場所 [placeId] は「正しくない」とされているか */
    fun isRejected(placeId: Long, start: Long, end: Long): Boolean =
        marks.any { it.target == ConfirmationEntity.VISIT_NOT && it.placeId == placeId && covers(it, start, end) }

    /** 滞在 [start]〜[end] について「正しい」とされた場所（なければ null） */
    fun confirmedPlace(start: Long, end: Long): Long? =
        marks.lastOrNull { it.target != ConfirmationEntity.VISIT_NOT && covers(it, start, end) && !isRejected(it.placeId!!, start, end) }?.placeId

    /**
     * 位置（[latitude], [longitude]）の滞在を場所 [placeId] とみなしやすいか（対数。PlaceMatcher の点に足す）
     *
     * 近くで付けた正誤を、距離に応じた重み（[KERNEL_M]）で数える。その場所の「正しい」が、近くのほかの場所の「正しい」より多いほど大きく、
     * 「正しくない」が多いほど小さい。回数が増えるほど [WEIGHT] に近づき、それを超えない。
     */
    fun score(placeId: Long, latitude: Double, longitude: Double): Double {
        var own = 0.0
        var all = 0.0
        var wrong = 0.0
        var nearest = 0.0
        for (s in samples) {
            val d = GeoMath.distance(latitude, longitude, s.latitude, s.longitude)
            if (d > REACH_M) continue
            val weight = exp(-d * d / (2 * KERNEL_M * KERNEL_M))
            nearest = max(nearest, weight)
            if (s.correct) all += weight
            if (s.placeId == placeId) if (s.correct) own += weight else wrong += weight
        }
        // いちばん近い正誤の重みに合わせる（離れたところの正誤は、いくら集まっても近くの1回にならない）
        return if (nearest == 0.0) 0.0 else WEIGHT * nearest * (own - wrong) / (all + wrong + nearest)
    }

    companion object {
        /** 学んだことの重みの上限（対数。1回の「正しい」「正しくない」はその半分） */
        const val WEIGHT = 6.0

        /** 正誤を付けた滞在を同じ位置とみなす広さ（メートル。屋内の測位のずれと同じくらい） */
        const val KERNEL_M = 30.0
        const val REACH_M = 100.0

        /** 名前を付けた場所のただ1つの訪問は、「正しい」と同じに扱う（あとから付けた答えのほうを優先する） */
        private fun implied(visit: VisitEntity) = ConfirmationEntity(
            target = ConfirmationEntity.VISIT, localDate = 0, startTime = visit.startTime, endTime = visit.endTime, placeId = visit.placeId, createdAt = 0
        )

        /** 印 [mark] が滞在 [start]〜[end] に付けたものか（続いている滞在は伸びるので、印の半分以上が入っていればよい） */
        fun covers(mark: ConfirmationEntity, start: Long, end: Long): Boolean {
            val overlap = min(mark.endTime, end) - max(mark.startTime, start)
            return overlap > 0 && overlap * 2 >= mark.endTime - mark.startTime
        }
    }
}
