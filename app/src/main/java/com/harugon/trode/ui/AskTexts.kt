package com.harugon.trode.ui

import com.harugon.trode.ask.HistoryAnswer
import com.harugon.trode.ask.HistoryAsk
import com.harugon.trode.ask.HistoryHit
import com.harugon.trode.ask.HistoryQuery
import com.harugon.trode.ask.HistoryRank
import com.harugon.trode.ask.HistorySubject
import com.harugon.trode.timeline.MovementMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 答えのカードの言葉（例: いちばん新しい訪問／10月14日(水)／駅前歯科・17:05〜17:50／71日前です。今年は3回行っています。）
 */
data class AskAnswerText(val caption: String, val headline: String, val detail: String? = null, val notes: List<String> = emptyList())

/**
 * 「履歴に聞く」の答えの言い方（数字はすべて記録から数えたもの。android.* に依存しない）
 */
object AskTexts {

    private val thisYearDate = DateTimeFormatter.ofPattern("M月d日(E)", Locale.JAPANESE)
    private val otherYearDate = DateTimeFormatter.ofPattern("yyyy年M月d日(E)", Locale.JAPANESE)
    private val time = DateTimeFormatter.ofPattern("H:mm", Locale.JAPANESE)

    fun date(date: LocalDate, today: LocalDate): String = date.format(if (date.year == today.year) thisYearDate else otherYearDate)

    fun answer(answer: HistoryAnswer, zone: ZoneId): AskAnswerText {
        val query = answer.query
        val today = answer.today
        val caption = caption(query)
        val limits = limits(answer, today)
        if (answer.hits.isEmpty()) {
            val counted = query.ask == HistoryAsk.COUNT
            return AskAnswerText(caption, if (counted) count(0, query) else "見つかりませんでした", if (counted) "条件に合う記録はありません" else null, limits)
        }
        val latest = answer.hits.maxBy { it.start }
        val last = "最後は${date(latest.date, today)}です。"
        val total = total(answer.totalMs, answer.totalMeters, query)
        return when (query.ask) {
            HistoryAsk.LATEST, HistoryAsk.FIRST -> {
                val hit = if (query.ask == HistoryAsk.LATEST) latest else answer.hits.minBy { it.start }
                val day = hit.date
                val note = ago(day, today) + when {
                    query.ask == HistoryAsk.FIRST -> "これまでに${count(answer.hits.size, query)}です。".takeIf { answer.hits.size > 1 }.orEmpty()
                    answer.thisYear == null || answer.thisYear == 0 -> ""
                    query.subject == HistorySubject.VISIT -> "今年は${answer.thisYear}回行っています。"
                    else -> "今年は${count(answer.thisYear, query)}です。"
                }
                AskAnswerText(caption, date(day, today), detail(hit, zone), listOf(note) + limits)
            }
            HistoryAsk.COUNT -> AskAnswerText(
                caption, count(answer.hits.size, query), total, listOf(last + listOfNotNull(days(answer), rate(answer, today)).joinToString("")) + limits
            )
            HistoryAsk.DURATION -> AskAnswerText(
                caption, UiFormats.duration(answer.totalMs), "${count(answer.hits.size, query)}の合計",
                listOf("1回あたり${UiFormats.duration(answer.totalMs / answer.hits.size)}です。") + limits
            )
            HistoryAsk.DISTANCE -> AskAnswerText(
                caption, UiFormats.distance(answer.totalMeters), "${count(answer.hits.size, query)}・${UiFormats.duration(answer.totalMs)}", limits
            )
            HistoryAsk.TOP_COUNT, HistoryAsk.TOP_DURATION -> {
                val top = answer.ranks.first()
                AskAnswerText(caption, name(top), rankDetail(top, query), listOf("最後は${date(top.latest.date, today)}です。") + limits)
            }
            HistoryAsk.TOP_DAY -> {
                val top = answer.ranks.first()
                AskAnswerText(caption, date(top.date!!, today), rankDetail(top, query), limits)
            }
            HistoryAsk.LIST -> AskAnswerText(caption, count(answer.hits.size, query, listed = true), total, limits)
        }
    }

