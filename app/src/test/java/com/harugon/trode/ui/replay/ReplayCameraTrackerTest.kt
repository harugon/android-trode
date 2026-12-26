package com.harugon.trode.ui.replay

import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.DayReplay
import com.harugon.trode.ui.ReplaySpeed
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.replay.ReplayTestData.HOUR
import com.harugon.trode.ui.replay.ReplayTestData.MINUTE
import com.harugon.trode.ui.replay.ReplayTestData.day
import com.harugon.trode.ui.replay.ReplayTestData.gap
import com.harugon.trode.ui.replay.ReplayTestData.phone
import com.harugon.trode.ui.replay.ReplayTestData.point
import com.harugon.trode.ui.replay.ReplayTestData.visit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * リプレイのカメラをフレームごとに決める（向け直し・追尾・記録なし・シーク・最後の全体表示）
 */
class ReplayCameraTrackerTest {

    private val replay = DayReplay.of(day, ReplaySpeed.X300)!!
    private val bounds = ReplayBounds(35.0, 139.0, 35.02, 139.0)

    /** 普通の地図で見ていたカメラ（全体表示） */
    private val before = ReplayCameraPose(35.01, 139.0, 14.0, 0.0, 0.0, 0.5)

    private fun input(
        time: Long,
        mode: ReplayViewMode = ReplayViewMode.NAVIGATION,
        playing: Boolean = true,
        seeking: Boolean = false,
        following: Boolean = true,
        autoZoom: Boolean = true,
        request: Int = 1,
        session: Int = 1,
        r: DayReplay = replay
    ) = ReplayCameraInput(r, time, playing, seeking, ReplaySpeed.X300, mode, following, autoZoom, request, session)

    private fun ReplayCameraTracker.run(
        input: ReplayCameraInput,
        now: Long,
        current: ReplayCameraPose = before
    ) = step(input, now, phone, current, bounds, maxZoom = 20.0)

    @Test
    fun `始めたときは今のカメラから向け直し、向け直し終えたら印を追う`() {
        val tracker = ReplayCameraTracker()
        val t = HOUR + 10 * MINUTE
        val first = tracker.run(input(t), now = 0)!!
        // 最初のフレームは今のカメラのまま（ここから 300ms かけて寄せる）
        assertEquals(before.zoom, first.zoom, 1e-9)
        val middle = tracker.run(input(t), now = 150)!!
        assertTrue(middle.zoom > before.zoom)
        val done = tracker.run(input(t), now = 400)!!
        val position = replay.frameAt(t).position!!
        assertEquals(position.latitude, done.latitude, 1e-9)
        assertEquals(position.longitude, done.longitude, 1e-9)
        // 傾きと印の高さは、歩いている速さから決めたもの（ふつうの速さで歩いているので、いっぱいに傾けて下へ置く）
        val shot = ReplayNavigation.shot(replay, replay.frameAt(t), ReplaySpeed.X300, ReplayViewMode.NAVIGATION, phone, 20.0)
        assertEquals(shot.anchor, done.anchor, 1e-9)
        assertEquals(shot.tilt, done.tilt, 1e-9)
        assertEquals(ReplayMotionProfile.WALK.movingTilt, done.tilt, 1.0)
        // 北へ歩いているので北が上
        assertEquals(0.0, done.bearing, 1.0)
    }

    @Test
    fun `一時停止して変わらなければカメラを書かない`() {
        val tracker = ReplayCameraTracker()
        val t = HOUR + 10 * MINUTE
        tracker.run(input(t), now = 0)
        var now = 0L
        repeat(60) {
            now += 16
            tracker.run(input(t, playing = false), now)
        }
        assertNull(tracker.run(input(t, playing = false), now + 16))
    }

    @Test
    fun `指で動かして追っていない間は書かず、追尾に戻ると向け直す`() {
        val tracker = ReplayCameraTracker()
        val t = HOUR + 10 * MINUTE
        tracker.run(input(t), now = 0)
        tracker.run(input(t), now = 400)
        val moved = ReplayCameraPose(35.012, 139.002, 15.0, 30.0, 0.0, 0.5)
        assertNull(tracker.run(input(t + MINUTE, following = false), now = 416, current = moved))
        assertNull(tracker.run(input(t + 2 * MINUTE, following = false), now = 432, current = moved))
        // 追尾に戻る: 今のカメラ（動かした先）から始めて寄せる
        val back = tracker.run(input(t + 2 * MINUTE, request = 2), now = 448, current = moved)!!
        assertEquals(moved.latitude, back.latitude, 1e-9)
        val done = tracker.run(input(t + 2 * MINUTE, request = 2), now = 800, current = moved)!!
        assertEquals(replay.frameAt(t + 2 * MINUTE).position!!.latitude, done.latitude, 1e-9)
    }

