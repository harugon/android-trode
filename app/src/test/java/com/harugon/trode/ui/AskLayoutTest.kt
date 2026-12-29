package com.harugon.trode.ui

import com.harugon.trode.ask.HistoryAnswer
import com.harugon.trode.ask.HistoryAnswers
import com.harugon.trode.ask.HistoryAsk
import com.harugon.trode.ask.HistoryQuery
import com.harugon.trode.ask.HistoryRecords
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.timeline.DayIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** 履歴に聞く: 聞かれたことに合わせて、数字・写真・地図・一覧のどれを出すか */
class AskLayoutTest {
    private val zone = ZoneId.of("Asia/Tokyo")
    private val places = (1L..12L).map {
        PlaceEntity(placeId = it, latitude = 35.0 + it / 100.0, longitude = 139.0, radiusMeters = 50.0, name = "見本$it", createdAt = 0, updatedAt = 0)
    }

    /** 番号の大きい場所ほど、多く・長く行っている */
    private val visits = places.flatMap { place -> (1..place.placeId.toInt()).map { place.placeId to it } }.mapIndexed { i, (place, _) ->
        val start = LocalDateTime.of(2026, 1, 1, 10, 0).plusDays(i.toLong()).atZone(zone).toInstant().toEpochMilli()
        VisitEntity(visitId = i + 1L, placeId = place, startTime = start, endTime = start + 3_600_000L, latitude = 35.0, longitude = 139.0)
    }
    private val records = HistoryRecords(DayIndex(emptyList(), zone), places, visits, emptyList(), emptyList())

    private fun answer(ask: HistoryAsk): HistoryAnswer = HistoryAnswers.answer(HistoryQuery(ask = ask), records, LocalDate.of(2026, 12, 24), zone)
    private fun layout(ask: HistoryAsk) = AskLayout.of(answer(ask))

    @Test
    fun `いつかを聞かれたら、答えの1回だけの場所と写真を出す`() {
        layout(HistoryAsk.LATEST).let {
            assertEquals(listOf(12L), it.pins.map { pin -> pin.place.placeId })
            assertEquals(listOf(visits.last().startTime), it.photoHits.map { hit -> hit.start })
            assertEquals(visits.last().startTime, it.answered?.start)
            assertFalse("ほかの記録はたたむ", it.listOpen)
        }
        assertEquals(visits.first().startTime, layout(HistoryAsk.FIRST).answered?.start)
    }

    @Test
    fun `時間を聞かれたら、数字だけを出す`() {
        val layout = layout(HistoryAsk.DURATION)
        assertTrue(layout.numberOnly)
        assertTrue(layout.pins.isEmpty() && layout.photoHits.isEmpty())
        assertFalse(layout.listOpen)
    }

    @Test
    fun `回数と一覧では、同じ場所の印を1つにまとめる`() {
        assertEquals(12, layout(HistoryAsk.COUNT).pins.size)
        assertEquals(50, layout(HistoryAsk.COUNT).photoHits.size)
        assertFalse(layout(HistoryAsk.COUNT).listOpen)
        assertTrue(layout(HistoryAsk.LIST).listOpen)
        assertNull(layout(HistoryAsk.LIST).answered)
    }

    @Test
    fun `よく行く場所は10位までに番号を付け、棒は1位と比べる`() {
        val layout = layout(HistoryAsk.TOP_COUNT)
        assertEquals((1..10).toList(), layout.pins.map { it.order })
        assertEquals(12L, layout.pins.first().place.placeId)
        val answer = answer(HistoryAsk.TOP_COUNT)
        assertEquals(1f, AskTexts.rankShare(answer.ranks.first(), answer), 0.001f)
        assertEquals(0.5f, AskTexts.rankShare(answer.ranks.first { it.place?.placeId == 6L }, answer), 0.001f)
    }

    @Test
    fun `見つからなければ、写真も地図も出さない`() {
        val layout = AskLayout.of(HistoryAnswer(HistoryQuery(ask = HistoryAsk.LATEST), LocalDate.of(2026, 12, 24), emptyList()))
        assertTrue(layout.pins.isEmpty() && layout.photoHits.isEmpty())
        assertNull(layout.answered)
    }
}
