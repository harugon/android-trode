package com.harugon.trode.timeline

import com.harugon.trode.data.local.PlaceEntity
import java.time.LocalDate

/** 月ごとの移動距離 */
data class RecapMonth(val month: Int, val distanceMeters: Double)

/** いちばん長く移動した日 */
data class RecapDay(val date: LocalDate, val distanceMeters: Double)

/**
 * いちばん長い移動（1回の移動）
 *
 * @property from 出発した場所（同じ日の直前の滞在。なければ null）
 * @property to 着いた場所（同じ日の直後の滞在。なければ null）
 */
data class RecapTrip(
    val date: LocalDate,
    val mode: MovementMode,
    val distanceMeters: Double,
    val durationMs: Long,
    val from: PlaceEntity?,
    val to: PlaceEntity?
)

/** 場所と、1年の滞在時間・訪問回数 */
data class RecapPlace(val place: PlaceEntity, val durationMs: Long, val visits: Int)

/**
 * 1年のまとめ（年間の振り返り）
 *
 * @property first 集計した最初の日（1月1日）
 * @property last 集計した最後の日（今年なら今日、過ぎた年なら12月31日）
 * @property recordedDays 記録があった日の数
 * @property total 1年の合計（滞在・移動の数、距離、時間、手段別）
 * @property months 1月〜12月の移動距離（記録のない月は 0。まだ来ていない月も含めて12個）
 * @property farthestDay いちばん長く移動した日
 * @property longestTrip いちばん長い移動
 * @property favoritePlaces 長く過ごした場所（自宅を除く。滞在時間の長い順に [FAVORITE_PLACES] 件）
 * @property mostVisited いちばん多く訪れた場所（自宅・職場を除く。回数が同じなら滞在時間の長い方）
 * @property homeMs 自宅で過ごした時間
 * @property newPlaces この年に初めて訪れた場所（初めて訪れた日の順）
 * @property visitedPlaces この年に訪れた場所の数（名前の決まっていない場所を含む）
 */
data class YearRecap(
    val year: Int,
    val first: LocalDate,
    val last: LocalDate,
    val recordedDays: Int,
    val total: DaySummary,
    val months: List<RecapMonth>,
    val farthestDay: RecapDay?,
    val longestTrip: RecapTrip?,
    val favoritePlaces: List<RecapPlace>,
    val mostVisited: RecapPlace?,
    val homeMs: Long,
    val newPlaces: List<PlaceEntity>,
    val visitedPlaces: Int
) {
    /** 記録が1日でもあるか（なければ、まとめの代わりに案内を出す） */
    val hasData: Boolean get() = recordedDays > 0

    /** 地球を何周した距離か */
    val earthLaps: Double get() = total.distanceMeters / EARTH_CIRCUMFERENCE_M

    /** いちばん移動した月（移動がなければ null） */
    val busiestMonth: RecapMonth? get() = months.filter { it.distanceMeters > 0 }.maxByOrNull { it.distanceMeters }

    /** 自分の足で（歩行・走行で）移動した距離 */
    val onFootMeters: Double
        get() = listOf(MovementMode.WALKING, MovementMode.RUNNING).sumOf { total.byMode[it]?.distanceMeters ?: 0.0 }

    companion object {
        /** 地球の赤道の長さ */
        const val EARTH_CIRCUMFERENCE_M = 40_075_000.0

        const val FAVORITE_PLACES = 5
    }
}

