package com.harugon.trode.timeline

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.data.local.PlaceVisitStats
import com.harugon.trode.i18n.txt
import java.time.DayOfWeek
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/**
 * 場所の訪問履歴を集計する（場所の詳細画面の「最後に来た日」「訪問○回」「月ごとの訪問」「よく来る曜日・時間帯」）
 *
 * 訪問は日ごとに切り詰めて保存しているので、0時をまたぐ滞在は2件になる。
 * 回数は「続いている訪問は1回」と数えるため、前の訪問の終わりと次の訪問の始まりが
 * [CONTINUOUS_GAP_MS] 以内ならつなげて数える。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object PlaceHistories {

    /** この間隔以内で続く訪問は1回と数える（0時で切った訪問をつなげる） */
    const val CONTINUOUS_GAP_MS = 60 * 1000L

    /** 月ごとの訪問を出す月数 */
    const val MONTHS = 12

    /**
     * @param visits 場所の訪問（順不同）
     * @param now 月ごとの集計の最後の月を決める時刻
     */
    fun of(
        place: PlaceEntity,
        visits: List<VisitEntity>,
        now: Long,
        zone: ZoneId
    ): PlaceHistory {
        val joined = join(visits.filter { it.endTime > it.startTime })
        val thisMonth = YearMonth.from(Instant.ofEpochMilli(now).atZone(zone))
        val counts = joined.groupingBy { YearMonth.from(Instant.ofEpochMilli(it.startTime).atZone(zone)) }.eachCount()
        val monthly = (MONTHS - 1 downTo 0).map { back ->
            val month = thisMonth.minusMonths(back.toLong())
            month to (counts[month] ?: 0)
        }
        val starts = joined.map { Instant.ofEpochMilli(it.startTime).atZone(zone) }
        val weekdays = starts.groupingBy { it.dayOfWeek }.eachCount()
        val bands = starts.groupingBy { ArrivalBand.of(it.hour) }.eachCount()
        return PlaceHistory(
            place = place,
            visits = joined.sortedByDescending { it.startTime },
            visitCount = joined.size,
            totalDurationMs = joined.sumOf { it.endTime - it.startTime },
            firstVisitAt = joined.minOfOrNull { it.startTime },
            lastVisitAt = joined.maxOfOrNull { it.endTime },
            monthly = monthly,
            byWeekday = DayOfWeek.entries.map { weekdays[it] ?: 0 },
            byArrival = ArrivalBand.entries.map { it to (bands[it] ?: 0) }
        )
    }

    /** 検索と「よく行く場所」で詳細画面と同じ回数を使う。期間外は滞在時間に含めない。 */
    fun stats(visits: List<VisitEntity>, since: Long = Long.MIN_VALUE): List<PlaceVisitStats> =
        visits.filter { it.endTime > maxOf(since, it.startTime) }.groupBy { it.placeId }.map { (id, rows) ->
            val joined = join(rows)
            PlaceVisitStats(id, joined.size, joined.sumOf { it.endTime - maxOf(since, it.startTime) }, joined.last().endTime)
        }.sortedByDescending { it.totalDurationMs }

    /** 0時で切れた訪問をつなげる（古い順に並べて返す） */
    fun join(visits: List<VisitEntity>): List<VisitEntity> {
        val sorted = visits.sortedBy { it.startTime }
        val result = mutableListOf<VisitEntity>()
        for (v in sorted) {
            val last = result.lastOrNull()
            if (last != null && v.startTime - last.endTime <= CONTINUOUS_GAP_MS) {
                result[result.lastIndex] = last.copy(endTime = maxOf(last.endTime, v.endTime))
            } else {
                result += v
            }
        }
        return result
    }
}

/**
 * 来た時間帯（場所の詳細の「よく来る時間帯」。訪問の始まりの時刻で分ける）
 *
 * @property hours 含む時（0〜23）
 */
enum class ArrivalBand(@param:StringRes private val labelRes: Int, val hours: IntRange) {
    MORNING(R.string.morning, 5..9),
    DAYTIME(R.string.midday, 10..14),
    EVENING(R.string.evening, 15..18),
    NIGHT(R.string.night, 19..23),
    LATE_NIGHT(R.string.late_night, 0..4);

    val label: String get() = txt(labelRes)

    /** 例: 5〜10時 */
    val rangeLabel: String get() = txt(R.string.n00_00, hours.first, hours.last + 1)

    companion object {
        fun of(hour: Int): ArrivalBand = entries.first { hour in it.hours }
    }
}
