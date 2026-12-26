package com.harugon.trode.ui.screens

import com.harugon.trode.time.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * 「最後に来た日」の表示（今日・昨日・N日前）を、時計の今日とタイムゾーンで数える
 */
class RelativeDayTest {

    private val tokyo = ZoneId.of("Asia/Tokyo")
    private val visit = LocalDateTime.of(2026, 10, 1, 23, 30).atZone(tokyo).toInstant().toEpochMilli()

    @Test
    fun `今日・昨日・N日前は、時計の今日から数える`() {
        val clock = FakeClock.at(LocalDateTime.of(2026, 10, 2, 8, 0), tokyo)
        assertEquals("昨日", relativeDay(visit, clock))

        clock.advance(2 * 24 * 60 * 60 * 1000L)
        assertEquals("3日前", relativeDay(visit, clock))
    }

    @Test
    fun `同じ時刻でも、タイムゾーンが変われば日付の数え方も変わる`() {
        val clock = FakeClock.at(LocalDateTime.of(2026, 10, 2, 8, 0), tokyo)
        assertEquals("昨日", relativeDay(visit, clock))

        // ロンドン（UTC）では、訪問も今もまだ10月1日
        clock.zoneId = ZoneOffset.UTC
        assertEquals("今日", relativeDay(visit, clock))
    }
}