    @Test
    fun `記録なしの間は直前のカメラを保つ`() {
        val items = listOf(visit(0, HOUR), gap(HOUR, 2 * HOUR), visit(2 * HOUR, 3 * HOUR, lat = 35.001))
        val r = DayReplay.of(items, ReplaySpeed.X300)!!
        val tracker = ReplayCameraTracker()
        tracker.run(input(30 * MINUTE, r = r), now = 0)
        tracker.run(input(30 * MINUTE, r = r), now = 400)
        assertNull(tracker.run(input(HOUR + 30 * MINUTE, r = r), now = 416))
        // 明けたら次の地点を追う
        val after = tracker.run(input(2 * HOUR + 10 * MINUTE, r = r), now = 432)!!
        assertEquals(35.001, after.latitude, 1e-6)
    }

    @Test
    fun `シーク中はなめらかにせず、すぐその地点に置く`() {
        val tracker = ReplayCameraTracker()
        tracker.run(input(HOUR + 5 * MINUTE), now = 0)
        val seek = tracker.run(input(HOUR + 25 * MINUTE, playing = false, seeking = true), now = 16)!!
        assertEquals(replay.frameAt(HOUR + 25 * MINUTE).position!!.latitude, seek.latitude, 1e-9)
    }

    @Test
    fun `離れた地点へ飛んだら置き直す`() {
        val far = listOf(
            visit(0, HOUR, lat = 35.0),
            TimelineItem(
                kind = TimelineItem.Kind.TRIP, startTime = HOUR, endTime = HOUR + 2 * MINUTE,
                locations = listOf(point(HOUR, 35.0), point(HOUR + 2 * MINUTE, 36.0))
            ),
            visit(HOUR + 2 * MINUTE, 2 * HOUR, lat = 36.0)
        )
        val r = DayReplay.of(far, ReplaySpeed.X300)!!
        val tracker = ReplayCameraTracker()
        tracker.run(input(30 * MINUTE, r = r), now = 0)
        tracker.run(input(30 * MINUTE, r = r), now = 400)
        val jumped = tracker.run(input(HOUR + 30 * MINUTE, r = r), now = 416)!!
        assertEquals(36.0, jumped.latitude, 1e-9)
        assertEquals(18.0 - 0.5, jumped.zoom, 1e-9)
    }

    @Test
    fun `縮尺の小さな違いは無視し、大きな違いはゆっくり近づける`() {
        val tracker = ReplayCameraTracker()
        val t = 30 * MINUTE
        // 家の近くを見ていたカメラから（遠いと向け直さずに置き直すので、近づける途中を確かめられない）
        val near = before.copy(latitude = 35.0)
        tracker.run(input(t), now = 0, current = near)
        val settled = tracker.run(input(t), now = 400, current = near)!!
        assertEquals(17.5, settled.zoom, 1e-9)
        // 自動ズームを止めると今の縮尺を保つ
        val manual = tracker.run(input(t, autoZoom = false), now = 416, current = settled.copy(zoom = 14.0))!!
        assertEquals(14.0, manual.zoom, 1e-9)
    }

    @Test
    fun `最後まで再生して止まったら全体を表示する`() {
        val tracker = ReplayCameraTracker()
        tracker.run(input(HOUR + 10 * MINUTE), now = 0)
        tracker.run(input(HOUR + 10 * MINUTE), now = 400)
        tracker.run(input(replay.endTime, playing = false), now = 416)
        val overview = tracker.run(input(replay.endTime, playing = false), now = 900)!!
        val expected = ReplayCameraPolicy.overviewPose(bounds, phone, 20.0)!!
        assertEquals(expected, overview)
        assertNull(tracker.run(input(replay.endTime, playing = false), now = 916))
    }

    @Test
    fun `全体の見せ方は範囲に寄せたあと動かさない`() {
        val tracker = ReplayCameraTracker()
        tracker.run(input(HOUR, mode = ReplayViewMode.OVERVIEW), now = 0)
        assertNotNull(tracker.run(input(HOUR + MINUTE, mode = ReplayViewMode.OVERVIEW), now = 400))
        assertNull(tracker.run(input(HOUR + 2 * MINUTE, mode = ReplayViewMode.OVERVIEW), now = 416))
    }

    @Test
    fun `向け直すときの補間は近い方へ回り、経度は範囲に収める`() {
        val a = ReplayCameraPose(0.0, 179.0, 10.0, 350.0, 0.0, 0.5)
        val b = ReplayCameraPose(0.0, -179.0, 12.0, 10.0, 45.0, 0.65)
        val mid = ReplayCameraTracker.interpolate(a, b, 0.5)
        assertEquals(0.0, mid.bearing, 1e-9)
        assertEquals(-180.0, mid.longitude, 1e-9)
        assertEquals(11.0, mid.zoom, 1e-9)
    }