    private fun caption(query: HistoryQuery): String {
        val what = what(query)
        return when (query.ask) {
            HistoryAsk.LATEST -> "いちばん新しい$what"
            HistoryAsk.FIRST -> "いちばん古い$what"
            HistoryAsk.COUNT -> did(query) + "回数"
            HistoryAsk.DURATION -> did(query) + "時間"
            HistoryAsk.DISTANCE -> did(query) + "距離"
            HistoryAsk.TOP_COUNT -> "いちばんよく行く場所"
            HistoryAsk.TOP_DURATION -> "いちばん長くいた場所"
            HistoryAsk.TOP_DAY -> if (query.subject == HistorySubject.VISIT) "いちばん長くいた日" else "いちばん長く${did(query)}日"
            HistoryAsk.LIST -> "見つかった$what"
        }
    }

    /** したことの言い方（例: 歩いた・電車に乗った・行った） */
    private fun did(query: HistoryQuery): String = when (query.subject) {
        HistorySubject.VISIT -> if (query.ask == HistoryAsk.COUNT) "行った" else "いた"
        HistorySubject.NOTE -> "書いた"
        HistorySubject.TRIP -> when (query.mode) {
            MovementMode.WALKING -> "歩いた"
            MovementMode.RUNNING -> "走った"
            MovementMode.BICYCLE, MovementMode.VEHICLE -> "${what(query)}に乗った"
            else -> "移動した"
        }
    }

    /** 調べたものの呼び名（移動は、分かれば手段で呼ぶ） */
    private fun what(query: HistoryQuery): String = when (query.subject) {
        HistorySubject.TRIP -> query.ride ?: query.vehicle?.label ?: query.mode?.takeIf { it != MovementMode.VEHICLE }?.label ?: if (query.mode == null) "移動" else "乗り物"
        else -> query.subject.label
    }

    private fun count(count: Int, query: HistoryQuery, listed: Boolean = false): String =
        if (listed || query.subject == HistorySubject.NOTE) "${count}件" else "${count}回"

    private fun total(ms: Long, meters: Double, query: HistoryQuery): String? = when (query.subject) {
        HistorySubject.VISIT -> "合計${UiFormats.duration(ms)}"
        HistorySubject.TRIP -> "合計${UiFormats.distance(meters)}・${UiFormats.duration(ms)}"
        HistorySubject.NOTE -> null
    }

    /** 1日に何度もあるときの日数（「何日歩いた？」の答えになる） */
    private fun days(answer: HistoryAnswer): String? {
        val days = answer.hits.mapTo(mutableSetOf()) { it.date }.size
        return if (days == answer.hits.size) null else "日数では${days}日です。"
    }

    /** 長い期間の回数は、月あたりにも直す（「どのくらいの頻度で行ってる？」の答えになる） */
    private fun rate(answer: HistoryAnswer, today: LocalDate): String? {
        val since = answer.since ?: return null
        val period = answer.query.period
        val first = maxOf(period.first ?: since.toEpochDay(), since.toEpochDay())
        val last = minOf(period.last ?: today.toEpochDay(), today.toEpochDay())
        val months = (last - first + 1) / DAYS_IN_MONTH
        if (months < 2 || answer.hits.size < 2) return null
        val rate = answer.hits.size / months
        return if (rate >= 1) "月に約${String.format(Locale.US, "%.1f", rate).removeSuffix(".0")}回です。" else "約${(1 / rate).roundToInt().coerceAtLeast(1)}か月に1回です。"
    }

    private const val DAYS_IN_MONTH = 30.44

    /** 例: 71日前です。1年2か月前です。 */
    fun ago(date: LocalDate, today: LocalDate): String {
        val days = ChronoUnit.DAYS.between(date, today)
        val months = ChronoUnit.MONTHS.between(date, today)
        return when {
            days <= 0 -> "今日です。"
            days == 1L -> "昨日です。"
            months < 12 -> "${days}日前です。"
            months % 12 == 0L -> "${months / 12}年前です。"
            else -> "${months / 12}年${months % 12}か月前です。"
        }
    }

