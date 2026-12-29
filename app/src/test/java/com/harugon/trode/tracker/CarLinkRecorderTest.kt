package com.harugon.trode.tracker

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.BatteryManager
import android.os.Looper
import android.os.PowerManager
import androidx.car.app.connection.CarConnection
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.data.local.CarLinkEntity
import com.harugon.trode.diagnostics.RecordingEventType
import com.harugon.trode.service.filter.StorageFilter
import com.harugon.trode.time.FakeClock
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowPowerManager
import java.time.LocalDateTime

/** Android Auto の代わりに接続の状態を答える提供元を置き、本物の CarConnection を通して確かめる */
@RunWith(RobolectricTestRunner::class)
class CarLinkRecorderTest {
    /** 状態を答える Android Auto の代わり（null なら答えない） */
    class FakeHost : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor? =
            state?.let { MatrixCursor(arrayOf(CarConnection.CAR_CONNECTION_STATE)).apply { addRow(arrayOf(it)) } }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

        companion object {
            @Volatile var state: Int? = null
        }
    }

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val clock = FakeClock.at(LocalDateTime.of(2026, 12, 14, 9, 0))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var db: AppDatabase
    private lateinit var recorder: CarLinkRecorder
    private lateinit var controller: TrackerController

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val trace = TrackerTrace(db.diagnosticsDao(), scope, clock)
        controller = TrackerController(
            StorageFilter(), PersistenceWriter(db.locationDao(), db.activityDao(), db.eventGeocodeDao()), TrackerStateStore(context),
            db.locationDao(), trace, MslAltitudeResolver(context), scope, clock
        )
        controller.onSensorEvent(SensorEvent.ServiceStart("event-1", "STILL"))
        recorder = CarLinkRecorder(context, db.vehicleKindCorrectionDao(), controller, FastFixMonitor(context, controller, trace, scope, clock), scope, clock)
        FakeHost.state = CarConnection.CONNECTION_TYPE_NOT_CONNECTED
        Robolectric.buildContentProvider(FakeHost::class.java).create("androidx.car.app.connection")
    }

    @After
    fun tearDown() {
        recorder.stop()
        scope.cancel()
        db.close()
        TrackerStateStore(context).clear()
    }

    private fun links(): List<CarLinkEntity> = runBlocking { db.vehicleKindCorrectionDao().getCarLinks(0, Long.MAX_VALUE) }

    private fun waitUntil(what: String, met: () -> Boolean) {
        val limit = System.nanoTime() + 10_000_000_000
        while (!met()) {
            assertTrue(what, System.nanoTime() < limit)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private fun settle() = repeat(30) {
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(10)
    }

    private fun change(state: Int?) {
        FakeHost.state = state
        context.sendBroadcast(Intent(CarConnection.ACTION_CAR_CONNECTION_UPDATED))
    }

    private fun triggers(): List<String> = runBlocking {
        db.diagnosticsDao().getEventsBetween(0, Long.MAX_VALUE).filter { it.type == RecordingEventType.MOTION_TRIGGER.name }.map { it.detail.orEmpty() }
    }

    private fun rows(): Int = db.query("SELECT COUNT(*) FROM car_links", null).use { it.moveToFirst(); it.getInt(0) }

    @Test
    fun `つながってから切れるまでを残し、乗り降りを動き出しとして知らせる`() {
        recorder.start()
        settle()
        assertEquals("つながっていない間は残さない", 0, rows())

        val from = clock.millis()
        change(CarConnection.CONNECTION_TYPE_PROJECTION)
        waitUntil("つながった記録") { rows() == 1 }
        clock.advance(25 * 60_000L)
        // 同じ状態の知らせが重なっても増やさない
        change(CarConnection.CONNECTION_TYPE_PROJECTION)
        settle()
        change(CarConnection.CONNECTION_TYPE_NOT_CONNECTED)
        waitUntil("切れた記録") { links().singleOrNull()?.endTime == clock.millis() }
        assertEquals(from, links().single().startTime)
        waitUntil("動き出しの知らせ") { triggers().size == 2 }
        assertTrue(triggers().any { it.startsWith("Android Auto の接続") })
        assertTrue(triggers().any { it.startsWith("Android Auto の切断") })
    }

    @Test
    fun `記録をやめたら終わりを残し、そのあとの接続は見ない`() {
        recorder.start()
        change(CarConnection.CONNECTION_TYPE_PROJECTION)
        waitUntil("つながった記録") { rows() == 1 }
        clock.advance(10 * 60_000L)
        recorder.stop()
        waitUntil("やめた時刻") { links().singleOrNull()?.endTime == clock.millis() }
        change(CarConnection.CONNECTION_TYPE_NOT_CONNECTED)
        change(CarConnection.CONNECTION_TYPE_PROJECTION)
        settle()
        assertEquals(1, rows())
        // つながったまま記録を始め直した
        recorder.start()
        waitUntil("始め直した記録") { rows() == 2 }
    }

    @Test
    fun `つながっている間に記録を消したら、消した時間は戻さない`() {
        recorder.start()
        change(CarConnection.CONNECTION_TYPE_PROJECTION)
        waitUntil("つながった記録") { rows() == 1 }
        clock.advance(10 * 60_000L)
        runBlocking { db.vehicleKindCorrectionDao().deleteAllCarLinks() }
        change(CarConnection.CONNECTION_TYPE_NOT_CONNECTED)
        waitUntil("切れた記録") { rows() == 1 }
        assertTrue(links().all { it.startTime == clock.millis() })
    }

    @Test
    fun `つながっている間に途中だけを消しても、まだ延ばしていない時間を戻さない`() {
        val dao = db.vehicleKindCorrectionDao()
        val from = clock.millis()
        // 前の日の接続（一部を消すと、残りの行の ID は今の接続より新しくなる）
        val before = from - 24 * 60 * 60_000L
        runBlocking { dao.insertCarLink(CarLinkEntity(startTime = before, endTime = before + 30 * 60_000L)) }
        recorder.start()
        change(CarConnection.CONNECTION_TYPE_PROJECTION)
        waitUntil("つながった記録") { rows() == 2 }
        runBlocking { dao.deleteCarLinksBetween(before + 10 * 60_000L, before + 20 * 60_000L) }
        assertEquals(3, rows())

        clock.advance(30_000L)
        // 保存した終わり（つながった時刻）は、消す範囲の前にある
        runBlocking { dao.deleteCarLinksBetween(from + 10_000L, from + 30_000L) }
        clock.advance(30_000L)
        change(CarConnection.CONNECTION_TYPE_NOT_CONNECTED)
        waitUntil("切れた記録") { rows() == 4 }
        assertEquals(listOf(from to from, from + 60_000L to from + 60_000L), links().filter { it.startTime >= from }.map { it.startTime to it.endTime })
        assertEquals("前の日の残り", listOf(10L, 10L), links().filter { it.startTime < from }.map { (it.endTime - it.startTime) / 60_000L })
    }

    @Test
    fun `状態を答えない端末では何も残さない`() {
        FakeHost.state = null
        recorder.start()
        settle()
        assertEquals(0, rows())
    }

    private fun battery(plugged: Int) = context.sendStickyBroadcast(
        Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_PLUGGED, plugged).putExtra(BatteryManager.EXTRA_TEMPERATURE, 315)
    )

    private fun fastFixLogs(): List<String> = runBlocking {
        db.diagnosticsDao().getEventsBetween(0, Long.MAX_VALUE).filter { it.type == RecordingEventType.FAST_FIXES.name }.map { it.detail.orEmpty() }
    }

    @Test
    fun `つないで有線で給電していれば1秒ごとの測位を始め、ケーブルを抜く・記録をやめるとすぐやめる`() {
        battery(BatteryManager.BATTERY_PLUGGED_USB)
        recorder.start()
        change(CarConnection.CONNECTION_TYPE_PROJECTION)
        waitUntil("つながった記録") { rows() == 1 }
        settle()
        assertFalse("つないですぐには始めない", controller.state.value.fastFixes)
        clock.advance(TrackingConfig.FAST_FIX_HOLD_MS)
        battery(BatteryManager.BATTERY_PLUGGED_USB)
        waitUntil("始めた") { controller.state.value.fastFixes }
        waitUntil("始めたログ") { fastFixLogs() == listOf("1秒ごとにする（給電 USB・熱の段階 0・電池 31.5℃）") }

        battery(0)
        waitUntil("抜いてやめた") { !controller.state.value.fastFixes }
        waitUntil("やめたログ") { fastFixLogs().last() == "1秒ごとにしない: 給電なし（給電 なし・熱の段階 0・電池 31.5℃）" }

        battery(BatteryManager.BATTERY_PLUGGED_AC)
        settle()
        clock.advance(TrackingConfig.FAST_FIX_HOLD_MS)
        battery(BatteryManager.BATTERY_PLUGGED_AC)
        waitUntil("また始めた") { controller.state.value.fastFixes }
        recorder.stop()
        waitUntil("記録をやめた") { !controller.state.value.fastFixes }
    }

    @Test
    fun `端末が熱くなったら、1秒ごとの測位をやめる`() {
        battery(BatteryManager.BATTERY_PLUGGED_USB)
        recorder.start()
        change(CarConnection.CONNECTION_TYPE_PROJECTION)
        waitUntil("つながった記録") { rows() == 1 }
        settle()
        clock.advance(TrackingConfig.FAST_FIX_HOLD_MS)
        battery(BatteryManager.BATTERY_PLUGGED_USB)
        waitUntil("始めた") { controller.state.value.fastFixes }
        shadowOf(context.getSystemService(PowerManager::class.java)).setCurrentThermalStatus(PowerManager.THERMAL_STATUS_MODERATE)
        waitUntil("熱くてやめた") { !controller.state.value.fastFixes }
        waitUntil("ログ") { fastFixLogs().last().startsWith("1秒ごとにしない: 端末が熱い") }
    }

    /** 熱の段階は読めるが、変わったときの知らせを登録できない端末 */
    @Implements(PowerManager::class)
    class NoThermalListener : ShadowPowerManager() {
        @Implementation
        protected fun addThermalStatusListener(listener: PowerManager.OnThermalStatusChangedListener) {
            throw RuntimeException("Listener failed to set: $listener")
        }
    }

    @Test
    @Config(shadows = [NoThermalListener::class])
    fun `端末の熱を見張れなければ、有線で給電していても3秒のままにする`() {
        battery(BatteryManager.BATTERY_PLUGGED_USB)
        recorder.start()
        change(CarConnection.CONNECTION_TYPE_PROJECTION)
        waitUntil("つながった記録") { rows() == 1 }
        settle()
        clock.advance(TrackingConfig.FAST_FIX_HOLD_MS * 100)
        battery(BatteryManager.BATTERY_PLUGGED_USB)
        settle()
        assertFalse(controller.state.value.fastFixes)
        waitUntil("ログ") { fastFixLogs() == listOf("1秒ごとにしない: 端末の熱を見られない（給電 USB・熱の段階 不明・電池 31.5℃）") }
    }
}
