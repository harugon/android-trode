package com.harugon.trode.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.diagnostics.QualityKind
import com.harugon.trode.diagnostics.RecordingGapRepository
import com.harugon.trode.diagnostics.StepIntervalRepository
import com.harugon.trode.map.ReplayPreferencesStore
import com.harugon.trode.photos.DevicePhotos
import com.harugon.trode.photos.PhotoSettingsStore
import com.harugon.trode.photos.PlaceImageFetcher
import com.harugon.trode.service.ServiceStateManager
import com.harugon.trode.timeline.CommuteFixture
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.NoteRepository
import com.harugon.trode.timeline.OverpassClient
import com.harugon.trode.timeline.RailRepository
import com.harugon.trode.timeline.TripRouteNamer
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.tracker.TrackerStateStore
import com.harugon.trode.ui.screens.TripModeChoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 同じ区間の移動からの推定が、タイムラインの画面と地図への問い合わせに効くこと
 *
 * 移動の点は2つだけなので、問い合わせの手前で「決めきれない」（kind が null）と残る（通信しない）。
 * その行があるかで、地図へ問い合わせようとしたかを見分ける。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class MainViewModelSectionTest {
    private lateinit var f: CommuteFixture
    private lateinit var model: MainViewModel

    @Before
    fun setUp() = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        f = CommuteFixture()
        val start = f.morning(10)
        for ((minute, latitude) in listOf(1 to 35.11, 19 to 35.19)) {
            val time = start + minute * 60_000L
            f.db.locationDao().insert(
                LocationEntity(fixTime = time, receivedAt = time, savedAt = time, latitude = latitude, longitude = 139.0, accuracy = 10f, provider = "fused", isAdopted = true)
            )
        }
        model = create(SavedStateHandle(mapOf("timeline_epoch_day" to f.date(10).toEpochDay())))
    }

    private fun create(saved: SavedStateHandle, requests: TimelineRequests = TimelineRequests()): MainViewModel {
        val service = ServiceStateManager(f.context, TrackerStateStore(f.context), f.clock)
        val gaps = RecordingGapRepository(f.db.locationDao(), f.db.diagnosticsDao(), service, f.clock)
        val steps = StepIntervalRepository(f.db.diagnosticsDao())
        val photos = PhotoSettingsStore(f.context)
        return MainViewModel(
            service, f.timeline, f.settings, requests, saved, gaps,
            f.quality, steps,
            DevicePhotos(f.context, f.db.photoOverrideDao(), photos), photos,
            TripRouteNamer(f.context, f.db.tripRouteDao(), f.settings, f.scope, f.clock, OverpassClient(f.clock), f.db.vehicleKindCorrectionDao()),
            f.sections, f.clock, ReplayPreferencesStore(f.context), NoteRepository(f.db.noteDao(), f.materializer),
            PlaceImageFetcher(f.db.placeDao(), f.clock),
            RailRepository(f.db.tripRouteDao(), f.db.vehicleKindCorrectionDao(), f.db.importedSegmentDao(), f.db.railDecisionDao(), f.clock),
            com.harugon.trode.tracker.WifiTrialSettings(f.context)
        )
    }

    @After
    fun tearDown() {
        // 裏で計算している途中に Main を外すと、戻ってきた処理とぶつかって落ちるので、止まるまで待つ
        runBlocking { model.viewModelScope.coroutineContext.job.cancelAndJoin() }
        f.close()
        Dispatchers.resetMain()
    }

    /** 10日のタイムラインを開く（根拠を入れてから呼ぶ。根拠が足りないうちに開けば、地図へ問い合わせるのが正しい） */
    private fun open() {
        f.scope.launch { model.timelineItems.collect {} }
    }

    private suspend fun trip(fits: (TimelineItem) -> Boolean): TimelineItem = withTimeout(20_000) {
        model.timelineItems.first { items -> items.any { it.kind == TimelineItem.Kind.TRIP && fits(it) } }.single { it.kind == TimelineItem.Kind.TRIP }
    }

    /** 表示中の日（10日）の移動を、地図へ問い合わせようとしたか */
    private suspend fun asked(): Boolean = f.db.tripRouteDao().getAllNames().any { it.startTime == f.morning(10) }

    @Test
    fun `ほかの画面から開いた移動は、その詳細で「記録の品質」と同じことを聞き、答えられる`() = runBlocking<Unit> {
        f.db.tripRouteDao().insert(f.route(10, null).copy(evidence = "samples=30;rail=0.5;railOnly=0.1;road=0.9;stops=2;stationStops=1;offStationStops=1;stations=2"))
        val requests = TimelineRequests()
        val date = f.date(10)
        val issue = f.quality.load(date, 1, f.zone).single().issues.single { it.kind == QualityKind.VEHICLE }
        val saved = SavedStateHandle(mapOf(MainViewModel.ARG_TARGET to issue.target(date).encode()))
        val opened = create(saved, requests)
        try {
            assertEquals(date, opened.shownDate.value)
            assertTrue(opened.isEntryDetail.value)
            f.scope.launch { opened.detailQuestion.collect {} }
            val question = withTimeout(20_000) { opened.detailQuestion.first { it != null } }!!
            assertEquals(QualityKind.VEHICLE to true, question.issue.kind to question.isOpen)
            opened.skipQuestion(question)
            withTimeout(20_000) { opened.detailQuestion.first { it?.skipped == true } }

            // 通知から日を開く依頼は、下にあるタイムラインが受け取る
            requests.open(TimelineTarget(f.date(11)))
            assertEquals(date.toEpochDay(), saved.get<Long>("timeline_epoch_day"))
            assertEquals(f.date(11), requests.requested.value?.target?.date)

            // この日の一覧に移ったあとは、詳細を閉じても元の画面へは戻らない。作り直しても、見ていたまま
            opened.closeDetail()
            assertFalse(opened.isEntryDetail.value)
            assertNull(saved.get<String>("timeline_focus"))
            val again = create(SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) }))
            assertFalse(again.isEntryDetail.value)
            again.viewModelScope.coroutineContext.job.cancelAndJoin()
        } finally {
            opened.viewModelScope.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test
    fun `根拠が1つなら、推定を出しながら地図でも確かめる`() = runBlocking<Unit> {
        f.db.tripRouteDao().insert(f.route(11, VehicleKind.TRAIN))
        open()
        val item = trip { it.vehicleEstimate != null }
        assertEquals(VehicleKind.TRAIN, item.vehicleKind)
        assertEquals("電車", item.tripTitle)
        // ほかの移動の路線の名前は出さない
        assertNull(item.routeVia)
        withTimeout(20_000) { while (!asked()) delay(20) }
        // 地図で決めきれなくても、推定を出し続ける
        assertNull(trip { it.vehicleEstimate != null }.routeUndecidedReason)
    }

    @Test
    fun `根拠がそろった区間は問い合わせず、手で頼めば調べる`() = runBlocking<Unit> {
        for (day in 7..9) f.db.tripRouteDao().insert(f.route(day, VehicleKind.TRAIN))
        open()
        val item = trip { it.vehicleEstimate?.settled == true }
        delay(500)
        assertFalse(asked())
        model.relookupTrip(item)
        withTimeout(20_000) { while (!asked()) delay(20) }
    }

    @Test
    fun `自動判別をオフからオンに戻しても、根拠を読み終えるまで問い合わせない`() = runBlocking<Unit> {
        for (day in 7..9) f.db.tripRouteDao().insert(f.route(day, VehicleKind.TRAIN))
        f.settings.setRouteLookupEnabled(false)
        open()
        assertNull(trip { true }.vehicleKind)
        delay(500)
        f.settings.setRouteLookupEnabled(true)
        trip { it.vehicleEstimate?.settled == true }
        delay(500)
        assertFalse(asked())
    }

    @Test
    fun `通勤の途中（電車を降りて歩いている間）に開いても、根拠がそろった区間は問い合わせない`() = runBlocking<Unit> {
        for (day in 9..11) f.db.tripRouteDao().insert(f.route(day, VehicleKind.TRAIN))
        saveLiveCommute(walkMinutes = 6)
        model.selectDay(f.date(14))
        open()
        ride()
        delay(1_000)
        assertFalse(askedToday())
    }

    @Test
    fun `通勤の途中でも、根拠のない区間は、到着を待たずに問い合わせる`() = runBlocking<Unit> {
        f.db.tripRouteDao().insert(f.route(11, VehicleKind.TRAIN))
        saveLiveCommute(walkMinutes = 6)
        model.selectDay(f.date(14))
        open()
        ride()
        withTimeout(20_000) { while (!askedToday()) delay(20) }
    }

    /**
     * 今日（14日）の通勤の途中の記録: 自宅 〜8:00 → 乗り物 8:20 まで（10km）→ 会社へ歩いている
     *
     * 乗り物の点は4分おきにする（照合に要る数に足りず、問い合わせようとしても通信せずに「決めきれない」と残る）。
     */
    private suspend fun saveLiveCommute(walkMinutes: Int) {
        val start = f.morning(14)
        suspend fun point(time: Long, latitude: Double) = f.db.locationDao().insert(
            LocationEntity(fixTime = time, receivedAt = time, savedAt = time, latitude = latitude, longitude = 139.0, accuracy = 10f, provider = "fused", isAdopted = true)
        )
        for (minute in 0..60 step 2) point(start - (60 - minute) * 60_000L, 35.1)
        for (minute in 4..20 step 4) point(start + minute * 60_000L, 35.1 + minute * 0.0045)
        for (minute in 1..walkMinutes) point(start + (20 + minute) * 60_000L, 35.19 + minute * 0.0007)
        f.clock.now = start + (20 + walkMinutes) * 60_000L + 5_000
    }

    /** 今日の、終わった乗り物の移動が画面に出るまで待つ */
    private suspend fun ride() = withTimeout(20_000) {
        model.timelineItems.first { items -> items.any { it.mode == MovementMode.VEHICLE && !it.isOngoing && it.startTime > f.morning(14) - 600_000 } }
            .also { items -> assertTrue("歩いている途中のはず: $items", items.first().let { it.mode == MovementMode.WALKING && it.isOngoing }) }
    }

    /** 今日の移動を、地図へ問い合わせようとしたか */
    private suspend fun askedToday(): Boolean = f.db.tripRouteDao().getAllNames().any { it.startTime > f.morning(14) - 600_000 }

    @Test
    fun `推定を直すと、その移動は手直しになり、同じ区間の別の日の推定も変わる`() = runBlocking<Unit> {
        f.db.tripRouteDao().insert(f.route(11, VehicleKind.TRAIN))
        open()
        model.correctTripMode(trip { it.vehicleEstimate != null }, TripModeChoice(MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE))
        val fixed = trip { it.isVehicleKindCorrected }
        assertEquals(VehicleKind.ROAD_VEHICLE, fixed.vehicleKind)
        assertNull(fixed.vehicleEstimate)

        model.selectDay(f.date(8))
        // 根拠の読み直しは裏で進むので、直した結果が届くまで待つ
        val other = trip { it.startTime == f.morning(8) && it.vehicleEstimate?.corrected == 1 }
        assertEquals(VehicleKind.ROAD_VEHICLE, other.vehicleKind)
    }

    @Test
    fun `Android Auto につながっていた移動は、推定と自動判別の設定によらず車と出し、手直しには譲る`() = runBlocking<Unit> {
        for (day in 7..9) f.db.tripRouteDao().insert(f.route(day, VehicleKind.TRAIN))
        f.db.vehicleKindCorrectionDao().insertCarLink(
            com.harugon.trode.data.local.CarLinkEntity(startTime = f.morning(10) + 60_000, endTime = f.morning(10) + 21 * 60_000)
        )
        open()
        val item = trip { it.isCarLinked }
        assertEquals(VehicleKind.ROAD_VEHICLE, item.vehicleKind)
        assertNull(item.vehicleEstimate)
        assertFalse(item.isVehicleKindCorrected)
        f.settings.setRouteLookupEnabled(false)
        delay(500)
        assertEquals(VehicleKind.ROAD_VEHICLE, trip { true }.vehicleKind)
        model.correctTripMode(item, TripModeChoice(MovementMode.VEHICLE, VehicleKind.TRAIN))
        val fixed = trip { it.isVehicleKindCorrected }
        assertEquals(VehicleKind.TRAIN, fixed.vehicleKind)
        assertFalse(fixed.isCarLinked)
    }

    @Test
    fun `滞在から付けた名前を元に戻すと、一緒に付けた「正しい」も外れる`() = runBlocking<Unit> {
        val notices = Channel<EditNotice>(Channel.UNLIMITED)
        f.scope.launch(Dispatchers.Unconfined) { model.notices.collect { notices.send(it) } }
        open()
        val visit = withTimeout(20_000) {
            model.timelineItems.first { items -> items.any { it.kind == TimelineItem.Kind.VISIT && it.placeId != null } }.first { it.kind == TimelineItem.Kind.VISIT && it.placeId != null }
        }
        suspend fun marks() = f.db.confirmationDao().getBetween(0, Long.MAX_VALUE).map { it.target to it.placeId }
        model.renamePlace(visit, "架空の店", PlaceEntity.CATEGORY_NONE, null, false)
        val renamed = withTimeout(20_000) { notices.receive() }
        assertEquals(listOf<Pair<String, Long?>>("VISIT" to visit.placeId), marks())
        assertEquals("元に戻す", renamed.actionLabel)

        renamed.perform(model::undo)
        assertEquals("元に戻しました", withTimeout(20_000) { notices.receive() }.message)
        assertNull(f.db.placeDao().getPlace(visit.placeId!!)!!.name)
        assertTrue(marks().isEmpty())
    }
}
