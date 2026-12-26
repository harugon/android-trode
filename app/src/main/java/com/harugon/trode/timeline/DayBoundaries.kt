package com.harugon.trode.timeline

import com.harugon.trode.data.local.TimelineDayEntity
import com.harugon.trode.data.local.TimelineSnapshotDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.TreeMap
import kotlin.math.abs

/**
 * 日付と、その日の区切り（保存した日に合わせたもの）
 *
 * @property day その日の区切り。ふつうは今のタイムゾーンの0時から翌日0時まで（TimelineDay.of）だが、
 *               保存した日があればそれに合わせる（[DayBoundaries]）
 * @property saved その日付で保存した日（作り直し待ちを含む。なければ null）
 */
data class ResolvedDay(val day: TimelineDay, val saved: TimelineDayEntity?) {

    /** 保存した判定をそのまま使えるか（作り直し待ちでなく、区切りも保存したときと同じ） */
    val usable: Boolean
        get() = saved != null && !saved.stale && saved.dayStart == day.start && saved.dayEnd == day.end

    /**
     * 計算し直すときの判定の設定（null なら今の設定）
     *
     * 滞在の修正・記録の削除で作り直す日（keepParams）は、作ったときの設定で計算する。
     * 「過去の日にも適用」で作り直す日は今の設定で計算する。
     */
    val fixedParams: TimelineParams?
        get() = saved?.takeIf { !it.stale || it.keepParams }?.let(TimelineSnapshot::paramsOf)
}

/**
 * 日の区切りを、保存した日に合わせて決める
 *
 * 確定した日は作ったときの区切りで保存してあり（TimelineDayEntity.dayStart〜dayEnd）、日付（localDate）で引く。
 * タイムゾーンが変わると、同じ日付でも今の区切り（TimelineDay.of）は保存したときとずれるので、次のように決める。
 *
 * - その日付で保存した日があれば、その区切りをそのまま使う。保存した日の区切りは、作り直しても変えない
 *   （確定した日を今の区切りで作り直さない）
 * - 保存した日がなければ今の区切りを使い、前の日・次の日が保存してあればその境目に合わせる。
 *   確定した日どうしが重ならず（同じ時間を2つの日で数えない）、すき間もできない（どの日にも入らない時間がない）。
 *   東へ移ればその日は短く、西へ移ればその日は長くなる（移る前に保存した日の続きの時間は、次の日に入る）
 *
 * 区切りは保存した日と今のタイムゾーンだけで決まり、どの日から先に確定させても同じになる。
 * そのため西へ移った直後は、今のタイムゾーンの日付（今日）は保存済みで、今の時刻は次の日の区切りに入っていることがある。
 * 「今日」は今の時刻を含む日とする（[dateContaining]。画面・統計・ウィジェット・Webhook はこれで今日を決める）
 * - 隣の日の境目が今の区切りから [MAX_SHIFT_MS] より離れているとき・合わせると [MIN_DAY_MS] より短くなるときは、
 *   合わせずに今の区切りを使う（保存し直すときに、重なる日は捨てる。TimelineSnapshotDao.replaceDay）
 *
 * タイムゾーンが変わらなければ、区切りは今の区切りと同じになる。
 * android.* に依存しない純粋関数のため、JVMユニットテストで検証できる。
 */
object DayBoundaries {

    /** 隣の日の境目に合わせるときに、今の区切りから動かせる幅（タイムゾーンの差の最大は26時間） */
    const val MAX_SHIFT_MS = 26 * 60 * 60 * 1000L

    /** 合わせた日の最短の長さ */
    const val MIN_DAY_MS = 60 * 60 * 1000L

    /**
     * [base]（今のタイムゾーンでのその日の区切り）の日付の区切りを決める
     *
     * @param saved 保存した日のうち、日付が [base] の前日〜翌日のもの（それ以外は無視する）
     */
    fun resolve(base: TimelineDay, saved: List<TimelineDayEntity>): ResolvedDay {
        val date = base.date.toEpochDay()
        val own = saved.firstOrNull { it.localDate == date }
        if (own != null) return ResolvedDay(TimelineDay(base.date, own.dayStart, own.dayEnd), own)

        val next = saved.firstOrNull { it.localDate == date + 1 }
        val previous = saved.firstOrNull { it.localDate == date - 1 }
        val start = previous?.let { it.dayEnd + 1 }?.takeIf { abs(it - base.start) <= MAX_SHIFT_MS } ?: base.start
        val end = next?.let { it.dayStart - 1 }?.takeIf { abs(it - base.end) <= MAX_SHIFT_MS } ?: base.end
        if (end - start + 1 < MIN_DAY_MS) return ResolvedDay(base, null)
        return ResolvedDay(TimelineDay(base.date, start, end), null)
    }
}

