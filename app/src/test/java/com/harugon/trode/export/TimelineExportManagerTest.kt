package com.harugon.trode.export

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.photos.CityImageFetcher
import com.harugon.trode.simulation.GpsSimulator
import com.harugon.trode.simulation.GpsSimulator.Env
import com.harugon.trode.simulation.GpsSimulator.LatLon
import com.harugon.trode.simulation.GpsSimulator.Leg
import com.harugon.trode.time.TravelClock
import com.harugon.trode.timeline.ChosenVehicle
import com.harugon.trode.timeline.FsqPlacesStore
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.TripCorrection
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.OverpassClient
import com.harugon.trode.timeline.PlaceGeocoder
import com.harugon.trode.timeline.PlacePoiNamer
import com.harugon.trode.timeline.facilityChooser
import com.harugon.trode.timeline.placeMatching
import com.harugon.trode.timeline.wifiTrial
import com.harugon.trode.timeline.TimelineMaterializer
import com.harugon.trode.timeline.TimelineRepository
import com.harugon.trode.timeline.TimelineSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.xml.parsers.DocumentBuilderFactory

/**
 * エクスポート: 期間に記録がなければ保存先に何も書かない・期間の外の場所や測位点を出さない
 */
@RunWith(RobolectricTestRunner::class)
class TimelineExportManagerTest {

