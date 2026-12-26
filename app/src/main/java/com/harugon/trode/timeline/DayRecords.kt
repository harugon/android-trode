package com.harugon.trode.timeline

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.roundToInt

/**
 * 1日の記録の量（カレンダーの濃淡に使う）
 *
 * @property distanceMeters その日に移動した距離
 * @property recorded 滞在か移動が1つでもあるか（記録なしの区間だけの日は false）
 */
data class DayRecord(
    val date: LocalDate,
    val distanceMeters: Double,
    val recorded: Boolean
) {
    /** 濃淡の段階（0 = 記録なし、1〜4 = 移動した距離が長いほど大きい） */
    val level: Int get() = DayRecords.levelOf(this)
}

/**
 * 日ごとの記録の量と、月のカレンダーの並べ方
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object DayRecords {

    /**
     * 濃淡の境目（m）。2km 未満・6km 未満・10km 未満・10km 以上の4段階
     *
     * 期間の最大に合わせて段階を変えると、同じ距離の日が月によって違う濃さになるので、決まった距離で分ける。
     */
    val LEVEL_LIMITS_METERS = listOf(2_000.0, 6_000.0, 10_000.0)

    /** 段階の数（記録なしの 0 を除く） */
    const val LEVELS = 4

    /** [TimelineRepository.daysForStats] の日ごとの区間から、日ごとの記録の量を作る */
    fun of(days: List<Pair<LocalDate, List<TimelineEntry>>>): Map<LocalDate, DayRecord> =
        days.associate { (date, entries) ->
            date to DayRecord(
                date = date,
                distanceMeters = DaySummaries.of(entries).distanceMeters,
                recorded = entries.any { it.segment !is GapSegment }
            )
        }

    /** 濃淡の段階（記録がない日・分からない日は 0） */
    fun levelOf(record: DayRecord?): Int {
        if (record == null || !record.recorded) return 0
        val below = LEVEL_LIMITS_METERS.indexOfFirst { record.distanceMeters < it }
        return if (below < 0) LEVELS else below + 1
    }

    /**
     * 月のカレンダーのマス（月曜はじまり。前の月・次の月の日は null で埋めて、7の倍数にそろえる）
     */
    fun monthCells(month: YearMonth): List<LocalDate?> {
        val first = month.atDay(1)
        val leading = first.dayOfWeek.value - DayOfWeek.MONDAY.value
        val days = (1..month.lengthOfMonth()).map(month::atDay)
        val trailing = (7 - (leading + days.size) % 7) % 7
        return List(leading) { null } + days + List(trailing) { null }
    }

    /** [date] を含む週（月曜〜日曜。統計の週と同じ区切り） */
    fun weekOf(date: LocalDate): List<LocalDate> {
        val monday = date.minusDays((date.dayOfWeek.value - DayOfWeek.MONDAY.value).toLong())
        return (0L..6L).map(monday::plusDays)
    }

    /** いちばん移動した日（移動のない期間なら null。同じ距離なら早い日） */
    fun busiest(records: Collection<DayRecord>): DayRecord? =
        records.filter { it.recorded && it.distanceMeters > 0.0 }
            .sortedBy { it.date }
            .maxByOrNull { it.distanceMeters }

    /**
     * カレンダーのマスに小さく書く距離（km の数だけ。10km 未満は小数1けた、それ以上は整数。100m 未満は書かない）
     */
    fun shortDistance(distanceMeters: Double): String? {
        val km = distanceMeters / 1000.0
        return when {
            distanceMeters < 100.0 -> null
            km < 10.0 -> String.format(java.util.Locale.ROOT, "%.1f", km)
            else -> km.roundToInt().toString()
        }
    }
}
