package com.harugon.trode.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.harugon.trode.data.local.ConfirmationEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.diagnostics.Confirmations.DayState
import com.harugon.trode.diagnostics.QualityKind
import com.harugon.trode.timeline.CommuteFixture
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.PoiCandidate
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.screens.PlaceAnswer
import com.harugon.trode.ui.screens.TripModeChoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 記録の確認の画面で答えたことが、保存した判定と一覧に効くこと */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class QualityViewModelTest {
    private lateinit var f: CommuteFixture
    private lateinit var model: QualityViewModel

    @Before
    fun setUp() = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        f = CommuteFixture()
        // 着いた場所（2）は施設名が分かっていて、すぐ隣にもう1つの場所があり、朝の移動は電車か車か決めきれなかった
        f.db.placeDao().let { it.updatePlace(it.getPlace(2)!!.copy(poiName = "着いた店")) }
        f.db.placeDao().insertPlace(PlaceEntity(placeId = 3, latitude = 35.2001, longitude = 139.0, radiusMeters = 50.0, name = "隣の店", createdAt = 0, updatedAt = 0))
        f.db.tripRouteDao().insert(f.route(10, null).copy(evidence = "samples=30;rail=0.5;railOnly=0.1;road=0.9;stops=2;stationStops=1;offStationStops=1;stations=2"))
        model = QualityViewModel(
            SavedStateHandle(mapOf("qualityDate" to f.date(10).toEpochDay().toString())), f.quality, f.timeline, f.rails, f.clock
        )
        f.scope.launch { model.state.collect {} }
        Unit
    }

    @After
    fun tearDown() {
        runBlocking { model.viewModelScope.coroutineContext.job.cancelAndJoin() }
        f.close()
        Dispatchers.resetMain()
    }

    private suspend fun state(fits: (QualityState) -> Boolean) = withTimeout(20_000) { model.state.first { it.issues != null && fits(it) } }

    private fun QualityState.picked(filter: QualityFilter) = list(filter).flatMap { (date, found) -> found.map { Picked(date, it) } }

    private fun QualityState.kinds(filter: QualityFilter) = picked(filter).map { it.issue.kind }.toSet()

    @Test
    fun `まとめて答えると選んで決めるものだけ残り、保留は確認済みと分けて残り、戻せる`() = runBlocking<Unit> {
        val open = state { it.kinds(QualityFilter.OPEN) == setOf(QualityKind.PLACE, QualityKind.VEHICLE) }.picked(QualityFilter.OPEN)
        val place = open.single { it.issue.kind == QualityKind.PLACE }.issue
        assertTrue("理由を2つまで添える ${place.reasons}", place.reasons.size in 1..2)

        model.confirm(open)
        val confirmed = state { it.kinds(QualityFilter.OPEN) == setOf(QualityKind.VEHICLE) }
        assertEquals(setOf(QualityKind.PLACE), confirmed.kinds(QualityFilter.CONFIRMED))
        model.hold(confirmed.picked(QualityFilter.OPEN))
        state { it.kinds(QualityFilter.OPEN).isEmpty() && it.kinds(QualityFilter.CONFIRMED) == setOf(QualityKind.PLACE) && it.kinds(QualityFilter.HELD) == setOf(QualityKind.VEHICLE) }

        // 調べ直しても、答えたものは候補に戻らず、確認済み・保留からも消えない
        model.reload()
        state { true }
        val again = f.quality.load(f.date(10), 1, f.zone).single()
        assertEquals(setOf(QualityKind.PLACE, QualityKind.VEHICLE), again.issues.filter { it.kind.isJudgement }.map { it.kind }.toSet())
        assertTrue(f.quality.report(f.date(10), 1, f.zone).values.flatten().none { it.kind.isJudgement })
        val done = state { it.kinds(QualityFilter.CONFIRMED).size == 1 && it.kinds(QualityFilter.HELD).size == 1 }
        model.restore(done.picked(QualityFilter.CONFIRMED) + done.picked(QualityFilter.HELD))
        state { it.kinds(QualityFilter.OPEN) == setOf(QualityKind.PLACE, QualityKind.VEHICLE) }
    }

    @Test
    fun `住所しか分からない場所は、まとめて「合っている」にせず、このままでよいと答えると確認済みになる`() = runBlocking<Unit> {
        f.db.placeDao().let { it.updatePlace(it.getPlace(2)!!.copy(poiName = null, addressShort = "見本市見本町")) }
        model.reload()
        val unknown = state { s -> s.picked(QualityFilter.OPEN).any { it.issue.isPlaceUnknown } }.picked(QualityFilter.OPEN).single { it.issue.kind == QualityKind.PLACE }
        assertEquals("見本市見本町", unknown.issue.title)
        assertEquals("近くの「隣の店」にいたのかもしれません", unknown.issue.reason)
        val messages = mutableListOf<QualityMessage>()
        f.scope.launch(Dispatchers.Unconfined) { model.messages.collect { messages += it } }

        model.confirm(listOf(unknown))
        withTimeout(20_000) { while (messages.isEmpty()) kotlinx.coroutines.delay(10) }
        assertTrue(f.db.confirmationDao().getBetween(unknown.issue.start, unknown.issue.end).isEmpty())

        model.keepUnknown(unknown)
        state { it.kinds(QualityFilter.CONFIRMED) == setOf(QualityKind.PLACE) }
    }

    @Test
    fun `1日まとめて確かめても、電車か車かは答えるまで残り、戻しても1日の確認は消えない`() = runBlocking<Unit> {
        val open = state { it.kinds(QualityFilter.OPEN).size == 2 }
        val date = f.date(10)
        assertEquals(listOf(1, 1), open.reviews.getValue(date).let { listOf(it.candidates, it.undecided) })
        model.confirmDay(date)
        val confirmed = state { it.reviews.getValue(date).state == DayState.CONFIRMED }
        assertEquals(setOf(QualityKind.VEHICLE), confirmed.kinds(QualityFilter.OPEN))
        assertEquals(setOf(QualityKind.PLACE), confirmed.kinds(QualityFilter.CONFIRMED))
        assertEquals(setOf(QualityKind.VEHICLE), f.quality.report(date, 1, f.zone).values.flatten().filter { it.kind.isJudgement }.map { it.kind }.toSet())

        model.hold(confirmed.picked(QualityFilter.OPEN))
        val skipped = state { QualityKind.VEHICLE in it.kinds(QualityFilter.HELD) }
        model.restore(skipped.picked(QualityFilter.HELD))
        val restored = state { QualityKind.VEHICLE in it.kinds(QualityFilter.OPEN) }
        assertEquals(DayState.CONFIRMED, restored.reviews.getValue(date).state)
    }

    @Test
    fun `候補を開いた先で答えて戻ると、一覧を出したまま反映する`() = runBlocking<Unit> {
        val vehicle = state { QualityKind.VEHICLE in it.kinds(QualityFilter.OPEN) }.picked(QualityFilter.OPEN).single { it.issue.kind == QualityKind.VEHICLE }.issue
        val seen = mutableListOf<QualityState>()
        f.scope.launch(Dispatchers.Unconfined) { model.state.collect { seen += it } }
        model.open()
        f.timeline.correctTrip(vehicle.start, vehicle.end, TripModeChoice.correctionFor(vehicle.toItem(), TripModeChoice(MovementMode.VEHICLE, VehicleKind.TRAIN))!!, "車/電車")
        model.returned()
        state { QualityKind.VEHICLE !in it.kinds(QualityFilter.OPEN) }
        assertTrue("読み込み中に替えない", seen.toList().none { it.issues == null })
    }

    @Test
    fun `現在の候補ではないとした場所は選び直し、電車か車かを決めると候補から消える`() = runBlocking<Unit> {
        val open = state { it.kinds(QualityFilter.OPEN).size == 2 }.picked(QualityFilter.OPEN)
        val place = open.single { it.issue.kind == QualityKind.PLACE }
        val vehicle = open.single { it.issue.kind == QualityKind.VEHICLE }
        assertTrue(model.placeChoices(place.issue).any { it.first.placeId == 3L })

        model.correctTrip(vehicle.issue, TripModeChoice(MovementMode.VEHICLE, VehicleKind.TRAIN))
        state { QualityKind.VEHICLE !in it.kinds(QualityFilter.OPEN) }
        assertEquals(listOf(VehicleKind.TRAIN.name), f.db.vehicleKindCorrectionDao().getAll().map { it.kind })

        model.answerPlace(place, PlaceAnswer.NotHere)
        state { s -> s.picked(QualityFilter.OPEN).none { it.issue.placeId == place.issue.placeId } }
        val marks = f.db.confirmationDao().getBetween(place.issue.start, place.issue.end)
        assertEquals(listOf(ConfirmationEntity.VISIT_NOT to place.issue.placeId), marks.map { it.target to it.placeId })
    }

    @Test
    fun `場所を選び直す画面には、自動の施設名も渡し、タイムラインから直すときと同じ条件で聞けるようにする`() = runBlocking<Unit> {
        val place = state { QualityKind.PLACE in it.kinds(QualityFilter.OPEN) }.picked(QualityFilter.OPEN).single { it.issue.kind == QualityKind.PLACE }
        assertEquals("着いた店", model.placeItem(place.issue).autoPoiName)
        assertEquals("場所が消されていても開ける", null, model.placeItem(place.issue.copy(placeId = 99)).autoPoiName)
    }

    @Test
    fun `近くの施設を選ぶと名前の付いた場所になり、同じ施設は使い回し、元に戻せる`() = runBlocking<Unit> {
        val place = state { QualityKind.PLACE in it.kinds(QualityFilter.OPEN) }.picked(QualityFilter.OPEN).single { it.issue.kind == QualityKind.PLACE }
        val shop = PoiCandidate("上の階の店", "fsq:dining_and_drinking/restaurant", 35.2, 139.0, 10.0, externalId = "abc")
        val messages = mutableListOf<QualityMessage>()
        f.scope.launch(Dispatchers.Unconfined) { model.messages.collect { messages += it } }
        model.answerPlace(place, PlaceAnswer.Facility(shop))
        // 続けて押しても、1回だけ保存する
        model.answerPlace(place, PlaceAnswer.Facility(shop))
        state { s -> s.picked(QualityFilter.OPEN).none { it.issue.start == place.issue.start } }
        val corrected = f.db.timelineSnapshotDao().getVisitCorrections(place.issue.start, place.issue.end).single()
        val made = f.db.placeDao().getPlace(corrected.placeId!!)!!
        assertEquals("上の階の店" to "abc", made.name to made.externalPlaceId)
        assertEquals(made.placeId to null, f.timeline.placeForFacility(35.2, 139.0, 0, shop).let { it.first.placeId to it.second })

        withTimeout(20_000) { while (messages.isEmpty()) kotlinx.coroutines.delay(10) }
        messages.first().undo!!()
        withTimeout(20_000) { while (f.db.placeDao().getPlace(made.placeId)?.name != null) kotlinx.coroutines.delay(10) }
        assertTrue(f.db.timelineSnapshotDao().getVisitCorrections(place.issue.start, place.issue.end).isEmpty())
    }
}
