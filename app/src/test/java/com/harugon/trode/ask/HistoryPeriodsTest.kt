package com.harugon.trode.ask

import com.harugon.trode.timeline.ArrivalBand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 期間の言い方を日付に直す（2026年12月24日は木曜） */
class HistoryPeriodsTest {
    private val today = LocalDate.of(2026, 12, 24)

    private fun check(text: String, first: String?, last: String?) {
        val period = HistoryPeriods.parse(text, today)
        assertEquals(text, first?.let(LocalDate::parse), period?.first?.let(LocalDate::ofEpochDay))
        assertEquals(text, last?.let(LocalDate::parse), period?.last?.let(LocalDate::ofEpochDay))
    }

    @Test
    fun `日・週・月・年の言い方`() {
        check("昨日", "2026-12-23", "2026-12-23")
        check("先週", "2026-12-14", "2026-12-20")
        check("先週末", "2026-12-19", "2026-12-20")
        check("先週の水曜", "2026-12-16", "2026-12-16")
        check("この前の日曜", "2026-12-20", "2026-12-20")
        check("先月", "2026-11-01", "2026-11-30")
        check("3か月前", "2026-09-01", "2026-09-30")
        check("直近3か月", "2026-09-25", "2026-12-24")
        check("去年", "2025-01-01", "2025-12-31")
        check("今年度", "2026-04-01", "2027-03-31")
    }

    @Test
    fun `年のない日付は、今日までのいちばん近いもの`() {
        check("8月", "2026-08-01", "2026-08-31")
        check("12月31日", "2025-12-31", "2025-12-31")
        check("2月29日", "2024-02-29", "2024-02-29")
        check("去年の夏", "2025-06-01", "2025-08-31")
        check("年末年始", "2025-12-28", "2026-01-04")
        check("お正月", "2026-01-01", "2026-01-04")
    }

    @Test
    fun `前の年の同じころ`() {
        check("一昨年の今ごろ", "2024-12-17", "2024-12-31")
        check("去年の今日", "2025-12-24", "2025-12-24")
        check("去年の今月", "2025-12-01", "2025-12-31")
    }

    @Test
    fun `範囲と、続いた2つの期間`() {
        check("4月から6月まで", "2026-04-01", "2026-06-30")
        check("11月から2月", "2025-11-01", "2026-02-28")
        check("先月から", "2026-11-01", "2026-12-24")
        check("去年まで", null, "2025-12-31")
        val last = HistoryPeriods.parse("先月", today)!!
        val now = HistoryPeriods.parse("今月", today)!!
        assertEquals("先月・今月", now.joined(last)?.label)
        assertNull("離れた期間はつなげない", HistoryPeriods.parse("去年の夏", today)!!.joined(now))
        assertNull(HistoryPeriod.ALL.joined(now))
    }

    @Test
    fun `期間ではない言い方を、期間と読まない`() {
        check("半年くらい前だっけ", null, null)
        check("何年前", null, null)
        check("春日部", null, null)
        check("13月", null, null)
    }

    @Test
    fun `曜日と時間帯`() {
        assertEquals(setOf(6, 7), HistoryPeriods.weekdays("週末に"))
        assertEquals(setOf(2, 4), HistoryPeriods.weekdays("火曜と木曜"))
        assertEquals(setOf(ArrivalBand.NIGHT), HistoryPeriods.bands("おとといの夜どこで"))
        assertEquals(setOf(ArrivalBand.LATE_NIGHT), HistoryPeriods.bands("深夜に"))
        assertTrue("今夜は日付で決まる", HistoryPeriods.bands("今夜").isEmpty())
    }
}