    private val clock = TravelClock(ZoneId.systemDefault())
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)

    private val home = LatLon(35.7110, 141.6330)
    private val cafe = LatLon(35.7047, 141.6358)
    private val toCafe = listOf(home, LatLon(35.7085, 141.6340), cafe)

    private lateinit var db: AppDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var repository: TimelineRepository
    private lateinit var manager: TimelineExportManager

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val settings = TimelineSettingsStore(context, clock).apply { setPoiLookupEnabled(false) } // 通信しない
        val poiNamer = PlacePoiNamer(context, db.placeDao(), settings, scope, clock, OverpassClient(clock), FsqPlacesStore(context), facilityChooser())
        val materializer = TimelineMaterializer(
            context, db, db.locationDao(), db.activityDao(), db.placeDao(), db.timelineSnapshotDao(), db.eventGeocodeDao(),
            db.editHistoryDao(), db.photoOverrideDao(), db.diagnosticsDao(), com.harugon.trode.diagnostics.StepSampleStore(db.diagnosticsDao(), clock),
            com.harugon.trode.diagnostics.PressureSampleStore(db.pressureSampleDao(), clock),
            PlaceGeocoder(context, db.placeDao(), db.eventGeocodeDao(), scope, clock),
            poiNamer, settings, scope, clock, CityImageFetcher(context, clock), placeMatching(db, clock), wifiTrial(clock)
        )
        repository = TimelineRepository(
            db.locationDao(), db.activityDao(), db.placeDao(), db.timelineSnapshotDao(), db.importedSegmentDao(), db.editHistoryDao(), db.diagnosticsDao(),
            com.harugon.trode.diagnostics.PressureSampleStore(db.pressureSampleDao(), clock), poiNamer, settings, materializer, clock, placeMatching(db, clock)
        )
        val titler = com.harugon.trode.timeline.TripTitler(
            com.harugon.trode.timeline.SectionKindRepository(repository, db.tripRouteDao(), db.vehicleKindCorrectionDao(), settings, clock),
            db.vehicleKindCorrectionDao(), db.importedSegmentDao()
        )
        manager = TimelineExportManager(context, repository, materializer, titler, clock)
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    private fun record(start: Long, legs: List<Leg>) = runBlocking {
        val result = GpsSimulator(seed = 11).run(start, legs)
        result.locations.forEach { db.locationDao().insert(it) }
        result.activities.forEach { db.activityDao().insert(it) }
    }

    /** 自宅 → 徒歩 → カフェ の1日 */
    private fun recordDay(date: LocalDate) = record(
        date.atTime(9, 0).atZone(zone).toInstant().toEpochMilli(),
        listOf(Leg.Stay("自宅", home, 60), Leg.Move("WALK", toCafe, 1.3, Env.URBAN), Leg.Stay("カフェ", cafe, 50))
    )

    /** 書き出した中身と、保存先を開いた・空のファイルを消したか */
    private class Written(val result: ExportResult, val text: String?, val discarded: Boolean)

    private fun export(format: ExportFormat, range: ExportRange): Written = runBlocking {
        var out: ByteArrayOutputStream? = null
        var discarded = false
        val result = manager.export(format, range, open = { ByteArrayOutputStream().also { out = it } }, discard = { discarded = true })
        Written(result, out?.toString(Charsets.UTF_8.name()), discarded)
    }

    @Test
    fun `今日に記録がなければ、保存先を選ぶ前に伝え、書き出しても保存先に何も書かない`() = runBlocking {
        recordDay(today.minusDays(3))

        assertEquals(ExportResult.NothingInRange, manager.check(ExportRange.TODAY))
        val written = export(ExportFormat.JSON, ExportRange.TODAY)
        assertEquals(ExportResult.NothingInRange, written.result)
        assertEquals("保存先を開かない", null, written.text)
        assertTrue("保存先を選んだときにできたファイルは消す", written.discarded)

        assertEquals("過去7日間には記録がある", null, manager.check(ExportRange.LAST_7_DAYS))
    }

    @Test
    fun `日ごとの JSON（Dropbox）は、その日だけを書き、記録のない日はないと返す`() = runBlocking {
        val day = today.minusDays(2)
        recordDay(day)
        recordDay(today.minusDays(1))
        val file = java.io.File.createTempFile("day", ".json")
        try {
            val summary = manager.writeDayJson(day, file)
            assertTrue(summary.visits > 0 && summary.trips > 0)
            val json = JSONObject(file.readText())
            val range = json.getJSONObject("range")
            assertTrue(range.getString("start").startsWith(day.toString()))
            val timeline = json.getJSONArray("timeline")
            val dayStart = day.atStartOfDay(zone).toOffsetDateTime()
            val nextStart = day.plusDays(1).atStartOfDay(zone).toOffsetDateTime()
            (0 until timeline.length()).map { timeline.getJSONObject(it) }.forEach { item ->
                val start = java.time.OffsetDateTime.parse(item.getString("start"))
                assertTrue("その日の中の区間だけ: $start", !start.isBefore(dayStart) && start.isBefore(nextStart))
            }

            val empty = manager.writeDayJson(today.minusDays(5), file)
            assertEquals(0, empty.visits + empty.trips)
        } finally {
            file.delete()
        }
    }

    @Test
    fun `移動の名前は、どの形式でも一覧と同じ（手で選んだバス）`() = runBlocking {
        val day = today.minusDays(2)
        recordDay(day)
        val trip = repository.buildDay(day, repository.getPlaces(), zone).map { it.segment }.filterIsInstance<TripSegment>().first()
        repository.correctTrip(trip.startTime, trip.endTime, TripCorrection(MovementMode.VEHICLE, changeMode = true, ChosenVehicle.BUS, changeKind = true))
        for (format in ExportFormat.entries) {
            val text = export(format, ExportRange.LAST_7_DAYS).text!!
            assertTrue("$format", "バス" in text)
            assertFalse("$format", MovementMode.VEHICLE.label in text)
        }
    }

    @Test
    fun `JSONの場所の一覧には、書き出す滞在が参照する場所だけを入れる`() = runBlocking {
        recordDay(today.minusDays(2))
        db.placeDao().insertPlace(
            PlaceEntity(latitude = 34.0, longitude = 135.0, radiusMeters = 50.0, name = "行っていない場所", address = "大阪府", createdAt = 0, updatedAt = 0)
        )

        val written = export(ExportFormat.JSON, ExportRange.LAST_7_DAYS)

        assertTrue(written.result is ExportResult.Success)
        val json = JSONObject(written.text!!)
        val places = json.getJSONArray("places")
        val names = (0 until places.length()).map { places.getJSONObject(it).getString("name") }
        assertFalse(names.contains("行っていない場所"))
        val timeline = json.getJSONArray("timeline")
        val referenced = (0 until timeline.length()).map { timeline.getJSONObject(it) }
            .filter { it.has("placeId") }.map { it.getLong("placeId") }.toSet()
        val listed = (0 until places.length()).map { places.getJSONObject(it).getLong("id") }.toSet()
        assertEquals(referenced, listed)
    }

    @Test
    fun `日をまたぐ移動の前の日の測位点は、今日の書き出し（JSONとGPX）に入れない`() = runBlocking {
        val todayStart = today.atStartOfDay(zone).toInstant().toEpochMilli()
        // 移動を終えて記録が落ち着くまで経っていること（0時過ぎに走らせたら確かめない）
        assumeTrue(clock.millis() > todayStart + 3 * 60 * 60_000L)
        // 前の日の夜に家を出て歩き、0時を過ぎてすぐカフェに着く（今日の側には移動の点が1つ以下しかなく、
        // 画面の地図は前の日の点で線をつなぐ）
        val legs = listOf(Leg.Stay("自宅", home, 5), Leg.Move("WALK", toCafe, 1.3, Env.URBAN), Leg.Stay("カフェ", cafe, 90))
        val dry = GpsSimulator(seed = 11).run(0L, legs).locations
        val arrival = dry.first { com.harugon.trode.timeline.GeoMath.distance(it.latitude, it.longitude, cafe.lat, cafe.lon) < 15.0 }.fixTime
        record(todayStart - 11_000L - arrival, legs)

        val json = export(ExportFormat.JSON, ExportRange.TODAY)
        assertTrue(json.result is ExportResult.Success)
        val timeline = JSONObject(json.text!!).getJSONArray("timeline")
        val times = (0 until timeline.length()).map { timeline.getJSONObject(it) }
            .filter { it.has("points") }
            .flatMap { trip -> trip.getJSONArray("points").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("time") } } }
        assertTrue("今日の移動の点がある: ${json.text}", times.isNotEmpty())
        assertTrue(times.all { Instant.parse(it).toEpochMilli() >= todayStart })

        val gpx = export(ExportFormat.GPX, ExportRange.TODAY)
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(gpx.text!!.byteInputStream())
        val trkpts = doc.getElementsByTagName("trkpt")
        val gpxTimes = (0 until trkpts.length).map { i ->
            trkpts.item(i).childNodes.let { nodes -> (0 until nodes.length).map(nodes::item).first { it.nodeName == "time" }.textContent }
        }
        assertTrue(gpxTimes.all { Instant.parse(it).toEpochMilli() >= todayStart })
    }
}
