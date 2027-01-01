package com.harugon.trode.timeline

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.i18n.monthText
import com.harugon.trode.i18n.txt
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/**
 * 統計の期間
 */
enum class StatsPeriod(@param:StringRes private val labelRes: Int) {
    DAY(R.string.day),
    WEEK(R.string.week),
    MONTH(R.string.month),
    YEAR(R.string.year);

    val label: String get() = txt(labelRes)

    /** [anchor] を含む期間の最初と最後の日（週は月曜はじまり） */
    fun range(anchor: LocalDate): Pair<LocalDate, LocalDate> = when (this) {
        DAY -> anchor to anchor
        WEEK -> anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).let { it to it.plusDays(6) }
        MONTH -> anchor.withDayOfMonth(1).let { it to it.plusMonths(1).minusDays(1) }
        YEAR -> anchor.withDayOfYear(1).let { it to it.plusYears(1).minusDays(1) }
    }

    /** [anchor] から [n] 期間ずらした日 */
    fun shift(anchor: LocalDate, n: Long): LocalDate = when (this) {
        DAY -> anchor.plusDays(n)
        WEEK -> anchor.plusWeeks(n)
        MONTH -> anchor.plusMonths(n)
        YEAR -> anchor.plusYears(n)
    }
}

/**
 * 期間の中の1区切り（週・月は日ごと、年は月ごと）
 */
data class PeriodBucket(val start: LocalDate, val label: String, val summary: DaySummary)

/**
 * 場所と、期間の滞在時間・訪問回数
 */
data class PeriodPlace(val place: PlaceEntity?, val durationMs: Long, val visits: Int)

/**
 * 場所の種類と、期間の滞在時間・訪問回数・場所の数
 */
data class PeriodKind(val kind: PlaceKind, val durationMs: Long, val visits: Int, val places: Int)

/**
 * 期間の集計
 */
data class PeriodSummary(
    val first: LocalDate,
    val last: LocalDate,
    val total: DaySummary,
    val buckets: List<PeriodBucket>,
    val places: List<PeriodPlace>,
    /** 記録があった日の数 */
    val recordedDays: Int,
    /** 場所の種類ごとの滞在（時間の長い順。種類が分かる場所だけ） */
    val kinds: List<PeriodKind> = emptyList(),
    /** 1週間の過ごし方（曜日×時刻。タイムゾーンを渡したときだけ） */
    val week: WeekPattern? = null,
    /** どちらの記録を集計したか（Trode の記録と取り込んだ記録は足し合わせない。RecordSources） */
    val source: RecordSource = RecordSource.TRODE,
    /** 期間の中で、集計に入れていないもう片方の記録がある日の数 */
    val otherDays: Int = 0
)

/**
 * 日ごとのタイムラインを期間でまとめる（週・月・年の統計）
 *
 * 0時で切った滞在・移動は、前の日の最後と次の日の最初をつなげて1回と数える（場所が同じとき）。
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object PeriodStats {

    /** これ以内の切れ目なら、0時で切った続きとみなす */
    private const val CONTINUOUS_MS = 60 * 1000L

    const val TOP_PLACES = 10

    /**
     * @param zone 1週間の過ごし方（[PeriodSummary.week]）を数えるタイムゾーン（null なら数えない）
     */
    fun summarize(period: StatsPeriod, days: List<Pair<LocalDate, List<TimelineEntry>>>, zone: ZoneId? = null): PeriodSummary {
        val sorted = days.sortedBy { it.first }
        val joined = join(sorted.map { it.second })
        val buckets = when (period) {
            StatsPeriod.YEAR -> sorted.groupBy { it.first.withDayOfMonth(1) }.map { (month, list) ->
                PeriodBucket(month, txt(R.string.month_name, monthText(month.monthValue)), DaySummaries.of(list.flatMap { it.second }))
            }
            else -> sorted.map { (date, entries) ->
                PeriodBucket(date, if (period == StatsPeriod.WEEK) weekday(date) else "${date.dayOfMonth}", DaySummaries.of(entries))
            }
        }
        val places = joined.filter { it.segment is VisitSegment }
            .groupBy { it.place?.placeId }
            .map { (_, visits) -> PeriodPlace(visits.first().place, visits.sumOf { it.segment.durationMs }, visits.size) }
            .sortedByDescending { it.durationMs }
            .take(TOP_PLACES)
        return PeriodSummary(
            first = sorted.firstOrNull()?.first ?: LocalDate.MIN,
            last = sorted.lastOrNull()?.first ?: LocalDate.MIN,
            total = DaySummaries.of(joined),
            buckets = buckets,
            places = places,
            recordedDays = sorted.count { (_, entries) -> entries.any { it.segment !is GapSegment } },
            kinds = kinds(joined),
            week = zone?.let { WeekPatterns.of(joined, it) }
        )
    }

    /** 場所の種類ごとの滞在（0時で切った滞在をつなげた後の [joined] から。時間の長い順） */
    internal fun kinds(joined: List<TimelineEntry>): List<PeriodKind> = joined
        .filter { it.segment is VisitSegment }
        .mapNotNull { entry -> entry.place?.let(PlaceKinds::of)?.let { it to entry } }
        .groupBy({ it.first }, { it.second })
        .map { (kind, visits) ->
            PeriodKind(kind, visits.sumOf { it.segment.durationMs }, visits.size, visits.mapNotNull { it.place?.placeId }.distinct().size)
        }
        .sortedByDescending { it.durationMs }

    /** 日ごとのタイムラインをつなげ、0時で切った同じ場所の滞在・同じ乗り物の移動を1つにする */
    fun join(days: List<List<TimelineEntry>>): List<TimelineEntry> {
        val result = mutableListOf<TimelineEntry>()
        for (entries in days) {
            for ((index, entry) in entries.withIndex()) {
                val last = result.lastOrNull()
                if (index == 0 && last != null && entry.segment.startTime - last.segment.endTime <= CONTINUOUS_MS) {
                    val a = last.segment
                    val b = entry.segment
                    val merged = when {
                        a is VisitSegment && b is VisitSegment && last.place?.placeId == entry.place?.placeId ->
                            last.copy(segment = a.copy(endTime = b.endTime))
                        a is TripSegment && b is TripSegment && a.isSameRide(b) ->
                            last.copy(segment = a.copy(endTime = b.endTime, distanceMeters = a.distanceMeters + b.distanceMeters))
                        a is GapSegment && b is GapSegment -> last.copy(segment = a.copy(endTime = b.endTime))
                        else -> null
                    }
                    if (merged != null) {
                        result[result.lastIndex] = merged
                        continue
                    }
                }
                result += entry
            }
        }
        return result
    }

    private fun weekday(date: LocalDate): String = when (date.dayOfWeek) {
        DayOfWeek.MONDAY -> txt(R.string.weekday_mon)
        DayOfWeek.TUESDAY -> txt(R.string.weekday_tue)
        DayOfWeek.WEDNESDAY -> txt(R.string.weekday_wed)
        DayOfWeek.THURSDAY -> txt(R.string.weekday_thu)
        DayOfWeek.FRIDAY -> txt(R.string.weekday_fri)
        DayOfWeek.SATURDAY -> txt(R.string.weekday_sat)
        DayOfWeek.SUNDAY -> txt(R.string.weekday_sun)
        null -> ""
    }
}