/**
 * 保存した日の一覧から、多くの時刻・日付の区切りをまとめて決める（1件ずつ DB を読まない。決め方は [resolveDay]・[dateContaining] と同じ）
 *
 * @param saved 調べる範囲とその前後の、保存した日
 * @param zone 保存していない日の区切りに使う、今のタイムゾーン
 */
class DayIndex(saved: List<TimelineDayEntity>, private val zone: ZoneId) {
    private val byStart = saved.associateByTo(TreeMap()) { it.dayStart }
    private val byDate = saved.associateBy { it.localDate }

    fun resolve(date: LocalDate): ResolvedDay {
        val epochDay = date.toEpochDay()
        return DayBoundaries.resolve(TimelineDay.of(date, zone), (epochDay - 1..epochDay + 1).mapNotNull(byDate::get))
    }

    /** 時刻 [time] を含む日の日付 */
    fun dateOf(time: Long): LocalDate {
        byStart.floorEntry(time)?.value?.takeIf { time <= it.dayEnd }?.let { return LocalDate.ofEpochDay(it.localDate) }
        return dateAround(time, zone) { resolve(it).day }
    }
}

/** 保存した日に入っていない時刻 [time] の日付（[zone] での日付とその前後の日から、区切りに [time] を含む日を選ぶ） */
private inline fun dateAround(time: Long, zone: ZoneId, resolve: (LocalDate) -> TimelineDay): LocalDate {
    val date = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
    return listOf(date, date.plusDays(1), date.minusDays(1)).firstOrNull { resolve(it).let { day -> time in day.start..day.end } } ?: date
}

/** [date] の区切りを、保存した日に合わせて決める（[DayBoundaries.resolve]） */
suspend fun TimelineSnapshotDao.resolveDay(date: LocalDate, zone: ZoneId): ResolvedDay {
    val epochDay = date.toEpochDay()
    return DayBoundaries.resolve(TimelineDay.of(date, zone), getDaysByLocalDate(epochDay - 1, epochDay + 1))
}

/** [resolveDay] を監視する（前日〜翌日の保存した日が変わるたびに決め直す） */
fun TimelineSnapshotDao.observeResolvedDay(date: LocalDate, zone: ZoneId): Flow<ResolvedDay> {
    val epochDay = date.toEpochDay()
    val base = TimelineDay.of(date, zone)
    return observeDaysByLocalDate(epochDay - 1, epochDay + 1).map { DayBoundaries.resolve(base, it) }
}

/**
 * 時刻 [time] を含む日の日付（タイムライン・訪問の履歴から開く日、今日を決める）
 *
 * 保存した日に入っていればその日付。なければ、[zone] での日付とその前後の日の区切り（[resolveDay]）を見て、
 * [time] を含む日にする。どれにも入らなければ [zone] での日付。
 * タイムゾーンが変わると、ある時刻の「今のタイムゾーンでの日付」と、その時刻が入っている日の日付は違うことがある
 * （東京で保存した10月2日の朝は、ロンドンでは10月1日の夜）。
 */
suspend fun TimelineSnapshotDao.dateContaining(time: Long, zone: ZoneId): LocalDate {
    getDayContaining(time)?.let { return LocalDate.ofEpochDay(it.localDate) }
    return dateAround(time, zone) { resolveDay(it, zone).day }
}

/** 保存した日すべての [DayIndex] */
suspend fun TimelineSnapshotDao.dayIndex(zone: ZoneId): DayIndex = DayIndex(getDaysByLocalDate(Long.MIN_VALUE, Long.MAX_VALUE), zone)

/** 保存した日の、区切りを決めたタイムゾーン（読めなければ [fallback]） */
fun TimelineDayEntity.zone(fallback: ZoneId): ZoneId =
    zoneId.takeIf { it.isNotEmpty() }?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: fallback
