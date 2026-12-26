package com.harugon.trode.ui

import com.harugon.trode.ask.HistoryAnswer
import com.harugon.trode.ask.HistoryAsk
import com.harugon.trode.ask.HistoryHit
import com.harugon.trode.ask.HistoryPeriod
import com.harugon.trode.ask.HistoryPortion
import com.harugon.trode.ask.HistoryQuery
import com.harugon.trode.ask.HistorySubject
import com.harugon.trode.ask.HistoryTrip
import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.PassName
import com.harugon.trode.timeline.VehicleKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** 答えの言い方 */
class AskTextsTest {
    private val zone = ZoneId.of("Asia/Tokyo")
    private val today = LocalDate.of(2026, 12, 24)
    private val since = LocalDate.of(2025, 1, 1)
    private val dentist = PlaceEntity(placeId = 1, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = "駅前歯科", createdAt = 0, updatedAt = 0)

    private fun at(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()
    private fun day(text: String) = LocalDateTime.parse(text).toLocalDate()
    private fun visit(from: String, minutes: Int) = HistoryHit(at(from), at(from) + minutes * 60_000L, listOf(HistoryPortion(day(from), minutes * 60_000L)), dentist)
    private fun trip(from: String, minutes: Int, meters: Double, name: PassName = PassName("歩行", MovementMode.WALKING), to: PlaceEntity? = null) =
        HistoryHit(at(from), at(from) + minutes * 60_000L, listOf(HistoryPortion(day(from), minutes * 60_000L, meters)), to, HistoryTrip(day(from), at(from), at(from) + minutes * 60_000L, name.mode, meters, name, to))

    private fun text(answer: HistoryAnswer) = AskTexts.answer(answer, zone)

    private val visits = listOf(visit("2026-10-14T17:05", 45), visit("2026-06-17T17:00", 50), visit("2026-02-18T17:10", 40))

    @Test
    fun `いちばん新しい日`() {
        val text = text(HistoryAnswer(HistoryQuery(ask = HistoryAsk.LATEST), today, visits, thisYear = 3, since = since))
        assertEquals("いちばん新しい訪問", text.caption)
        assertEquals("10月14日(水)", text.headline)
        assertEquals("駅前歯科・17:05〜17:50", text.detail)
        assertEquals(listOf("71日前です。今年は3回行っています。"), text.notes)
    }

    @Test
    fun `回数は、日数と頻度も添える`() {
        val text = text(HistoryAnswer(HistoryQuery(ask = HistoryAsk.COUNT), today, visits, since = since))
        assertEquals("行った回数", text.caption)
        assertEquals("3回", text.headline)
        assertEquals("合計2時間15分", text.detail)
        assertEquals(listOf("最後は10月14日(水)です。約8か月に1回です。"), text.notes)
        val sameDay = listOf(visit("2026-12-01T09:00", 30), visit("2026-12-01T15:00", 30))
        val month = HistoryPeriod.of("今月", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))
        assertEquals(listOf("最後は12月1日(火)です。日数では1日です。"), text(HistoryAnswer(HistoryQuery(ask = HistoryAsk.COUNT, period = month), today, sameDay, since = since)).notes)
    }

    @Test
    fun `移動は、したことの言葉で答える`() {
        val walks = listOf(trip("2026-12-20T09:00", 60, 4700.0), trip("2026-12-19T09:00", 30, 2300.0))
        val text = text(HistoryAnswer(HistoryQuery(HistorySubject.TRIP, HistoryAsk.DISTANCE, mode = MovementMode.WALKING), today, walks, since = since))
        assertEquals("歩いた距離", text.caption)
        assertEquals("7.0km", text.headline)
        assertEquals("2回・1時間30分", text.detail)
        fun caption(query: HistoryQuery) = text(HistoryAnswer(query, today, walks, since = since)).caption
        assertEquals("電車に乗った回数", caption(HistoryQuery(HistorySubject.TRIP, HistoryAsk.COUNT, mode = MovementMode.VEHICLE, vehicle = VehicleKind.TRAIN)))
        assertEquals("移動した時間", caption(HistoryQuery(HistorySubject.TRIP, HistoryAsk.DURATION)))
        assertEquals("いちばん新しい山手線", caption(HistoryQuery(HistorySubject.TRIP, HistoryAsk.LATEST, ride = "山手線")))
    }

    @Test
    fun `見つからないときと、記録が始まる前を聞かれたとき`() {
        val lastYear = HistoryPeriod.of("去年", LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31))
        val none = text(HistoryAnswer(HistoryQuery(ask = HistoryAsk.LATEST), today, emptyList(), since = since))
        assertEquals("見つかりませんでした", none.headline)
        assertTrue(none.notes.isEmpty())
        assertEquals("0回", text(HistoryAnswer(HistoryQuery(ask = HistoryAsk.COUNT), today, emptyList(), since = since)).headline)
        val before = text(HistoryAnswer(HistoryQuery(ask = HistoryAsk.COUNT, period = lastYear), today, emptyList(), since = LocalDate.of(2026, 3, 1)))
        assertEquals(listOf("記録は3月1日(日)に始まっています。それより前のことは分かりません。"), before.notes)
        assertEquals(
            "途中から始まっていれば、数えた範囲を伝える", "記録が始まった2025年11月3日(月)からの分です。",
            text(HistoryAnswer(HistoryQuery(ask = HistoryAsk.DURATION, period = lastYear), today, listOf(visit("2025-12-01T17:00", 30)), since = LocalDate.of(2025, 11, 3))).notes.last()
        )
        assertEquals(listOf("まだ記録がありません。"), text(HistoryAnswer(HistoryQuery(), today, emptyList())).notes)
    }

    @Test
    fun `種類の分からない乗り物があれば断る`() {
        val query = HistoryQuery(HistorySubject.TRIP, HistoryAsk.COUNT, mode = MovementMode.VEHICLE, vehicle = VehicleKind.TRAIN)
        val hits = listOf(trip("2026-12-20T09:00", 20, 9000.0, PassName("電車", MovementMode.VEHICLE, VehicleKind.TRAIN)))
        assertEquals("種類の分からない乗り物の移動が2回あり、数えていません。", text(HistoryAnswer(query, today, hits, unknownVehicles = 2, since = since)).notes.last())
    }

    @Test
    fun `行の言葉`() {
        assertEquals("駅前歯科", AskTexts.title(visits.first()))
        assertEquals("歩行・駅前歯科へ", AskTexts.title(trip("2026-12-20T09:00", 60, 4700.0, to = dentist)))
        assertEquals("22:00〜翌1:00", AskTexts.times(visit("2026-12-20T22:00", 180), zone))
        val note = HistoryHit(at("2026-04-01T00:00"), at("2026-04-01T00:00"), listOf(HistoryPortion(LocalDate.of(2026, 4, 1), 0)), null, note = NoteEntity(target = NoteEntity.DAY, localDate = LocalDate.of(2026, 4, 1).toEpochDay(), text = "\n桜が満開\nまた来たい", createdAt = 0, updatedAt = 0))
        assertEquals("桜が満開", AskTexts.title(note))
        assertEquals(null, AskTexts.badge(note))
        assertEquals("45分", AskTexts.badge(visits.first()))
    }

    @Test
    fun `何日前か`() {
        assertEquals("今日です。", AskTexts.ago(today, today))
        assertEquals("昨日です。", AskTexts.ago(today.minusDays(1), today))
        assertEquals("1年2か月前です。", AskTexts.ago(LocalDate.of(2025, 10, 20), today))
        assertEquals("2年前です。", AskTexts.ago(LocalDate.of(2024, 12, 24), today))
    }
}
