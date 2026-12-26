package com.harugon.trode.ask

import com.harugon.trode.timeline.ArrivalBand
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

/**
 * 「先週末」「去年の夏」「8月」のような言い方を日付に直す
 *
 * 日付の計算は小さな言語モデルが間違えやすいので、モデルには質問の言葉をそのまま抜き出させ、ここで計算する。
 * 週は月曜始まり（統計と同じ）。年のない月・日は、今日より前のいちばん近いものとする。
 */
object HistoryPeriods {

    /** 見つけた期間と、文の中の位置 */
    data class Found(val period: HistoryPeriod, val range: IntRange)

    private class Rule(val pattern: Regex, val resolve: (MatchResult, LocalDate) -> Pair<LocalDate, LocalDate>?)

    private const val UNIT = "(日|週間|週|か月|ヶ月|カ月|ヵ月|ケ月|年)"

    /** 上から順に試す（長い言い方を先に。「先週末」を「先週」と読まない） */
    private val rules: List<Rule> = listOf(
        rule("(\\d{4})[/-](\\d{1,2})[/-](\\d{1,2})") { m, _ -> day(m.int(1), m.int(2), m.int(3)) },
        rule("(\\d{4})年の?(\\d{1,2})月(\\d{1,2})日") { m, _ -> day(m.int(1), m.int(2), m.int(3)) },
        rule("(今年|去年|昨年|一昨年|おととし)の?(\\d{1,2})月(\\d{1,2})日") { m, today -> day(year(m.groupValues[1], today)!!, m.int(2), m.int(3)) },
        rule("(\\d{4}年|今年|去年|昨年|一昨年|おととし)の?(\\d{1,2})月") { m, today -> month(year(m.groupValues[1], today)!!, m.int(2)) },
        rule("(\\d{4}年|今年|去年|昨年|一昨年|おととし)?の?(年末年始|年末|年始|お?正月|ゴールデンウィーク|GW|お盆|クリスマス)") { m, today ->
            holiday(m.groupValues[2], year(m.groupValues[1], today), today)
        },
        rule("(\\d{4}年|今年|去年|昨年|一昨年|おととし)?の?(春|夏|秋|冬)(?=休み|[にのはもをと、]|\\s|$)(?:休み)?") { m, today ->
            season(m.groupValues[2], year(m.groupValues[1], today), today)
        },
        rule("(去年|昨年|一昨年|おととし)の?(今ごろ|今頃|今日|今月)") { m, today ->
            val then = today.withYear(year(m.groupValues[1], today)!!)
            when (m.groupValues[2]) {
                "今日" -> then to then
                "今月" -> YearMonth.from(then).days()
                else -> then.minusWeeks(1) to then.plusWeeks(1)
            }
        },
        rule("(\\d{4})年度") { m, _ -> LocalDate.of(m.int(1), 4, 1) to LocalDate.of(m.int(1) + 1, 3, 31) },
        rule("(\\d{4})年(?!前|間|以内|ぶり)") { m, _ -> years(m.int(1)) },
        rule("(\\d{1,2})月(\\d{1,2})日") { m, today -> recent(today) { day(it, m.int(1), m.int(2)) } },
        rule("(\\d{1,2})/(\\d{1,2})(?!\\d)") { m, today -> recent(today) { day(it, m.int(1), m.int(2)) } },
        rule("(?<![\\d数])(\\d{1,2})月(?!間)") { m, today -> recent(today) { month(it, m.int(1)) } },
        rule("(\\d{1,3})${UNIT}前") { m, today -> ago(m.int(1), m.groupValues[2], today) },
        rule("(?:直近|過去|最近|ここ|この)の?(\\d{1,3})$UNIT(?:間|以内)?") { m, today -> lastSpan(m.int(1), m.groupValues[2], today) },
        rule("(\\d{1,3})$UNIT(?:間|以内)") { m, today -> lastSpan(m.int(1), m.groupValues[2], today) },
        rule("(?:直近|過去|最近|ここ|この)の?半年(?:間)?|(?<!後|前|上|下)半年(?:間|以内)?(?!くらい|ぐらい|ほど|前)") { _, today -> today.minusMonths(6).plusDays(1) to today },
        rule("(?:直近|過去|最近|ここ|この)の?[一1]年(?:間)?") { _, today -> today.minusYears(1).plusDays(1) to today },
        rule("(?:直近|過去|最近|ここ|この)の?[一1](?:か|ヶ|カ|ヵ|ケ)月(?:間)?") { _, today -> today.minusMonths(1).plusDays(1) to today },
        rule("(?:直近|過去|最近|ここ|この)の?一週間") { _, today -> today.minusDays(6) to today },
        rule("一昨日|おととい|おとつい") { _, today -> today.minusDays(2).let { it to it } },
        rule("昨日|きのう|昨夜|昨晩|ゆうべ") { _, today -> today.minusDays(1).let { it to it } },
        rule("今日|きょう|本日|今朝|今晩|今夜") { _, today -> today to today },
        rule("先週の?(?:週末|土日)|先週末|前の週末|この前の?(?:週末|土日)|こないだの?(?:週末|土日)") { _, today -> weekend(today, -1) },
        rule("今週の?(?:週末|土日)|今週末|この(?:週末|土日)") { _, today -> weekend(today, 0) },
        rule("(先々週|先週|今週)の?([月火水木金土日])曜日?") { m, today ->
            val offset = when (m.groupValues[1]) { "先々週" -> -2L; "先週" -> -1L; else -> 0L }
            week(today, offset).first.plusDays("月火水木金土日".indexOf(m.groupValues[2]).toLong()).let { it to it }
        },
        rule("(?:この前|こないだ|この間|前)の?([月火水木金土日])曜日?") { m, today ->
            today.with(TemporalAdjusters.previous(DayOfWeek.of("月火水木金土日".indexOf(m.groupValues[1]) + 1))).let { it to it }
        },
        rule("先々週") { _, today -> week(today, -2) },
        rule("先週|前の週") { _, today -> week(today, -1) },
        rule("今週") { _, today -> week(today, 0) },
        rule("先々月") { _, today -> YearMonth.from(today).minusMonths(2).days() },
        rule("先月|前の月") { _, today -> YearMonth.from(today).minusMonths(1).days() },
        rule("今月") { _, today -> YearMonth.from(today).days() },
        rule("今年度") { _, today -> fiscal(today, 0) },
        rule("昨年度|去年度") { _, today -> fiscal(today, -1) },
        rule("一昨年|おととし") { _, today -> years(today.year - 2) },
        rule("去年|昨年|前の年") { _, today -> years(today.year - 1) },
        rule("今年|本年") { _, today -> years(today.year) }
    )

