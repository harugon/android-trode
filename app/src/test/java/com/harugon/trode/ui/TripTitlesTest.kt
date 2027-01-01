package com.harugon.trode.ui

import androidx.lifecycle.viewModelScope
import com.harugon.trode.data.local.CarLinkEntity
import com.harugon.trode.data.local.ImportedSegmentEntity
import com.harugon.trode.timeline.ChosenVehicle
import com.harugon.trode.timeline.CommuteFixture
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.TripCorrection
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.TripTitler
import com.harugon.trode.timeline.VehicleKind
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
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 書き出し・Webhook の移動の名前（TripTitler）が、タイムラインの一覧に出る名前と同じになること（本物の DB と ViewModel） */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class TripTitlesTest {
    private lateinit var f: CommuteFixture
    private lateinit var model: MainViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        f = CommuteFixture()
    }

    @After
    fun tearDown() {
        runBlocking { model.viewModelScope.coroutineContext.job.cancelAndJoin() }
        f.close()
        Dispatchers.resetMain()
    }

    private val start get() = f.morning(10)
    private val end get() = f.at(f.date(10), 8, 20)

    private fun open() {
        model = f.mainViewModel(day = 10)
        f.scope.launch { model.timelineItems.collect {} }
    }

    /** 一覧の名前が [title] になるのを待ち、書き出す名前も同じか確かめる */
    private suspend fun expect(title: String): TimelineItem {
        val item = withTimeoutOrNull(20_000) {
            model.timelineItems.first { items -> items.any { it.kind == TimelineItem.Kind.TRIP && it.tripTitle == title } }
        }?.single { it.kind == TimelineItem.Kind.TRIP }
        assertEquals("一覧", title, item?.tripTitle ?: model.timelineItems.value.map { it.tripTitle }.toString())
        val titler = TripTitler(f.sections, f.db.vehicleKindCorrectionDao(), f.db.importedSegmentDao())
        val entries = titler.session().title(f.timeline.buildDay(f.date(10), f.timeline.getPlaces(), f.zone))
        assertEquals("書き出し", listOf(title), entries.mapNotNull { (it.segment as? TripSegment)?.displayLabel })
        return item!!
    }

    private suspend fun import(type: String) = f.db.importedSegmentDao().insertAll(
        listOf(ImportedSegmentEntity(source = "GOOGLE_TIMELINE", kind = "TRIP", startTime = start, endTime = end, mode = "VEHICLE", sourceType = type, importedAt = 1))
    )

    private suspend fun correct(mode: MovementMode?, vehicle: ChosenVehicle?, changeMode: Boolean) =
        f.timeline.correctTrip(start, end, TripCorrection(mode, changeMode, vehicle, changeKind = true))

    @Test
    fun `推定・地図・接続・手直しの順に、どちらの名前も変わる`() = runBlocking<Unit> {
        open()
        expect(MovementMode.VEHICLE.label)
        f.db.tripRouteDao().insert(f.route(11, VehicleKind.TRAIN))
        expect("電車")
        f.db.vehicleKindCorrectionDao().insertCarLink(CarLinkEntity(startTime = start, endTime = end))
        expect("車")
        correct(MovementMode.VEHICLE, ChosenVehicle.BUS, changeMode = false)
        expect("バス")
        correct(MovementMode.VEHICLE, ChosenVehicle(VehicleKind.TRAIN), changeMode = true)
        expect("電車")
        correct(MovementMode.WALKING, null, changeMode = true)
        expect("徒歩")
    }

    @Test
    fun `自動判別がオフの間は、前に地図で調べた結果をどちらにも使わない`() = runBlocking<Unit> {
        f.db.tripRouteDao().insert(f.route(10, VehicleKind.TRAIN))
        open()
        expect("電車")
        f.settings.setRouteLookupEnabled(false)
        expect(MovementMode.VEHICLE.label)
    }

    @Test
    fun `取り込んだバスは車に、車はバスに直せて、アプリの判定に戻すと取り込み元の種類に戻る`() = runBlocking<Unit> {
        import("IN_BUS")
        open()
        val imported = expect("バス")
        assertEquals("バス", TripModeChoice.of(imported)?.label)
        model.correctTripMode(imported, TripModeChoice(MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE))
        val car = expect("車")
        assertEquals("車", TripModeChoice.of(car)?.label)
        model.correctTripMode(car, TripModeChoice(MovementMode.VEHICLE, ChosenVehicle.BUS))
        val bus = expect("バス")
        assertEquals(true, TripModeChoice.isDecided(bus, TripModeChoice(MovementMode.VEHICLE, ChosenVehicle.BUS)))
        model.correctTripMode(bus, TripModeChoice(MovementMode.VEHICLE, VehicleKind.TRAIN))
        model.correctTripMode(expect("電車"), null)
        expect("バス")
    }

    @Test
    fun `取り込んだ地下鉄・ロープウェイ・飛行機・船も、どちらも取り込み元の種類で出す`() = runBlocking<Unit> {
        open()
        for ((type, title) in listOf("IN_SUBWAY" to "地下鉄", "IN_GONDOLA_LIFT" to "ロープウェイ", "FLYING" to "飛行機", "IN_FERRY" to "船", "IN_TRAIN" to "電車")) {
            f.db.importedSegmentDao().deleteAll()
            import(type)
            expect(title)
        }
    }
}
