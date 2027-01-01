package com.harugon.trode.diagnostics

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.data.local.WifiScanEntity
import com.harugon.trode.export.TimelineExportManager
import com.harugon.trode.photos.CityImageFetcher
import com.harugon.trode.service.ServiceStateManager
import com.harugon.trode.tracker.TrackerStateStore
import com.harugon.trode.service.health.RecordingHealthMonitor
import com.harugon.trode.time.TravelClock
import com.harugon.trode.timeline.FsqPlacesStore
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipFile

/**
 * 不具合の報告の zip: 期間の DB と JSON・説明・設定が入り、秘密を含む設定は入らず、メールに添付できる
 */
@RunWith(RobolectricTestRunner::class)
class DebugReportBuilderTest {

    private val clock = TravelClock(ZoneId.systemDefault())
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var builder: DebugReportBuilder
    private lateinit var wifi: WifiTrialStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val settings = TimelineSettingsStore(context, clock).apply { setPoiLookupEnabled(false) } // 通信しない
        val poiNamer = PlacePoiNamer(context, db.placeDao(), settings, scope, clock, OverpassClient(clock), FsqPlacesStore(context), facilityChooser())
        wifi = wifiTrial(clock)
        val materializer = TimelineMaterializer(
            context, db, db.locationDao(), db.activityDao(), db.placeDao(), db.timelineSnapshotDao(), db.eventGeocodeDao(),
            db.editHistoryDao(), db.photoOverrideDao(), db.diagnosticsDao(), StepSampleStore(db.diagnosticsDao(), clock),
            PressureSampleStore(db.pressureSampleDao(), clock),
            PlaceGeocoder(context, db.placeDao(), db.eventGeocodeDao(), scope, clock),
            poiNamer, settings, scope, clock, CityImageFetcher(context, clock), placeMatching(db, clock), wifi
        )
        val repository = TimelineRepository(
            db.locationDao(), db.activityDao(), db.placeDao(), db.timelineSnapshotDao(), db.importedSegmentDao(), db.editHistoryDao(), db.diagnosticsDao(),
            PressureSampleStore(db.pressureSampleDao(), clock), poiNamer, settings, materializer, clock, placeMatching(db, clock)
        )
        val health = RecordingHealthMonitor(context, ServiceStateManager(context, TrackerStateStore(context), clock), clock)
        val titler = com.harugon.trode.timeline.TripTitler(
            com.harugon.trode.timeline.SectionKindRepository(repository, db.tripRouteDao(), db.vehicleKindCorrectionDao(), settings, clock),
            db.vehicleKindCorrectionDao(), db.importedSegmentDao()
        )
        builder = DebugReportBuilder(
            context, db, TimelineExportManager(context, repository, materializer, titler, clock), repository, CrashStore(context, clock), health,
            WifiTrialReader(wifi, db.placeDao(), clock), clock
        )
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    private fun at(date: LocalDate, hour: Int) = date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun location(t: Long) = LocationEntity(fixTime = t, receivedAt = t, savedAt = t, latitude = 35.68, longitude = 139.76, provider = "GPS")

