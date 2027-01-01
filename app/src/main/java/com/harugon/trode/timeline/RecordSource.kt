package com.harugon.trode.timeline

import java.time.LocalDate

/** その日の記録の出どころ（1日の中身は、どちらか片方だけ。ImportedSegmentEntity を参照） */
enum class RecordSource {
    /** この端末で Trode が記録した日 */
    TRODE,

    /** Google タイムラインから取り込んだ日 */
    GOOGLE_TIMELINE
}

/**
 * 出どころを1つに絞った日ごとのタイムライン
 *
 * @property days 絞った日ごとの区間（もう片方の日は、日付を残して中身を空にする。グラフの日付を詰めないため）
 * @property source どちらの記録か
 * @property otherDays もう片方の記録がある日の数（0 なら、期間の中に片方しかない）
 */
data class SourcedDays(
    val days: List<Pair<LocalDate, List<TimelineEntry>>>,
    val source: RecordSource,
    val otherDays: Int
)

/**
 * 統計で、Trode の記録と取り込んだ記録を足し合わせないように分ける
 *
 * Google の経路は間引いた点で、滞在・移動の区切りも Google の判定なので、Trode の記録とは精度も基準も違う。
 * 1つの合計にすると、どちらの数字でもなくなる。android.* に依存しないため、JVMユニットテストで検証できる。
 */
object RecordSources {

    /**
     * @param importedDates 取り込んだ区間のある日
     * @param preferred 両方あるときに使う方（片方しかなければ、ある方を使う）
     */
    fun pick(
        days: List<Pair<LocalDate, List<TimelineEntry>>>,
        importedDates: Set<LocalDate>,
        preferred: RecordSource
    ): SourcedDays {
        fun sourceOf(date: LocalDate) = if (date in importedDates) RecordSource.GOOGLE_TIMELINE else RecordSource.TRODE
        val recorded = days.filter { (_, entries) -> entries.any { it.segment !is GapSegment } }
            .groupingBy { sourceOf(it.first) }.eachCount()
        val source = when {
            preferred in recorded -> preferred
            else -> recorded.keys.firstOrNull() ?: RecordSource.TRODE
        }
        return SourcedDays(
            days = days.map { (date, entries) -> date to if (sourceOf(date) == source) entries else emptyList() },
            source = source,
            otherDays = recorded.filterKeys { it != source }.values.sum()
        )
    }
}