/**
 * 1年分の日ごとのタイムラインから、年間のまとめを作る
 *
 * 期間の統計（PeriodStats）と同じく、0時で切った滞在・移動は1回と数える。
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object YearRecaps {

    /**
     * 統計画面などで「◯年のまとめ」を案内する年
     *
     * 12月は今年、1月は前の年（年が明けてから振り返る人もいる）。それ以外の月は案内しない（null）。
     */
    fun bannerYear(today: LocalDate): Int? = when (today.monthValue) {
        12 -> today.year
        1 -> today.year - 1
        else -> null
    }

    /** これ以内の切れ目なら、前後の区間は続いているとみなす（PeriodStats の0時の続きと同じ） */
    private const val CONTINUOUS_MS = 60 * 1000L

    /**
     * @param year まとめる年
     * @param days その年の日ごとのタイムライン（日付の順でなくてもよい）
     * @param firstVisitAt 場所ごとの、全期間で初めて訪れた時刻（この年に初めて来た場所を見分ける）
     * @param yearStart その年の始まりの時刻（タイムラインと同じ日の区切りで決めた1月1日の始まり）。
     *   日付ではなく時刻で比べるのは、今のタイムゾーンで日付に直すと、別のタイムゾーンで記録した年始の訪問が
     *   前の年に入ってしまうため（タイムラインの日の区切りは保存した日に合わせている）
     */
    fun summarize(
        year: Int,
        days: List<Pair<LocalDate, List<TimelineEntry>>>,
        firstVisitAt: Map<Long, Long>,
        yearStart: Long
    ): YearRecap {
        val sorted = days.filter { it.first.year == year }.sortedBy { it.first }
        val period = PeriodStats.summarize(StatsPeriod.YEAR, sorted)
        val joined = PeriodStats.join(sorted.map { it.second })

        val distanceByMonth = period.buckets.associate { it.start.monthValue to it.summary.distanceMeters }
        val months = (1..12).map { RecapMonth(it, distanceByMonth[it] ?: 0.0) }

        val farthestDay = sorted
            .map { (date, entries) -> RecapDay(date, entries.sumOf { (it.segment as? TripSegment)?.distanceMeters ?: 0.0 }) }
            .filter { it.distanceMeters > 0 }
            .maxByOrNull { it.distanceMeters }

        // いちばん長い移動は、0時で切った続きをつなげた区間から選ぶ（23時〜翌2時の移動を2つに分けて比べない）。
        // 日付は移動を始めた日、出発地・到着地は日をまたいでも探す
        val startDates = sorted.flatMap { (date, entries) -> entries.map { it.segment.startTime to date } }.toMap()
        val longestTrip = joined.withIndex()
            .filter { (_, entry) -> (entry.segment as? TripSegment)?.distanceMeters?.let { it > 0 } == true }
            .maxByOrNull { (_, entry) -> (entry.segment as TripSegment).distanceMeters }
            ?.let { (index, entry) ->
                val trip = entry.segment as TripSegment
                RecapTrip(
                    // つなげた区間は最初の部分の開始時刻を持つので、必ず見つかる
                    date = startDates[trip.startTime] ?: return@let null,
                    mode = trip.mode,
                    distanceMeters = trip.distanceMeters,
                    durationMs = trip.durationMs,
                    from = visitBefore(joined, index),
                    to = visitAfter(joined, index)
                )
            }

        // 場所が決まっている滞在だけを、場所ごとにまとめる
        val visits = joined.filter { it.segment is VisitSegment }
        val byPlace = visits.filter { it.place != null }
            .groupBy { it.place!!.placeId }
            .map { (_, list) -> RecapPlace(list.first().place!!, list.sumOf { it.segment.durationMs }, list.size) }
        val favoritePlaces = byPlace
            .filter { it.place.effectiveCategory != PlaceEntity.CATEGORY_HOME }
            .sortedByDescending { it.durationMs }
            .take(YearRecap.FAVORITE_PLACES)
        val mostVisited = byPlace
            .filter { it.place.effectiveCategory != PlaceEntity.CATEGORY_HOME && it.place.effectiveCategory != PlaceEntity.CATEGORY_WORK }
            .maxWithOrNull(compareBy<RecapPlace> { it.visits }.thenBy { it.durationMs })

        val newPlaces = byPlace
            .mapNotNull { p -> firstVisitAt[p.place.placeId]?.takeIf { it >= yearStart }?.let { p.place to it } }
            .sortedWith(compareBy<Pair<PlaceEntity, Long>> { it.second }.thenBy { it.first.placeId })
            .map { it.first }

        return YearRecap(
            year = year,
            first = LocalDate.of(year, 1, 1),
            last = sorted.lastOrNull()?.first ?: LocalDate.of(year, 12, 31),
            recordedDays = period.recordedDays,
            total = period.total,
            months = months,
            farthestDay = farthestDay,
            longestTrip = longestTrip,
            favoritePlaces = favoritePlaces,
            mostVisited = mostVisited,
            homeMs = period.total.visitMsByCategory[PlaceEntity.CATEGORY_HOME] ?: 0L,
            newPlaces = newPlaces,
            visitedPlaces = period.total.placeCount
        )
    }

    /**
     * 移動 [index] の出発地: さかのぼって最初の滞在の場所（間の移動は乗り換えとして飛ばす。
     * 記録なし・時間の切れ目に当たったら、出発地は分からない）
     */
    private fun visitBefore(entries: List<TimelineEntry>, index: Int): PlaceEntity? {
        var i = index
        while (i > 0) {
            val current = entries[i].segment
            val previous = entries[i - 1].segment
            if (current.startTime - previous.endTime > CONTINUOUS_MS) return null
            when (previous) {
                is VisitSegment -> return entries[i - 1].place
                is GapSegment -> return null
                is TripSegment -> i--
            }
        }
        return null
    }

    /** 移動 [index] の到着地: 先へ進んで最初の滞在の場所（[visitBefore] と同じく、記録なし・切れ目では探さない） */
    private fun visitAfter(entries: List<TimelineEntry>, index: Int): PlaceEntity? {
        var i = index
        while (i < entries.lastIndex) {
            val current = entries[i].segment
            val next = entries[i + 1].segment
            if (next.startTime - current.endTime > CONTINUOUS_MS) return null
            when (next) {
                is VisitSegment -> return entries[i + 1].place
                is GapSegment -> return null
                is TripSegment -> i++
            }
        }
        return null
    }
}
