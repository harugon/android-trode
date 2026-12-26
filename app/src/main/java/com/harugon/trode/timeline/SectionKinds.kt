package com.harugon.trode.timeline

import com.harugon.trode.data.local.TripRouteEntity
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import kotlin.math.abs

/**
 * 同じ区間のほかの移動から推定した乗り物
 *
 * @property evidenceStart 根拠にした移動のうち、時期がいちばん近いものの始まり
 * @property count 根拠にした（同じ乗り物だった）移動の数（最大 [SectionKinds.MAX_VOTES]）
 * @property corrected そのうち、ユーザーが手で直した移動の数（残りは地図で見分けた）
 * @property settled 根拠が十分にそろっていて、最近も確かめたので、地図に問い合わせなくてよい
 */
data class SectionEstimate(
    val kind: VehicleKind,
    val evidenceStart: Long,
    val count: Int,
    val corrected: Int,
    val settled: Boolean
)

/**
 * 「車/電車」の移動が電車か車かを、同じ区間のほかの移動から推定する純粋なロジック
 *
 * ================================================================================
 * 根拠 → 推定 → 表示 → 手直し・照合 → 根拠 の循環
 * ================================================================================
 *
 * 推定が自分の間違いを強めず、直せばすぐ効くように、次の決まりを守る。
 *
 * 1. 根拠にするのは、じかに確かめたことだけ（ユーザーの手直しと、その移動そのものを地図と照らし合わせた結果）。
 *    推定は根拠にしない。推定はどこにも保存せず、表示のたびに根拠から求めるので、手直し・取り消し・記録の削除・
 *    場所の統合は、そのまますぐ推定に反映する（推定だけが古いまま残らない）
 * 2. 推定は、その移動をじかに確かめた結果（手直し・照合・取り込み元の種類）より常に弱い。それらがあれば使わない
 * 3. 時期のいちばん近い根拠と違う乗り物は推定しない。違う乗り物で移動した日があれば、いったん黙り、
 *    新しい根拠がそろえば、また推定する（引っ越しや、電車通勤から車通勤への切り替えに、作業なしで追いつく）。
 *    ただし、いちばん近い根拠が手直しなら、食い違う地図の結果が1つ残っていても手直しを採る
 * 4. 地図の結果をユーザーが打ち消した区間では、打ち消した乗り物についての、地図のほかの結果も信じない
 *    （線路沿いの道など、地図がいつも同じように間違える区間がある）
 * 5. 確かめるのをやめない。地図への問い合わせを省くのは、根拠がそろっていて、距離も時間もほとんど同じ移動だけ
 *    （[SectionEstimate.settled]）。いつも電車の区間を車で通った日は、いつもと違うので地図で確かめる。
 *    見分けがつかないほど似ていても、[RECHECK_MS] ごとに1回は確かめ、変わったことに気づけるようにする
 *
 * 間違えて「電車」と出すより「車/電車」のままにする方がよいので（TripRoutes と同じ方針）、迷うときは推定しない。
 *
 * 鉄道の乗りつぶし（[VehicleKinds]）には使わない。どの路線に乗ったかの記録で、線路と経路からじかに確かめているため。
 *
 * android.* に依存しないため、JVM ユニットテストで検証できる。DB から読むのは [SectionKindRepository] が担当する。
 */
