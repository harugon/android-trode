package com.harugon.trode.timeline

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.TripRouteEntity
import com.harugon.trode.diagnostics.PressureSampleStore
import com.harugon.trode.time.FakeClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.asCoroutineDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

/**
 * 調べ直し: 調べ直せたときだけ前の結果と入れ替え、同じ移動を重ねて頼んでも1回だけ調べる
 */
@RunWith(RobolectricTestRunner::class)
class TripRouteNamerTest {

    private lateinit var db: AppDatabase
    private lateinit var context: Context
    private val clock = FakeClock(1_000_000L, ZoneId.of("Asia/Tokyo"))

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    private fun namer(scope: CoroutineScope): TripRouteNamer {
        val settings = TimelineSettingsStore(context, clock).apply { setRouteLookupEnabled(true) }
        return TripRouteNamer(context, db.tripRouteDao(), settings, scope, clock, OverpassClient(clock), db.vehicleKindCorrectionDao(),
            PressureSampleStore(db.pressureSampleDao(), clock))
    }

    private fun location(time: Long, lon: Double) = LocationEntity(
        fixTime = time, receivedAt = time, savedAt = time, latitude = 35.0, longitude = lon,
        accuracy = 10f, provider = "fused", isAdopted = true
    )

    /** 3km の「車/電車」の移動。点は両端の2つだけなので、送れる点が足りない（問い合わせない） */
    private suspend fun shortOfSamples(): TripSegment {
        val points = listOf(location(10_000, 139.0), location(20_000, 139.033))
        points.forEach { db.locationDao().insert(it) }
        return TripSegment(
            startTime = 10_000, endTime = 20_000, mode = MovementMode.VEHICLE, points = points,
            distanceMeters = 3_000.0, medianSpeedMps = 10.0, maxSpeedMps = 15.0
        )
    }

    @Test
    fun `送れる点が足りなくて調べ直せなかったときは、前の結果を残す`() = runBlocking {
        val trip = shortOfSamples()
        db.tripRouteDao().insert(TripRouteEntity(startTime = 10_000, endTime = 20_000, kind = "TRAIN", names = "山手線", checkedAt = 1))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        assertEquals(TripRouteNamer.RelookupResult.STARTED, namer(scope).relookup(trip))
        scope.coroutineContext.job.children.toList().joinAll()

        val saved = db.tripRouteDao().getOverlapping(0, Long.MAX_VALUE).single()
        assertEquals("TRAIN", saved.kind)
        assertEquals(listOf("山手線"), saved.nameList)
        scope.cancel()
    }

    @Test
    fun `まだ調べていない移動は、送れる点が足りなければ決めきれないとして残す`() = runBlocking {
        val trip = shortOfSamples()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        namer(scope).ensureRoutes(listOf(trip))
        scope.coroutineContext.job.children.toList().joinAll()

        assertEquals(listOf<String?>(null), db.tripRouteDao().getOverlapping(0, Long.MAX_VALUE).map { it.kind })
        scope.cancel()
    }

    @Test
    fun `同じ移動の調べ直しを続けて頼んでも、2回目は始めず、いま調べていると返す`() = runBlocking {
        val trip = shortOfSamples()
        // 頼んだ調べ直しがまだ動き出していない（裏の処理を止めておく）
        val gate = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor().apply { submit { gate.await() } }
        val scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
        val namer = namer(scope)

        assertEquals(TripRouteNamer.RelookupResult.STARTED, namer.relookup(trip))
        assertEquals(TripRouteNamer.RelookupResult.ALREADY_RUNNING, namer.relookup(trip))
        gate.countDown()
        scope.coroutineContext.job.children.toList().joinAll()
        // 終われば、また頼める
        assertEquals(TripRouteNamer.RelookupResult.STARTED, namer.relookup(trip))
        scope.cancel()
        executor.shutdown()
    }
}
