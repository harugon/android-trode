package com.harugon.trode.tracker

import android.content.Context
import android.location.Location
import android.os.SystemClock
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.diagnostics.RecordingEventType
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/**
 * 出発直後の取りこぼし対策（行動認識が届かないときの位置からの昇格・プローブの終え方）を、
 * 実際の DB（Room / Robolectric）と状態機械で確かめる
 *
 * 時計（elapsedRealtime）は Robolectric のものを進める。1件ずつ処理を待ってから次を送る。
 */
@RunWith(RobolectricTestRunner::class)
class TrackerMotionTest {

    private val clock = SystemAppClock

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var controller: TrackerController

    private var sent = 0L

    /** 測位時刻の起点（壁時計。未来の時刻にならないよう過去から始める） */
    private val t0 = System.currentTimeMillis() - 30 * 60_000L

    /** 起点からの経過（ミリ秒） */
    private var offset = 0L

    private val lat = 35.681236
    private val lon = 139.767125
    private fun north(m: Double) = lat + m / 111_320.0

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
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
        TrackerStateStore(context).clear()
    }

    private fun send(event: SensorEvent) {
        controller.onSensorEvent(event)
        sent++
        runBlocking { withTimeout(10_000) { controller.processedEventCount.first { it >= sent } } }
    }

    /** 時計を進める */
    private fun advance(ms: Long) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(ms))
        offset += ms
    }

    private fun location(latitude: Double, longitude: Double = lon, accuracy: Float = 10f) {
        val now = SystemClock.elapsedRealtime()
        send(
            SensorEvent.LocationSample(
                location = Location("fused").apply {
                    this.latitude = latitude
                    this.longitude = longitude
                    this.accuracy = accuracy
                    time = t0 + offset
                    elapsedRealtimeNanos = now * 1_000_000
                },
                receivedAt = t0 + offset,
                receivedElapsedMs = now,
                eventIdSnapshot = "event-1"
            )
        )
    }

    private fun startService() = send(SensorEvent.ServiceStart(initialEventId = "event-1"))

    /** 静止中として記録を始める（前回の行動認識が静止で、空白が短い） */
    private fun startServiceInStill() {
        val store = TrackerStateStore(context)
        store.saveArState(eventId = "event-1", activityType = ActivityEntity.TYPE_STILL)
        store.saveLastLocation(
            fixTime = System.currentTimeMillis() - 60_000L,
            latitude = lat,
            longitude = lon,
            accuracy = 10f,
            provider = "fused",
            receivedAt = System.currentTimeMillis() - 60_000L,
            eventId = "event-1"
        )
        startService()
        assertEquals(ActivityEntity.TYPE_STILL, controller.state.value.activityType)
    }

    private fun traces(type: RecordingEventType): List<String> {
        val result = mutableListOf<String>()
        db.openHelper.readableDatabase
            .query("SELECT detail FROM recording_events WHERE type = ? ORDER BY eventId ASC", arrayOf(type.name))
            .use { c -> while (c.moveToNext()) result += c.getString(0) }
        return result
    }

    // ============================================================
    // 行動認識が届かないとき（UNKNOWN）の位置からの昇格
    // ============================================================

    @Test
    fun 行動認識が届かなくても連続した良い位置で歩きに切り替わる() {
        startService()
        assertEquals(ActivityEntity.TYPE_UNKNOWN, controller.state.value.activityType)

        // 45秒ごとに約1.3m/sで北へ歩く
        for (i in 0..3) {
            location(north(58.0 * i))
            advance(45_000)
        }

        assertEquals(ActivityEntity.TYPE_WALKING, controller.state.value.activityType)
        assertEquals(TrackingConfig.INTERVAL_WALKING, controller.state.value.intervalMs)
        assertEquals(1, traces(RecordingEventType.GPS_PROMOTION).size)
    }

    @Test
    fun 単発の位置の跳びでは移動に切り替えない() {
        startService()
        location(lat)
        advance(45_000)
        location(lat)
        advance(45_000)
        // 150m 先へ跳んで、次で元の場所に戻る（行って戻る）
        location(north(150.0))
        advance(45_000)
        location(lat)
        advance(45_000)
        location(lat)

        assertEquals(ActivityEntity.TYPE_UNKNOWN, controller.state.value.activityType)
        assertTrue(traces(RecordingEventType.GPS_PROMOTION).isEmpty())
    }

    @Test
    fun 精度の悪い点だけでは移動に切り替えない() {
        startService()
        for (i in 0..4) {
            location(north(80.0 * i), accuracy = 150f)
            advance(45_000)
        }
        assertEquals(ActivityEntity.TYPE_UNKNOWN, controller.state.value.activityType)
    }

    // ============================================================
    // プローブの終え方（静止を確認できた空振り / 測位不足で判断不能）
    // ============================================================

    @Test
    fun 精度の良い位置で静止を確認できたら一分で終えて三分抑制する() {
        startServiceInStill()
        location(lat)
        send(SensorEvent.MotionTrigger("モーションセンサー", SystemClock.elapsedRealtime()))
        assertTrue(controller.state.value.isProbing(SystemClock.elapsedRealtime()))

        repeat(12) {
            advance(5_000)
            location(lat)
        }

        val now = SystemClock.elapsedRealtime()
        assertFalse("1分で空振りとして終える", controller.state.value.isProbing(now))
        assertEquals(TrackingConfig.PROBE_FALSE_ALARM_COOLDOWN_MS, controller.state.value.probeCooldownRemainingMs(now))
        assertTrue(traces(RecordingEventType.PROBE_ENDED).single().startsWith("静止を確認"))
    }

    @Test
    fun `測位できないときは一分で終えず、二分で判断不能として終えて短い待ちで再試行できる`() {
        startServiceInStill()
        location(lat)
        send(SensorEvent.MotionTrigger("モーションセンサー", SystemClock.elapsedRealtime()))

        // 精度の悪い点しか届かない（屋根の下など）
        repeat(13) {
            advance(5_000)
            location(lat, accuracy = 200f)
        }
        assertTrue("1分では終えない", controller.state.value.isProbing(SystemClock.elapsedRealtime()))

        advance(55_000)
        send(SensorEvent.HealthTick(SystemClock.elapsedRealtime()))
        val endedAt = SystemClock.elapsedRealtime()
        assertFalse("開始から2分で必ず終える", controller.state.value.isProbing(endedAt))
        assertEquals(TrackingConfig.PROBE_INCONCLUSIVE_COOLDOWN_MS, controller.state.value.probeCooldownRemainingMs(endedAt))
        assertTrue(traces(RecordingEventType.PROBE_ENDED).single().startsWith("測位不足"))

        // 抑制中の反応は理由と残り時間を残して無視する
        advance(30_000)
        send(SensorEvent.MotionTrigger("モーションセンサー", SystemClock.elapsedRealtime()))
        assertFalse(controller.state.value.isProbing(SystemClock.elapsedRealtime()))
        assertTrue(traces(RecordingEventType.MOTION_TRIGGER).last().contains("残り30秒"))

        // 短い待ちの後は再試行できる
        advance(30_000)
        send(SensorEvent.MotionTrigger("モーションセンサー", SystemClock.elapsedRealtime()))
        assertTrue(controller.state.value.isProbing(SystemClock.elapsedRealtime()))

        // 続けて判断不能なら、空振りと同じだけ待つ（屋内で高精度の測位を繰り返さない）
        advance(TrackingConfig.PROBE_DURATION_MS)
        send(SensorEvent.HealthTick(SystemClock.elapsedRealtime()))
        val now = SystemClock.elapsedRealtime()
        assertFalse(controller.state.value.isProbing(now))
        assertEquals(TrackingConfig.PROBE_FALSE_ALARM_COOLDOWN_MS, controller.state.value.probeCooldownRemainingMs(now))
    }

    @Test
    fun モーションセンサーが反応し続けても動きがなければプローブを延々と続けない() {
        startServiceInStill()
        location(lat)
        // 屋内で持ち歩き、30秒ごとに反応する。測位はできない
        repeat(8) {
            send(SensorEvent.MotionTrigger("モーションセンサー", SystemClock.elapsedRealtime()))
            advance(30_000)
            location(lat, accuracy = 200f)
        }
        // 開始から4分。プローブは2分で終わっているはず
        val probe = traces(RecordingEventType.PROBE_STARTED).size
        assertTrue("プローブは何度も始まらない: $probe", probe <= 2)
        assertTrue(traces(RecordingEventType.PROBE_ENDED).isNotEmpty())
    }

    // ============================================================
    // 行動認識の受信の確認
    // ============================================================

    @Test
    fun 最初に受け取った行動認識だけを記録制御のログに残す() {
        startService()
        repeat(3) {
            send(
                SensorEvent.ActivitySample(
                    eventId = "event-1",
                    type = ActivityEntity.TYPE_STILL,
                    confidence = 90,
                    detectedAt = t0 + offset,
                    receivedAt = t0 + offset,
                    receivedElapsedMs = SystemClock.elapsedRealtime(),
                    top3Json = null,
                    source = ActivityEntity.SOURCE_AR_UPDATES
                )
            )
            advance(10_000)
        }
        assertEquals(1, traces(RecordingEventType.AR_FIRST_RESULT).size)
    }

    // ============================================================
    // 移動手段ごとの取得頻度
    // ============================================================

    private fun activity(type: String, eventId: String = "event-1") = send(
        SensorEvent.ActivitySample(
            eventId = eventId,
            type = type,
            confidence = 90,
            detectedAt = t0 + offset,
            receivedAt = t0 + offset,
            receivedElapsedMs = SystemClock.elapsedRealtime(),
            top3Json = null,
            source = ActivityEntity.SOURCE_AR_UPDATES
        )
    )

    @Test
    fun 移動手段ごとの取得間隔と精度() {
        startService()
        // 自転車・車は3秒ごと（点の間隔が広いと曲がり角が削れるため）、
        // 徒歩・走行は5秒ごと（駐車場を歩いた往復も道路に沿った形で残すため）
        val expected = listOf(
            ActivityEntity.TYPE_IN_VEHICLE to 3_000L,
            ActivityEntity.TYPE_ON_BICYCLE to 3_000L,
            ActivityEntity.TYPE_RUNNING to 5_000L,
            ActivityEntity.TYPE_WALKING to 5_000L
        )
        // 同じ判定を8回ずつ送る（3秒→5秒の長くなる切り替えも、降格ゲート（1分または3回）を通れるように）
        expected.forEach { (type, interval) ->
            repeat(8) {
                activity(type)
                advance(10_000)
            }
            assertEquals(type, controller.state.value.activityType)
            assertEquals(interval, controller.state.value.intervalMs)
            assertEquals(TrackingConfig.PRIORITY_HIGH, controller.state.value.priority)
        }
    }

    @Test
    fun 移動中の手段どうしの切り替えはすぐ反映し_3秒ごとの測位は変わらない() {
        startService()
        activity(ActivityEntity.TYPE_ON_BICYCLE)
        advance(10_000)
        activity(ActivityEntity.TYPE_IN_VEHICLE)
        assertEquals(ActivityEntity.TYPE_IN_VEHICLE, controller.state.value.activityType)

        // 信号待ちなどで一度だけ自転車と判定されても、間隔は同じなので測位の頻度は落ちない
        advance(10_000)
        activity(ActivityEntity.TYPE_ON_BICYCLE)
        assertEquals(ActivityEntity.TYPE_ON_BICYCLE, controller.state.value.activityType)
        assertEquals(3_000L, controller.state.value.intervalMs)
        assertEquals(TrackingConfig.PRIORITY_HIGH, controller.state.value.priority)

        // 一度だけ歩行と判定されても、5秒へ長くなる切り替えは降格ゲートで待つので3秒ごとのまま
        advance(10_000)
        activity(ActivityEntity.TYPE_WALKING)
        assertEquals(ActivityEntity.TYPE_ON_BICYCLE, controller.state.value.activityType)
        assertEquals(3_000L, controller.state.value.intervalMs)
    }

    @Test
    fun 歩行から自転車に変わったらすぐ3秒ごとにする() {
        startService()
        activity(ActivityEntity.TYPE_WALKING)
        advance(10_000)
        assertEquals(5_000L, controller.state.value.intervalMs)

        activity(ActivityEntity.TYPE_ON_BICYCLE)
        assertEquals(ActivityEntity.TYPE_ON_BICYCLE, controller.state.value.activityType)
        assertEquals(3_000L, controller.state.value.intervalMs)
    }
}
