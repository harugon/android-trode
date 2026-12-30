package com.harugon.trode.timeline

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.txt
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * 1週間の過ごし方のマスの中身（その曜日・その時刻にいちばん長かったもの）
 */
enum class WeekActivity(@param:StringRes private val labelRes: Int) {
    HOME(R.string.home),
    WORK(R.string.work),
    OTHER(R.string.other_stays),
    MOVE(R.string.trip_2);

    val label: String get() = txt(labelRes)
}

/**
 * 1週間の過ごし方（統計の月・年の「曜日×時刻のマス」）
 *
 * @property cells 曜日（0 = 月曜 … 6 = 日曜）ごとの、0〜23時のマス。記録がほとんどないマスは null
 * @property summary 傾向の一言（例: 平日は 9〜18時 職場、土曜の昼は外出が多い）。はっきりした傾向がなければ null
 * @property dayDescriptions 曜日ごとの読み上げの文（例: 月曜: 移動 8時、職場 9〜18時、移動 18時）
 */
data class WeekPattern(
    val cells: List<List<WeekActivity?>>,
    val summary: String?,
    val dayDescriptions: List<String>
) {
    /** 記録のあるマスが1つでもあるか（なければカードを出さない） */
    val hasData: Boolean get() = cells.any { row -> row.any { it != null } }
}

/**
 * 期間の滞在・移動を、曜日と時刻（1時間）のマスに割り振る
 *
 * マスごとに自宅・職場・ほかの滞在・移動の時間を足し、いちばん長かったものをそのマスの中身にする。
 * 記録なし（GapSegment）は数えない。時刻は [zone]（今のタイムゾーン）で数える（タイムラインの時刻の表示と同じ）。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object WeekPatterns {

    /** 合計の記録がこれ未満のマスは、記録なし（null）にする */
    const val MIN_CELL_MS = 15 * 60 * 1000L

    /** 「平日は○〜○時 職場」と言うのに要る、職場がいちばん長かった平日の数（5日のうち） */
    private const val WORK_WEEKDAYS = 3

    /** 傾向として言うのに要る、続いた時間・外出した時間の長さ（時間） */
    private const val MIN_RUN_HOURS = 3

    private val DAY_NAMES by localized { listOf(txt(R.string.monday), txt(R.string.tuesday), txt(R.string.wednesday), txt(R.string.thursday), txt(R.string.friday), txt(R.string.saturday), txt(R.string.sunday)) }

    fun of(entries: List<TimelineEntry>, zone: ZoneId): WeekPattern {
        // [曜日][時][WeekActivity] の時間
        val totals = Array(7) { Array(24) { LongArray(WeekActivity.entries.size) } }
        for (entry in entries) {
            val activity = activityOf(entry) ?: continue
            var t = entry.segment.startTime
            val end = entry.segment.endTime
            while (t < end) {
                val at = Instant.ofEpochMilli(t).atZone(zone)
                val nextHour = at.truncatedTo(ChronoUnit.HOURS).plusHours(1).toInstant().toEpochMilli()
                val sliceEnd = minOf(end, nextHour)
                totals[at.dayOfWeek.value - 1][at.hour][activity.ordinal] += sliceEnd - t
                t = sliceEnd
            }
        }
        val cells = totals.map { hours ->
            hours.map { byActivity ->
                if (byActivity.sum() < MIN_CELL_MS) null
                // 同じ長さなら定義順（自宅 > 職場 > ほかの滞在 > 移動）
                else WeekActivity.entries[byActivity.indices.maxBy { byActivity[it] * 10 - it }]
            }
        }
        return WeekPattern(cells = cells, summary = summaryOf(cells), dayDescriptions = cells.mapIndexed(::describeDay))
    }

    private fun activityOf(entry: TimelineEntry): WeekActivity? = when (entry.segment) {
        is VisitSegment -> when (entry.place?.effectiveCategory) {
            PlaceEntity.CATEGORY_HOME -> WeekActivity.HOME
            PlaceEntity.CATEGORY_WORK -> WeekActivity.WORK
            else -> WeekActivity.OTHER
        }
        is TripSegment -> WeekActivity.MOVE
        else -> null
    }

    /** 傾向の一言（平日の職場の時間帯と、週末の外出の多い時間帯） */
    internal fun summaryOf(cells: List<List<WeekActivity?>>): String? {
        val parts = mutableListOf<String>()
        // 平日（月〜金）のうち WORK_WEEKDAYS 日以上で職場がいちばん長かった時刻の、いちばん長い続き
        val workHours = (0..23).filter { h -> (0..4).count { d -> cells[d][h] == WeekActivity.WORK } >= WORK_WEEKDAYS }
        longestRun(workHours)?.takeIf { it.count() >= MIN_RUN_HOURS }?.let { run ->
            parts += txt(R.string.weekdays_00_00_work, run.first, run.last + 1)
        }
        // 土日のうち、外出（ほかの滞在・移動）の多い方の、いちばん多い時間帯
        val outing = listOf(5, 6).map { d ->
            d to (5..23).filter { h -> cells[d][h] == WeekActivity.OTHER || cells[d][h] == WeekActivity.MOVE }
        }.maxBy { it.second.size }
        if (outing.second.size >= MIN_RUN_HOURS) {
            val band = outing.second.groupingBy { ArrivalBand.of(it) }.eachCount().maxBy { it.value }.key
            parts += txt(R.string.often_out_on, DAY_NAMES[outing.first], band.label)
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(txt(R.string.list_separator))
    }

    /** 例: 月曜: 移動 8時、職場 9〜18時、移動 18時（自宅だけの日は「自宅」、記録がなければ「記録なし」） */
    internal fun describeDay(day: Int, hours: List<WeekActivity?>): String {
        val runs = mutableListOf<Triple<WeekActivity, Int, Int>>()
        hours.forEachIndexed { h, a ->
            if (a == null || a == WeekActivity.HOME) return@forEachIndexed
            val last = runs.lastOrNull()
            if (last != null && last.first == a && last.third == h - 1) runs[runs.lastIndex] = last.copy(third = h)
            else runs += Triple(a, h, h)
        }
        val body = when {
            runs.isNotEmpty() -> runs.joinToString(txt(R.string.list_separator)) { (a, from, to) ->
                if (from == to) txt(R.string.n00, a.label, from) else txt(R.string.n00_00_2, a.label, from, to + 1)
            }
            hours.any { it == WeekActivity.HOME } -> WeekActivity.HOME.label
            else -> txt(R.string.no_records)
        }
        return "${DAY_NAMES[day]}: $body"
    }

    /** 昇順の時刻から、いちばん長い続き（なければ null） */
    private fun longestRun(hours: List<Int>): IntRange? {
        var best: IntRange? = null
        var start = -1
        var prev = -2
        for (h in hours + listOf(Int.MAX_VALUE)) {
            if (h != prev + 1) {
                if (start >= 0) {
                    val run = start..prev
                    if (best == null || run.count() > best.count()) best = run
                }
                start = h
            }
            prev = h
        }
        return best
    }
}
