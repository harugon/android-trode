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
import com.harugon.trode.time.AppClock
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
        startProcess(SystemAppClock)
    }

    /** アプリのプロセスが始まる（DB と保存した状態は、前のものを引き継ぐ） */
    private fun startProcess(clock: AppClock) {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        sent = 0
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
        store.saveArState(eventId = "event-1", activityType = ActivityEntity.TYPE_STILL, receivedAt = System.currentTimeMillis())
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

    @Test
    fun `空振りの抑制中でも、車につながったときはプローブを始める`() {
        startServiceInStill()
        location(lat)
        send(SensorEvent.MotionTrigger("モーションセンサー", SystemClock.elapsedRealtime()))
        advance(TrackingConfig.PROBE_DURATION_MS)
        send(SensorEvent.HealthTick(SystemClock.elapsedRealtime()))
        advance(5_000)
        send(SensorEvent.MotionTrigger("モーションセンサー", SystemClock.elapsedRealtime()))
        assertFalse(controller.state.value.isProbing(SystemClock.elapsedRealtime()))
        send(SensorEvent.MotionTrigger("Android Auto の接続", SystemClock.elapsedRealtime(), ignoresCooldown = true))
        assertTrue(controller.state.value.isProbing(SystemClock.elapsedRealtime()))
    }

    /** 店内を歩き回っている間に細かい測位を打ち切ると、店を出た直後の経路が2分近く欠ける（上限を付けて測って確かめた） */
    @Test
    fun `店内を歩き回ったあとに出ても、30秒ほどで移動に切り替わる`() {
        startServiceInStill()
        repeat(5) { location(lat); advance(5_000) }
        fun fix(i: Int, meters: Double) {
            if (i % 6 == 0) send(SensorEvent.MotionTrigger("モーションセンサー", SystemClock.elapsedRealtime()))
            advance(5_000)
            assertTrue("動きがある間は細かく測り続ける", controller.state.value.isProbing(SystemClock.elapsedRealtime()))
            location(north(meters))
        }
        // 6分間、滞在の中心のまわりを行ったり来たりする
        repeat(6 * 12) { i -> fix(i, if (i % 12 == 6) 45.0 else 0.0) }
        assertEquals(ActivityEntity.TYPE_STILL, controller.state.value.activityType)
        repeat(6) { i -> fix(i, 6.0 * i) }
        assertEquals(ActivityEntity.TYPE_WALKING, controller.state.value.activityType)
    }

    // ============================================================
    // 行動認識が止まったとき
    // ============================================================

    /** 車のまま行動認識が止まり、[minutes] 分の間、1分ごとに [fix] の位置が届く */
    private fun parkedWithoutActivity(minutes: Int, fix: (Int) -> Unit) {
        // 位置の時刻が未来にならないようにする
        offset = -60 * 60_000L
        startService()
        activity(ActivityEntity.TYPE_IN_VEHICLE)
        repeat(minutes) { i ->
            fix(i)
            advance(60_000)
            send(SensorEvent.HealthTick(SystemClock.elapsedRealtime()))
        }
    }

    @Test
    fun `行動認識が30分届かず位置も動いていなければ静止にし、歩き出せばすぐ戻る`() {
        // 屋内の測位のぶれ（20m）は、動いたとみなさない
        parkedWithoutActivity(29) { i -> location(north(if (i % 2 == 0) 0.0 else 20.0)) }
        assertEquals(TrackingConfig.INTERVAL_VEHICLE, controller.state.value.intervalMs)
        parkedMore(3)
        assertEquals(ActivityEntity.TYPE_STILL, controller.state.value.activityType)
        assertEquals(TrackingConfig.INTERVAL_STILL, controller.state.value.intervalMs)
        assertTrue(traces(RecordingEventType.GPS_SETTLED).single().startsWith("車"))

        // 次の測位までに離れていれば、細かい測位を始める
        location(north(90.0))
        assertTrue(controller.state.value.isProbing(SystemClock.elapsedRealtime()))
        repeat(8) { i -> advance(5_000); location(north(90.0 + 7 * (i + 1))) }
        assertEquals(ActivityEntity.TYPE_WALKING, controller.state.value.activityType)
    }

    private fun parkedMore(minutes: Int) = repeat(minutes) {
        location(lat)
        advance(60_000)
        send(SensorEvent.HealthTick(SystemClock.elapsedRealtime()))
    }

    @Test
    fun `行動認識が届いている・動いている・位置で確かめられないときは、静止にしない`() {
        fun stillVehicle(what: String) = assertEquals(what, TrackingConfig.INTERVAL_VEHICLE, controller.state.value.intervalMs)
        fun again() { tearDown(); setUp(); sent = 0 }
        parkedWithoutActivity(40) { i -> if (i == 25) activity(ActivityEntity.TYPE_IN_VEHICLE); location(lat) }
        stillVehicle("途中で行動認識が届いた")
        again()
        parkedWithoutActivity(40) { i -> location(north(30.0 * i)) }
        stillVehicle("渋滞でゆっくり進んでいる")
        again()
        parkedWithoutActivity(40) { location(lat, accuracy = 200f) }
        stillVehicle("精度の良い位置がない")
        again()
        parkedWithoutActivity(40) { i -> if (i !in 10..20) location(lat) }
        stillVehicle("位置が途切れていた")
    }

    @Test
    fun `行動認識が止まったまま何度も再起動しても静止にし、切り替えたあとの再起動は静止から始める`() {
        // 位置の時刻と同じように進む時計
        val clock = object : AppClock by SystemAppClock { override fun millis() = t0 + offset }
        fun restart() { scope.cancel(); startProcess(clock); startService() }
        scope.cancel()
        startProcess(clock)
        parkedWithoutActivity(10) { location(lat) }
        repeat(2) {
            restart()
            assertEquals(TrackingConfig.INTERVAL_VEHICLE, controller.state.value.intervalMs)
            parkedMore(9)
            assertEquals("まだ30分たっていない", ActivityEntity.TYPE_IN_VEHICLE, controller.state.value.activityType)
        }
        restart()
        parkedMore(4)
        assertEquals(ActivityEntity.TYPE_STILL, controller.state.value.activityType)
        restart()
        assertEquals(ActivityEntity.TYPE_STILL, controller.state.value.activityType)
        assertEquals(TrackingConfig.INTERVAL_STILL, controller.state.value.intervalMs)
    }

    // ============================================================
    // 車の移動の1秒ごとの測位
    // ============================================================

    private fun interval() = controller.state.value.effectiveRequest(SystemClock.elapsedRealtime()).first

    @Test
    fun 有線でつないだ車の移動だけを1秒ごとに測り_やめたらすぐ3秒に戻す() {
        startServiceInStill()
        val still = interval()
        send(SensorEvent.FastFixes(true))
        assertEquals("静止中は変えない", still, interval())

        activity(ActivityEntity.TYPE_IN_VEHICLE)
        assertEquals(ActivityEntity.TYPE_IN_VEHICLE, controller.state.value.activityType)
        assertEquals(TrackingConfig.INTERVAL_VEHICLE_FAST, interval())
        assertEquals("元の間隔は変えない", TrackingConfig.INTERVAL_VEHICLE, controller.state.value.intervalMs)

        send(SensorEvent.FastFixes(false))
        assertEquals(TrackingConfig.INTERVAL_VEHICLE, interval())
    }

    @Test
    fun 記録を止めたら1秒ごとの測位も解く() {
        startService()
        send(SensorEvent.FastFixes(true))
        assertTrue(controller.state.value.fastFixes)
        send(SensorEvent.ServiceStop)
        assertFalse(controller.state.value.fastFixes)
        // 止まっている間の知らせは受け付けない
        send(SensorEvent.FastFixes(true))
        assertFalse(controller.state.value.fastFixes)
    }
}