    @Test
    fun `今のカメラが遠いときは向け直す動きを見せずに切り替える`() {
        val tracker = ReplayCameraTracker()
        val t = HOUR + 10 * MINUTE
        // 地図を作り直したばかりで、世界全体を見ている
        val world = ReplayCameraPose(0.0, 0.0, 1.0, 0.0, 0.0, 0.5)
        val first = tracker.run(input(t), now = 0, current = world)!!
        val position = replay.frameAt(t).position!!
        assertEquals(position.latitude, first.latitude, 1e-9)
        assertEquals(position.longitude, first.longitude, 1e-9)
        assertTrue(first.zoom > 10.0)
    }

    @Test
    fun `余白が変わったら、同じカメラでも当て直す`() {
        val tracker = ReplayCameraTracker()
        val t = HOUR + 10 * MINUTE
        var now = 0L
        tracker.run(input(t, playing = false), now)
        repeat(30) {
            now += 16
            tracker.run(input(t, playing = false), now)
        }
        assertNull(tracker.run(input(t, playing = false), now + 16))
        val taller = phone.copy(insets = phone.insets.copy(bottom = phone.insets.bottom + 80.0))
        assertNotNull(tracker.step(input(t, playing = false), now + 32, taller, before, bounds, maxZoom = 20.0))
        assertNull(tracker.step(input(t, playing = false), now + 48, taller, before, bounds, maxZoom = 20.0))
    }

    @Test
    fun `一時停止したら縮尺を動かし続けない`() {
        // 家に1時間いてから電車に乗る（電車は縮尺の目標が小さい）
        val train = DayReplay.of(
            listOf(
                visit(0, HOUR, lat = 35.0),
                ReplayTestData.tripNorth(HOUR, 2 * HOUR, 35.0, 35.5, MovementMode.VEHICLE, VehicleKind.TRAIN)
            ),
            ReplaySpeed.X300
        )!!
        val tracker = ReplayCameraTracker()
        val near = before.copy(latitude = 35.0)
        tracker.run(input(30 * MINUTE, r = train), now = 0, current = near)
        val atHome = tracker.run(input(30 * MINUTE, r = train), now = 400, current = near)!!
        // 電車に乗った瞬間の1フレームだけ再生して、縮尺が動き始めたところで止める
        val boarding = HOUR + 1_000
        val moving = tracker.run(input(boarding, r = train), now = 416)!!
        assertTrue(moving.zoom < atHome.zoom)
        val paused = tracker.run(input(boarding, playing = false, r = train), now = 432)
        if (paused != null) assertEquals(moving.zoom, paused.zoom, 1e-9)
        assertNull(tracker.run(input(boarding, playing = false, r = train), now = 600))
    }

    @Test
    fun `地図を作り直した直後は、追っていなくても1度だけ今の地点に置く`() {
        val tracker = ReplayCameraTracker()
        val t = HOUR + 10 * MINUTE
        val world = ReplayCameraPose(0.0, 0.0, 1.0, 0.0, 0.0, 0.5)
        val placed = tracker.run(input(t, following = false), now = 0, current = world)!!
        val position = replay.frameAt(t).position!!
        assertEquals(position.latitude, placed.latitude, 1e-9)
        assertEquals(position.longitude, placed.longitude, 1e-9)
        // そのあとは指で動かした範囲を保つ
        assertNull(tracker.run(input(t + MINUTE, following = false), now = 16, current = placed))
        // 追尾に戻ると向け直す
        assertNotNull(tracker.run(input(t + MINUTE, following = true, request = 2), now = 32, current = placed))
    }

    /** 北へ10分進んでから、東へ10分進む車（前後に滞在） */
    private val turning: List<TimelineItem> by lazy {
        val start = HOUR
        val north = (0..10).map { point(start + it * MINUTE, 35.0 + it * 0.01, 139.0) }
        val east = (1..10).map { point(start + (10 + it) * MINUTE, 35.1, 139.0 + it * 0.012) }
        val trip = TimelineItem(
            kind = TimelineItem.Kind.TRIP, startTime = start, endTime = start + 20 * MINUTE,
            mode = MovementMode.VEHICLE, vehicleKind = VehicleKind.ROAD_VEHICLE, locations = north + east
        )
        listOf(visit(0, HOUR), trip, visit(trip.endTime, trip.endTime + HOUR, lat = 35.1, lng = 139.12))
    }

