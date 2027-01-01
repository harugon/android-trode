package com.harugon.trode.ui

import androidx.lifecycle.viewModelScope
import com.harugon.trode.ask.HistoryPeriod
import com.harugon.trode.ask.HistoryQuery
import com.harugon.trode.ask.HistoryRecordsRepository
import com.harugon.trode.ask.HistorySubject
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.importer.ImportedPoints
import com.harugon.trode.importer.ImportedRecord
import com.harugon.trode.importer.ImportedRecords
import com.harugon.trode.timeline.CommuteFixture
import com.harugon.trode.timeline.DaySummaries
import com.harugon.trode.timeline.MovementLines
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.RailTrip
import com.harugon.trode.timeline.StatsPeriod
import com.harugon.trode.timeline.TimelineDay
import com.harugon.trode.timeline.ChosenVehicle
import com.harugon.trode.timeline.TripCorrection
import com.harugon.trode.timeline.TripInference
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.screens.TripModeChoice
import com.harugon.trode.ui.screens.countryMarks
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId

/** 飛行機・船に乗った日が、位置の記録 → 保存 → タイムラインの一覧まで正しく届くこと（本物の DB と ViewModel） */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class FlightDayTest {
    private lateinit var f: CommuteFixture
    private var model: MainViewModel? = null
    private val minute = 60_000L

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        f = CommuteFixture()
    }

    @After
    fun tearDown() {
        runBlocking { model?.viewModelScope?.coroutineContext?.job?.cancelAndJoin() }
        f.close()
        Dispatchers.resetMain()
    }

    private suspend fun stay(lat: Double, lon: Double, from: Long, to: Long) {
        for (time in from..to step 5 * minute) {
            f.db.locationDao().insert(
                LocationEntity(fixTime = time, receivedAt = time, savedAt = time, latitude = lat, longitude = lon, accuracy = 10f, provider = "fused", isAdopted = true)
            )
        }
    }

    private suspend fun open(day: Int, fits: (List<TimelineItem>) -> Boolean): List<TimelineItem> {
        val opened = f.mainViewModel(day).also { model = it }
        f.scope.launch { opened.timelineItems.collect {} }
        return items(fits)
    }

    private suspend fun items(fits: (List<TimelineItem>) -> Boolean): List<TimelineItem> =
        checkNotNull(withTimeoutOrNull(20_000) { model!!.timelineItems.first(fits) }) {
            "一覧が期待どおりにならない: ${model!!.timelineItems.value.map { listOf(it.kind, java.util.Date(it.startTime), java.util.Date(it.endTime), it.isFlight) }}"
        }

    /** 13日 4:30 にサンフランシスコを出て、15:20 に成田へ着いた日 */
    private suspend fun recordPacific() {
        stay(37.6189, -122.3750, f.at(f.date(12), 22), f.at(f.date(13), 4, 30))
        stay(35.7720, 140.3929, f.at(f.date(13), 15, 20), f.at(f.date(14), 6))
    }

    @Test
    fun `国際線の日は、飛行機と両方の国と現地の時差が一覧に付く`() = runBlocking<Unit> {
        recordPacific()
        val items = open(13) { all -> all.any { it.isFlight } && all.size == 3 }
        val flight = items.single { it.isFlight }
        assertTrue(flight.isFlightInferred)
        assertEquals("US" to "JP", flight.startPlace?.country to flight.endPlace?.country)
        assertEquals(ZoneId.of("America/Los_Angeles"), flight.startPlace?.zone)
        assertEquals(8_220_000.0, flight.distanceMeters, 60_000.0)
        // 地図の線は、北へふくらむ弧。測った点は別に残す
        assertTrue(flight.locations.size > 30 && flight.locations.maxOf { it.latitude } > 45)
        assertEquals(2, flight.recordedLocations?.size)

        val marks = countryMarks(items)
        val index = items.indexOf(flight)
        assertEquals(setOf(index), marks.keys)
        assertEquals("JP" to "US", marks[index]?.above?.place?.country to marks[index]?.below?.place?.country)
    }

    @Test
    fun `飛行機を電車に直すと外れ、飛行機に戻せて、元の判定にも戻せる`() = runBlocking<Unit> {
        recordPacific()
        val flight = open(13) { all -> all.any { it.isFlight } }.single { it.isFlight }
        model!!.correctTripMode(flight, TripModeChoice(MovementMode.VEHICLE, VehicleKind.TRAIN))
        val train = items { all -> all.any { it.vehicleKind == VehicleKind.TRAIN && it.isModeCorrected } }.single { it.kind == TimelineItem.Kind.TRIP }
        assertFalse(train.isFlight)
        assertNull(train.inferenceLabel)
        assertEquals(2, train.locations.size)

        model!!.correctTripMode(train, TripModeChoice(MovementMode.VEHICLE, VehicleKind.PLANE))
        val plane = items { all -> all.any { it.isFlight && it.isModeCorrected } }.single { it.isFlight }
        assertEquals(VehicleKind.PLANE.label, plane.tripTitle)
        assertTrue(plane.locations.size > 30)

        model!!.correctTripMode(plane, null)
        items { all -> all.any { it.isFlightInferred } }
    }

    @Test
    fun `合っている飛行機を飛行機と答えても、判定は飛行機のまま残る`() = runBlocking<Unit> {
        recordPacific()
        val flight = open(13) { all -> all.any { it.isFlight } }.single { it.isFlight }
        model!!.correctTripMode(flight, TripModeChoice(MovementMode.VEHICLE, VehicleKind.PLANE))
        val sure = items { all -> all.any { it.vehicleKind == VehicleKind.PLANE } }.single { it.isFlight }
        assertNull("推定とは書かない", sure.inferenceLabel)
        assertEquals("統計では飛行機に数える", flight.distanceMeters, model!!.daySummary.first { it.flight.distanceMeters > 0 }.flight.distanceMeters, 1.0)
    }

    /** 13日 8:00 に博多港を出て、11:40 に釜山へ着いた日（[lost] なら、船の間は位置が一度も取れない） */
    private suspend fun recordFerry(lost: Boolean) {
        val (from, to) = f.at(f.date(13), 8) to f.at(f.date(13), 11, 40)
        stay(33.6060, 130.4010, f.at(f.date(12), 22), from)
        val path = listOf(33.6060 to 130.4010, 33.68 to 130.28, 34.80 to 129.65, 35.1030 to 129.0420)
        if (!lost) for (time in from + minute until to step minute) {
            val share = (time - from).toDouble() / (to - from)
            // 港の近く・沖・釜山の手前を、ほぼ同じ速さで進む
            val (a, b, t) = when {
                share < 0.07 -> Triple(path[0], path[1], share / 0.07)
                share < 0.70 -> Triple(path[1], path[2], (share - 0.07) / 0.63)
                else -> Triple(path[2], path[3], (share - 0.70) / 0.30)
            }
            f.db.locationDao().insert(LocationEntity(
                fixTime = time, receivedAt = time, savedAt = time, accuracy = 10f, provider = "fused", isAdopted = true,
                latitude = a.first + (b.first - a.first) * t, longitude = a.second + (b.second - a.second) * t
            ))
        }
        stay(35.1030, 129.0420, to, f.at(f.date(14), 6))
    }

    @Test
    fun `国際フェリーの日は、船と両方の国が付き、自転車や車に直して元に戻せる`() = runBlocking<Unit> {
        recordFerry(lost = false)
        val items = open(13) { all -> all.any { it.isShip } && all.size == 3 }
        val ship = items.single { it.isShip }
        assertTrue(ship.isShipInferred && !ship.isFlight)
        assertEquals("JP" to "KR", ship.startPlace?.country to ship.endPlace?.country)
        assertEquals(VehicleKind.SHIP, TripModeChoice.of(ship)?.vehicle?.kind)
        assertEquals(ship.distanceMeters, model!!.daySummary.first { it.voyage.distanceMeters > 0 }.voyage.distanceMeters, 1.0)

        model!!.correctTripMode(ship, TripModeChoice(MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE))
        val car = items { all -> all.any { it.vehicleKind == VehicleKind.ROAD_VEHICLE && it.isModeCorrected } }.single { it.kind == TimelineItem.Kind.TRIP }
        assertFalse(car.isShip)
        assertNull(car.inferenceLabel)
        model!!.correctTripMode(car, null)
        items { all -> all.any { it.isShipInferred } }
    }

    @Test
    fun `位置が一度も取れなかった船は、記録なしから船に直せて、記録なしに戻せる`() = runBlocking<Unit> {
        recordFerry(lost = true)
        val gap = open(13) { all -> all.any { it.isGap } && all.size == 3 }.single { it.isGap }
        assertNull(TripModeChoice.of(gap))
        model!!.correctTripMode(gap, TripModeChoice(MovementMode.VEHICLE, VehicleKind.SHIP))
        val ship = items { all -> all.any { it.isShip && it.isModeCorrected } }.single { it.isShip }
        assertEquals(VehicleKind.SHIP.label, ship.tripTitle)
        assertEquals(gap.startTime to gap.endTime, ship.startTime to ship.endTime)
        assertEquals(208_000.0, ship.distanceMeters, 5_000.0)
        assertEquals("統計でも船に数える", ship.distanceMeters, model!!.daySummary.first { it.voyage.distanceMeters > 0 }.voyage.distanceMeters, 1.0)

        model!!.correctTripMode(ship, null)
        items { all -> all.any { it.isGap } }
    }

    /** 14日までを確定して保存する */
    private suspend fun materialize() {
        f.clock.now = f.at(f.date(14), 12)
        while (f.materializer.catchUp(maxDays = 30)) Unit
        assertTrue("13日は保存した判定を読む", f.db.timelineSnapshotDao().getDaysByLocalDate(f.date(13).toEpochDay(), f.date(13).toEpochDay()).any { !it.stale })
    }

    private suspend fun week() = f.timeline.periodSummary(StatsPeriod.WEEK, f.date(13), f.date(13)).total

    @Test
    fun `確定した日の記録なしを船に直すと、統計にもタイムラインと同じ距離で出る`() = runBlocking<Unit> {
        recordFerry(lost = true)
        materialize()
        assertEquals(0.0, week().distanceMeters, 0.1)
        val gap = open(13) { all -> all.any { it.isGap } && all.size == 3 }.single { it.isGap }
        model!!.correctTripMode(gap, TripModeChoice(MovementMode.VEHICLE, VehicleKind.SHIP))
        val ship = items { all -> all.any { it.isShip } }.single { it.isShip }
        val total = week()
        assertEquals(208_000.0, total.voyage.distanceMeters, 5_000.0)
        assertEquals(ship.distanceMeters, total.voyage.distanceMeters, 1.0)
        assertTrue(total.byGroundMode.isEmpty())

        // 船を車に直せば、統計でも車になる
        model!!.correctTripMode(ship, TripModeChoice(MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE))
        items { all -> all.any { it.vehicleKind == VehicleKind.ROAD_VEHICLE } }
        assertEquals(0L, week().voyage.durationMs)
        assertEquals(208_000.0, week().byGroundMode.getValue(MovementMode.VEHICLE).distanceMeters, 5_000.0)
    }

    @Test
    fun `確定した日の移動を手で飛行機・船に直すと、統計にも反映される`() = runBlocking<Unit> {
        suspend fun commute() = f.timeline.periodSummary(StatsPeriod.WEEK, f.date(10), f.date(10)).total
        assertEquals(10_000.0, commute().byGroundMode.getValue(MovementMode.VEHICLE).distanceMeters, 0.1)
        val start = f.morning(10)
        f.timeline.correctTrip(start, start + 20 * minute, TripCorrection(MovementMode.VEHICLE, changeMode = false, ChosenVehicle(VehicleKind.SHIP), changeKind = true))
        assertEquals(10_000.0, commute().voyage.distanceMeters, 0.1)
        assertTrue(commute().byGroundMode.isEmpty())
        f.timeline.correctTrip(start, start + 20 * minute, TripCorrection(MovementMode.VEHICLE, changeMode = false, ChosenVehicle(VehicleKind.PLANE), changeKind = true))
        assertEquals(10_000.0, commute().flight.distanceMeters, 0.1)
    }

    /** Google タイムラインの [type] の移動（4日 22:00〜5日 2:00、[meters]）を取り込む。取り込めるのは、この端末の記録がない日だけ */
    private suspend fun importTrip(type: String, meters: Double) {
        val (start, end) = f.at(f.date(4), 22) to f.at(f.date(5), 2)
        fun visit(from: Long, to: Long, lat: Double, lon: Double) = ImportedRecord.Visit(from, to, lat, lon, null, null)
        val points = ImportedPoints.Builder().apply { add(start, 33.6060, 130.4010); add(end, 35.1030, 129.0420) }.build()
        val records = ImportedRecords(
            listOf(visit(f.at(f.date(4), 0), start, 33.6060, 130.4010), ImportedRecord.Trip(start, end, meters, type), visit(end, f.at(f.date(6), 0) - 1, 35.1030, 129.0420)), points
        )
        f.materializer.importDays(records, listOf(f.date(4), f.date(5)), f.clock.now, f.materializer.deletionCount())
    }

    private suspend fun importedTotal() = f.timeline.periodSummary(StatsPeriod.MONTH, f.date(1), f.date(5)).total

    @Test
    fun `取り込んだ船・飛行機は、統計でも検索でも船・飛行機になり、0時をまたいでも1回と数える`() = runBlocking<Unit> {
        val history = HistoryRecordsRepository(
            f.timeline, f.db.placeDao(), f.db.noteDao(), f.db.vehicleKindCorrectionDao(), f.db.importedSegmentDao(), f.sections, f.clock
        )
        suspend fun found(kind: VehicleKind) =
            history.answer(HistoryQuery(HistorySubject.TRIP, period = HistoryPeriod.of("期間", f.date(1), f.date(5)), vehicle = kind)).hits.size

        importTrip("IN_FERRY", 200_000.0)
        assertEquals(200_000.0, importedTotal().voyage.distanceMeters, 1.0)
        assertEquals(1, importedTotal().tripCount)
        assertTrue(importedTotal().byGroundMode.isEmpty())
        assertEquals(1 to 0, found(VehicleKind.SHIP) to found(VehicleKind.PLANE))

        // 手で直した乗り物を優先する（画面と同じく、1日分ずつ直す）
        val midnight = f.at(f.date(5), 0)
        suspend fun correct(kind: VehicleKind?) = listOf(f.at(f.date(4), 22) to midnight - 1, midnight to f.at(f.date(5), 2)).forEach { (start, end) ->
            f.timeline.correctTrip(start, end, TripCorrection(kind?.let { MovementMode.VEHICLE }, changeMode = false, kind?.let { ChosenVehicle(it) }, changeKind = true))
        }
        correct(VehicleKind.TRAIN)
        assertEquals(0.0, importedTotal().voyage.distanceMeters, 0.1)
        assertEquals(200_000.0, importedTotal().byGroundMode.getValue(MovementMode.VEHICLE).distanceMeters, 1.0)
        assertEquals(0 to 1, found(VehicleKind.SHIP) to found(VehicleKind.TRAIN))
        correct(null)

        // 船を「車/電車」に直したら、統計・検索・鉄道のどれでも、取り込み元の「船」に戻さない
        val nights = listOf(f.at(f.date(4), 22) to midnight - 1, midnight to f.at(f.date(5), 2))
        nights.forEach { (start, end) -> f.timeline.correctTrip(start, end, TripCorrection(MovementMode.VEHICLE, changeMode = true)) }
        assertEquals(0.0, importedTotal().voyage.distanceMeters, 0.1)
        assertEquals(0, found(VehicleKind.SHIP))
        nights.forEach { (start, end) -> f.timeline.correctTrip(start, end, TripCorrection(null, changeMode = true)) }
        assertEquals("自動判定に戻せば、船に戻る", 1, found(VehicleKind.SHIP))

        // 待ち時間を含んで遅い飛行機でも、地図の集計で「通過した」に数えない
        importTrip("FLYING", 200_000.0)
        assertEquals(200_000.0, importedTotal().flight.distanceMeters, 1.0)
        assertEquals(1 to 0, found(VehicleKind.PLANE) to found(VehicleKind.SHIP))
        val lines = MovementLines.day(f.timeline.buildDay(f.date(5), emptyList(), f.zone))
        assertTrue(RailTrip.of(lines).single().airborne)

        // 取り込み元が電車・車と言う移動は、今までどおり
        importTrip("IN_TRAIN", 200_000.0)
        assertEquals(200_000.0, importedTotal().byGroundMode.getValue(MovementMode.VEHICLE).distanceMeters, 1.0)
    }

    @Test
    fun `取り込んだ船は、一覧と1日のまとめのどちらでも船になる`() = runBlocking<Unit> {
        importTrip("IN_FERRY", 200_000.0)
        val ship = open(4) { all -> all.any { it.isShip } }.single { it.isShip }
        assertNull("取り込み元が決めたので、推定とは書かない", ship.inferenceLabel)
        assertEquals(VehicleKind.SHIP.label, ship.tripTitle)
        assertEquals(ship.distanceMeters, model!!.daySummary.first { it.tripCount == 1 }.voyage.distanceMeters, 1.0)
    }

    @Test
    fun `日本だけにいた日は、国も時差も付かない`() = runBlocking<Unit> {
        f.recordTrack(day = 10)
        val items = open(10) { it.size == 3 }
        assertTrue(items.all { it.startPlace == null && it.endPlace == null && !it.isFlight })
        assertTrue(countryMarks(items).isEmpty())
    }

    @Test
    fun `飛んでいる間に確定した日も、着いてから飛行機になる`() = runBlocking<Unit> {
        // 12日 22:00 に成田を出て、13日 8:00 に着く便。4:30 に一度、日を確定する
        stay(35.7720, 140.3929, f.at(f.date(12), 0), f.at(f.date(12), 22))
        f.clock.now = f.at(f.date(13), 4, 30)
        while (f.materializer.catchUp(maxDays = 30)) Unit
        suspend fun flightsOn(day: Int) = f.timeline.observeDay(f.date(day), f.zone).first()
            .map { it.segment }.filterIsInstance<TripSegment>().filter { it.inference == TripInference.FLIGHT }
        assertEquals(0, flightsOn(12).size)

        stay(33.9425, -118.4081, f.at(f.date(13), 8), f.at(f.date(13), 12))
        f.clock.now = f.at(f.date(14), 12)
        while (f.materializer.catchUp(maxDays = 30)) Unit
        val departure = flightsOn(12).single()
        assertEquals(f.at(f.date(12), 22), departure.startTime)
        assertEquals(TimelineDay.of(f.date(12), f.zone).end, departure.endTime, 1.0)
        assertEquals(f.at(f.date(13), 8), flightsOn(13).single().endTime)

        // もう一度確かめても、作り直しを繰り返さない
        val built = f.db.timelineSnapshotDao().getDaysByLocalDate(f.date(12).toEpochDay(), f.date(12).toEpochDay()).single().builtAt
        f.clock.advance(60 * minute)
        while (f.materializer.catchUp(maxDays = 30)) Unit
        assertEquals(built, f.db.timelineSnapshotDao().getDaysByLocalDate(f.date(12).toEpochDay(), f.date(12).toEpochDay()).single().builtAt)

        // 2日に分かれた距離は、合わせると1回分になる
        val total = listOf(12, 13).sumOf { d -> f.timeline.observeDay(f.date(d), f.zone).first().let { DaySummaries.of(it, 0).flight.distanceMeters } }
        assertEquals(8_760_000.0, total, 60_000.0)
    }

    private fun assertEquals(expected: Long, actual: Long, delta: Double) = assertEquals(expected.toDouble(), actual.toDouble(), delta)
}
