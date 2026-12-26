package com.harugon.trode.tracker

import android.content.Context
import android.location.Location
import android.os.SystemClock
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.service.filter.RejectReason
import com.harugon.trode.service.filter.StorageFilter
import com.harugon.trode.time.SystemAppClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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

/**
 * 記録の状態機械（TrackerController）を実際の DB（Room / Robolectric）で確かめる
 *
 * 位置は受信順に1件ずつ処理され、保存時の判定（StorageFilter）の結果とともに raw_locations に残る。
 */
@RunWith(RobolectricTestRunner::class)
class TrackerControllerTest {

    private val clock = SystemAppClock

    private lateinit var db: AppDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var controller: TrackerController

    /** 送ったイベントの数（処理が追いつくのを待つのに使う） */
    private var sent = 0L

    /** 保存された位置の行（時刻順） */
    private data class Row(val fixTime: Long, val isAdopted: Boolean, val rejectReason: String?)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        controller = TrackerController(
            StorageFilter(),
            PersistenceWriter(db.locationDao(), db.activityDao(), db.eventGeocodeDao()),
            TrackerStateStore(context),
            db.locationDao(),
            TrackerTrace(db.diagnosticsDao(), scope, clock),
            MslAltitudeResolver(context),
            scope,
            clock
        )
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    private fun send(event: SensorEvent) {
        controller.onSensorEvent(event)
        sent++
    }

    /** 送ったイベントをすべて処理し終えるまで待つ */
    private fun awaitProcessed() = runBlocking {
        withTimeout(10_000) { controller.processedEventCount.first { it >= sent } }
    }

    private fun location(time: Long, lat: Double, lon: Double, accuracy: Float = 10f) =
        SensorEvent.LocationSample(
            location = Location("gps").apply {
                latitude = lat
                longitude = lon
                this.accuracy = accuracy
                this.time = time
            },
            receivedAt = time,
            receivedElapsedMs = SystemClock.elapsedRealtime(),
            eventIdSnapshot = null
        )

    private fun rows(): List<Row> {
        val result = mutableListOf<Row>()
        db.openHelper.readableDatabase
            .query("SELECT fixTime, shouldSave, rejectReason FROM raw_locations ORDER BY fixTime ASC")
            .use { c ->
                while (c.moveToNext()) {
                    result += Row(c.getLong(0), c.getInt(1) == 1, if (c.isNull(2)) null else c.getString(2))
                }
            }
        return result
    }

    private val start = SensorEvent.ServiceStart(initialEventId = "event-1")

    @Test
    fun `記録を止めた後に届いた位置は保存しない`() {
        val t0 = System.currentTimeMillis() - 60_000
        send(start)
        send(location(t0, 35.0, 139.0))
        send(SensorEvent.ServiceStop)
        send(location(t0 + 10_000, 35.0001, 139.0))
        awaitProcessed()

        assertEquals(listOf(t0), rows().map { it.fixTime })
    }

    @Test
    fun `位置に添えた衛星の受信の状態を一緒に保存する`() {
        val t0 = System.currentTimeMillis() - 60_000
        send(start)
        send(location(t0, 35.0, 139.0).copy(gnss = GnssSnapshot(used = 9, visible = 21, cn0Top4 = 38.5f, l5Used = 3, elapsedMs = 0)))
        send(location(t0 + 10_000, 35.0001, 139.0))
        awaitProcessed()

        val saved = runBlocking { db.locationDao().getAllLocationsBetween(0, Long.MAX_VALUE) }
        assertEquals(9, saved[0].gnssUsed)
        assertEquals(21, saved[0].gnssVisible)
        assertEquals(38.5f, saved[0].gnssCn0!!, 1e-6f)
        assertEquals(3, saved[0].gnssL5Used)
        // GNSS が動いていなかった測位には付けない
        assertEquals(null, saved[1].gnssUsed)
        assertEquals(null, saved[1].gnssCn0)
    }