    private fun cinema(r: DayReplay, time: Long, reduceMotion: Boolean = false, playing: Boolean = true) =
        ReplayCameraInput(r, time, playing, false, ReplaySpeed.X300, ReplayViewMode.CINEMATIC, true, true, 1, 1, reduceMotion)

    @Test
    fun `シネマは始めたときに、その日の地図からゆっくり今の地点へ寄せる`() {
        val tracker = ReplayCameraTracker()
        val t = HOUR + 10 * MINUTE
        val first = tracker.run(cinema(replay, t), now = 0)!!
        assertEquals(before.zoom, first.zoom, 1e-9)
        // ナビ（300ms）より長くかける
        val at400 = tracker.run(cinema(replay, t), now = 400)!!
        val position = replay.frameAt(t).position!!
        assertTrue("400ms ではまだ途中", kotlin.math.abs(at400.latitude - position.latitude) > 1e-6)
        val done = tracker.run(cinema(replay, t), now = 1_100)!!
        assertEquals(position.latitude, done.latitude, 1e-9)
    }

    @Test
    fun `シネマは低速の車でも移動中の回転を毎秒20度に抑える`() {
        val north = (0..10).map { point(HOUR + it * MINUTE, 35.0 + it * 0.002) }
        val east = (1..10).map { point(HOUR + (10 + it) * MINUTE, 35.02, 139.0 + it * 0.0025) }
        val trip = turning[1].copy(locations = north + east)
        val r = DayReplay.of(listOf(trip), ReplaySpeed.X300)!!
        val tracker = ReplayCameraTracker()
        val start = cinema(r, HOUR + MINUTE)
        tracker.run(start, 0)
        val previous = tracker.run(start, 1100)!!
        val pose = tracker.run(cinema(r, HOUR + 15 * MINUTE), 1200)!!
        val delta = ReplayCameraPolicy.shortestDelta(previous.bearing, pose.bearing)
        assertTrue("delta=$delta", delta > 0 && delta <= 2.0 + 1e-6)
    }

    @Test
    fun `シネマは曲がり角でゆっくり回す（1秒に20度まで）`() {
        val r = DayReplay.of(turning, ReplaySpeed.X300)!!
        val tracker = ReplayCameraTracker()
        var progress = r.progressOf(HOUR + 8 * MINUTE)
        var now = 0L
        tracker.run(cinema(r, r.timeAt(progress)), now)
        var previous: Double? = null
        var maxStep = 0.0
        // 角を曲がって東へ進むまで、16ms ごとに再生する（始めの向け直しを終えてから測る）
        repeat(400) { i ->
            now += 16
            progress += 16
            val pose = tracker.run(cinema(r, r.timeAt(progress)), now) ?: return@repeat
            if (i > 70) previous?.let { maxStep = maxOf(maxStep, kotlin.math.abs(ReplayCameraPolicy.shortestDelta(it, pose.bearing))) }
            previous = pose.bearing
        }
        val limit = ReplayCameraTracker.CINEMATIC_MOTION.maxBearingDegPerS * 0.016
        assertTrue("1フレームに回した角度 $maxStep", maxStep <= limit + 1e-6)
        // 東へ向き始めている（北 + 25 度から回っている）
        assertTrue("bearing=$previous", previous!! > ReplayCinematic.DIAGONAL_OFFSET_DEG + 5)
    }

    @Test
    fun `アニメーションを止めているときのシネマは、向け直さずに切り替え、移動の中では向きを変えない`() {
        val r = DayReplay.of(turning, ReplaySpeed.X300)!!
        val tracker = ReplayCameraTracker()
        val t = HOUR + 2 * MINUTE
        val first = tracker.run(cinema(r, t, reduceMotion = true), now = 0)!!
        val position = r.frameAt(t).position!!
        // 始めから今の地点に置く（寄せる動きを見せない）
        assertEquals(position.latitude, first.latitude, 1e-9)
        val start = first.bearing
        var progress = r.progressOf(t)
        var now = 0L
        var last = first
        // 東へ曲がったあとまで進めても、同じ移動の中では向きを変えない
        while (r.timeAt(progress) < HOUR + 18 * MINUTE) {
            now += 16
            progress += 16
            tracker.run(cinema(r, r.timeAt(progress), reduceMotion = true), now)?.let { last = it }
        }
        assertEquals(start, last.bearing, 1e-9)
    }

    @Test
    fun `シネマも一時停止中は動かさない`() {
        val tracker = ReplayCameraTracker()
        val t = HOUR + 10 * MINUTE
        tracker.run(cinema(replay, t), now = 0)
        var now = 0L
        repeat(120) {
            now += 16
            tracker.run(cinema(replay, t, playing = false), now)
        }
        assertNull(tracker.run(cinema(replay, t, playing = false), now + 16))
    }
}
