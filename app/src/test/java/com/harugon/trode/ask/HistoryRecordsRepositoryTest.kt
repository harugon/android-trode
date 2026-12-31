package com.harugon.trode.ask

import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.TripRouteEntity
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.NoteTags
import com.harugon.trode.timeline.VehicleKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 本物の DB の記録から答えるところまで */
@RunWith(RobolectricTestRunner::class)
class HistoryRecordsRepositoryTest {
    private lateinit var fixture: AskFixture

    @Before
    fun setUp() {
        fixture = AskFixture()
        runBlocking { fixture.importDay() }
    }

    @After
    fun tearDown() = fixture.close()

    private fun answer(query: HistoryQuery) = runBlocking { fixture.records.answer(query) }

    @Test
    fun `訪問と移動を、記録のとおりに数える`() {
        val home = answer(HistoryQuery(ask = HistoryAsk.DURATION, category = PlaceEntity.CATEGORY_HOME))
        assertEquals("朝と夜の2回", 2, home.hits.size)
        assertEquals(12.0, home.totalMs / 3_600_000.0, 0.01)
        assertEquals(fixture.day, home.since)

        val train = answer(HistoryQuery(HistorySubject.TRIP, HistoryAsk.DISTANCE, mode = MovementMode.VEHICLE, vehicle = VehicleKind.TRAIN))
        assertEquals(18_000.0, train.totalMeters, 1e-6)
        assertEquals("行き先は、そのあとに滞在した場所", PlaceEntity.CATEGORY_WORK, train.hits.single().place?.effectiveCategory)

        val walk = answer(HistoryQuery(HistorySubject.TRIP, HistoryAsk.DISTANCE, mode = MovementMode.WALKING))
        assertNull("記録のない時間をはさんだ先は、行き先とみなさない", walk.hits.single().place)
    }

    @Test
    fun `自動判別がオフの間は、前に地図で調べた路線の名前を使わない`() = runBlocking {
        val query = HistoryQuery(HistorySubject.TRIP, mode = MovementMode.VEHICLE)
        val trip = answer(query).hits.single()
        fixture.db.tripRouteDao().insert(TripRouteEntity(startTime = trip.start, endTime = trip.end, kind = VehicleKind.TRAIN.name, names = "見本線", checkedAt = 0))
        assertEquals(trip.trip!!.name, answer(query).hits.single().trip!!.name)
        fixture.settings.setRouteLookupEnabled(true)
        assertEquals("見本線", answer(query).hits.single().trip!!.name.title)
    }

    @Test
    fun `タイムゾーンが変わっても、記録したときの日付で数える`() {
        // 東京で確定した日を、ニューヨークへ移ってから聞く（東京の4月3日の朝は、ニューヨークでは4月2日の夜）
        fixture.clock.zoneId = java.time.ZoneId.of("America/New_York")
        fun on(date: java.time.LocalDate) = HistoryPeriod.of("その日", date, date)
        val visits = answer(HistoryQuery(period = on(fixture.day)))
        assertEquals("タイムラインのその日と同じ3回の滞在", 3, visits.hits.size)
        assertEquals("滞在の長さも、日の区切りで切り直さない", 21.0, visits.totalMs / 3_600_000.0, 0.01)
        assertEquals(setOf(fixture.day), visits.hits.map { it.date }.toSet())
        assertEquals(2, answer(HistoryQuery(HistorySubject.TRIP, period = on(fixture.day))).hits.size)
        assertEquals(3, answer(HistoryQuery(weekdays = setOf(fixture.day.dayOfWeek.value))).hits.size)
        assertTrue(answer(HistoryQuery(period = on(fixture.day.minusDays(1)))).hits.isEmpty())
        assertEquals(listOf(fixture.day), answer(HistoryQuery(ask = HistoryAsk.TOP_DAY)).ranks.map { it.date })
    }

    @Test
    fun `見つからなければ、期間を外して見つかる移動も案内する`() {
        val answer = answer(HistoryQuery(HistorySubject.TRIP, mode = MovementMode.WALKING, period = HistoryPeriods.parse("先月", fixture.clock.now.let { java.time.LocalDate.of(2024, 6, 10) })!!))
        assertTrue(answer.hits.isEmpty())
        assertEquals(listOf(HistoryField.PERIOD to 1), answer.relax.map { it.part.field to it.count })
    }

    @Test
    fun `メモを足したら、答え直す`() = runBlocking {
        val query = HistoryQuery(HistorySubject.NOTE, noteText = "桜")
        val found = async(Dispatchers.Default) { withTimeout(10_000) { fixture.records.observeAnswer(query).first { it.hits.isNotEmpty() } } }
        val start = fixture.day.atStartOfDay(fixture.zone).toInstant().toEpochMilli()
        fixture.db.noteDao().save(
            NoteEntity(target = NoteEntity.DAY, localDate = fixture.day.toEpochDay(), startTime = start, endTime = start + 86_399_999, text = "桜が満開", tags = NoteTags.encode(listOf("花見")), createdAt = 0, updatedAt = 0)
        )
        assertEquals("桜が満開", found.await().hits.single().note?.text)
        assertEquals(setOf("花見"), fixture.records.vocabulary().tags)
        assertEquals(listOf("花見"), fixture.records.observeTags().first())
    }

    @Test
    fun `モデルが答えなければ、決まった言い方で読む`() = runBlocking {
        val model = FakeQuestionModel(reply = null).apply { prepare() }
        val reader = HistoryQuestionReader(fixture.records, model)
        reader.read("会社にいた時間は？", null).let {
            assertEquals(false, it.byModel)
            assertEquals(PlaceEntity.CATEGORY_WORK, it.query.category)
        }
        assertTrue("渡すのは質問だけ", model.prompts.single().endsWith("質問: 会社にいた時間は？\n"))
        model.reply = """{"subject":"visit","answer":"duration","place":"","kind":"none","base":"work","period":""}"""
        val first = reader.read("会社にいた時間は？", null)
        assertTrue(first.byModel)
        // 「じゃあ4月は？」は、前の質問の期間だけを変える
        model.reply = """{"subject":"visit","answer":"list","place":"","kind":"none","base":"none","period":"4月"}"""
        reader.read("じゃあ4月は？", first.query).query.let {
            assertEquals(PlaceEntity.CATEGORY_WORK, it.category)
            assertEquals(HistoryAsk.DURATION, it.ask)
            assertEquals("4月", it.period.label)
        }
    }
}
