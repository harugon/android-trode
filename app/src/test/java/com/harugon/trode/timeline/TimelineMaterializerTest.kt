package com.harugon.trode.timeline

import android.content.Context
import android.database.sqlite.SQLiteFullException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.data.local.ConfirmationEntity
import com.harugon.trode.data.local.ExternalPlaceRef
import com.harugon.trode.data.local.LocationDao
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.time.FakeClock
import com.harugon.trode.ui.HereViewModel
import com.harugon.trode.ui.MunicipalitiesViewModel
import com.harugon.trode.ui.RailwaysViewModel
import com.harugon.trode.ui.StatsViewModel
import com.harugon.trode.data.local.PressureSampleEntity
import com.harugon.trode.data.local.StepSampleEntity
import com.harugon.trode.diagnostics.Confirmations
import com.harugon.trode.diagnostics.QualityKind
import com.harugon.trode.diagnostics.QualityRepository
import com.harugon.trode.diagnostics.RecordingGapRepository
import com.harugon.trode.diagnostics.StepIntervalRepository
import com.harugon.trode.photos.CityImageFetcher
import com.harugon.trode.service.ServiceStateManager
import com.harugon.trode.tracker.PendingRecords
import com.harugon.trode.tracker.PersistenceWriter
import com.harugon.trode.tracker.TrackerStateStore
import com.harugon.trode.simulation.GpsSimulator
import com.harugon.trode.simulation.GpsSimulator.Env
import com.harugon.trode.simulation.GpsSimulator.LatLon
import com.harugon.trode.simulation.GpsSimulator.Leg
import com.harugon.trode.time.TravelClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * 確定処理（TimelineMaterializer）を実際の DB（Room / Robolectric）で確かめる
 *
 * アプリで開かなかった日も含め、画面を介さずに場所が揃うことを確かめる。
 */
@RunWith(RobolectricTestRunner::class)
class TimelineMaterializerTest {

    /** 時刻は実際の時刻のまま、タイムゾーンだけ変えられる時計（旅行でタイムゾーンが変わる場面を再現する） */
    private val clock = TravelClock(ZoneId.systemDefault())

    private lateinit var cityImages: CityImageFetcher
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var materializer: TimelineMaterializer
    private lateinit var repository: TimelineRepository
    private lateinit var settings: TimelineSettingsStore

    private val pendingRecords = PendingRecords()

    private val zone = ZoneId.systemDefault()

