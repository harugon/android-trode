package com.harugon.trode.integration

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.photos.CityImageFetcher
import com.harugon.trode.service.ServiceStateManager
import com.harugon.trode.simulation.GpsSimulator
import com.harugon.trode.simulation.GpsSimulator.Env
import com.harugon.trode.simulation.GpsSimulator.LatLon
import com.harugon.trode.simulation.GpsSimulator.Leg
import com.harugon.trode.time.SystemAppClock
import com.harugon.trode.time.TravelClock
import com.harugon.trode.timeline.FsqPlacesStore
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.OverpassClient
import com.harugon.trode.timeline.PlaceGeocoder
import com.harugon.trode.timeline.PlacePoiNamer
import com.harugon.trode.timeline.facilityChooser
import com.harugon.trode.timeline.placeMatching
import com.harugon.trode.timeline.wifiTrial
import com.harugon.trode.timeline.TimelineDay
import com.harugon.trode.timeline.TimelineMaterializer
import com.harugon.trode.timeline.TimelineRepository
import com.harugon.trode.timeline.TimelineSettingsStore
import com.harugon.trode.timeline.ChosenVehicle
import com.harugon.trode.timeline.TripCorrection
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.tracker.TrackerStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import java.time.ZoneId

/**
 * Webhook の送信の流れ（WebhookSyncManager）を、実際の DB と通信しない偽の送信先で確かめる
 *
 * 送る順番（場所の一覧 → 送り直しの確定日 → 日を古い順 → status）、失敗したところからの再開、
 * 中身が変わらない日を送らないこと、確定後に直した日の送り直し、頻度による違いを守る。
 */
@RunWith(RobolectricTestRunner::class)
class WebhookSyncManagerTest {

    /** 時刻は実際のまま、タイムゾーンだけ変えられる時計（旅行の場面） */
    private val clock = TravelClock(ZoneId.systemDefault())

    /** 送ったもの（event 名と本文）を記録し、[failWhen] に当てはまる送信を失敗させる偽の送信先 */
    private class FakeClient : WebhookClient(SystemAppClock) {
        data class Sent(val event: String, val date: String?, val isFinal: Boolean?, val places: List<Long> = emptyList())

        val sent = mutableListOf<Sent>()
        private val bodies = mutableListOf<String>()

        /** [date] の日として最後に送った本文の、移動の名前 */
        fun labels(date: LocalDate): List<String> = bodies.map { Json.parseToJsonElement(it).jsonObject.getValue("data").jsonObject }
            .last { it["date"]?.jsonPrimitive?.content == date.toString() }.getValue("timeline").jsonArray
            .mapNotNull { it.jsonObject["modeLabel"]?.jsonPrimitive?.content }

        var failWhen: (Sent) -> Boolean = { false }

        /** 送れたあとに呼ぶ（送っている途中で設定を変える場面） */
        var afterPost: (Sent) -> Unit = {}

        override suspend fun post(url: String, secret: String, event: String, deliveryId: String, body: String): WebhookResult {
            bodies += body
            val data = Json.parseToJsonElement(body).jsonObject["data"]?.jsonObject
            val item = Sent(
                event = event,
                date = data?.get("date")?.jsonPrimitive?.content,
                isFinal = data?.get("isFinal")?.jsonPrimitive?.boolean,
                places = data?.get("places")?.jsonArray.orEmpty().map { it.jsonObject.getValue("id").jsonPrimitive.long }
            )
            if (failWhen(item)) return WebhookResult.HttpError(500)
            sent += item
            afterPost(item)
            return WebhookResult.Success(200)
        }

        fun days() = sent.filter { it.event == WebhookPayload.EVENT_DAY }
        fun clear() = sent.clear()
    }

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var repository: TimelineRepository
    private lateinit var store: WebhookSettingsStore
    private lateinit var client: FakeClient
    private lateinit var manager: WebhookSyncManager

    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private val threeDaysAgo = today.minusDays(3)
    private val twoDaysAgo = today.minusDays(2)