    /** 答えに入っていないかもしれない記録の断り */
    private fun limits(answer: HistoryAnswer, today: LocalDate): List<String> = buildList {
        val asked = answer.query.period.first?.let(LocalDate::ofEpochDay)
        val since = answer.since
        when {
            since == null -> add("まだ記録がありません。")
            asked != null && asked < since && (answer.query.period.last ?: Long.MAX_VALUE) < since.toEpochDay() || answer.hits.isEmpty() && asked != null && asked < since ->
                add("記録は${date(since, today)}に始まっています。それより前のことは分かりません。")
            asked != null && asked < since -> add("記録が始まった${date(since, today)}からの分です。")
        }
        if (answer.unknownVehicles > 0) add("種類の分からない乗り物の移動が${answer.unknownVehicles}回あり、数えていません。")
    }

    /** 例: 駅前歯科・17:05〜17:50 */
    private fun detail(hit: HistoryHit, zone: ZoneId): String {
        hit.note?.let { return noteText(hit) }
        return "${title(hit)}・${times(hit, zone)}"
    }

    /** 行の題（訪問は場所の名前、移動は手段と行き先） */
    fun title(hit: HistoryHit): String {
        if (hit.note != null) return noteText(hit)
        val place = hit.place?.displayName
        val trip = hit.trip ?: return place.orEmpty()
        return trip.name.title + place?.let { "・${it}へ" }.orEmpty()
    }

    fun times(hit: HistoryHit, zone: ZoneId): String {
        fun at(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone)
        val start = at(hit.start)
        val end = at(hit.end)
        val days = ChronoUnit.DAYS.between(start.toLocalDate(), end.toLocalDate())
        return "${start.format(time)}〜" + (if (days == 0L) "" else if (days == 1L) "翌" else "${days}日後の") + end.format(time)
    }

    private fun noteText(hit: HistoryHit): String {
        val note = hit.note ?: return ""
        val text = note.text.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
            ?: com.harugon.trode.timeline.NoteTags.decode(note.tags).joinToString(" ") { "#$it" }
        return listOfNotNull(hit.place?.displayName ?: note.label, text).joinToString("・")
    }

    fun name(rank: HistoryRank): String = rank.place?.displayName ?: "場所の分からない移動"

    /** 例: 12回・8時間30分 */
    fun rankDetail(rank: HistoryRank, query: HistoryQuery): String = when (query.subject) {
        HistorySubject.TRIP -> "${UiFormats.distance(rank.meters)}・${UiFormats.duration(rank.durationMs)}"
        else -> "${rank.count}回・合計${UiFormats.duration(rank.durationMs)}"
    }

    /** 1位と比べた割合（並べた順に使った数で比べる。0〜1） */
    fun rankShare(rank: HistoryRank, answer: HistoryAnswer): Float {
        fun value(rank: HistoryRank): Double = when {
            answer.query.ask == HistoryAsk.TOP_COUNT -> rank.count.toDouble()
            answer.query.ask == HistoryAsk.TOP_DAY && answer.query.subject == HistorySubject.TRIP -> rank.meters
            else -> rank.durationMs.toDouble()
        }
        val top = answer.ranks.firstOrNull()?.let(::value) ?: return 0f
        return if (top > 0) (value(rank) / top).toFloat().coerceIn(0f, 1f) else 0f
    }

    /** 右の札（いた時間・進んだ距離。メモにはない） */
    fun badge(hit: HistoryHit): String? = when {
        hit.note != null -> null
        hit.trip != null -> UiFormats.distance(hit.meters)
        else -> UiFormats.duration(hit.durationMs)
    }

    /** 一覧の見出し（数えたもの） */
    fun listTitle(query: HistoryQuery): String = when (query.ask) {
        HistoryAsk.TOP_COUNT, HistoryAsk.TOP_DURATION -> "場所ごと"
        HistoryAsk.TOP_DAY -> "日ごと"
        HistoryAsk.LIST -> "${query.subject.label}の一覧"
        else -> "数えた${query.subject.label}"
    }
}