    @Test
    fun `期間の記録だけの DB と、JSON・説明・設定をまとめ、秘密を含む設定は入れない`() = runBlocking {
        val day = today.minusDays(3)
        listOf(at(day, 10), at(day, 15), at(day.minusDays(2), 12), at(today, 9)).forEach { db.locationDao().insert(location(it)) }
        context.getSharedPreferences("timeline_settings", Context.MODE_PRIVATE).edit().putInt("stay_min", 7).commit()
        context.getSharedPreferences("webhook", Context.MODE_PRIVATE).edit().putString("secret", "s3cret").commit()

        val report = builder.build(DebugReportRequest(day, day, note = "電車が徒歩になった"))

        ZipFile(report.file).use { zip ->
            val names = zip.entries().toList().map { it.name }
            assertTrue(names.containsAll(listOf("report.txt", "timeline.json", "decisions.txt", "database/trode.db", "prefs/timeline_settings.xml")))
            assertFalse("Webhook の設定は入れない", names.any { it.contains("webhook") })
            val text = zip.getInputStream(zip.getEntry("report.txt")).use { it.readBytes().decodeToString() }
            assertTrue(text.contains("電車が徒歩になった"))
            assertTrue(text.contains("raw_locations: 2"))
            val decisions = zip.getInputStream(zip.getEntry("decisions.txt")).use { it.readBytes().decodeToString() }
            assertTrue(decisions, decisions.contains("## $day"))

            val extracted = File(context.cacheDir, "check.db")
            zip.getInputStream(zip.getEntry("database/trode.db")).use { input -> extracted.outputStream().use { input.copyTo(it) } }
            android.database.sqlite.SQLiteDatabase.openDatabase(extracted.absolutePath, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { d ->
                d.rawQuery("SELECT COUNT(*) FROM raw_locations", null).use { c -> c.moveToFirst(); assertEquals(2, c.getInt(0)) }
            }
            extracted.delete()
        }
        assertTrue(report.subject.contains("$day〜$day"))
        assertTrue(report.body.contains("電車が徒歩になった"))
        assertFalse(report.tooLargeForMail)
    }

    @Test
    fun `別のタイムゾーンで保存した日は、保存した日の区切りで DB に入れる`() = runBlocking {
        val day = today.minusDays(3)
        // 今のタイムゾーンから大きくずれたタイムゾーンで記録した日
        val savedZone = ZoneId.of(if (zone.rules.getOffset(java.time.Instant.now()).totalSeconds <= 0) "Pacific/Kiritimati" else "Pacific/Pago_Pago")
        val start = day.atStartOfDay(savedZone).toInstant().toEpochMilli()
        val next = day.plusDays(1).atStartOfDay(savedZone).toInstant().toEpochMilli()
        db.timelineSnapshotDao().replaceDay(
            com.harugon.trode.data.local.TimelineDayEntity(
                dayStart = start, dayEnd = next - 1, localDate = day.toEpochDay(), zoneId = savedZone.id, builtAt = 0,
                stayMinDurationMs = 0, maxAccuracyM = 0f, smoothing = false
            ),
            emptyList()
        )
        val hour = 60 * 60 * 1000L
        // 保存した日の中（今のタイムゾーンでは前の日）と、保存した日から十分に離れた時刻（今のタイムゾーンでは同じ日）
        val inside = start + hour
        val outside = if (start < at(day, 0)) next + 7 * hour else start - 7 * hour
        listOf(inside, outside).forEach { db.locationDao().insert(location(it)) }

        val report = builder.build(DebugReportRequest(day, day, timelineJson = false, crashLogs = false, appLog = false))
        ZipFile(report.file).use { zip ->
            val extracted = File(context.cacheDir, "check-zone.db")
            zip.getInputStream(zip.getEntry("database/trode.db")).use { input -> extracted.outputStream().use { input.copyTo(it) } }
            android.database.sqlite.SQLiteDatabase.openDatabase(extracted.absolutePath, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { d ->
                d.rawQuery("SELECT fixTime FROM raw_locations", null).use { c ->
                    val times = buildList { while (c.moveToNext()) add(c.getLong(0)) }
                    assertEquals(listOf(inside), times)
                }
            }
            extracted.delete()
        }
        Unit
    }

    @Test
    fun `選ばなかったものは入れない`() = runBlocking {
        val report = builder.build(DebugReportRequest(today, today, database = false, timelineJson = false, crashLogs = false, appLog = false))
        ZipFile(report.file).use { zip ->
            val names = zip.entries().toList().map { it.name }
            assertTrue("report.txt" in names)
            assertFalse(names.any { it == "timeline.json" || it == "decisions.txt" || it.startsWith("database/") || it.startsWith("crashes/") || it == "logcat.txt" })
        }
        Unit
    }

    @Test
    fun `期間が長すぎるときは作らない`() = runBlocking {
        val failure = runCatching { builder.build(DebugReportRequest(today.minusDays(DebugReportBuilder.MAX_DAYS), today)) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }

    @Test
    fun `メールには zip を添付し、読む許可を渡す`() = runBlocking {
        val report = builder.build(DebugReportRequest(today, today, appLog = false))
        val chooser = report.shareIntent(context, to = "support@example.com")
        val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("application/zip", send.type)
        assertEquals(listOf("support@example.com"), send.getStringArrayExtra(Intent.EXTRA_EMAIL)!!.toList())
        val uri = send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)!!
        assertEquals("content", uri.scheme)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        // 送り先を決めていなければ、送り先は入れない
        val open = report.shareIntent(context, to = "").getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(null, open.getStringArrayExtra(Intent.EXTRA_EMAIL))
    }

    @Test
    fun `Wi-Fi は似かたの数値だけを入れ、アクセスポイントの番号は DB にも入れない`() = runBlocking {
        val day = today.minusDays(3)
        db.placeDao().insertVisits(listOf(10, 14).map { VisitEntity(placeId = 7, startTime = at(day, it), endTime = at(day, it + 1), latitude = 35.0, longitude = 139.0) })
        listOf(10, 14).forEach { wifi.insert(WifiScanEntity(time = at(day, it) + 1, accessPoints = "00:11:22:33:44:55/-50")) }

        ZipFile(builder.build(DebugReportRequest(day, day, timelineJson = false, crashLogs = false, appLog = false)).file).use { zip ->
            val text = zip.getInputStream(zip.getEntry("wifi.txt")).use { it.readBytes().decodeToString() }
            assertTrue(text, text.contains("1.00 同じ"))
            zip.entries().toList().forEach { entry ->
                assertFalse(entry.name, zip.getInputStream(entry).use { it.readBytes().decodeToString() }.contains("44:55"))
            }
        }
        // 端末から消すと、報告にも入らない
        wifi.deleteAll()
        ZipFile(builder.build(DebugReportRequest(day, day, timelineJson = false, crashLogs = false, appLog = false)).file).use { assertEquals(null, it.getEntry("wifi.txt")) }
    }
}