    private val home = LatLon(35.7110, 141.6330)
    private val cafe = LatLon(35.7047, 141.6358)
    private val toCafe = listOf(home, LatLon(35.7085, 141.6340), cafe)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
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
        context.getSharedPreferences(WebhookSettingsStore.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        store = WebhookSettingsStore(context)
        client = FakeClient()
        val titler = com.harugon.trode.timeline.TripTitler(
            com.harugon.trode.timeline.SectionKindRepository(repository, db.tripRouteDao(), db.vehicleKindCorrectionDao(), settings, clock),
            db.vehicleKindCorrectionDao(), db.importedSegmentDao()
        )
        manager = WebhookSyncManager(
            context, store, repository, materializer, db.locationDao(),
            ServiceStateManager(context, TrackerStateStore(context), clock), client, titler, clock
        )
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

    /** 送信を有効にし、3日前から送り始める（3日前・2日前は確定済みの日） */
    private fun configure(frequency: WebhookFrequency = WebhookFrequency.STANDARD) {
        recordDay(threeDaysAgo)
        recordDay(twoDaysAgo)
        store.setUrl("https://example.com/webhook")
        store.setEnabled(true)
        store.setFrequency(frequency)
        store.restartFrom(threeDaysAgo, clock.millis())
    }

    @Test
    fun `場所の一覧、日を古い順、statusの順に送る`() = runBlocking {
        configure()

        val result = manager.sync()

        assertTrue(result is WebhookSyncResult.Done)
        val events = client.sent.map { it.event }
        assertEquals(events.asReversed().take(10), store.history.value.map { it.event })
        assertTrue(store.history.value.all { it.success })
        assertEquals(WebhookPayload.EVENT_PLACES, events.first())
        assertEquals(WebhookPayload.EVENT_STATUS, events.last())
        val days = client.days().mapNotNull { it.date }
        assertEquals(days.sorted(), days)
        assertEquals(threeDaysAgo.toString(), days.first())
        assertEquals(today.toString(), days.last())
        assertTrue(events.drop(1).dropLast(1).all { it == WebhookPayload.EVENT_DAY })
        assertEquals(true, client.days().first { it.date == twoDaysAgo.toString() }.isFinal)
        assertEquals(false, client.days().last().isFinal)
    }

    @Test
    fun `途中の日で失敗したらそこで止まり、次は失敗した日から送り直す`() = runBlocking {
        configure()
        client.failWhen = { it.event == WebhookPayload.EVENT_DAY && it.date == twoDaysAgo.toString() }

        val failed = manager.sync()

        assertTrue(failed is WebhookSyncResult.Failed)
        assertFalse(store.history.value.first().success)
        assertEquals(listOf(threeDaysAgo.toString()), client.days().map { it.date })
        assertFalse("失敗したら status は送らない", client.sent.any { it.event == WebhookPayload.EVENT_STATUS })
        assertEquals("確定版を送った日の翌日までしか進まない", twoDaysAgo, store.cursor())

        client.failWhen = { false }
        client.clear()
        val retried = manager.sync()

        assertTrue(retried is WebhookSyncResult.Done)
        val days = client.days().mapNotNull { it.date }
        assertEquals("失敗した日から送る", twoDaysAgo.toString(), days.first())
        assertFalse("送れた日は送り直さない", threeDaysAgo.toString() in days)
    }

    @Test
    fun `中身が変わらない未確定の日は送らず、今すぐ送信なら送る`() = runBlocking {
        configure()
        manager.sync()
        client.clear()

        val unchanged = manager.sync() as WebhookSyncResult.Done

        assertEquals(0, unchanged.sentDays)
        assertTrue(unchanged.unchangedDays >= 1)
        assertTrue(client.days().isEmpty())

        client.clear()
        val forced = manager.sync(force = true) as WebhookSyncResult.Done

        assertTrue(forced.sentDays >= 1)
        assertTrue(client.days().any { it.date == today.toString() })
    }

    @Test
    fun `乗り物だけをバスに直した日も送り直し、手段の名前は一覧と同じ「バス」になる`() = runBlocking {
        val day = TimelineDay.of(threeDaysAgo, zone)
        fun trip() = runBlocking { repository.buildDay(day.date, repository.getPlaces(), zone).map { it.segment }.filterIsInstance<TripSegment>().first() }
        configure()
        manager.sync()
        repository.correctMode(trip().startTime, trip().endTime, MovementMode.VEHICLE)
        manager.sync()
        assertEquals(listOf(MovementMode.VEHICLE.label), client.labels(day.date).take(1))
        client.clear()

        val edit = repository.correctTrip(
            trip().startTime, trip().endTime, TripCorrection(MovementMode.VEHICLE, changeMode = false, ChosenVehicle.BUS, changeKind = true)
        )
        manager.sync()
        assertEquals(listOf("バス"), client.labels(day.date).take(1))

        client.clear()
        repository.undo(edit)
        manager.sync()
        assertEquals("取り消しても送り直す", listOf(MovementMode.VEHICLE.label), client.labels(day.date).take(1))
    }

    @Test
    fun `確定版を送った後に移動手段を直した日は、確定版として先に送り直す`() = runBlocking {
        configure()
        manager.sync()
        client.clear()

        val day = TimelineDay.of(threeDaysAgo, zone)
        val trip = repository.buildDay(day.date, repository.getPlaces(), zone)
            .map { it.segment }.filterIsInstance<TripSegment>().first()
        val otherMode = MovementMode.entries.first { it != trip.mode }
        repository.correctMode(trip.startTime, trip.endTime, otherMode)

        manager.sync()

        val days = client.days()
        assertEquals("送り直す日を先に送る", threeDaysAgo.toString(), days.first().date)
        assertEquals(true, days.first().isFinal)
        assertEquals("送り直しは1回だけ", 1, days.count { it.date == threeDaysAgo.toString() })

        client.clear()
        manager.sync()
        assertFalse("一度送り直したら、もう送らない", client.days().any { it.date == threeDaysAgo.toString() })
    }

    @Test
    fun `1日1回の頻度では確定した日だけを送り、statusは送らない`() = runBlocking {
        configure(WebhookFrequency.DAILY)

        manager.sync()

        val days = client.days()
        assertTrue(days.isNotEmpty())
        assertTrue(days.all { it.isFinal == true })
        assertFalse(days.any { it.date == today.toString() })
        assertFalse(client.sent.any { it.event == WebhookPayload.EVENT_STATUS })
    }

    @Test
    fun `東へ移ったあとの全履歴の送り直しも、最初に保存した日から送る`() = runBlocking {
        configure()
        assertTrue(manager.sync() is WebhookSyncResult.Done)

        // 15時間東では、最初の記録（9時台）は次の日の0時台になる
        val east = java.time.ZoneOffset.ofTotalSeconds(
            zone.rules.getOffset(threeDaysAgo.atTime(12, 0).atZone(zone).toInstant()).totalSeconds + 15 * 60 * 60
        )
        clock.zoneId = east
        client.clear()

        assertTrue(manager.resendHistory() is WebhookSyncResult.Done)
        assertEquals("最初に保存した日", threeDaysAgo.toString(), client.days().mapNotNull { it.date }.first())
    }

    /** 3日前・2日前の移動の手段を直す（確定版を送った後に中身が変わった日にする） */
    private fun reviseTrip(date: LocalDate) = runBlocking {
        val trip = repository.buildDay(date, repository.getPlaces(), zone)
            .map { it.segment }.filterIsInstance<TripSegment>().first()
        repository.correctMode(trip.startTime, trip.endTime, MovementMode.entries.first { it != trip.mode })
    }

    @Test
    fun `送っている途中で送信をオフにしたら、次の1件から送らず、進み具合も書かない`() = runBlocking {
        configure()
        // 場所の一覧を受け取った時点でオフにする
        client.afterPost = { if (it.event == WebhookPayload.EVENT_PLACES) store.setEnabled(false) }

        val result = manager.sync()

        assertEquals(WebhookSyncResult.Stopped, result)
        assertEquals(listOf(WebhookPayload.EVENT_PLACES), client.sent.map { it.event })
        assertEquals("進み具合は始めたときのまま", threeDaysAgo, store.cursor())
        assertNull("場所の一覧の送信済みも書かない", store.sentPlacesHash())
    }

    @Test
    fun `送っている途中で送信先を変えたら、前の処理は新しい送信先の進み具合を書き換えない`() = runBlocking {
        configure()
        client.afterPost = {
            if (it.event == WebhookPayload.EVENT_DAY && it.date == threeDaysAgo.toString()) store.setUrl("https://example.com/new")
        }

        assertEquals(WebhookSyncResult.Stopped, manager.sync())

        assertNull("新しい送信先はまだ何も送っていない", store.cursor())
        assertNull(store.startDate())
        assertFalse(client.days().any { it.date == twoDaysAgo.toString() })
    }

    @Test
    fun `送信先を変えたら、送り始めた日より前の日を直しても新しい送信先には送らない`() = runBlocking {
        configure()
        manager.sync()

        store.setUrl("https://example.com/new")
        // 新しい送信先は2日前から（「過去の記録を送る」で広げた場面と同じ）
        store.restartFrom(twoDaysAgo, clock.millis())
        manager.sync()
        assertEquals(twoDaysAgo, store.startDate())
        client.clear()

        reviseTrip(threeDaysAgo)
        manager.sync()
        assertFalse("送り始めた日より前は送らない", client.days().any { it.date == threeDaysAgo.toString() })

        reviseTrip(twoDaysAgo)
        client.clear()
        manager.sync()
        assertEquals("送り始めた日からは、直した確定版を1回送る", 1, client.days().count { it.date == twoDaysAgo.toString() && it.isFinal == true })
    }

    @Test
    fun `送信先を変えただけなら、昨日より前の日を直しても送らず、過去の記録を送れば送り直す`() = runBlocking {
        configure()
        manager.sync()

        store.setUrl("https://example.com/new")
        manager.sync()
        assertEquals("初めて送る日（昨日）から", today.minusDays(WebhookSchedule.INITIAL_BACKFILL_DAYS), store.startDate())
        client.clear()

        reviseTrip(threeDaysAgo)
        manager.sync()
        assertFalse(client.days().any { it.date == threeDaysAgo.toString() })

        // 過去の記録を送ると決めたら、3日前も送る
        client.clear()
        manager.resendHistory()
        assertTrue(client.days().any { it.date == threeDaysAgo.toString() })
    }

    @Test
    fun `取り込んだだけの場所は、過去の記録を送ると決めるまで場所の一覧に入れない`() = runBlocking {
        configure()
        manager.sync()
        suspend fun import(latitude: Double) = db.placeDao().insertPlace(
            com.harugon.trode.data.local.PlaceEntity(latitude = latitude, longitude = 135.0, radiusMeters = 50.0, name = "昔の家", createdAt = 0, updatedAt = 0, importedAt = clock.millis())
        )
        val old = import(34.0)
        client.clear()
        manager.sync(force = true)
        val before = client.sent.single { it.event == WebhookPayload.EVENT_PLACES }.places
        assertTrue("この端末で訪れた場所は送る", before.isNotEmpty())
        assertFalse("取り込んだ場所は送らない", old in before)

        client.clear()
        manager.resendHistory()
        assertTrue(old in client.sent.first { it.event == WebhookPayload.EVENT_PLACES }.places)

        // 送ると決めたあとに、さらに取り込んだ場所は、もう一度決めるまで送らない
        Thread.sleep(5)
        val later = import(33.0)
        client.clear()
        manager.sync(force = true)
        client.sent.single { it.event == WebhookPayload.EVENT_PLACES }.places.let { assertTrue(old in it && later !in it) }

        // 新しい送信先にも、改めて決めるまで送らない
        store.setUrl("https://example.com/new")
        client.clear()
        manager.sync(force = true)
        assertFalse(old in client.sent.single { it.event == WebhookPayload.EVENT_PLACES }.places)
    }

    @Test
    fun `「過去の記録を送る」を始めた後に送信先を変えたら、新しい送信先の進み具合を作り直さず、全履歴も送らない`() = runBlocking {
        configure()
        manager.sync()
        // 「過去の記録を送る」を押したときの設定の番号（最初の日を調べている間・前の送信を待っている間に送信先を変えた）
        val pressed = store.generation()
        store.setUrl("https://example.com/new")
        val newStart = store.startDate()
        val newCursor = store.cursor()

        assertNull("前の送信先のために作り直さない", store.restartFrom(threeDaysAgo, clock.millis(), pressed))
        assertEquals(newStart, store.startDate())
        assertEquals(newCursor, store.cursor())

        // 作り直した後に送信先を変えたときも、作り直した番号でなければ送らない
        val restarted = store.restartFrom(threeDaysAgo, clock.millis())!!
        store.setUrl("https://example.com/other")
        client.clear()
        assertEquals(WebhookSyncResult.Stopped, manager.sync(maxDays = Int.MAX_VALUE, expectedGeneration = restarted))
        assertTrue(client.sent.isEmpty())
    }

    @Test
    fun `送信先が未設定なら何も送らない`() = runBlocking {
        recordDay(threeDaysAgo)
        store.setEnabled(true) // URL がない

        assertEquals(WebhookSyncResult.NotConfigured, manager.sync())

        store.setUrl("https://example.com/webhook")
        store.setEnabled(false)
        assertEquals(WebhookSyncResult.NotConfigured, manager.sync())
        assertTrue(client.sent.isEmpty())
    }
}