    /** [text] の中の、いちばん確かな期間（なければ null）。「4月から6月まで」「先月以降」のような範囲も読む */
    fun find(text: String, today: LocalDate): Found? {
        val first = findOne(text, today) ?: return null
        val rest = text.substring(first.range.last + 1)
        val from = Regex("^(?:から|以降|〜|~|-|ー)").find(rest)
        if (from != null) {
            val second = findOne(rest.substring(from.value.length), today)?.takeIf { it.range.first == 0 }
            val start = first.period.first ?: return first
            // 「11月から2月」のように年をまたぐときは、始まりを1年前にする
            if (second != null) {
                val end = second.period.last!!
                val begin = if (start > end) LocalDate.ofEpochDay(start).minusYears(1).toEpochDay() else start
                val until = Regex("^まで").find(rest.substring(from.value.length + second.range.last + 1))?.value?.length ?: 0
                return Found(
                    HistoryPeriod("${first.period.label}〜${second.period.label}", begin, end),
                    first.range.first..first.range.last + from.value.length + second.range.last + 1 + until
                )
            }
            // 「から」だけでは場所の「家から」と紛れないが、「先週から」は今日まで
            return Found(HistoryPeriod("${first.period.label}から", start, today.toEpochDay()), first.range.first..first.range.last + from.value.length)
        }
        Regex("^(?:まで|以前)").find(rest)?.let {
            return Found(HistoryPeriod("${first.period.label}まで", null, first.period.last), first.range.first..first.range.last + it.value.length)
        }
        return first
    }

    /** 期間の言葉だけの文から（画面・モデルの出力。読めなければ null） */
    fun parse(text: String, today: LocalDate): HistoryPeriod? = find(HistoryWord.normalize(text).trim(), today)?.period

    private fun findOne(text: String, today: LocalDate): Found? = rules.firstNotNullOfOrNull { rule ->
        val match = rule.pattern.find(text) ?: return@firstNotNullOfOrNull null
        val days = rule.resolve(match, today) ?: return@firstNotNullOfOrNull null
        Found(HistoryPeriod.of(match.value.trim(), days.first, days.second), match.range)
    }

    /** 曜日の言葉（なければ空）。土日・平日・「火曜と木曜」 */
    fun weekdays(text: String): Set<Int> = when {
        Regex("土日|週末|休日").containsMatchIn(text) -> HistoryQuery.WEEKEND
        "平日" in text -> HistoryQuery.WORKDAYS
        else -> Regex("([月火水木金土日])曜").findAll(text).map { "月火水木金土日".indexOf(it.groupValues[1]) + 1 }.toSet()
    }

    /** 時間帯の言葉（なければ空） */
    fun bands(text: String): Set<ArrivalBand> = buildSet {
        if (Regex("深夜|夜中|真夜中").containsMatchIn(text)) add(ArrivalBand.LATE_NIGHT)
        if (Regex("早朝|朝(?=[にのはも一]|どこ|何|ご飯|ごはん|食|から|方|$)|午前中?").containsMatchIn(text)) add(ArrivalBand.MORNING)
        if (Regex("(?:お)?昼(?=[にのはも間]|どこ|何|ご飯|ごはん|食|休み|過ぎ|$)|ランチ|正午").containsMatchIn(text)) add(ArrivalBand.DAYTIME)
        if ("夕方" in text) add(ArrivalBand.EVENING)
        if (Regex("夕(?:食|飯|ご飯|ごはん)|ディナー").containsMatchIn(text)) { add(ArrivalBand.EVENING); add(ArrivalBand.NIGHT) }
        if (Regex("(?<![深今昨])(?:夜|晩)(?=[にのはも]|どこ|何|ご飯|ごはん|遅く|$)").containsMatchIn(text)) add(ArrivalBand.NIGHT)
    }