class SectionKinds internal constructor(
    trips: List<SectionTrip>,
    routes: List<TripRouteEntity>,
    corrections: List<VehicleKindCorrectionEntity>
) {
    /**
     * じかに確かめた移動
     *
     * @property overruled 手直しで打ち消された、地図の結果（打ち消していなければ null）
     */
    private class Vote(val trip: SectionTrip, val kind: VehicleKind, val byUser: Boolean, val overruled: VehicleKind?)

    private val votes: Map<Section, List<Vote>>

    init {
        val nearRoutes = SpanIndex(routes, { it.startTime }, { it.endTime })
        val nearCorrections = SpanIndex(corrections, { it.startTime }, { it.endTime })
        votes = trips.mapNotNull { trip ->
            val mapped = TripRoutes.findRecord(nearRoutes.near(trip.start, trip.end), trip.start, trip.end)?.let(TripRoutes::routeOf)?.kind
            val corrected = TripRoutes.correctedKind(nearCorrections.near(trip.start, trip.end), trip.start, trip.end)
            val kind = corrected ?: mapped ?: return@mapNotNull null
            Vote(trip, kind, corrected != null, mapped?.takeIf { it != kind })
        }.groupBy { it.trip.section }
    }

    /** 出発の場所ごとの、根拠のある区間 */
    private val sectionsFrom: Map<Long, List<Section>> = votes.keys.groupBy { it.from }

    val isEmpty: Boolean get() = votes.isEmpty()

    /** 1日分のタイムライン [entries] の移動ごとの推定（移動の始まりの時刻ごと。推定できない移動は入らない） */
    fun estimates(entries: List<TimelineEntry>): Map<Long, SectionEstimate> {
        if (isEmpty) return emptyMap()
        return tripsOf(entries).mapNotNull { trip -> estimate(trip)?.let { trip.start to it } }.toMap()
    }

    /**
     * 1日分のタイムライン [entries] のうち、まだ地図に問い合わせない移動（移動の始まりの時刻）
     *
     * - 推定で十分に分かっている移動（[SectionEstimate.settled]）
     * - 着く場所しだいで、そうなるかもしれない移動（通勤の電車を降りて、会社まで歩いている間など）。着けば区間が決まり、
     *   推定で足りるか、問い合わせるかがはっきりする。それまでに問い合わせると、毎日の通勤の経路を送ってしまう。
     *   どこに着いても推定で足りない移動は、待たずに問い合わせる
     *
     * @param isOver その日の記録が、もう増えないか（増えないなら、着く場所は決まらないので待たない）
     */
    fun withheld(entries: List<TimelineEntry>, isOver: Boolean): Set<Long> {
        if (isEmpty) return emptySet()
        val sections = sectionsOf(entries)
        val result = sections.trips.filterTo(mutableListOf()) { estimate(it)?.settled == true }.mapTo(HashSet()) { it.start }
        val from = sections.openFrom
        if (isOver || from == null) return result
        sections.openRides.forEachIndexed { i, ride ->
            val maySettle = sectionsFrom[from].orEmpty().any {
                it.ride == i && it.rides >= sections.openRides.size && estimate(ride.toTrip(it))?.settled == true
            }
            if (maySettle) result += ride.startTime
        }
        return result
    }

    internal fun estimate(trip: SectionTrip): SectionEstimate? {
        fun Vote.away() = abs(this.trip.start - trip.start)
        val comparable = votes[trip.section].orEmpty().filter {
            // その移動そのものの手直し・照合は、呼び出し側がじかに使う（2.）
            it.trip.start != trip.start && it.away() <= WINDOW_MS && isAlike(it.trip, trip, DISTANCE_TOLERANCE, MAX_DURATION_RATIO)
        }
        val overruled = comparable.mapNotNullTo(HashSet()) { it.overruled }
        val nearest = comparable.filter { it.byUser || it.kind !in overruled }
            .sortedWith(compareBy({ it.away() }, { it.trip.start })).take(MAX_VOTES)
        val kind = nearest.firstOrNull()?.kind ?: return null
        val (agreed, others) = nearest.partition { it.kind == kind }
        val userKnows = nearest.first().byUser && others.singleOrNull()?.byUser == false
        if (agreed.size < MIN_AGREEMENT * nearest.size && !userKnows) return null
        // ほとんど同じ移動だった根拠（時期の近い順）
        val same = agreed.filter { isAlike(it.trip, trip, SETTLED_DISTANCE_TOLERANCE, SETTLED_DURATION_RATIO) }
        return SectionEstimate(
            kind = kind,
            evidenceStart = agreed.first().trip.start,
            count = agreed.size,
            corrected = agreed.count { it.byUser },
            settled = others.isEmpty() && same.size >= SETTLED_VOTES && same.first().away() <= RECHECK_MS
        )
    }

    companion object {
        val NONE = SectionKinds(emptyList(), emptyList(), emptyList())

        /** 同じ移動とみなす、距離の違いの上限（長い方に対する割合）。同じ区間でも、違う道は別に扱う */
        const val DISTANCE_TOLERANCE = 0.2

        /** 同じ移動とみなす、所要時間の比の上限。同じ区間を電車と車で移動すると、かかる時間が違うことが多い */
        const val MAX_DURATION_RATIO = 1.5

        /** 根拠にする時期の幅（前後）。これより離れた移動は、暮らしが変わっているかもしれないので使わない */
        const val WINDOW_MS = 180L * 24 * 60 * 60 * 1000

        /** 見る根拠の数（時期の近い順） */
        const val MAX_VOTES = 5

        /** 見た根拠のうち、同じ乗り物でなければならない割合（5回のうち1回だけの例外は許す） */
        const val MIN_AGREEMENT = 0.8

        /** 食い違う根拠がなく、同じ乗り物の根拠がこの数だけあり… */
        const val SETTLED_VOTES = 3

        /** …それらと距離も… */
        const val SETTLED_DISTANCE_TOLERANCE = 0.1

        /** …所要時間もほとんど同じで… */
        const val SETTLED_DURATION_RATIO = 1.25

        /** …前後この期間に確かめていれば、地図に問い合わせずに推定で済ませる */
        const val RECHECK_MS = 7L * 24 * 60 * 60 * 1000

        /**
         * 1日分のタイムライン [entries]（古い順）から、区間の分かる「車/電車」の移動を取り出す
         *
         * 前後の滞在の場所が両方とも分かる移動だけを使う。間の徒歩・自転車は飛ばす（家 → 徒歩 → 電車 → 徒歩 → 会社）。
         * 記録なしをまたぐ移動と、0時をまたぐ移動・続いている移動は、どこからどこへの移動か言い切れないので使わない。
         * 地下・トンネルで推定した移動（「乗り物（推定）」）は、測った点がほとんどなく、距離も時間も当てにならないので使わない
         * （何回目の乗り物かには数える）。
         */
        internal fun tripsOf(entries: List<TimelineEntry>): List<SectionTrip> = sectionsOf(entries).trips

        /**
         * 1日分のタイムラインの区間
         *
         * @property trips 区間の分かる「車/電車」の移動
         * @property openFrom まだどこにも着いていない移動の、出発の場所（分からなければ null）
         * @property openRides [openFrom] を出てから乗った乗り物（着けば [trips] に入る）
         */
        private class DaySections(val trips: List<SectionTrip>, val openFrom: Long?, val openRides: List<TripSegment>)

        private fun sectionsOf(entries: List<TimelineEntry>): DaySections {
            val result = mutableListOf<SectionTrip>()
            var from: Long? = null
            val rides = mutableListOf<TripSegment>()
            for ((index, entry) in entries.withIndex()) {
                when (val segment = entry.segment) {
                    is VisitSegment -> {
                        val to = entry.place?.placeId
                        // 着いたばかりで、まだ場所が決まっていない
                        if (to == null && index == entries.lastIndex) break
                        val origin = from
                        if (origin != null && to != null) rides.forEachIndexed { i, ride ->
                            if (ride.inference == null) result += ride.toTrip(Section(origin, to, i, rides.size))
                        }
                        from = to
                        rides.clear()
                    }
                    is TripSegment -> if (segment.mode == MovementMode.VEHICLE) rides += segment
                    is GapSegment -> {
                        from = null
                        rides.clear()
                    }
                }
            }
            return DaySections(result, from, rides.toList())
        }

        private fun TripSegment.toTrip(section: Section) = SectionTrip(section, startTime, endTime, distanceMeters)

        private fun isAlike(a: SectionTrip, b: SectionTrip, distanceTolerance: Double, durationRatio: Double): Boolean =
            abs(a.meters - b.meters) <= distanceTolerance * maxOf(a.meters, b.meters) &&
                    maxOf(a.durationMs, b.durationMs) <= durationRatio * minOf(a.durationMs, b.durationMs)
    }
}