    @Test
    fun `測位に付いた海面からの高さを、楕円体からの高さと別に保存する`() {
        val t0 = System.currentTimeMillis() - 60_000
        send(start)
        val withMsl = location(t0, 35.0, 139.0)
        withMsl.location.apply {
            altitude = 75.0
            verticalAccuracyMeters = 4f
            mslAltitudeMeters = 38.5
            mslAltitudeAccuracyMeters = 5f
        }
        send(withMsl)
        send(location(t0 + 10_000, 35.0001, 139.0))
        awaitProcessed()

        val saved = runBlocking { db.locationDao().getAllLocationsBetween(0, Long.MAX_VALUE) }
        // 楕円体からの高さは書き換えない
        assertEquals(75.0, saved[0].altitude!!, 1e-9)
        assertEquals(38.5, saved[0].mslAltitude!!, 1e-9)
        assertEquals(5f, saved[0].mslAltitudeAccuracy!!, 1e-6f)
        // 高度のない測位には付けない
        assertEquals(null, saved[1].altitude)
        assertEquals(null, saved[1].mslAltitude)
    }

    @Test
    fun `参照点が誤っていてワープ却下が続いたら、直前の却下点を採用に戻す`() {
        val t0 = System.currentTimeMillis() - 60_000
        send(start)
        // 参照点（誤った位置だったとする）
        send(location(t0, 35.0, 139.0))
        // 5km 先へ10秒で跳んだように見える → ワープとして却下
        send(location(t0 + 10_000, 35.045, 139.0))
        // 却下点から50m・10秒の位置 → 却下点と整合するので、却下点を基準に採用し直す
        send(location(t0 + 20_000, 35.04545, 139.0))
        awaitProcessed()

        val rows = rows()
        assertEquals(3, rows.size)
        assertTrue("却下点は採用に戻る", rows[1].isAdopted)
        assertNull(rows[1].rejectReason)
        assertTrue("今回の点も採用される", rows[2].isAdopted)
    }

    @Test
    fun `単発のワープは却下したまま残す`() {
        val t0 = System.currentTimeMillis() - 60_000
        send(start)
        send(location(t0, 35.0, 139.0))
        send(location(t0 + 10_000, 35.045, 139.0))
        // 元の場所に戻った点は参照点と整合するので、跳んだ点は却下のまま
        send(location(t0 + 20_000, 35.0001, 139.0))
        awaitProcessed()

        val rows = rows()
        assertEquals(RejectReason.WARP.name, rows[1].rejectReason)
        assertTrue(rows[2].isAdopted)
    }

    @Test
    fun `直前の採用点より古い時刻の点は時刻の逆転として却下する`() {
        val t0 = System.currentTimeMillis() - 60_000
        send(start)
        send(location(t0, 35.0, 139.0))
        send(location(t0 - 5_000, 35.0001, 139.0))
        awaitProcessed()

        val reversed = rows().single { it.fixTime == t0 - 5_000 }
        assertEquals(false, reversed.isAdopted)
        assertEquals(RejectReason.OUT_OF_ORDER.name, reversed.rejectReason)
    }

    @Test
    fun staleLocationReRegistersOnceAndBacksOff() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val type = com.google.android.gms.location.FusedLocationProviderClient::class.java
        var requests = 0
        val client = java.lang.reflect.Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
            if (method.name == "requestLocationUpdates") requests++
            com.google.android.gms.tasks.Tasks.forResult<Void>(null)
        } as com.google.android.gms.location.FusedLocationProviderClient
        val trace = TrackerTrace(db.diagnosticsDao(), scope, clock)
        val steps = StepCounterRecorder(
            context, StepSensorSettings(context), com.harugon.trode.diagnostics.StepSampleStore(db.diagnosticsDao(), clock),
            trace, scope, clock
        )
        val collector = SensorCollector(
            context, client, controller, trace, steps, GnssStatusMonitor(context, clock),
            PressureRecorder(context, com.harugon.trode.diagnostics.PressureSampleStore(db.pressureSampleDao(), clock), scope, clock), scope, clock
        )
        fun process(event: SensorEvent) {
            send(event)
            awaitProcessed()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        collector.startListening()
        try {
            process(start)
            assertEquals(1, requests)
            val now = clock.elapsedRealtime()
            process(location(clock.millis(), 35.0, 139.0).copy(receivedElapsedMs = now))
            process(SensorEvent.HealthTick(now + 240_000))
            assertEquals(2, requests)
            process(SensorEvent.HealthTick(now + 300_000))
            assertEquals(2, requests)
            process(location(clock.millis(), 35.0, 139.0).copy(receivedElapsedMs = now + 410_000))
            process(SensorEvent.HealthTick(now + 430_000))
            assertEquals(2, requests)
        } finally {
            collector.stopListening()
        }
    }
}