    private fun rule(pattern: String, resolve: (MatchResult, LocalDate) -> Pair<LocalDate, LocalDate>?) = Rule(Regex(pattern), resolve)

    private fun MatchResult.int(group: Int): Int = groupValues[group].toInt()

    private fun day(year: Int, month: Int, day: Int): Pair<LocalDate, LocalDate>? = try {
        LocalDate.of(year, month, day).let { it to it }
    } catch (_: DateTimeException) {
        null
    }

    private fun month(year: Int, month: Int): Pair<LocalDate, LocalDate>? = if (month in 1..12) YearMonth.of(year, month).days() else null

    private fun YearMonth.days() = atDay(1) to atEndOfMonth()

    private fun years(year: Int): Pair<LocalDate, LocalDate> = LocalDate.of(year, 1, 1) to LocalDate.of(year, 12, 31)

    private fun fiscal(today: LocalDate, offset: Int): Pair<LocalDate, LocalDate> {
        val year = (if (today.monthValue >= 4) today.year else today.year - 1) + offset
        return LocalDate.of(year, 4, 1) to LocalDate.of(year + 1, 3, 31)
    }

    private fun year(word: String, today: LocalDate): Int? = when (word) {
        "" -> null
        "今年" -> today.year
        "去年", "昨年" -> today.year - 1
        "一昨年", "おととし" -> today.year - 2
        else -> word.removeSuffix("年").toInt()
    }

    /** 今日までの、いちばん近い年のもの（うるう日は、あった年までさかのぼる） */
    private fun recent(today: LocalDate, of: (Int) -> Pair<LocalDate, LocalDate>?): Pair<LocalDate, LocalDate>? =
        (0..LEAP_YEARS).firstNotNullOfOrNull { back -> of(today.year - back)?.takeIf { !it.first.isAfter(today) } }

    /** うるう年の間隔（西暦2100年などの、4年ごとの例外をまたぐ場合） */
    private const val LEAP_YEARS = 8

    private fun week(today: LocalDate, offset: Long): Pair<LocalDate, LocalDate> =
        today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusWeeks(offset).let { it to it.plusDays(6) }

    private fun weekend(today: LocalDate, offset: Long): Pair<LocalDate, LocalDate> = week(today, offset).let { it.first.plusDays(5) to it.second }

    private fun season(name: String, year: Int?, today: LocalDate): Pair<LocalDate, LocalDate>? {
        val start = when (name) { "春" -> 3; "夏" -> 6; "秋" -> 9; else -> 12 }
        fun of(y: Int) = YearMonth.of(y, start).atDay(1) to YearMonth.of(y, start).plusMonths(2).atEndOfMonth()
        return year?.let(::of) ?: recent(today, ::of)
    }

    private fun holiday(name: String, year: Int?, today: LocalDate): Pair<LocalDate, LocalDate>? {
        fun of(y: Int): Pair<LocalDate, LocalDate> = when (name) {
            "年末" -> LocalDate.of(y, 12, 28) to LocalDate.of(y, 12, 31)
            "年末年始" -> LocalDate.of(y, 12, 28) to LocalDate.of(y + 1, 1, 4)
            "ゴールデンウィーク", "GW" -> LocalDate.of(y, 4, 29) to LocalDate.of(y, 5, 6)
            "お盆" -> LocalDate.of(y, 8, 11) to LocalDate.of(y, 8, 17)
            "クリスマス" -> LocalDate.of(y, 12, 24) to LocalDate.of(y, 12, 25)
            else -> LocalDate.of(y, 1, 1) to LocalDate.of(y, 1, 4)
        }
        return year?.let(::of) ?: recent(today, ::of)
    }

    /** [n] 日前の日・[n] 週間前の週・[n] か月前の月・[n] 年前の年 */
    private fun ago(n: Int, unit: String, today: LocalDate): Pair<LocalDate, LocalDate> = when (unit[0]) {
        '日' -> today.minusDays(n.toLong()).let { it to it }
        '週' -> week(today, -n.toLong())
        '年' -> years(today.year - n)
        else -> YearMonth.from(today).minusMonths(n.toLong()).days()
    }

    /** 今日までの [n] 日・週間・か月・年 */
    private fun lastSpan(n: Int, unit: String, today: LocalDate): Pair<LocalDate, LocalDate>? {
        if (n == 0) return null
        val count = n.toLong()
        val first = when (unit[0]) {
            '日' -> today.minusDays(count - 1)
            '週' -> today.minusWeeks(count).plusDays(1)
            '年' -> today.minusYears(count).plusDays(1)
            else -> today.minusMonths(count).plusDays(1)
        }
        return first to today
    }
}