/**
 * 移動の区間
 *
 * 行きと帰りは別の区間とみなす（行きは送ってもらい、帰りは電車、のような日課がある）。
 *
 * @property from 前の滞在の場所
 * @property to 次の滞在の場所
 * @property ride その間に乗り物に乗った何回目か（0から）
 * @property rides その間に乗り物に乗った回数。駅まで車、そこから電車のような移動で、車と電車を取り違えないために分ける
 */
internal data class Section(val from: Long, val to: Long, val ride: Int, val rides: Int)

/** 区間の分かる「車/電車」の移動 */
internal data class SectionTrip(val section: Section, val start: Long, val end: Long, val meters: Double) {
    val durationMs: Long get() = end - start
}

/**
 * 時刻の範囲を持つ記録を、時刻の近いものだけ見られるように分けておく（何年分もの移動を1つずつ調べるとき）
 */
internal class SpanIndex<T>(items: List<T>, start: (T) -> Long, end: (T) -> Long) {
    private val byDay = HashMap<Long, MutableList<T>>()

    init {
        for (item in items) for (day in start(item) / DAY_MS..end(item) / DAY_MS) byDay.getOrPut(day) { mutableListOf() } += item
    }

    /** [start]〜[end] に重なりうる記録 */
    fun near(start: Long, end: Long): List<T> = (start / DAY_MS..end / DAY_MS).flatMap { byDay[it].orEmpty() }.distinct()

    private companion object {
        const val DAY_MS = 86_400_000L
    }
}