    private val home = LatLon(35.7110, 141.6330)
    private val cafe = LatLon(35.7047, 141.6358)
    private val toCafe = listOf(home, LatLon(35.7085, 141.6340), cafe)
    private val shop = LatLon(35.7100, 141.6450)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val built = createRepository(clock)
        settings = built.settings
        materializer = built.materializer
        repository = built.repository
    }

    private class Built(val settings: TimelineSettingsStore, val materializer: TimelineMaterializer, val repository: TimelineRepository)

    /** [clock] の時刻で動く確定処理と TimelineRepository（同じ DB を使う） */
    private fun createRepository(clock: com.harugon.trode.time.AppClock): Built {
        val settings = TimelineSettingsStore(context, clock).apply { setPoiLookupEnabled(false) } // 通信しない
        val poiNamer = PlacePoiNamer(context, db.placeDao(), settings, scope, clock, OverpassClient(clock), FsqPlacesStore(context), facilityChooser())
        cityImages = CityImageFetcher(context, clock)
        val materializer = TimelineMaterializer(
            context, db, db.locationDao(), db.activityDao(), db.placeDao(), db.timelineSnapshotDao(), db.eventGeocodeDao(),
            db.editHistoryDao(), db.photoOverrideDao(), db.diagnosticsDao(), com.harugon.trode.diagnostics.StepSampleStore(db.diagnosticsDao(), clock),
            com.harugon.trode.diagnostics.PressureSampleStore(db.pressureSampleDao(), clock),
            PlaceGeocoder(context, db.placeDao(), db.eventGeocodeDao(), scope, clock),
            poiNamer, settings, scope, clock, cityImages, placeMatching(db, clock), wifiTrial(clock), pendingRecords
        )
        val repository = TimelineRepository(
            db.locationDao(), db.activityDao(), db.placeDao(), db.timelineSnapshotDao(), db.importedSegmentDao(), db.editHistoryDao(), db.diagnosticsDao(),
            com.harugon.trode.diagnostics.PressureSampleStore(db.pressureSampleDao(), clock), poiNamer, settings, materializer, clock, placeMatching(db, clock)
        )
        return Built(settings, materializer, repository)
    }

    @Test
    fun `全データ削除で訪問都市の控えをファイルとメモリから消す`() = runBlocking {
        val file = File(context.noBackupFilesDir, "city_images.json")
        file.writeText("""{"千葉県市川市":{"attemptedAt":10}}""")
        cityImages.ensureImages(emptyList())
        assertTrue(cityImages.images.value.orEmpty().containsKey("千葉県市川市"))
        repository.deleteAllRecords()
        assertTrue(cityImages.images.value.orEmpty().isEmpty())
        assertTrue(!file.exists())
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    /** 自宅 → 徒歩 → カフェ → 徒歩 → 自宅 の1日を記録したことにする */
    private fun recordDay(date: LocalDate) = runBlocking {
        val start = date.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val result = GpsSimulator(seed = 11).run(
            start,
            listOf(
                Leg.Stay("自宅", home, 60),
                Leg.Move("WALK", toCafe, 1.3, Env.URBAN),
                Leg.Stay("カフェ", cafe, 50),
                Leg.Move("WALK", toCafe.reversed(), 1.3, Env.URBAN),
                Leg.Stay("自宅", home, 60)
            )
        )
        result.locations.forEach { db.locationDao().insert(it) }
        result.activities.forEach { db.activityDao().insert(it) }
    }

    @Test
    fun `できたばかりの場所でも、離れたら端末内の施設データで名前を付ける`() = runBlocking {
        val file = File(context.cacheDir, "facilities.sqlite").apply { delete() }
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use { data ->
            data.execSQL("CREATE TABLE places (fsq_place_id TEXT PRIMARY KEY, name TEXT, lat REAL, lng REAL, category TEXT)")
            data.execSQL("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT)")
            data.execSQL("INSERT INTO places VALUES ('a', 'カフェ見本', ${cafe.lat}, ${cafe.lon}, 'Dining and Drinking > Café')")
            data.execSQL("INSERT INTO meta VALUES ('schema_version', '${FsqOsPlaces.SCHEMA_VERSION}'), ('release', '2026-12-01'), ('built_at', '2026-12-12T00:00:00Z'), ('row_count', '1')")
        }
        val store = FsqPlacesStore(context)
        assertTrue(store.import(android.net.Uri.fromFile(file)) is FsqImportResult.Imported)
        try {
            val date = LocalDate.of(2026, 12, 10)
            recordDay(date)
            val day = TimelineDay.of(date, zone)
            val later = db.locationDao().getAllLocationsBetween(day.start, day.end)
            db.locationDao().deleteAll()
            val time = FakeClock.at(date.atTime(10, 40), zone)
            val built = createRepository(time)

            /** [hour]:[minute] までの記録で今日を計算し、カフェの場所を返す */
            suspend fun cafeAt(hour: Int, minute: Int): PlaceEntity {
                val from = db.locationDao().getAllLocationsBetween(day.start, day.end).maxOfOrNull { it.fixTime } ?: 0
                time.now = date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
                later.filter { it.fixTime > from && it.fixTime <= time.now }.forEach { db.locationDao().insert(it) }
                assertTrue(built.materializer.materialize(date, zone))
                return db.placeDao().getPlaces().single { GeoMath.distance(it.latitude, it.longitude, cafe.lat, cafe.lon) < 100 }
            }

            cafeAt(10, 40)
            val homeId = db.placeDao().getPlaces().single { GeoMath.distance(it.latitude, it.longitude, home.lat, home.lon) < 100 }.placeId
            built.materializer.setPlaceCategory(homeId, PlaceEntity.CATEGORY_HOME)
            built.settings.setPoiLookupEnabled(true)

            cafeAt(10, 50)
            kotlinx.coroutines.delay(1_000)
            assertNull("まだいる間は調べない", cafeAt(10, 50).poiAttemptedAt)

            val left = cafeAt(12, 0)
            withTimeout(20_000) { while (db.placeDao().getPlace(left.placeId)?.poiName == null) kotlinx.coroutines.delay(20) }
            assertEquals("カフェ見本", db.placeDao().getPlace(left.placeId)?.poiName)
            assertNull("自宅は調べない", db.placeDao().getPlace(homeId)?.poiAttemptedAt)
        } finally {
            store.delete()
        }
    }

    @Test
    fun `まだ DB に書けていない記録も、消した範囲は後から戻らない`() = runBlocking {
        var full = true
        val dao = object : LocationDao by db.locationDao() {
            override suspend fun insertAll(locations: List<LocationEntity>): List<Long> =
                if (full) throw SQLiteFullException() else db.locationDao().insertAll(locations)
        }
        val writer = PersistenceWriter(dao, db.activityDao(), db.eventGeocodeDao(), pendingRecords)
        suspend fun record(t: Long) =
            writer.persistLocation(LocationEntity(fixTime = t, receivedAt = t, savedAt = t, latitude = 35.0, longitude = 139.0, provider = "GPS"))
        suspend fun saved() = db.locationDao().getAllLocationsBetween(0, Long.MAX_VALUE).map { it.fixTime }

        listOf(10L, 20L, 30L).forEach { record(it) }
        repository.deleteRecords(15, 25)
        full = false
        writer.flushPending()
        assertEquals(listOf(10L, 30L), saved())

        full = true
        record(40)
        repository.deleteAllRecords()
        full = false
        writer.flushPending()
        assertEquals(emptyList<Long>(), saved())
    }

    @Test
    fun `移動の線は確定日の手段の変更と削除をキャッシュに残さない`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        materializer.catchUp(maxDays = 31)
        val maps = HeatmapRepository(repository, db.timelineSnapshotDao(), clock)
        suspend fun load() = maps.load(PlacesPeriod.ALL) { _, _ -> }
        val before = load()
        assertFalse(MovementLines.lines(before, HeatFilter.FOOT).isEmpty)
        assertTrue(MovementLines.lines(before, HeatFilter.BIKE).isEmpty)
        val trip = repository.buildDay(date, repository.getPlaces(), zone)
            .map { it.segment }.filterIsInstance<TripSegment>().first()
        repository.correctMode(trip.startTime, trip.endTime, MovementMode.BICYCLE)
        assertFalse(MovementLines.lines(load(), HeatFilter.BIKE).isEmpty)
        val day = TimelineDay.of(date, zone)
        repository.deleteRecords(day.start, day.end)
        assertTrue(load().isEmpty())
    }

    /** 線路に沿って藤沢から鎌倉まで電車に乗った1日を記録したことにする */
    private suspend fun recordTrainDay(date: LocalDate) {
        val path = RailFixtures.day(0L to listOf(RailFixtures.Ride("江ノ島電鉄線", "江ノ島電鉄", "藤沢", "鎌倉"))).paths.single()
        val points = (0 until path.size step 5).map { LatLon(path.latitude(it), path.longitude(it)) } + LatLon(path.latitude(path.size - 1), path.longitude(path.size - 1))
        val result = GpsSimulator(seed = 3).run(
            date.atTime(9, 0).atZone(zone).toInstant().toEpochMilli(),
            listOf(Leg.Stay("藤沢", points.first(), 40), Leg.Move("TRAIN", points, 9.0, Env.TRAIN), Leg.Stay("鎌倉", points.last(), 60))
        )
        result.locations.forEach { db.locationDao().insert(it) }
        result.activities.forEach { db.activityDao().insert(it) }
    }

    @Test
    fun `記録した移動から乗った鉄道を塗り、外す・元に戻す・記録を消すと塗りも変わる`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordTrainDay(date)
        materializer.catchUp(maxDays = 31)
        val maps = HeatmapRepository(repository, db.timelineSnapshotDao(), clock)
        val rails = RailRepository(sections(), db.vehicleKindCorrectionDao(), db.importedSegmentDao(), db.railDecisionDao(), clock)
        suspend fun records() = RailRides.records(rails.network(), rails.match(maps.load(PlacesPeriod.ALL) { _, _ -> }) { _, _ -> }, rails.observeDecisions().first())

        val line = records().lines.single()
        assertEquals("江ノ島電鉄線", line.line.name)
        assertTrue(line.complete)
        val ride = line.rides.single()
        assertEquals(date, ride.date)

        // この移動を外すと消え、決定を消すと元に戻る
        val ids = repository.decideRail(ride.start, ride.end, RailRides.NOT_RAIL)
        assertTrue(records().lines.isEmpty())
        assertEquals(ids, records().rejections.single().decisionIds)
        repository.clearRailDecisions(ids)
        assertEquals(1, records().completed)

        // タイムラインの移動の詳細でも同じ路線になり、「正しい」としたあとで「正しくない」に変えられ、消せば自動に戻る
        val network = rails.network()
        val route = RailOption(ride.legs)
        suspend fun check() = rails.checks(repository.buildDay(date, repository.getPlaces(), zone), VehicleKinds(emptyList(), emptyList(), emptyList()), rails.observeDecisions().first())
            .getValue(ride.start)
        assertEquals("江ノ島電鉄線" to false, check().let { it.current to it.confirmed })
        repository.decideRail(ride.start, ride.end, RailRides.correct(network, route))
        assertTrue(check().confirmed && records().lines.single().rides.single().confirmed)
        repository.decideRail(ride.start, ride.end, RailRides.wrong(network, route))
        assertNull(check().current)
        assertTrue(check().wrong && records().lines.isEmpty())
        repository.clearRailDecisions(check().clearIds)
        assertEquals("江ノ島電鉄線" to false, check().let { it.current to it.confirmed })

        // 車に直すと塗らない（日ごとの結果を使い回していても、直したことに気づく）
        val carId = repository.correctTrip(ride.start, ride.end, TripCorrection(MovementMode.VEHICLE, changeMode = false, ChosenVehicle(VehicleKind.ROAD_VEHICLE), changeKind = true))
        assertTrue(records().lines.isEmpty())
        repository.undo(carId)
        assertEquals(1, records().completed)

        // 記録を消すと、その移動について決めたことも残さない
        repository.decideRail(ride.start, ride.end, RailRides.NOT_RAIL)
        val day = TimelineDay.of(date, zone)
        repository.deleteRecords(day.start, day.end)
        assertTrue(records().lines.isEmpty())
        assertTrue(rails.observeDecisions().first().isEmpty())
        repository.decideRail(ride.start, ride.end, RailRides.NOT_RAIL)
        repository.deleteAllRecords()
        assertTrue(rails.observeDecisions().first().isEmpty())
    }

    @Test
    fun `鉄道の画面で外した移動は、知らせから元に戻せる`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordTrainDay(date)
        materializer.catchUp(maxDays = 31)
        val rails = RailRepository(sections(), db.vehicleKindCorrectionDao(), db.importedSegmentDao(), db.railDecisionDao(), clock)
        kotlinx.coroutines.Dispatchers.setMain(kotlinx.coroutines.Dispatchers.Unconfined)
        try {
            val vm = RailwaysViewModel(androidx.lifecycle.SavedStateHandle(), repository, rails, HeatmapRepository(repository, db.timelineSnapshotDao(), clock))
            val collecting = scope.launch { vm.uiState.collect {} }
            suspend fun state(ready: (com.harugon.trode.ui.RailwaysUiState) -> Boolean) = withTimeout(30_000) { vm.uiState.first { it.progress == null && ready(it) } }

            val line = state { it.records.lines.isNotEmpty() }.records.lines.single()
            vm.select(line.line.id)
            val detail = state { it.detail != null }.detail!!
            assertTrue(detail.rest.isEmpty())
            assertEquals(setOf("藤沢", "鎌倉"), detail.ridden.single().ends.toSet())

            val message = CompletableDeferred<com.harugon.trode.ui.RailMessage>()
            val waiting = scope.launch(kotlinx.coroutines.Dispatchers.Unconfined) { message.complete(vm.messages.first()) }
            vm.remove(line.rides.single())
            // 乗った移動がなくなった路線の詳細からは、一覧に戻る
            assertNull(state { it.records.lines.isEmpty() && it.records.rejections.isNotEmpty() }.detail)
            vm.undo(withTimeout(10_000) { message.await() })
            assertEquals(1, state { it.records.lines.isNotEmpty() }.records.completed)

            var opened: LocalDate? = null
            vm.openRide(line.rides.single()) { opened = it.date }
            assertEquals(date, opened)
            waiting.cancel()
            collecting.cancel()
        } finally {
            kotlinx.coroutines.Dispatchers.resetMain()
        }
    }

    private fun sections() = SectionKindRepository(repository, db.tripRouteDao(), db.vehicleKindCorrectionDao(), settings, clock)

    @Test
    fun `開いた日から戻ると、鉄道・市区町村・ここにいつ来たの一覧を空にせずに、直したことを反映する`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordTrainDay(date)
        materializer.catchUp(maxDays = 31)
        val rails = RailRepository(sections(), db.vehicleKindCorrectionDao(), db.importedSegmentDao(), db.railDecisionDao(), clock)
        val heatmaps = HeatmapRepository(repository, db.timelineSnapshotDao(), clock)
        val sections = sections()
        kotlinx.coroutines.Dispatchers.setMain(kotlinx.coroutines.Dispatchers.Unconfined)
        val collecting = mutableListOf<kotlinx.coroutines.Job>()
        fun <T> watch(states: kotlinx.coroutines.flow.Flow<T>): List<T> = java.util.concurrent.CopyOnWriteArrayList<T>().also { seen ->
            collecting += scope.launch(kotlinx.coroutines.Dispatchers.Unconfined) { states.collect { seen += it } }
        }
        try {
            val railways = RailwaysViewModel(androidx.lifecycle.SavedStateHandle(), repository, rails, heatmaps)
            val countries = CountryFinder()
            val towns = MunicipalitiesViewModel(androidx.lifecycle.SavedStateHandle(), MunicipalityRepository(clock, countries), heatmaps, db.placeDao(),
                VisitedCountries(db.placeDao(), countries, com.harugon.trode.region.HomeCountry(context)), clock)
            collecting += scope.launch { railways.uiState.collect {} }
            collecting += scope.launch { towns.uiState.collect {} }
            val line = withTimeout(30_000) { railways.uiState.first { it.progress == null && it.records.lines.isNotEmpty() } }.records.lines.single()
            railways.select(line.line.id)
            withTimeout(30_000) { railways.uiState.first { it.detail != null } }
            withTimeout(30_000) { towns.uiState.first { it.map != null && it.progress == null } }

            val ride = line.rides.single()
            val middle = repository.buildDay(date, repository.getPlaces(), zone).first { it.segment.startTime == ride.start }
                .let { it.segment as TripSegment }.points.let { it[it.size / 2] }
            val here = HereViewModel(
                androidx.lifecycle.SavedStateHandle(mapOf(HereViewModel.ARG_LATITUDE to "${middle.latitude}", HereViewModel.ARG_LONGITUDE to "${middle.longitude}")),
                repository, heatmaps, db.placeDao(), db.vehicleKindCorrectionDao(), db.importedSegmentDao(), sections, clock
            )
            collecting += scope.launch { here.uiState.collect {} }
            val pass = withTimeout(30_000) { here.uiState.first { it.progress == null && it.passCount == 1 } }.rows!!.single { !it.day.isStay }
            // 前に地図で調べた路線の名前は、自動判別がオンの間だけ使う
            db.tripRouteDao().insert(com.harugon.trode.data.local.TripRouteEntity(startTime = ride.start, endTime = ride.end, kind = VehicleKind.TRAIN.name, names = "見本線", checkedAt = 0))
            suspend fun until(names: List<String>) = withTimeout(30_000) { here.uiState.first { state -> state.rows.orEmpty().any { row -> row.passNames.map { it.title } == names } } }
            settings.setRouteLookupEnabled(true)
            here.loadPaths()
            until(listOf("見本線"))
            settings.setRouteLookupEnabled(false)
            here.loadPaths()
            until(pass.passNames.map { it.title })
            var opened: LocalDate? = null
            here.openDay(pass.day) { opened = it.date }
            withTimeout(10_000) { while (opened == null) kotlinx.coroutines.delay(10) }

            // 開いた日で徒歩に直してから戻る（鉄道・市区町村は、しばらく離れていると戻ったときに調べ直す）
            repository.correctTrip(ride.start, ride.end, TripCorrection(MovementMode.WALKING, changeMode = true, null, changeKind = false))
            val seenRailways = watch(railways.uiState)
            val seenTowns = watch(towns.uiState)
            val seenHere = watch(here.uiState)
            railways.retry()
            towns.retry()
            here.returned()
            withTimeout(30_000) { railways.uiState.first { it.progress == null && it.records.lines.isEmpty() } }
            withTimeout(30_000) { here.uiState.first { state -> state.rows.orEmpty().any { it.passNames != pass.passNames && !it.day.isStay } } }
            kotlinx.coroutines.delay(500)
            assertTrue("調べ直す間も、鉄道の一覧を出したままにする", seenRailways.none { it.progress != null })
            assertTrue("調べ直す間も、市区町村の一覧を出したままにする", seenTowns.none { it.progress != null })
            assertTrue("調べ直す間も、来た日の一覧を出したままにする", seenHere.none { it.progress != null || it.passCount == 0 })
        } finally {
            collecting.forEach { it.cancel() }
            kotlinx.coroutines.Dispatchers.resetMain()
        }
    }

    @Test
    fun `記録の品質は採用されなかった位置だけの日も指定期間内なら含める`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        val day = TimelineDay.of(date, zone)
        val diagnostics = db.diagnosticsDao()
        val service = ServiceStateManager(context, TrackerStateStore(context), clock)
        val quality = QualityRepository(repository, db.locationDao(),
            RecordingGapRepository(db.locationDao(), diagnostics, service, clock),
            StepIntervalRepository(diagnostics), db.vehicleKindCorrectionDao(), db.confirmationDao(),
            com.harugon.trode.diagnostics.JudgementRepository(
                db.placeDao(), db.tripRouteDao(), db.vehicleKindCorrectionDao(), db.importedSegmentDao(),
                sections(),
                RailRepository(sections(), db.vehicleKindCorrectionDao(), db.importedSegmentDao(), db.railDecisionDao(), clock), settings, clock, placeMatching(db, clock)
            ))
        repeat(5) { i ->
            val time = day.start + i * 60_000L
            db.locationDao().insert(com.harugon.trode.data.local.LocationEntity(
                fixTime = time, savedAt = time, receivedAt = time, provider = "GPS",
                latitude = 35.0, longitude = 139.0, accuracy = 450f,
                isAdopted = false, rejectReason = "POOR_ACCURACY"
            ))
        }
        val end = date.plusDays(2)
        val week = quality.report(end, 7, zone)
        assertTrue(week.getValue(date).any { it.kind == QualityKind.ACCURACY })
        assertTrue(quality.report(end, 1, zone).isEmpty())

        // 表示するだけのものは、前の版で付けた印があっても出す
        repository.confirm(date, Confirmations.of(week.getValue(date).single { it.kind == QualityKind.ACCURACY }))
        assertEquals(week[date], quality.report(end, 7, zone)[date])
    }

    @Test
    fun `アプリで開いていない日も、定期の確定処理で滞在に場所が作られ訪問が保存される`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        assertTrue(db.placeDao().getPlaces().isEmpty())

        val hasMore = materializer.catchUp(maxDays = 31)

        assertFalse("今日まで処理しきれていない", hasMore)
        val places = db.placeDao().getPlaces()
        assertEquals("自宅とカフェの2か所", 2, places.size)
        val day = TimelineDay.of(date, zone)
        val visits = db.placeDao().getVisitsSince(day.start).filter { it.startTime <= day.end }
        assertEquals("自宅・カフェ・自宅の3回の訪問", 3, visits.size)
    }

    @Test
    fun `夜から翌朝までの滞在は、どちらの日からも本当の始まりと終わりが分かる`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(4)
        val start = date.atTime(18, 0).atZone(zone).toInstant().toEpochMilli()
        val result = GpsSimulator(seed = 11).run(
            start,
            listOf(
                Leg.Stay("カフェ", cafe, 60),
                Leg.Move("WALK", toCafe.reversed(), 1.3, Env.URBAN),
                Leg.Stay("自宅", home, 12 * 60),
                Leg.Move("WALK", toCafe, 1.3, Env.URBAN),
                Leg.Stay("カフェ", cafe, 60)
            )
        )
        result.locations.forEach { db.locationDao().insert(it) }
        result.activities.forEach { db.activityDao().insert(it) }
        materializer.catchUp(maxDays = 31)

        val evening = TimelineDay.of(date, zone)
        val morning = TimelineDay.of(date.plusDays(1), zone)
        val places = repository.getPlaces()
        val night = repository.buildDay(evening.date, places, zone)
        val dawn = repository.buildDay(morning.date, places, zone)
        val first = night.last().segment
        val second = dawn.first().segment
        assertEquals("日付の変わり目で切れている", evening.end, first.endTime)

        val fromEvening = repository.observeContinuedStays(evening, ContinuedStays.edges(evening, night)).first()
        val fromMorning = repository.observeContinuedStays(morning, ContinuedStays.edges(morning, dawn)).first()
        assertEquals(mapOf(first.startTime to ContinuedStay(to = second.endTime)), fromEvening)
        assertEquals(mapOf(second.startTime to ContinuedStay(from = first.startTime)), fromMorning)
    }

    @Test
    fun `確定した日は2回目の定期処理では計算し直さない`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        materializer.catchUp(maxDays = 31)
        // 確定済みの日の訪問を消しても、2回目の定期処理では作り直されない（計算し直していない）
        val day = TimelineDay.of(date, zone)
        db.placeDao().deleteVisitsOverlapping(day.start, day.end)

        materializer.catchUp(maxDays = 31)

        assertTrue(db.placeDao().getVisitsSince(day.start).none { it.startTime <= day.end })
    }

    @Test
    fun `送信前に確定させると、開いていない日の滞在にも全て場所が付く`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(2)
        recordDay(date)
        val day = TimelineDay.of(date, zone)

        // 確定前は、場所がないので滞在に場所が付かない
        val before = repository.buildDay(day.date, repository.getPlaces(), zone)
        assertTrue(before.filter { it.segment is VisitSegment }.all { it.place == null })

        materializer.ensureMaterialized(listOf(day), zone)
        val after = repository.buildDay(day.date, repository.getPlaces(), zone)

        val visits = after.filter { it.segment is VisitSegment }
        assertEquals(3, visits.size)
        assertTrue(visits.all { it.place != null })
        assertEquals("朝と夜の自宅は同じ場所", visits.first().place?.placeId, visits.last().place?.placeId)
    }

    /** 自宅 → 徒歩 → 店に8分だけ寄る → 徒歩 → 自宅（短い立ち寄りは「滞在とみなす時間」で結果が変わる） */
    private fun recordShortStopDay(date: LocalDate) = runBlocking {
        val start = date.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val result = GpsSimulator(seed = 5).run(
            start,
            listOf(
                Leg.Stay("自宅", home, 60),
                Leg.Move("WALK", listOf(home, shop), 1.3, Env.URBAN),
                Leg.Stay("店", shop, 8, Env.URBAN),
                Leg.Move("WALK", listOf(shop, home), 1.3, Env.URBAN),
                Leg.Stay("自宅", home, 60)
            )
        )
        result.locations.forEach { db.locationDao().insert(it) }
        result.activities.forEach { db.activityDao().insert(it) }
    }

    private suspend fun visitsOf(day: TimelineDay) =
        repository.buildDay(day.date, repository.getPlaces(), zone).filter { it.segment is VisitSegment }

    @Test
    fun `確定した日は保存され、判定の設定を変えても黙って変わらない`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordShortStopDay(date)
        val day = TimelineDay.of(date, zone)
        materializer.catchUp(maxDays = 31)
        assertEquals("短い立ち寄りも滞在", 3, visitsOf(day).size)

        // 「滞在とみなす時間」を15分にしても、確定した日は保存した判定のまま
        settings.setStayMinMinutes(15)
        assertEquals(3, visitsOf(day).size)
        assertNull("作り直していないので、変わったことにはしない", db.timelineSnapshotDao().getDay(day.start)?.revisedAt)

        // 「過去の日にも適用」で作り直すと、新しい設定の判定になり、Webhook が送り直せるよう印が付く
        repository.rebuildFinalizedDays()
        materializer.catchUp(maxDays = 31)
        assertEquals("8分の立ち寄りは滞在にならない", 2, visitsOf(day).size)
        assertNotNull(db.timelineSnapshotDao().getDay(day.start)?.revisedAt)
    }

    @Test
    fun `保存した日を読むと、計算した結果と同じ区間・同じ経路になる`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        val day = TimelineDay.of(date, zone)
        val live = repository.buildDay(day.date, repository.getPlaces(), zone)

        materializer.catchUp(maxDays = 31)
        val saved = repository.buildDay(day.date, repository.getPlaces(), zone)

        assertNotNull(db.timelineSnapshotDao().getDay(day.start))
        assertEquals(live.map { it.segment::class to (it.segment.startTime to it.segment.endTime) },
            saved.map { it.segment::class to (it.segment.startTime to it.segment.endTime) })
        live.zip(saved).forEach { (a, b) ->
            val tripA = a.segment as? TripSegment ?: return@forEach
            val tripB = b.segment as TripSegment
            assertEquals(tripA.mode, tripB.mode)
            assertEquals(tripA.distanceMeters, tripB.distanceMeters, 0.01)
            assertEquals("描き直した経路の点の数", tripA.points.size.toDouble(), tripB.points.size.toDouble(), 2.0)
        }
    }

    @Test
    fun `移動手段を直すと、保存した日にも重なり、確定済みの日は変わったものとして記録する`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        val day = TimelineDay.of(date, zone)
        materializer.catchUp(maxDays = 31)
        val trip = repository.buildDay(day.date, repository.getPlaces(), zone)
            .map { it.segment }.filterIsInstance<TripSegment>().first()

        repository.correctMode(trip.startTime, trip.endTime, MovementMode.BICYCLE)

        val corrected = repository.buildDay(day.date, repository.getPlaces(), zone)
            .map { it.segment }.filterIsInstance<TripSegment>().first()
        assertEquals(MovementMode.BICYCLE, corrected.mode)
        assertTrue(corrected.isCorrected)
        assertTrue("経路は描き直されている", corrected.points.size >= 2)
        assertNotNull(db.timelineSnapshotDao().getDay(day.start)?.revisedAt)

        // 自動判定に戻す
        repository.correctMode(trip.startTime, trip.endTime, null)
        val restored = repository.buildDay(day.date, repository.getPlaces(), zone)
            .map { it.segment }.filterIsInstance<TripSegment>().first()
        assertEquals(trip.mode, restored.mode)
        assertFalse(restored.isCorrected)
    }

    @Test
    fun `別々に直してまとめた移動を、自動判定に戻す・別の手段に直すと両方の修正が変わり、取り消すと別々の修正に戻る`() = runBlocking {
        val start = LocalDate.now(zone).minusDays(2).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val middle = start + 15 * 60_000L
        val end = start + 40 * 60_000L
        val dao = db.timelineSnapshotDao()
        fun saved() = runBlocking { dao.getCorrections(start, end).map { Triple(it.startTime, it.endTime, it.mode) } }
        // 徒歩 10:00〜10:15 と 自転車 10:15〜10:40 を、別々に「車/電車」に直した（表示では1つのカードになる）
        repository.correctMode(start, middle, MovementMode.VEHICLE)
        repository.correctMode(middle, end, MovementMode.VEHICLE)
        val separate = listOf(Triple(start, middle, "VEHICLE"), Triple(middle, end, "VEHICLE"))
        assertEquals(separate, saved())

        // まとめたカード（10:00〜10:40）を自動判定に戻すと、両方の修正が消え、取り消すと両方戻る
        val resetId = repository.correctMode(start, end, null)
        assertEquals(emptyList<Triple<Long, Long, String>>(), saved())
        assertTrue(repository.undo(resetId) is UndoResult.Done)
        assertEquals(separate, saved())

        // まとめたカードを自転車に直すと、範囲全体の1つの修正になり、取り消すと別々の修正に戻る
        val bicycleId = repository.correctMode(start, end, MovementMode.BICYCLE)
        assertEquals(listOf(Triple(start, end, "BICYCLE")), saved())
        assertTrue(repository.undo(bicycleId) is UndoResult.Done)
        assertEquals(separate, saved())
    }

    @Test
    fun `別々にバスに直してまとめたカードを戻すと、乗り物の手直しもすべて消え、取り消すと両方戻る`() = runBlocking {
        val start = LocalDate.now(zone).minusDays(2).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val middle = start + 15 * 60_000L
        val end = start + 30 * 60_000L
        val kinds = db.vehicleKindCorrectionDao()
        fun saved() = runBlocking { kinds.getOverlapping(start, end).map { Triple(it.startTime, it.endTime, it.kind) }.sortedBy { it.first } }
        val bus = TripCorrection(MovementMode.VEHICLE, changeMode = true, ChosenVehicle.BUS, changeKind = true)
        repository.correctTrip(start, middle, bus)
        repository.correctTrip(middle, end, bus)
        val separate = listOf(Triple(start, middle, "BUS"), Triple(middle, end, "BUS"))
        assertEquals("隣の移動の手直しは消さない", separate, saved())

        val resetId = repository.correctTrip(start, end, TripCorrection(null, changeMode = true, null, changeKind = true))
        assertEquals(emptyList<Triple<Long, Long, String>>(), saved())
        assertTrue(repository.undo(resetId) is UndoResult.Done)
        assertEquals(separate, saved())
    }

    @Test
    fun `電車に直した移動を徒歩に直して取り消すと、電車の手直しも戻る`() = runBlocking {
        val start = LocalDate.now(zone).minusDays(2).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val end = start + 30 * 60_000L
        val kinds = db.vehicleKindCorrectionDao()
        fun savedKinds() = runBlocking { kinds.getOverlapping(start, end).map { it.kind } }
        fun savedModes() = runBlocking { db.timelineSnapshotDao().getCorrections(start, end).map { it.mode } }

        // 「車/電車」の移動で「電車」だけを選んだ（移動手段は直さない）
        val trainId = repository.correctTrip(start, end, TripCorrection(MovementMode.VEHICLE, changeMode = false, ChosenVehicle(VehicleKind.TRAIN), changeKind = true))
        assertEquals(listOf("TRAIN"), savedKinds())
        assertEquals(emptyList<String>(), savedModes())

        // 徒歩に直すと電車の手直しは消え、取り消すと電車に戻る
        val walkId = repository.correctTrip(start, end, TripCorrection(MovementMode.WALKING, changeMode = true, null, changeKind = true))
        assertEquals(emptyList<String>(), savedKinds())
        assertEquals(listOf("WALKING"), savedModes())
        assertTrue(repository.undo(walkId) is UndoResult.Done)
        assertEquals(listOf("TRAIN"), savedKinds())
        assertEquals(emptyList<String>(), savedModes())

        // 乗り物だけの手直しも取り消せる
        assertTrue(repository.undo(trainId) is UndoResult.Done)
        assertEquals(emptyList<String>(), savedKinds())
    }

    @Test
    fun `移動手段と乗り物を自動判定に戻して取り消すと、両方の手直しが戻る`() = runBlocking {
        val start = LocalDate.now(zone).minusDays(2).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val end = start + 30 * 60_000L
        repository.correctTrip(start, end, TripCorrection(MovementMode.VEHICLE, changeMode = true, ChosenVehicle(VehicleKind.ROAD_VEHICLE), changeKind = true))

        val resetId = repository.correctTrip(start, end, TripCorrection(null, changeMode = true, null, changeKind = true))
        assertTrue(db.vehicleKindCorrectionDao().getOverlapping(start, end).isEmpty())
        assertTrue(db.timelineSnapshotDao().getCorrections(start, end).isEmpty())

        assertTrue(repository.undo(resetId) is UndoResult.Done)
        assertEquals(listOf("ROAD_VEHICLE"), db.vehicleKindCorrectionDao().getOverlapping(start, end).map { it.kind })
        assertEquals(listOf("VEHICLE"), db.timelineSnapshotDao().getCorrections(start, end).map { it.mode })
    }

    @Test
    fun `記録を削除すると、その範囲の移動手段と乗り物の手直しも消し、はみ出す分は残す`() = runBlocking {
        val start = LocalDate.now(zone).minusDays(2).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        fun at(minutes: Int) = start + minutes * 60_000L
        suspend fun left() = db.timelineSnapshotDao().getCorrections(0, Long.MAX_VALUE).map { it.startTime to it.endTime } to
                db.vehicleKindCorrectionDao().getAll().map { it.startTime to it.endTime }
        val edit = repository.correctTrip(at(0), at(60), TripCorrection(MovementMode.VEHICLE, changeMode = true, ChosenVehicle(VehicleKind.TRAIN), changeKind = true))

        repository.deleteRecords(at(20), at(30))
        val rest = listOf(at(0) to at(20), at(30) to at(60))
        assertEquals(rest to rest, left())
        repository.deleteRecords(at(0), at(25))
        assertEquals(listOf(at(30) to at(60)) to listOf(at(30) to at(60)), left())
        repository.deleteRecords(at(0), at(60))
        assertEquals(emptyList<Any>() to emptyList<Any>(), left())
        assertTrue("消したあとに編集を取り消しても、手直しは戻らない", repository.undo(edit).let { left().first.isEmpty() && left().second.isEmpty() })
    }

    @Test
    fun `記録を削除した日は作り直しになり、残った記録で保存し直す`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        val day = TimelineDay.of(date, zone)
        materializer.catchUp(maxDays = 31)
        assertEquals(3, visitsOf(day).size)

        // カフェから先（午前10時半以降）の記録を消す
        val cut = date.atTime(10, 30).atZone(zone).toInstant().toEpochMilli()
        repository.deleteRecords(cut, day.end)
        assertTrue(db.timelineSnapshotDao().getDay(day.start)!!.stale)
        assertTrue("記録も一緒に消える", db.locationDao().getAdoptedLocationsBetween(cut, day.end).isEmpty())
        assertTrue("消した範囲に重なる訪問も消える", db.placeDao().getVisitsSince(0).none { it.endTime >= cut && it.startTime <= day.end })

        materializer.catchUp(maxDays = 31)
        val saved = db.timelineSnapshotDao().getDay(day.start)!!
        assertFalse(saved.stale)
        assertTrue(visitsOf(day).size < 3)
    }

    @Test
    fun `記録を削除すると、その範囲の歩数も消え、すべて削除すると歩数も残らない`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        val day = TimelineDay.of(date, zone)
        fun at(hour: Int) = date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
        listOf(9 to 1000L, 11 to 1500L, 12 to 2000L).forEach { (hour, steps) ->
            db.diagnosticsDao().insertStepSample(
                StepSampleEntity(time = at(hour), elapsedMs = at(hour) - at(0), receivedAt = at(hour), steps = steps, sessionId = 1)
            )
        }

        repository.deleteRecords(date.atTime(10, 30).atZone(zone).toInstant().toEpochMilli(), day.end)

        val left = db.diagnosticsDao().getStepSamplesBetween(day.start, day.end)
        assertEquals(listOf(1000L), left.filterNot { it.isBreak }.map { it.steps })
        assertTrue("消した範囲の前後をつながない印を置く", left.any { it.isBreak })

        repository.deleteAllRecords()

        assertTrue(db.diagnosticsDao().getStepSamplesBetween(0, Long.MAX_VALUE).isEmpty())
    }

    @Test
    fun `途中の記録を消しても、消した歩数を前後の値の差分で数え直さない`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        val day = TimelineDay.of(date, zone)
        fun at(hour: Int, minute: Int) = date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
        val boot = at(0, 0)
        // 10:00 に 1000歩、10:15 に 1100歩（10:13〜10:15 に歩いた）、10:30 に 1200歩
        listOf(at(10, 0) to 1000L, at(10, 15) to 1100L, at(10, 30) to 1200L).forEach { (time, steps) ->
            db.diagnosticsDao().insertStepSample(
                StepSampleEntity(time = time, elapsedMs = time - boot, receivedAt = time, steps = steps, sessionId = 1)
            )
        }

        repository.deleteRecords(at(10, 5), at(10, 20))

        val samples = db.diagnosticsDao().getStepSamplesBetween(day.start, day.end)
        val intervals = com.harugon.trode.diagnostics.StepCounts.intervals(samples)
        assertEquals("10:00 と 10:30 の差分（消した100歩を含む）を数えない", 0L, intervals.sumOf { it.steps })
    }

    @Test
    fun `場所の名前の変更は取り消せて、外した自宅の指定も戻る`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        materializer.catchUp(maxDays = 31)
        val (a, b) = db.placeDao().getPlaces().sortedBy { it.placeId }.let { it[0] to it[1] }
        repository.renamePlace(a.placeId, "家", "HOME")

        val editId = repository.renamePlace(b.placeId, "新しい家", "HOME")!!
        assertEquals("NONE", db.placeDao().getPlace(a.placeId)!!.category)

        assertTrue(repository.undo(editId) is UndoResult.Done)
        assertEquals("HOME", db.placeDao().getPlace(a.placeId)!!.category)
        assertEquals(null, db.placeDao().getPlace(b.placeId)!!.name)
        assertEquals("NONE", db.placeDao().getPlace(b.placeId)!!.category)
    }

    @Test
    fun `候補から選んだ名前は施設の出どころと一緒に保存し、自由入力や空にしたら外し、取り消すと戻る`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        materializer.catchUp(maxDays = 31)
        val placeId = db.placeDao().getPlaces().first().placeId
        val picked = ExternalPlaceRef(ExternalPlaceRef.SOURCE_OPEN_PLACES, "gers-123", facilityType = "openplaces:food_and_drink/coffee_shop")

        repository.renamePlace(placeId, "ブルーボトル", "NONE", picked)
        assertEquals(picked, db.placeDao().getPlace(placeId)!!.externalPlace)
        assertEquals("gers-123", db.placeDao().getPlace(placeId)!!.externalPlaceId)
        // 選んだ施設の種類も保存し、場所の種類に使う
        assertEquals("openplaces:food_and_drink/coffee_shop", db.placeDao().getPlace(placeId)!!.externalPlaceType)
        assertEquals(PlaceKind.FOOD, PlaceKinds.of(db.placeDao().getPlace(placeId)!!))

        // 種別だけ変えても、名前と出どころはそのまま
        repository.setPlaceCategory(placeId, "WORK")
        assertEquals(picked, db.placeDao().getPlace(placeId)!!.externalPlace)

        // 自由入力に変えたら外す（施設の種類も）
        val freeId = repository.renamePlace(placeId, "いつものカフェ", "WORK")!!
        assertEquals(null, db.placeDao().getPlace(placeId)!!.externalPlace)
        assertEquals(null, db.placeDao().getPlace(placeId)!!.externalPlaceType)

        // 取り消すと、選んだ名前と出どころが戻る
        assertTrue(repository.undo(freeId) is UndoResult.Done)
        assertEquals("ブルーボトル", db.placeDao().getPlace(placeId)!!.name)
        assertEquals(picked, db.placeDao().getPlace(placeId)!!.externalPlace)

        // 名前を空にしたら、出どころが渡されても付けない
        repository.renamePlace(placeId, "  ", "WORK", picked)
        assertEquals(null, db.placeDao().getPlace(placeId)!!.name)
        assertEquals(null, db.placeDao().getPlace(placeId)!!.externalPlace)
    }

    @Test
    fun `自動の施設名を使わないにすると施設名と画像を消して住所で表示し、取り消すと戻り、再び使うと調べ直す`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        materializer.catchUp(maxDays = 31)
        val dao = db.placeDao()
        val placeId = dao.getPlaces().first().placeId
        dao.updateAddress(placeId, "東京都千代田区見本1丁目", "千代田区見本1丁目", 1000)
        dao.updatePoi(placeId, "違うカフェ", "amenity=cafe", null, 2000, held = "[]")
        dao.updatePoiWikidata(placeId, "Q1")
        dao.updateImage(placeId, "https://example.com/a.jpg", "作者", 3000)

        val editId = repository.renamePlace(placeId, null, "NONE", autoPoiDismissed = true)!!
        dao.getPlace(placeId)!!.let {
            assertEquals(null, it.poiName)
            assertEquals(null, it.poiWikidata)
            assertEquals(null, it.poiHeld)
            assertEquals(null, it.imageUrl)
            assertNotNull(it.poiDismissedAt)
            assertEquals("住所で表示する", "千代田区見本1丁目", it.displayName)
            assertFalse("以後は自動で調べない", PlacePoiNamer.needsLookup(it, System.currentTimeMillis()))
        }
        // 使わないにする前に始まった問い合わせの結果は書き込まない
        dao.updatePoi(placeId, "違うカフェ", "amenity=cafe", null, 4000)
        dao.updatePoiWikidata(placeId, "Q1")
        dao.updateImage(placeId, "https://example.com/a.jpg", "作者", 4000)
        assertEquals(null, dao.getPlace(placeId)!!.poiName)
        assertEquals(null, dao.getPlace(placeId)!!.imageUrl)

        // 取り消すと、施設名と画像が戻る
        assertTrue(repository.undo(editId) is UndoResult.Done)
        dao.getPlace(placeId)!!.let {
            assertEquals("違うカフェ", it.poiName)
            assertEquals("amenity=cafe", it.poiType)
            assertEquals("Q1", it.poiWikidata)
            assertEquals("[]", it.poiHeld)
            assertEquals("https://example.com/a.jpg", it.imageUrl)
            assertEquals(null, it.poiDismissedAt)
        }

        // もう一度使わないにしてから再び使うようにすると、問い合わせた時刻も消して調べ直せるようにする
        repository.renamePlace(placeId, null, "NONE", autoPoiDismissed = true)
        val reenableId = repository.renamePlace(placeId, null, "NONE", autoPoiDismissed = false)!!
        dao.getPlace(placeId)!!.let {
            assertEquals(null, it.poiDismissedAt)
            assertEquals(null, it.poiAttemptedAt)
            assertEquals(null, it.poiName)
        }
        // 再び使うようにしたのを取り消すと、使わないに戻る
        assertTrue(repository.undo(reenableId) is UndoResult.Done)
        assertNotNull(dao.getPlace(placeId)!!.poiDismissedAt)

        // 別の場所として名前を付けて登録し、取り消すと、名前も施設も一度に戻る
        repository.renamePlace(placeId, null, "NONE", autoPoiDismissed = false)
        dao.updatePoi(placeId, "違うカフェ", "amenity=cafe", null, 5000)
        val registerId = repository.renamePlace(placeId, "見本さんの家", "NONE", autoPoiDismissed = true)!!
        dao.getPlace(placeId)!!.let {
            assertEquals("見本さんの家", it.displayName)
            assertEquals(null, it.poiName)
        }
        assertTrue(repository.undo(registerId) is UndoResult.Done)
        assertEquals("違うカフェ", dao.getPlace(placeId)!!.displayName)
        repository.renamePlace(placeId, null, "NONE", autoPoiDismissed = true)

        // 変えないとき（null）は、使わないのまま
        repository.renamePlace(placeId, "行きつけ", "NONE")
        assertNotNull(dao.getPlace(placeId)!!.poiDismissedAt)
    }

    @Test
    fun `確定した日の滞在を分けると作り直され、取り消すと元の判定に戻る`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        val day = TimelineDay.of(date, zone)
        materializer.catchUp(maxDays = 31)
        val firstVisit = visitsOf(day).first().segment as VisitSegment
        val mid = (firstVisit.startTime + firstVisit.endTime) / 2

        val editId = repository.correctVisits(
            TimeRange(firstVisit.startTime, firstVisit.endTime),
            listOf(
                com.harugon.trode.data.local.VisitCorrectionEntity(startTime = firstVisit.startTime, endTime = mid, createdAt = 0),
                com.harugon.trode.data.local.VisitCorrectionEntity(startTime = mid, endTime = firstVisit.endTime, createdAt = 0)
            ),
            "分けた"
        )
        assertTrue("作り直し待ち", db.timelineSnapshotDao().getDay(day.start)!!.stale)
        assertTrue("作ったときの設定で作り直す", db.timelineSnapshotDao().getDay(day.start)!!.keepParams)
        assertEquals("作り直す前から分けて表示する", 4, visitsOf(day).size)

        materializer.catchUp(maxDays = 31)
        val saved = visitsOf(day)
        assertFalse(db.timelineSnapshotDao().getDay(day.start)!!.stale)
        assertEquals(4, saved.size)
        assertTrue("保存した日でも直した印が付く", (saved[0].segment as VisitSegment).isCorrected)
        assertTrue(saved.all { it.place != null })

        assertTrue(repository.undo(editId) is UndoResult.Done)
        materializer.catchUp(maxDays = 31)
        assertEquals(3, visitsOf(day).size)
        assertFalse((visitsOf(day)[0].segment as VisitSegment).isCorrected)
    }

    @Test
    fun `編集の見通しは保存した結果と同じになり、見通すだけでは何も書かない`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        val day = TimelineDay.of(date, zone)
        materializer.catchUp(maxDays = 31)
        fun shape(entries: List<TimelineEntry>) = entries.map { listOf(it.segment.javaClass.simpleName, it.segment.startTime, it.segment.endTime, it.place?.placeId) }
        fun span(entry: TimelineEntry) = (entry.segment as VisitSegment).let { VisitSpan(it.startTime, it.endTime, entry.place?.placeId, it.isOngoing) }

        // 確定した日の滞在を、前の修正が残っているところへ続けて直す（時刻 → 分割 → 結合）
        val edits = listOf<(List<TimelineEntry>) -> VisitEdit>(
            { visits -> span(visits[1]).let { VisitEdits.retime(it, it.start + 5 * 60_000, it.end + 3 * 60_000)!! } },
            { visits -> span(visits[1]).let { VisitEdits.split(it, VisitEdits.splitDefault(it)!!) } },
            { visits -> VisitEdits.join(span(visits[2]), span(visits[3]), visits[3].place?.placeId) }
        )
        for ((i, make) in edits.withIndex()) {
            val edit = make(visitsOf(day))
            val before = db.timelineSnapshotDao().getVisitCorrections(day.start, day.end)
            val preview = repository.visitPreviewer(date, zone).preview(edit)
            assertEquals("見通すだけでは修正を残さない", before, db.timelineSnapshotDao().getVisitCorrections(day.start, day.end))
            assertFalse("作り直し待ちにもしない", db.timelineSnapshotDao().getDay(day.start)!!.stale)

            repository.correctVisits(edit, "編集$i")
            assertEquals("保存した直後の表示", shape(preview), shape(repository.buildDay(date, db.placeDao().getPlaces(), zone)))
            materializer.catchUp(maxDays = 31)
            assertEquals("作り直した日", shape(preview), shape(repository.buildDay(date, db.placeDao().getPlaces(), zone)))
        }
    }

    @Test
    fun `進行中に直した滞在の修正は、別の日の編集で切り詰められない`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        val day = TimelineDay.of(date, zone)
        materializer.catchUp(maxDays = 31)
        val cafe = visitsOf(day)[1].segment as VisitSegment
        // 滞在中（到着から10分後）に到着時刻を直した修正（滞在が続く間は終わりが伸びる）
        db.timelineSnapshotDao().insertVisitCorrection(
            com.harugon.trode.data.local.VisitCorrectionEntity(
                startTime = cafe.startTime, endTime = cafe.startTime + 10 * 60_000, openEnd = true, createdAt = 0
            )
        )

        // 2日後の、関係のない時間を直す
        val other = TimelineDay.of(date.plusDays(2), zone)
        repository.correctVisits(
            TimeRange(other.start + 3_600_000, other.start + 7_200_000),
            listOf(com.harugon.trode.data.local.VisitCorrectionEntity(
                startTime = other.start + 3_600_000, endTime = other.start + 7_200_000, createdAt = 0
            )),
            "関係のない修正"
        )

        val kept = db.timelineSnapshotDao().getVisitCorrections(day.start, day.end).single()
        assertTrue("進行中の修正のまま", kept.openEnd)
        assertFalse("関係のない日は作り直さない", db.timelineSnapshotDao().getDay(day.start)!!.stale)
    }

    @Test
    fun `記録を削除した後は、その範囲の滞在の修正を取り消せない（消した滞在を戻さない）`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        val day = TimelineDay.of(date, zone)
        materializer.catchUp(maxDays = 31)
        val cafe = visitsOf(day)[1].segment as VisitSegment
        val editId = repository.correctVisits(
            TimeRange(cafe.startTime, cafe.endTime),
            listOf(com.harugon.trode.data.local.VisitCorrectionEntity(startTime = cafe.startTime, endTime = cafe.endTime, createdAt = 0)),
            "直した"
        )
        repository.deleteRecords(cafe.startTime, cafe.endTime)

        assertTrue(repository.undo(editId) is UndoResult.Blocked)
        assertTrue(db.timelineSnapshotDao().getVisitCorrections(cafe.startTime, cafe.endTime).isEmpty())
        val deletion = db.editHistoryDao().getActiveAfter(editId).single()
        assertEquals(EditKind.DELETE_RECORDS.name, deletion.kind)
        assertTrue("削除そのものは取り消せない", repository.undo(deletion.editId) is UndoResult.Blocked)
    }

    @Test
    fun `確定した日を何度も直しても保存した判定が壊れず、新しい順にすべて取り消すと元の判定に戻る`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        val day = TimelineDay.of(date, zone)
        materializer.catchUp(maxDays = 31)
        val original = TimelineSnapshot.signature(db.timelineSnapshotDao().getItems(day.start))
        val visitsBefore = db.placeDao().getVisitsSince(0).size
        fun vc(start: Long, end: Long, placeId: Long? = null) =
            com.harugon.trode.data.local.VisitCorrectionEntity(startTime = start, endTime = end, placeId = placeId, createdAt = 0)
        suspend fun visit(i: Int) = visitsOf(day)[i].segment as VisitSegment
        val edits = mutableListOf<Long>()

        // 朝の自宅を分ける → 分けた後半とカフェをつなげる → カフェの終わりを延ばす → 1つ目を別の場所にする
        val home = visit(0)
        val mid = (home.startTime + home.endTime) / 2
        edits += repository.correctVisits(TimeRange(home.startTime, home.endTime), listOf(vc(home.startTime, mid), vc(mid, home.endTime)), "分けた")
        materializer.catchUp(maxDays = 31)
        assertEquals(4, visitsOf(day).size)

        val (second, cafe) = visit(1) to visit(2)
        edits += repository.correctVisits(TimeRange(second.startTime, cafe.endTime), listOf(vc(second.startTime, cafe.endTime)), "つなげた")
        materializer.catchUp(maxDays = 31)
        assertEquals(3, visitsOf(day).size)

        val joined = visit(1)
        edits += repository.correctVisits(
            TimeRange(joined.startTime, joined.endTime + 5 * 60_000),
            listOf(vc(joined.startTime, joined.endTime + 5 * 60_000)),
            "延ばした"
        )
        val other = materializer.setCategoryAtLocation(shop.lat, shop.lon, "OTHER")
        val first = visit(0)
        edits += repository.correctVisits(TimeRange(first.startTime, first.endTime), listOf(vc(first.startTime, first.endTime, other.placeId)), "別の場所")
        materializer.catchUp(maxDays = 31)

        // どの段階でも、保存した日は区間が重ならず、滞在にはすべて場所が付いている
        val saved = db.timelineSnapshotDao().getItems(day.start)
        assertFalse(db.timelineSnapshotDao().getDay(day.start)!!.stale)
        assertTrue(saved.zipWithNext().all { (a, b) -> a.endTime <= b.startTime })
        assertTrue(saved.filter { it.kind == "VISIT" }.all { it.placeId != null && it.latitude?.isNaN() == false })
        assertEquals(other.placeId, visitsOf(day)[0].place?.placeId)

        // 新しい順にすべて取り消す
        edits.reversed().forEach { assertTrue(repository.undo(it) is UndoResult.Done) }
        materializer.catchUp(maxDays = 31)

        assertEquals("元の判定に戻る", original, TimelineSnapshot.signature(db.timelineSnapshotDao().getItems(day.start)))
        assertTrue(db.timelineSnapshotDao().getVisitCorrections(day.start, day.end).isEmpty())
        assertEquals("訪問も元の数に戻る", visitsBefore, db.placeDao().getVisitsSince(0).size)
    }

    @Test
    fun `滞在を別の場所にすると、その場所の訪問として保存される`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        val day = TimelineDay.of(date, zone)
        materializer.catchUp(maxDays = 31)
        val cafeVisit = visitsOf(day)[1]
        val homeId = visitsOf(day)[0].place!!.placeId
        val segment = cafeVisit.segment as VisitSegment

        repository.correctVisits(
            TimeRange(segment.startTime, segment.endTime),
            listOf(com.harugon.trode.data.local.VisitCorrectionEntity(
                startTime = segment.startTime, endTime = segment.endTime, placeId = homeId, createdAt = 0
            )),
            "別の場所にした"
        )
        materializer.catchUp(maxDays = 31)

        assertEquals(homeId, visitsOf(day)[1].place?.placeId)
        assertTrue(db.placeDao().getVisitsForPlace(homeId).any { it.startTime == segment.startTime })
    }

    @Test
    fun `場所の記録を削除すると、その場所にいた時間の記録と場所が消える`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        val day = TimelineDay.of(date, zone)
        materializer.catchUp(maxDays = 31)
        val cafeVisit = visitsOf(day)[1]
        val cafeId = cafeVisit.place!!.placeId

        repository.deletePlaceRecords(cafeId)

        assertNull(db.placeDao().getPlace(cafeId))
        val inside = (cafeVisit.segment.startTime + cafeVisit.segment.endTime) / 2
        assertTrue(db.locationDao().getAdoptedLocationsBetween(inside - 60_000, inside + 60_000).isEmpty())
        materializer.catchUp(maxDays = 31)
        assertTrue(visitsOf(day).none { it.place?.placeId == cafeId })
    }

    @Test
    fun `週の統計は、保存した日を経路なしで読んで計算した日と同じ集計になる`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        val day = TimelineDay.of(date, zone)
        materializer.catchUp(maxDays = 31)

        val full = DaySummaries.of(repository.buildDay(day.date, repository.getPlaces(), zone))
        val light = repository.daysForStats(date.minusDays(1), date)

        assertEquals(2, light.size)
        assertTrue("記録のない前の日は空", light[0].second.isEmpty())
        val summary = DaySummaries.of(light[1].second)
        assertEquals(full.visitCount, summary.visitCount)
        assertEquals(full.tripCount, summary.tripCount)
        assertEquals(full.distanceMeters, summary.distanceMeters, 0.01)
    }

    @Test
    fun `計算中に全データを削除したら、古い計算結果から場所や確定した日を作り直さない`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        val day = TimelineDay.of(date, zone)
        // 元データを読んで計算し終えた後、保存する前に「全データ削除」が完了する
        materializer.beforeWriteForTest = {
            materializer.beforeWriteForTest = null
            repository.deleteAllRecords()
        }

        assertTrue("途中でやめたので続きがある", materializer.catchUp(maxDays = 31))

        assertTrue(db.placeDao().getPlaces().isEmpty())
        assertTrue(db.placeDao().getVisitsSince(0).isEmpty())
        assertNull(db.timelineSnapshotDao().getDay(day.start))
        // 次の定期処理でも、削除した滞在は戻らない
        materializer.catchUp(maxDays = 31)
        assertTrue(db.placeDao().getPlaces().isEmpty())
        assertTrue(visitsOf(day).isEmpty())
    }

    @Test
    fun `作り直しの計算中に記録を削除したら、古い判定を作り直し済みとして保存しない`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        val day = TimelineDay.of(date, zone)
        materializer.catchUp(maxDays = 31)
        repository.rebuildFinalizedDays()
        val cut = date.atTime(10, 30).atZone(zone).toInstant().toEpochMilli()
        materializer.beforeWriteForTest = { dayStart ->
            if (dayStart == day.start) {
                materializer.beforeWriteForTest = null
                repository.deleteRecords(cut, day.end)
            }
        }

        materializer.catchUp(maxDays = 31)
        assertNull("作り直しの計算まで届いた", materializer.beforeWriteForTest)
        assertTrue("古い計算結果では保存せず、作り直し待ちのまま", db.timelineSnapshotDao().getDay(day.start)!!.stale)

        materializer.catchUp(maxDays = 31)
        assertFalse(db.timelineSnapshotDao().getDay(day.start)!!.stale)
        assertTrue("削除した午後の滞在は残らない", visitsOf(day).size < 3)
    }

    @Test
    fun `滞在の修正で作り直す計算の途中で修正を取り消したら、取り消す前の修正で保存せず元の判定に戻る`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        val day = TimelineDay.of(date, zone)
        materializer.catchUp(maxDays = 31)
        val original = TimelineSnapshot.signature(db.timelineSnapshotDao().getItems(day.start))
        val home = visitsOf(day)[0].segment as VisitSegment
        val mid = (home.startTime + home.endTime) / 2
        // 裏の確定処理は correctVisits が戻る前に始まるので、番号が決まるまで取り消しを待たせる
        val editId = CompletableDeferred<Long>()
        val undone = CompletableDeferred<UndoResult>()
        // 分けた修正で作り直す計算（直したときに裏で始まる確定処理）を終えた後、保存する前に取り消しが完了する
        materializer.beforeWriteForTest = { dayStart ->
            if (dayStart == day.start) {
                materializer.beforeWriteForTest = null
                undone.complete(repository.undo(editId.await()))
            }
        }
        val corrected = repository.correctVisits(
            TimeRange(home.startTime, home.endTime),
            listOf(
                com.harugon.trode.data.local.VisitCorrectionEntity(startTime = home.startTime, endTime = mid, createdAt = 0),
                com.harugon.trode.data.local.VisitCorrectionEntity(startTime = mid, endTime = home.endTime, createdAt = 0)
            ),
            "分けた"
        )
        editId.complete(corrected)
        assertTrue(withTimeout(10_000) { undone.await() } is UndoResult.Done)

        materializer.catchUp(maxDays = 31)
        assertTrue(db.timelineSnapshotDao().getVisitCorrections(day.start, day.end).isEmpty())
        assertFalse(db.timelineSnapshotDao().getDay(day.start)!!.stale)
        assertEquals("取り消した修正は残らない", original, TimelineSnapshot.signature(db.timelineSnapshotDao().getItems(day.start)))
    }

    /** [date] の正午の時点で、[zone] から [hours] 時間ずらしたタイムゾーン（東が正） */
    private fun shifted(date: LocalDate, hours: Int): ZoneOffset {
        val offset = zone.rules.getOffset(date.atTime(12, 0).atZone(zone).toInstant()).totalSeconds
        return ZoneOffset.ofTotalSeconds(offset + hours * 60 * 60)
    }

    @Test
    fun `確定した日は、日付・区切りのタイムゾーン・判定の版と一緒に保存する`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        assertTrue(materializer.materialize(date, zone))

        val saved = db.timelineSnapshotDao().getDay(TimelineDay.of(date, zone).start)!!
        assertEquals(date.toEpochDay(), saved.localDate)
        assertEquals(zone.id, saved.zoneId)
        assertEquals(TimelineEngine.VERSION, saved.engineVersion)
    }

    @Test
    fun `タイムゾーンが変わっても、確定した日は作り直さず、訪問も二重にならない`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        val day = TimelineDay.of(date, zone)
        assertTrue(materializer.materialize(date, zone))
        val saved = db.timelineSnapshotDao().getDay(day.start)!!
        val items = TimelineSnapshot.signature(db.timelineSnapshotDao().getItems(day.start))
        assertEquals(3, db.placeDao().getVisitsSince(0).size)

        // 6時間西のタイムゾーンへ移った（同じ日付の0時は6時間後になる）。判定の設定も変えた
        val west = shifted(date, -6)
        settings.setStayMinMinutes(15)
        assertTrue(materializer.materialize(date, west))
        assertEquals("確定した日は日付で引いて、そのまま使う", saved, db.timelineSnapshotDao().getDay(day.start))
        assertNull("今の区切りで作り直さない", db.timelineSnapshotDao().getDay(TimelineDay.of(date, west).start))
        assertEquals(items, TimelineSnapshot.signature(db.timelineSnapshotDao().getItems(day.start)))
        assertEquals(
            "画面・Webhook も保存したときの判定を読む",
            repository.buildDay(date, repository.getPlaces(), zone).map { it.segment.startTime to it.segment.endTime },
            repository.buildDay(date, repository.getPlaces(), west).map { it.segment.startTime to it.segment.endTime }
        )
        val visits = db.placeDao().getVisitsSince(0).sortedBy { it.startTime }
        assertEquals("自宅・カフェ・自宅の3回のまま", 3, visits.size)
        assertTrue("訪問どうしが重ならない", visits.zipWithNext().all { (a, b) -> a.endTime <= b.startTime })
    }

    @Test
    fun `東へ移ったあとに確定する日は、保存した前の日の終わりから始まり、日どうしが重ならない`() = runBlocking {
        val first = LocalDate.now(zone).minusDays(4)
        val second = first.plusDays(1)
        recordDay(first)
        recordDay(second)
        assertTrue(materializer.materialize(first, zone))
        val firstDay = db.timelineSnapshotDao().getDay(TimelineDay.of(first, zone).start)!!

        // 6時間東のタイムゾーンでは、次の日の0時は前の日の終わりより6時間早い
        val east = shifted(second, 6)
        assertTrue(TimelineDay.of(second, east).start < firstDay.dayEnd)
        assertTrue(materializer.materialize(second, east))

        assertEquals("前の日は消さない", firstDay, db.timelineSnapshotDao().getDay(firstDay.dayStart))
        val secondDay = db.timelineSnapshotDao().getDaysByLocalDate(second.toEpochDay(), second.toEpochDay()).single()
        assertEquals("前の日の終わりから始まる（すき間も重なりもない）", firstDay.dayEnd + 1, secondDay.dayStart)
        assertEquals(TimelineDay.of(second, east).end, secondDay.dayEnd)
        assertEquals(east.id, secondDay.zoneId)
        val visits = db.placeDao().getVisitsSince(0).sortedBy { it.startTime }
        assertEquals("2日分の自宅・カフェ・自宅", 6, visits.size)
        assertTrue("訪問どうしが重ならない", visits.zipWithNext().all { (a, b) -> a.endTime <= b.startTime })
    }

    @Test
    fun `タイムゾーンが変わったあとの定期の確定処理でも、確定した日は作り直さない`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        materializer.catchUp(maxDays = 31)
        val saved = db.timelineSnapshotDao().getDaysByLocalDate(date.toEpochDay(), date.toEpochDay()).single()

        // 6時間西へ移って判定の設定も変えたあと、最初の日から確かめ直す定期処理が走る
        clock.zoneId = shifted(date, -6)
        settings.setStayMinMinutes(15)
        context.getSharedPreferences("timeline_materializer", Context.MODE_PRIVATE).edit().clear().commit()
        materializer.catchUp(maxDays = 31)

        assertEquals("確定した日はそのまま", saved, db.timelineSnapshotDao().getDaysByLocalDate(date.toEpochDay(), date.toEpochDay()).single())
        val days = db.timelineSnapshotDao().getDaysByLocalDate(date.minusDays(10).toEpochDay(), date.plusDays(10).toEpochDay())
        assertTrue("確定した日どうしが重ならない", days.zipWithNext().all { (a, b) -> a.dayEnd < b.dayStart })
    }

    @Test
    fun `別のタイムゾーンで保存した日を作り直すときは、作ったときの区切りで作り直す`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        // 6時間西のタイムゾーンにいる間に確定した
        val west = shifted(date, -6)
        clock.zoneId = west
        materializer.catchUp(maxDays = 31)
        val saved = db.timelineSnapshotDao().getDaysByLocalDate(date.toEpochDay(), date.toEpochDay()).single()
        assertEquals(west.id, saved.zoneId)

        // 元のタイムゾーンに戻ってから「過去の日にも適用」
        clock.zoneId = zone
        repository.rebuildFinalizedDays()
        materializer.catchUp(maxDays = 31)

        val rebuilt = db.timelineSnapshotDao().getDaysByLocalDate(date.toEpochDay(), date.toEpochDay()).single()
        assertFalse(rebuilt.stale)
        assertEquals(saved.dayStart, rebuilt.dayStart)
        assertEquals(saved.dayEnd, rebuilt.dayEnd)
        assertEquals(west.id, rebuilt.zoneId)
    }

    @Test
    fun `東へ移ったあとも、訪問の履歴からは訪問を保存した日を開く`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        assertTrue(materializer.materialize(date, zone))
        val visit = db.placeDao().getVisitsSince(0).minByOrNull { it.startTime }!!

        // 15時間東では、訪問の始まり（9時台）は次の日の0時台になる
        val east = shifted(date, 15)
        assertEquals(date.plusDays(1), java.time.Instant.ofEpochMilli(visit.startTime).atZone(east).toLocalDate())
        assertEquals("訪問が入っている保存した日の日付", date, repository.dateContaining(visit.startTime, east))
    }

    @Test
    fun `記録の最初の日は、別のタイムゾーンで保存した日を抜かさない（全期間のエクスポート・Webhook の全履歴）`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        assertTrue(materializer.materialize(date, zone))

        val east = shifted(date, 15)
        val earliest = db.locationDao().getEarliestAdoptedLocation()!!
        assertEquals("位置の日付だけで決めると次の日になる", date.plusDays(1),
            java.time.Instant.ofEpochMilli(earliest.fixTime).atZone(east).toLocalDate())
        assertEquals(date, repository.firstRecordedDate(east))
    }

    @Test
    fun `西へ移った直後は、保存した日が終わったあとの時刻を次の日（今日）とする`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        assertTrue(materializer.materialize(date, zone))
        val saved = db.timelineSnapshotDao().getDaysByLocalDate(date.toEpochDay(), date.toEpochDay()).single()

        // 6時間西では、保存した日が終わった1時間後も、まだ同じ日付の夜
        val west = shifted(date, -6)
        val time = saved.dayEnd + 1 + 60 * 60 * 1000L
        assertEquals(date, java.time.Instant.ofEpochMilli(time).atZone(west).toLocalDate())
        assertEquals("保存した日の続きの時間は次の日に入る", date.plusDays(1), repository.dateContaining(time, west))
        assertEquals(saved.dayEnd + 1, repository.resolveDay(date.plusDays(1), west).start)
    }

    @Test
    fun `タイムゾーンが変わっても、週・月・年の統計はタイムラインと同じ区間を数える`() = runBlocking {
        val first = LocalDate.now(zone).minusDays(4)
        val second = first.plusDays(1)
        recordDay(first)
        recordDay(second)
        // 最初の日だけ保存したあと、6時間東へ移った（次の日は、保存した日の終わりから始まる）
        assertTrue(materializer.materialize(first, zone))
        clock.zoneId = shifted(second, 6)

        val stats = repository.daysForStats(first, second).toMap()
        for (date in listOf(first, second)) {
            val timeline = repository.buildDay(date, repository.getPlaces(), clock.zoneId)
            assertEquals(
                "$date の区間",
                timeline.map { it.segment.startTime to it.segment.endTime },
                stats.getValue(date).map { it.segment.startTime to it.segment.endTime }
            )
        }
    }

    @Test
    fun `処理する日数の上限に達したら、続きがあることを返す`() = runBlocking {
        recordDay(LocalDate.now(zone).minusDays(5))

        assertTrue(materializer.catchUp(maxDays = 2))
        assertFalse(materializer.catchUp(maxDays = 31))
    }

    @Test
    fun `期間の統計は、記録が増えたときと移動手段を直したときに集計し直す知らせが届く`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(2)
        val signals = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val job = scope.launch { repository.observeStatsChanges(date, date, liveIntervalMs = 0).collect { signals.send(Unit) } }
        try {
            withTimeout(5_000) { signals.receive() } // 最初の1回

            recordDay(date)
            withTimeout(5_000) { signals.receive() }
            while (signals.tryReceive().isSuccess) Unit

            val day = TimelineDay.of(date, zone)
            repository.correctMode(day.start + 3_600_000L, day.start + 3_700_000L, MovementMode.BICYCLE)
            withTimeout(5_000) { signals.receive() }
        } finally {
            job.cancel()
        }
    }

    @Test
    fun `短い間隔で続く更新は、間隔ごとに最新の1つにまとめる`() = runBlocking {
        val values = kotlinx.coroutines.flow.flow {
            repeat(10) {
                emit(it)
                kotlinx.coroutines.delay(10)
            }
        }.throttleLatest(1_000).toList()

        assertEquals("最初はすぐ、そのあとは最後の値だけ", listOf(0, 9), values)
    }

    @Test
    fun `続けて届いた更新は1つにまとめ、最初の値は待たない`() = runBlocking {
        val values = kotlinx.coroutines.flow.flow {
            emit(0)
            kotlinx.coroutines.delay(500)
            emit(1)
            emit(2)
            kotlinx.coroutines.delay(500)
            emit(3)
        }.coalesceAfterFirst(100).toList()

        assertEquals(listOf(0, 2, 3), values)
    }

    @Test
    fun `手がかりが同じ値は続けて届く間は流さず、止まったら最後の値を流す`() = runBlocking {
        val values = kotlinx.coroutines.flow.flow {
            // 0〜7 を続けて流し（3つごとに手がかりが変わる）、しばらく止めてから 8 を流す
            for (i in 0..7) {
                emit(i)
                emit(i)
                kotlinx.coroutines.delay(50)
            }
            kotlinx.coroutines.delay(1_000)
            emit(8)
        }.settleUnlessKeyChanges(400) { it / 3 }.toList()

        assertEquals(listOf(0, 3, 6, 7, 8), values)
    }

    /** 今日のタイムラインの計算し直しを確かめるときの「今」（実行した時刻によらないよう、決めた日の昼にする） */
    private val fixedToday = LocalDate.of(2026, 10, 19)

    private fun fixedClock() = com.harugon.trode.time.FakeClock.at(fixedToday.atTime(12, 0), zone)

    /**
     * [date] のタイムラインを1つの購読で受け取り続け、最初の値と、続けて流れる間（場所の作成など）を読み終えてから
     * [afterSettled] を呼び、[until] を満たす値が届くまで待つ（ほかのきっかけで計算し直したのと区別する）
     */
    private suspend fun CoroutineScope.awaitRecompute(
        repository: TimelineRepository,
        date: LocalDate,
        before: (List<TimelineEntry>) -> Unit,
        afterSettled: suspend () -> Unit,
        until: (List<TimelineEntry>) -> Boolean
    ): List<TimelineEntry> {
        val updates = kotlinx.coroutines.channels.Channel<List<TimelineEntry>>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val job = launch(Dispatchers.Default) { repository.observeDay(date, zone).collect { updates.send(it) } }
        try {
            before(withTimeout(30_000) { updates.receive() })
            // 5秒流れなければ落ち着いた
            while (true) before(kotlinx.coroutines.withTimeoutOrNull(5_000) { updates.receive() } ?: break)
            afterSettled()
            return withTimeout(60_000) {
                var entries = updates.receive()
                while (!until(entries)) entries = updates.receive()
                entries
            }
        } finally {
            job.cancel()
        }
    }

    @Test
    fun 位置より遅れて保存された気圧でも_今日のタイムラインを計算し直す() = runBlocking {
        val minute = 60_000L
        val clock = fixedClock()
        val repository = createRepository(clock).repository
        val now = clock.millis()

        // 駅A に30分 → 位置の取れない25分（地下鉄。粗い測位も届かない）→ 6km 東の駅B に30分
        fun fix(time: Long, eastM: Double) = LocationEntity(
            fixTime = time, receivedAt = time, savedAt = time,
            latitude = home.lat, longitude = home.lon + eastM / (111_320.0 * kotlin.math.cos(Math.toRadians(home.lat))),
            accuracy = 10f, speed = 0f, provider = LocationEntity.PROVIDER_FUSED
        )
        val leave = now - 70 * minute
        val arrive = now - 45 * minute
        (now - 100 * minute..leave step 30_000L).forEach { db.locationDao().insert(fix(it, 0.0)) }
        (arrive..now - 15 * minute step 30_000L).forEach { db.locationDao().insert(fix(it, 6_000.0)) }

        fun underground(entries: List<TimelineEntry>) =
            entries.any { (it.segment as? TripSegment)?.inference == TripInference.UNDERGROUND }

        val updated = awaitRecompute(
            repository, fixedToday,
            // 気圧がなければ、地下鉄の移動とは分からない
            before = { assertFalse(underground(it)) },
            afterSettled = {
                // 地下鉄を降りたあとに、地下にいた間の気圧がまとめて保存された（位置・行動認識の記録は増えない）
                val store = com.harugon.trode.diagnostics.PressureSampleStore(db.pressureSampleDao(), clock)
                fun sample(time: Long, hPa: Float) =
                    PressureSampleEntity(time = time, elapsedMs = time, receivedAt = now, pressure = hPa, sampleCount = 10, sessionId = 1L)
                (leave - 10 * minute..leave step 5 * minute).forEach { store.insert(sample(it, 1013.0f)) }
                (leave + 2 * minute..arrive - 2 * minute step 3 * minute).forEach { store.insert(sample(it, 1015.4f)) }
                (arrive..arrive + 10 * minute step 5 * minute).forEach { store.insert(sample(it, 1013.0f)) }
            },
            until = { underground(it) }
        )
        assertTrue(underground(updated))
    }

    @Test
    fun ほかの日の訪問だけが変わっても_今日の場所の割り当てを計算し直す() = runBlocking {
        val minute = 60_000L
        val hour = 60 * minute
        val clock = fixedClock()
        val repository = createRepository(clock).repository
        val now = clock.millis()

        // 同じ建物の2つの場所。今日の滞在（10:00〜11:30）の中心から、ジムは北へ20m、店は南へ30m
        fun latOf(northM: Double) = cafe.lat + northM / 111_320.0
        val gymId = db.placeDao().insertPlace(PlaceEntity(latitude = latOf(20.0), longitude = cafe.lon, radiusMeters = 80.0, createdAt = 0, updatedAt = 0))
        val shopId = db.placeDao().insertPlace(PlaceEntity(latitude = latOf(-30.0), longitude = cafe.lon, radiusMeters = 80.0, createdAt = 0, updatedAt = 0))
        (now - 2 * hour..now - 30 * minute step minute).forEach { time ->
            db.locationDao().insert(
                LocationEntity(
                    fixTime = time, receivedAt = time, savedAt = time, latitude = cafe.lat, longitude = cafe.lon,
                    accuracy = 15f, speed = 0f, provider = LocationEntity.PROVIDER_FUSED
                )
            )
        }

        fun placeOfVisit(entries: List<TimelineEntry>) = entries.firstOrNull { it.segment is VisitSegment }?.place?.placeId

        val updated = awaitRecompute(
            repository, fixedToday,
            // 履歴がなければ近い方（ジム）
            before = { entries -> placeOfVisit(entries)?.let { assertEquals(gymId, it) } },
            afterSettled = {
                // 過去の日を確定して、店への訪問（同じ時間帯に20回）だけが保存された（今日の記録は変わらない）
                db.placeDao().insertVisits((1..20).map { day ->
                    val start = now - day * 24 * hour - 2 * hour
                    com.harugon.trode.data.local.VisitEntity(
                        placeId = shopId, startTime = start, endTime = start + 90 * minute,
                        latitude = latOf(-30.0), longitude = cafe.lon
                    )
                })
            },
            until = { placeOfVisit(it) == shopId }
        )
        assertEquals(shopId, placeOfVisit(updated))
    }

    private suspend fun place(x: Double, label: String) = db.placeDao().insertPlace(
        PlaceEntity(latitude = x, longitude = 139.0, radiusMeters = 45.0, name = label, createdAt = 0, updatedAt = 0)
    )

    @Test
    fun undoKeepsHomeUnique() = runBlocking {
        val first = place(35.0, "A")
        val second = place(35.1, "B")
        val third = place(35.2, "C")
        repository.setPlaceCategory(first, PlaceEntity.CATEGORY_HOME)
        val oldEdit = repository.setPlaceCategory(second, PlaceEntity.CATEGORY_HOME)!!
        repository.setCategoryAtLocation(35.2, 139.0, PlaceEntity.CATEGORY_HOME)
        val outcome = repository.undo(oldEdit)
        val homes = repository.getPlaces().filter { it.category == PlaceEntity.CATEGORY_HOME }.map { it.placeId }
        assertEquals(listOf(third), homes)
        assertTrue(outcome is UndoResult.Blocked)
        val latest = (outcome as UndoResult.Blocked).conflictId!!
        assertTrue(repository.undo(latest) is UndoResult.Done)
        assertTrue(repository.undo(oldEdit) is UndoResult.Done)
        assertEquals(first, repository.getPlaces().single { it.category == PlaceEntity.CATEGORY_HOME }.placeId)
    }

    @Test
    fun searchAgreesWithDetail() = runBlocking {
        val id = place(35.0, "Cafe")
        val t = 86_400_000L
        val visits = listOf(t - 3_600_000 to t - 1, t to t + 3_600_000).map { (a, b) ->
            VisitEntity(placeId = id, startTime = a, endTime = b, latitude = 35.0, longitude = 139.0)
        }
        db.placeDao().insertVisits(visits)
        val result = repository.searchPlaces("Cafe").single()
        val detail = PlaceHistories.of(result.place, visits, t + 4_000_000, ZoneOffset.UTC)
        assertEquals(detail.visitCount, result.stats!!.visitCount)
        assertEquals(detail.totalDurationMs, result.stats.totalDurationMs)
    }

    @Test
    fun undoDoesNotReintroduceOverlappingCorrections() = runBlocking {
        val t = 1_000_000L
        val min = 60_000L
        repository.correctMode(t, t + 30 * min, MovementMode.WALKING)
        val second = repository.correctMode(t, t + 15 * min, MovementMode.VEHICLE)
        val dao = db.timelineSnapshotDao()
        assertEquals(listOf("VEHICLE", "WALKING"), dao.getCorrections(t, t + 30 * min).map { it.mode })
        repository.correctMode(t + 15 * min, t + 30 * min, MovementMode.BICYCLE)
        val result = repository.undo(second)
        val rows = dao.getCorrections(t, t + 30 * min)
        assertTrue(result is UndoResult.Done)
        assertEquals(listOf("WALKING", "BICYCLE"), rows.map { it.mode })
        assertEquals(rows.first().endTime, rows.last().startTime)
    }

    @Test
    fun dayDurationInStats() {
        val t = 86_400_000L
        val entries = listOf(TimelineEntry(VisitSegment(t - 3_600_000, t - 1, 35.0, 139.0, 30.0, emptyList())))
        val daily = DaySummaries.of(entries, t)
        val days = listOf(LocalDate.of(1970, 1, 1) to DaySummaries.forStats(entries, t))
        val total = PeriodStats.summarize(StatsPeriod.WEEK, days).total
        assertEquals(3_600_000L, total.visitMs)
        assertEquals(daily.visitMs, total.visitMs)
        assertEquals(t - 1, entries.single().segment.endTime)
    }

    private fun midnightDistance(minutes: List<Int>) {
        val day = 86_400_000L
        val points = minutes.map { minute ->
            val t = day + 60_000L * minute
            LocationEntity(
                fixTime = t, receivedAt = t, savedAt = t, latitude = 35.0 + minute * 0.002,
                longitude = 139.0, accuracy = 5f, provider = "gps"
            )
        }
        for (smoothing in listOf(false, true)) {
            fun distance(start: Long, end: Long) = TimelineEngine.build(
                points, emptyList(), start, end, day * 3, TimelineParams(smoothing = smoothing)
            ).filterIsInstance<TripSegment>().sumOf { it.distanceMeters }
            val full = distance(0, 2 * day - 1)
            assertTrue(full > 100)
            val first = distance(0, day - 1)
            val second = distance(day, 2 * day - 1)
            assertEquals(full, first + second, 1.0)
            if (minutes.size == 2) assertEquals(full / 3, first, 1.0)
        }
    }

    @Test fun sparseMidnightTrip() { midnightDistance(listOf(-5, 10)) }
    @Test fun denseMidnightTrip() { midnightDistance(listOf(-3, -1, 1, 3)) }
    @Test fun midnightFix() { midnightDistance(listOf(-3, -1, 0, 1, 3)) }

    @Test
    fun frequentWindowClipsDuration() = runBlocking {
        val id = place(35.0, "Cafe")
        val time = fixedClock()
        val built = createRepository(time)
        val t = time.now - 86_400_000L
        db.placeDao().insertVisits(listOf(
            VisitEntity(placeId = id, startTime = t - 3_600_000, endTime = t + 60_000, latitude = 35.0, longitude = 139.0)
        ))
        val actual = built.repository.observeFrequentPlaces(86_400_000L).first().single().stats
        assertEquals(60_000L, actual.totalDurationMs)
    }

    @Test
    fun statsOpenTripAcrossMidnight() = runBlocking {
        val time = fixedClock()
        val built = createRepository(time)
        val date = fixedToday.minusDays(3)
        val day = TimelineDay.of(date, zone)
        val next = TimelineDay.of(date.plusDays(1), zone)
        val dao = db.timelineSnapshotDao()
        built.materializer.materialize(date, zone)
        built.materializer.materialize(next.date, zone)
        val a = TripSegment(day.nextDayStart - 300_000, day.end, MovementMode.VEHICLE, emptyList(), 500.0, 2.0, 2.0)
        val b = a.copy(startTime = next.start, endTime = next.start + 600_000, distanceMeters = 1000.0)
        dao.insertItems(TimelineSnapshot.toItems(day.start, listOf(TimelineEntry(a))))
        dao.insertItems(TimelineSnapshot.toItems(next.start, listOf(TimelineEntry(b))))
        val vm = StatsViewModel(built.repository, time)
        assertEquals(1500.0, vm.wholeDistance(day, a)!!, 0.01)
        assertEquals(1500.0, vm.wholeDistance(next, b)!!, 0.01)
        assertNull(vm.wholeDistance(next, b.copy(mode = MovementMode.WALKING)))
        lateinit var target: com.harugon.trode.ui.TimelineTarget
        vm.openTrip(date, a) { target = it }
        assertEquals(date, target.date)
        assertEquals(a.startTime, target.focus!!.start)
        val stats = built.repository.periodSummary(StatsPeriod.WEEK, day.date, next.date)
        assertEquals(900_000L, stats.total.movingMs)
        assertEquals(300_000L, stats.buckets.first().summary.movingMs)
    }

    @Test
    fun previousDayAfterTravel() = runBlocking {
        val tokyo = ZoneId.of("Asia/Tokyo")
        val date = LocalDate.of(2026, 12, 17)
        val time = FakeClock.at(date.plusDays(1).atTime(5, 0), tokyo)
        val built = createRepository(time)
        built.materializer.materialize(date, tokyo)
        time.zoneId = ZoneId.of("Europe/London")
        val today = built.repository.today(time.zoneId)
        assertEquals(date.plusDays(1), today)
        assertEquals(date, StatsViewModel.shiftedAnchor(StatsPeriod.DAY, null, today, -1))
    }

    private fun visitNote(visit: TimelineEntry, date: LocalDate, text: String, tags: List<String> = emptyList()) = NoteEntity(
        target = NoteEntity.VISIT, localDate = date.toEpochDay(), startTime = visit.segment.startTime, endTime = visit.segment.endTime,
        placeId = visit.place!!.placeId,
        label = "カフェ", text = text, tags = NoteTags.encode(tags), createdAt = 0, updatedAt = 0
    )

    private suspend fun attachedNotes(day: TimelineDay): Notes.Attached = Notes.attach(
        db.noteDao().observeDay(day.date.toEpochDay(), day.start, day.end).first(),
        repository.buildDay(day.date, repository.getPlaces(), zone).map {
            Notes.Segment(if (it.segment is VisitSegment) NoteEntity.VISIT else NoteEntity.TRIP, it.segment.startTime, it.segment.endTime, it.place?.placeId)
        }
    )

    @Test
    fun `訪問のメモは、日を作り直しても滞在を分けても同じ訪問に付き、日の中身は変わったことにならない`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        val day = TimelineDay.of(date, zone)
        materializer.catchUp(maxDays = 31)
        val notes = NoteRepository(db.noteDao(), materializer)
        val entry = visitsOf(day)[1]
        val cafe = entry.segment
        val before = db.timelineSnapshotDao().getDay(day.start)!!
        val editId = notes.save(visitNote(entry, date, " 窓側の席\r\n2階 ", listOf("読書", "読書")))!!
        assertEquals("メモでは確定した日を送り直さない", before, db.timelineSnapshotDao().getDay(day.start))
        val saved = attachedNotes(day).attached.values.single().single()
        assertEquals("窓側の席\n2階", saved.text)
        assertEquals(listOf("読書"), NoteTags.decode(saved.tags))
        assertNull("変わっていなければ履歴に残さない", notes.save(saved))

        repository.rebuildFinalizedDays()
        materializer.catchUp(maxDays = 31)
        assertEquals(1, attachedNotes(day).attached.size)

        // 滞在を分けると、長い側に残る
        val at = cafe.endTime - 10 * 60_000
        fun vc(start: Long, end: Long) = com.harugon.trode.data.local.VisitCorrectionEntity(startTime = start, endTime = end, placeId = entry.place!!.placeId, createdAt = 0)
        repository.correctVisits(TimeRange(cafe.startTime, cafe.endTime), listOf(vc(cafe.startTime, at), vc(at, cafe.endTime)), "分けた")
        materializer.catchUp(maxDays = 31)
        val split = attachedNotes(day)
        assertTrue(split.loose.isEmpty())
        val target = repository.buildDay(date, repository.getPlaces(), zone)[split.attached.keys.single()].segment
        assertEquals(cafe.startTime / 60_000, target.startTime / 60_000)

        assertTrue(repository.undo(editId) is UndoResult.Done)
        assertTrue(notes.observeAll().first().isEmpty())
    }

    @Test
    fun `メモを直して消しても、新しい順に取り消せば元に戻る。日と場所のメモは1つずつ`() = runBlocking {
        val notes = NoteRepository(db.noteDao(), materializer)
        val date = LocalDate.now(zone)
        val day = TimelineDay.of(date, zone)
        fun dayNote(text: String) = NoteEntity(
            target = NoteEntity.DAY, localDate = date.toEpochDay(), startTime = day.start, endTime = day.end, text = text, createdAt = 0, updatedAt = 0
        )
        val first = notes.save(dayNote("半休"))!!
        val second = notes.save(dayNote("全休"))!!
        val note = notes.observeAll().first().single()
        assertEquals("同じ日のメモは直す", "全休", note.text)
        val removed = notes.delete(note)!!
        assertTrue(notes.observeAll().first().isEmpty())

        assertTrue("新しい編集から取り消す", repository.undo(first) is UndoResult.Blocked)
        assertTrue(repository.undo(removed) is UndoResult.Done)
        assertEquals("全休", notes.observeAll().first().single().text)
        assertTrue(repository.undo(second) is UndoResult.Done)
        assertEquals("半休", notes.observeAll().first().single().text)

        val place = repository.createPlaceAt(home.lat, home.lon)
        fun placeNote(text: String) = NoteEntity(target = NoteEntity.PLACE, placeId = place.placeId, label = "自宅", text = text, createdAt = 0, updatedAt = 0)
        notes.save(placeNote("月曜は休館"))
        notes.save(placeNote("火曜は休館"))
        assertEquals("火曜は休館", notes.observeForPlace(place.placeId).first()?.text)
        assertNull("空のメモは作らない", notes.save(placeNote(" ").copy(placeId = repository.createPlaceAt(shop.lat, shop.lon).placeId)))
    }

    @Test
    fun `記録や場所を削除すると、そのメモと、履歴に残った本文も消える。ほかのメモは残る`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        val day = TimelineDay.of(date, zone)
        materializer.catchUp(maxDays = 31)
        val notes = NoteRepository(db.noteDao(), materializer)
        val (morning, cafe) = visitsOf(day)
        val cafeId = cafe.place!!.placeId
        notes.save(visitNote(morning, date, "朝のメモ"))
        val cafeEdit = notes.save(visitNote(cafe, date, "カフェの秘密"))!!
        notes.save(NoteEntity(target = NoteEntity.PLACE, placeId = cafeId, text = "場所の秘密", createdAt = 0, updatedAt = 0))
        notes.save(NoteEntity(target = NoteEntity.DAY, localDate = date.toEpochDay(), startTime = day.start, endTime = day.end, text = "日のメモ", createdAt = 0, updatedAt = 0))

        repository.deletePlaceRecords(cafeId)

        assertEquals(setOf("朝のメモ", "日のメモ"), notes.observeAll().first().map { it.text }.toSet())
        val history = db.editHistoryDao().observeRecent(100).first()
        assertFalse("本文を履歴に残さない", history.any { "秘密" in it.payload || "秘密" in it.summary })
        assertTrue(repository.undo(cafeEdit) is UndoResult.Blocked)

        repository.deleteRecords(day.start, day.end)
        assertTrue(notes.observeAll().first().isEmpty())

        notes.save(NoteEntity(target = NoteEntity.DAY, localDate = 1, startTime = 0, endTime = 1, text = "昔のメモ", createdAt = 0, updatedAt = 0))
        assertEquals(LocalDate.ofEpochDay(1), notes.observeFirstDate().first())
        repository.deleteAllRecords()
        assertTrue(notes.observeAll().first().isEmpty())
    }

    @Test
    fun `1日をまとめて確かめると、手直しで変わったときだけ気づき、取り消すと元に戻る。記録と判定と編集の履歴は変えない`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        materializer.catchUp(maxDays = 31)
        val day = TimelineDay.of(date, zone)
        suspend fun entries() = repository.buildDay(date, repository.getPlaces(), zone)
        suspend fun marks() = db.confirmationDao().getBetween(day.start, day.end)
        suspend fun state() = Confirmations.dayState(date, Confirmations.segments(entries()), marks())
        val before = entries()
        val saved = db.timelineSnapshotDao().getItems(day.start)
        val targets = Confirmations.segments(before)
        assertEquals(Confirmations.DayState.NONE, state())

        repository.confirmDay(day, targets)

        assertEquals(Confirmations.DayState.CONFIRMED, state())
        assertEquals("日の印と、滞在・移動の1つずつ", targets.size + 1, marks().size)
        assertEquals("判定は変えない", saved, db.timelineSnapshotDao().getItems(day.start))
        assertTrue("編集の履歴に残さない", db.editHistoryDao().observeRecent(10).first().isEmpty())

        // もう一度確かめても、印は増えない
        repository.confirmDay(day, targets)
        assertEquals(targets.size + 1, marks().size)

        // 移動手段を直すと「変わった」になり、直したのを取り消すと確認済みに戻る
        val trip = before.map { it.segment }.filterIsInstance<TripSegment>().first()
        val edit = repository.correctMode(trip.startTime, trip.endTime, MovementMode.BICYCLE)
        assertEquals(Confirmations.DayState.CHANGED, state())
        repository.undo(edit)
        assertEquals(Confirmations.DayState.CONFIRMED, state())

        // 1つずつ付けた答えは、まとめて確かめても、その確認を取り消しても残る
        val own = repository.confirm(date, targets.first())!!
        repository.confirmDay(day, targets)
        assertEquals(Confirmations.DayState.CONFIRMED, state())
        repository.clearDayConfirmations(date)
        assertEquals(listOf(own), marks().map { it.confirmationId })
        assertEquals(Confirmations.DayState.NONE, state())
    }

    @Test
    fun `記録や場所を消すと、確認済みの印も残さない`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        materializer.catchUp(maxDays = 31)
        val day = TimelineDay.of(date, zone)
        suspend fun marks() = db.confirmationDao().getBetween(0, Long.MAX_VALUE)
        val targets = Confirmations.segments(repository.buildDay(date, repository.getPlaces(), zone))
        val cafeId = visitsOf(day)[1].place!!.placeId
        repository.confirmDay(day, targets)

        repository.deletePlaceRecords(cafeId)
        assertTrue("消した場所の印は残さない", marks().none { it.placeId == cafeId })
        assertTrue("その日をまとめて確かめた印も外す", marks().none { it.target == ConfirmationEntity.DAY })
        assertTrue("ほかの滞在の印は残す", marks().any { it.target == ConfirmationEntity.DAY_VISIT })
        // 開いたままの画面から、消した場所の滞在には付けられない
        assertNull(repository.confirm(date, targets.first { it.placeId == cafeId }))
        repository.confirmDay(day, targets)
        assertTrue(marks().none { it.placeId == cafeId })

        repository.deleteRecords(day.start, day.end)
        assertTrue(marks().isEmpty())

        repository.confirm(date, Confirmations.Target(QualityKind.GAP.name, day.start, day.end))
        assertEquals(1, marks().size)
        repository.deleteAllRecords()
        assertTrue(marks().isEmpty())
    }

    @Test
    fun `訪問が2つ以上ある場所に名前を付けても、古いほうの滞在を手動で決めたものとみなさない`() = runBlocking {
        val now = System.currentTimeMillis()
        val dayMs = 24 * 60 * 60_000L
        // 駅で待っていただけの滞在からできた場所に、あとの日に入った店の名前を付けた
        val placeId = db.placeDao().insertPlace(
            PlaceEntity(latitude = 35.0, longitude = 139.0, radiusMeters = 80.0, name = "駅の中の店", createdAt = now, updatedAt = now)
        )
        val waited = VisitEntity(placeId = placeId, startTime = now - 90 * dayMs, endTime = now - 90 * dayMs + 660_000, latitude = 35.0, longitude = 139.0)
        val ate = waited.copy(startTime = now - dayMs, endTime = now - dayMs + 6_000_000)
        db.placeDao().insertVisits(listOf(ate))
        assertTrue("1つだけなら、その滞在を見て名前を付けた", repository.isNamedVisit(placeId, ate.startTime, ate.endTime))
        db.placeDao().insertVisits(listOf(waited))
        assertFalse(repository.isNamedVisit(placeId, waited.startTime, waited.endTime))
        assertFalse(repository.isNamedVisit(placeId, ate.startTime, ate.endTime))
        assertTrue(db.placeDao().getNamedSingleVisits(0).none { it.placeId == placeId })
    }

    @Test
    fun `場所を正しくないとすると別の場所を当てはめ直し、取り消すと元の場所と「正しい」の印に戻る`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        materializer.catchUp(maxDays = 31)
        val day = TimelineDay.of(date, zone)
        suspend fun marks() = db.confirmationDao().getBetween(day.start, day.end)
        val cafe = visitsOf(day)[1]
        val cafeId = cafe.place!!.placeId
        val range = TimeRange(cafe.segment.startTime, cafe.segment.endTime)
        suspend fun assigned() = visitsOf(day).first { it.segment.startTime == range.start }.place?.placeId

        // この滞在でできた場所に名前（店）を付けると、自動で決めた場所とは扱わない
        assertFalse(repository.isNamedVisit(cafeId, range.start, range.end))
        repository.renamePlace(cafeId, "駅前の店", PlaceEntity.CATEGORY_NONE)
        assertTrue(repository.isNamedVisit(cafeId, range.start, range.end))

        // 「正しい」としたあとで、「正しくない」に変える
        repository.confirm(date, Confirmations.Target(ConfirmationEntity.VISIT, range.start, range.end, placeId = cafeId))
        val rejection = repository.rejectPlace(date, range, cafeId)!!
        materializer.catchUp(maxDays = 31)

        val other = assigned()
        assertNotNull("近くにほかの場所がなければ、新しい場所を作る", other)
        assertNotEquals(cafeId, other)
        assertEquals(listOf(ConfirmationEntity.VISIT_NOT to cafeId), marks().map { it.target to it.placeId })
        // 1日の確認を外しても、判定の手直しは残す
        repository.clearDayConfirmations(date)
        materializer.catchUp(maxDays = 31)
        assertEquals(other, assigned())

        repository.undoRejection(rejection)
        materializer.catchUp(maxDays = 31)
        assertEquals(cafeId, assigned())
        assertEquals(listOf(ConfirmationEntity.VISIT to cafeId), marks().map { it.target to it.placeId })
    }

    @Test
    fun `まとめて確かめた滞在を正しくないとすると、まとめて付けた印も外れ、取り消すと戻る`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        materializer.catchUp(maxDays = 31)
        val day = TimelineDay.of(date, zone)
        suspend fun marks() = db.confirmationDao().getBetween(day.start, day.end).filter { it.target != ConfirmationEntity.DAY }.map { it.target to it.placeId }
        val cafe = visitsOf(day)[1]
        val cafeId = cafe.place!!.placeId
        val range = TimeRange(cafe.segment.startTime, cafe.segment.endTime)

        // 場所が決まる前にまとめて確かめた印（placeId が null）は、当てはめ直した先の場所も「正しい」としてしまう
        for (marked in listOf(cafeId, null)) {
            repository.confirmDay(day, listOf(Confirmations.Target(ConfirmationEntity.VISIT, range.start, range.end, placeId = marked)))
            val rejection = repository.rejectPlace(date, range, cafeId)!!
            assertEquals(listOf(ConfirmationEntity.VISIT_NOT to cafeId), marks())
            repository.undoRejection(rejection)
            assertEquals(listOf(ConfirmationEntity.DAY_VISIT to marked), marks())
        }
    }

    @Test
    fun `滞在を移動の一部にすると見通しどおりに保存され、訪問が消え、滞在に戻す・取り消すで元の判定に戻る`() = runBlocking {
        val date = LocalDate.now(zone).minusDays(3)
        recordDay(date)
        val day = TimelineDay.of(date, zone)
        materializer.catchUp(maxDays = 31)
        fun shape(entries: List<TimelineEntry>) = entries.map { listOf(it.segment.javaClass.simpleName, it.segment.startTime, it.segment.endTime, (it.segment as? TripSegment)?.distanceMeters?.toInt()) }
        suspend fun built() = repository.buildDay(date, db.placeDao().getPlaces(), zone)
        val original = TimelineSnapshot.signature(db.timelineSnapshotDao().getItems(day.start))
        val before = built()
        val cafe = before.single { it.segment is VisitSegment && it.segment.startTime > day.start + 9 * 3_600_000L && it != before.last { e -> e.segment is VisitSegment } }
        val visitsBefore = db.placeDao().getVisitsSince(0).size
        val walks = before.map { it.segment }.filterIsInstance<TripSegment>()

        val edit = VisitEdits.toTrip(VisitSpan(cafe.segment.startTime, cafe.segment.endTime, cafe.place?.placeId))
        val preview = repository.visitPreviewer(date, zone).preview(edit)
        val editId = repository.correctVisits(edit, "滞在（カフェ） → 移動の一部")
        assertEquals("保存した直後の表示", shape(preview), shape(built()))
        materializer.catchUp(maxDays = 31)
        val after = built()
        assertEquals("作り直した日", shape(preview), shape(after))
        assertEquals(1, db.timelineSnapshotDao().getVisitCorrections(day.start, day.end).size)
        val trip = after.map { it.segment }.filterIsInstance<TripSegment>().single()
        assertEquals(walks.first().startTime to walks.last().endTime, trip.startTime to trip.endTime)
        assertTrue(trip.hasFormerStay)
        assertTrue("長く止まっていた間の GPS の揺れで、距離が大きく増えない", trip.distanceMeters in walks.sumOf { it.distanceMeters }..walks.sumOf { it.distanceMeters } + 100)
        assertEquals("訪問の数からも外れる", visitsBefore - 1, db.placeDao().getVisitsSince(0).size)
        assertTrue("場所の選び方の学習には使わない", db.placeDao().getPlaceCorrections(0).isEmpty())
        val stats = repository.daysForStats(date, date).single().second
        assertEquals("統計の移動の回数も、タイムラインと同じ", 1, stats.count { it.segment is TripSegment })

        // 移動の画面から滞在に戻す → その編集を取り消す → 初めの編集も取り消す
        assertNull(repository.restoreStays(TimeRange(day.start, day.start + 60_000), "戻す滞在がない"))
        val restored = checkNotNull(repository.restoreStays(TimeRange(trip.startTime, trip.endTime), "滞在に戻した"))
        materializer.catchUp(maxDays = 31)
        assertEquals(original, TimelineSnapshot.signature(db.timelineSnapshotDao().getItems(day.start)))
        assertTrue(repository.undo(restored) is UndoResult.Done)
        assertEquals("取り消しで戻しても、移動の一部のまま", listOf(true), db.timelineSnapshotDao().getVisitCorrections(day.start, day.end).map { it.asTrip })
        assertTrue(repository.undo(editId) is UndoResult.Done)
        materializer.catchUp(maxDays = 31)
        assertEquals("元の判定に戻る", original, TimelineSnapshot.signature(db.timelineSnapshotDao().getItems(day.start)))
        assertTrue(db.timelineSnapshotDao().getVisitCorrections(day.start, day.end).isEmpty())
    }

    @Test
    fun `1秒ごとに測っている途中で記録が終わったら、今日のタイムラインも最後の点まで描く`() = runBlocking {
        val clock = fixedClock()
        val repository = createRepository(clock).repository
        val leave = clock.millis() - 30 * 60_000L

        // 20分いて、秒速12mで東へ走る（1秒ごとに測る）
        fun fix(time: Long, eastM: Double) = LocationEntity(
            fixTime = time, receivedAt = time, savedAt = time,
            latitude = home.lat, longitude = home.lon + eastM / (111_320.0 * kotlin.math.cos(Math.toRadians(home.lat))),
            accuracy = 5f, speed = if (eastM > 0) 12f else 0f, provider = LocationEntity.PROVIDER_FUSED
        )
        fun drive(second: Int) = fix(leave + second * 1_000L, second * 12.0)
        (leave - 20 * 60_000L until leave step 60_000L).forEach { db.locationDao().insert(fix(it, 0.0)) }
        (0..300).forEach { db.locationDao().insert(drive(it)) }
        fun lastFix(entries: List<TimelineEntry>) = entries.mapNotNull { it.segment as? TripSegment }.lastOrNull()?.points?.last()?.fixTime

        val updated = awaitRecompute(
            repository, fixedToday,
            before = { entries -> lastFix(entries)?.let { assertTrue(it <= drive(300).fixTime) } },
            afterSettled = { (301..302).forEach { db.locationDao().insert(drive(it)) } },
            until = { lastFix(it) == drive(302).fixTime }
        )
        assertEquals(drive(302).fixTime, lastFix(updated))
    }
}
