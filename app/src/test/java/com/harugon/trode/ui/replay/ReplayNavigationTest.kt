package com.harugon.trode.ui.replay

import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.DayReplay
import com.harugon.trode.ui.ReplaySpeed
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.replay.ReplayTestData.HOUR
import com.harugon.trode.ui.replay.ReplayTestData.MINUTE
import com.harugon.trode.ui.replay.ReplayTestData.gap
import com.harugon.trode.ui.replay.ReplayTestData.phone
import com.harugon.trode.ui.replay.ReplayTestData.point
import com.harugon.trode.ui.replay.ReplayTestData.tripNorth
import com.harugon.trode.ui.replay.ReplayTestData.visit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * リプレイを、その道を進んでいるように見せるカメラの狙い（縮尺・傾き・印の高さ・向きを測る距離）
 */
class ReplayNavigationTest {

    /** 北へ [mps] m/s で10分走る車（前後に滞在） */
    private fun drive(mps: Double, kind: VehicleKind? = VehicleKind.ROAD_VEHICLE): List<TimelineItem> {
        val lat = mps * 600 / 111_000.0
        return listOf(
            visit(0, HOUR),
            tripNorth(HOUR, HOUR + 10 * MINUTE, 35.0, 35.0 + lat, MovementMode.VEHICLE, kind),
            visit(HOUR + 10 * MINUTE, 2 * HOUR, lat = 35.0 + lat)
        )
    }

    private fun shotAt(
        items: List<TimelineItem>,
        time: Long,
        speed: ReplaySpeed = ReplaySpeed.X10,
        mode: ReplayViewMode = ReplayViewMode.NAVIGATION,
        maxZoom: Double = 20.0,
        paced: Boolean = false
    ): ReplayShot {
        val replay = DayReplay.of(items, speed, paced)!!
        return ReplayNavigation.shot(replay, replay.frameAt(time), speed, mode, phone, maxZoom)
    }

    private val mid = HOUR + 5 * MINUTE

    @Test
    fun `実際に速く走っているほど引いて、先まで見せる`() {
        val slow = shotAt(drive(5.0), mid)
        val fast = shotAt(drive(25.0), mid)
        assertTrue("slow=${slow.zoom} fast=${fast.zoom}", fast.zoom!! < slow.zoom!! - 1.0)
        // 手段の寄る・引く限度に収める
        assertTrue(fast.zoom!! >= ReplayMotionProfile.ROAD.farthestZoom)
        assertTrue(slow.zoom!! <= ReplayMotionProfile.ROAD.closestZoom)
    }

    @Test
    fun `速い倍率では、地図が流れる速さを抑えるよう引く`() {
        val items = drive(15.0)
        val calm = shotAt(items, mid, ReplaySpeed.X10)
        val fast = shotAt(items, mid, ReplaySpeed.X600)
        assertTrue(fast.zoom!! < calm.zoom!!)
        val replay = DayReplay.of(items, ReplaySpeed.X600)!!
        val rate = ReplayNavigation.playRate(replay, items[1], ReplaySpeed.X600)
        val scrollDpPerS = 15.0 * rate / ReplayCameraPolicy.metersPerDp(35.04, fast.zoom!!)
        assertTrue("scroll=$scrollDpPerS", scrollDpPerS <= ReplayNavigation.MAX_SCROLL_DP_PER_S + 1.0)
    }

    @Test
    fun `短い移動は延ばして再生するので、その倍率で測る`() {
        // 1分の移動を1200倍で流すと 50ms で終わるので、最短の長さまで延ばす
        val items = listOf(visit(0, HOUR), tripNorth(HOUR, HOUR + MINUTE, 35.0, 35.001), visit(HOUR + MINUTE, 2 * HOUR, lat = 35.001))
        val replay = DayReplay.of(items, ReplaySpeed.X1200)!!
        val rate = ReplayNavigation.playRate(replay, items[1], ReplaySpeed.X1200)
        assertEquals(MINUTE / DayReplay.MIN_TRIP_PLAY_MS, rate, 1e-6)
    }

    @Test
    fun `動いているほど傾けて印を下へ置き、止まると起こす`() {
        val moving = shotAt(drive(15.0), mid)
        assertEquals(ReplayMotionProfile.ROAD.movingTilt, moving.tilt, 0.5)
        assertEquals(ReplayNavigation.MOVING_ANCHOR, moving.anchor, 0.01)
        // 滞在中は起こして、真ん中寄りに置く
        val staying = shotAt(drive(15.0), 30 * MINUTE)
        assertEquals(ReplayNavigation.STOPPED_TILT, staying.tilt, 0.0)
        assertEquals(ReplayNavigation.STOPPED_ANCHOR, staying.anchor, 0.0)
        assertEquals(0.0, staying.motion, 0.0)
        // 渋滞でほとんど動いていない車は、ほとんど起こしたまま
        val jam = shotAt(drive(0.5), mid)
        assertTrue(jam.tilt < ReplayNavigation.STOPPED_TILT + 5.0)
    }

    @Test
    fun `歩きより車を寝かせる`() {
        val walk = shotAt(listOf(visit(0, HOUR), tripNorth(HOUR, HOUR + 30 * MINUTE, 35.0, 35.02), visit(HOUR + 30 * MINUTE, 2 * HOUR, lat = 35.02)), HOUR + 10 * MINUTE)
        val car = shotAt(drive(15.0), mid)
        assertTrue(car.tilt > walk.tilt)
    }

    @Test
    fun `2Dは傾けず、印を真ん中に置く`() {
        val shot = shotAt(drive(15.0), mid, mode = ReplayViewMode.FOLLOW_2D)
        assertEquals(0.0, shot.tilt, 0.0)
        assertEquals(ReplayCameraPolicy.CENTER_ANCHOR, shot.anchor, 0.0)
    }

    @Test
    fun `着く前は、着く場所まで収まるよう寄せる`() {
        val items = drive(15.0)
        val cruising = shotAt(items, mid, paced = true)
        val arriving = shotAt(items, HOUR + 10 * MINUTE - 500, paced = true)
        assertTrue("cruising=${cruising.zoom} arriving=${arriving.zoom}", arriving.zoom!! > cruising.zoom!!)
    }

    @Test
    fun `カメラの向きの先読みは速いほど長く、向きを測る範囲までにする`() {
        val slow = shotAt(drive(5.0), mid)
        val fast = shotAt(drive(15.0), mid)
        assertTrue(fast.headingLeadM > slow.headingLeadM)
        // 15m/s を10倍で流すと1秒に150m。先読みはその 0.25秒ぶんだが、向きを測る範囲を超えない
        assertTrue(shotAt(drive(25.0), mid, ReplaySpeed.X60).let { it.headingLeadM <= it.headingSpanM })
        // 60倍までは同じ範囲で測り、もっと速い倍率では広げる
        assertEquals(slow.headingSpanM, shotAt(drive(5.0), mid, ReplaySpeed.X60).headingSpanM, 1e-9)
        assertTrue(shotAt(drive(5.0), mid, ReplaySpeed.X300).headingSpanM > slow.headingSpanM)
    }

    @Test
    fun `10倍の市街地では道路と建物がよく見える縮尺、高速道路では少し引く`() {
        val city = shotAt(drive(40 / 3.6), mid).zoom!!
        assertTrue("city=$city", city in 17.0..18.0)
        val highway = shotAt(drive(100 / 3.6), mid).zoom!!
        assertTrue("highway=$highway", highway in 15.5..16.5)
    }

    @Test
    fun `縮尺はスタイルの上限に収め、記録なしでは決めない`() {
        assertTrue(shotAt(drive(1.0), mid, maxZoom = 15.0).zoom!! <= 15.0)
        val items = listOf(visit(0, HOUR), gap(HOUR, 2 * HOUR), visit(2 * HOUR, 3 * HOUR, lat = 35.1))
        assertNull(shotAt(items, HOUR + 30 * MINUTE).zoom)
    }

    @Test
    fun `速さは前後の位置から測る`() {
        val trip = tripNorth(0, 10 * MINUTE, 35.0, 35.0 + 0.0054)
        // 600m / 600s ≈ 1 m/s
        assertEquals(1.0, ReplayNavigation.groundSpeedMps(trip, 5 * MINUTE, 60_000)!!, 0.05)
        // 点が1つでは測れない
        val single = trip.copy(locations = listOf(point(0, 35.0)))
        assertNull(ReplayNavigation.groundSpeedMps(single, 0, 60_000))
    }

    @Test
    fun `飛行機は高く引き、電車は車より引く`() {
        val flight = shotAt(listOf(
            visit(0, HOUR),
            tripNorth(HOUR, 2 * HOUR, 35.0, 40.0, MovementMode.VEHICLE, averageSpeedKmh = 550.0),
            visit(2 * HOUR, 3 * HOUR, lat = 40.0)
        ), HOUR + 30 * MINUTE)
        assertTrue(flight.zoom!! <= ReplayMotionProfile.FLIGHT.closestZoom)
        val train = shotAt(drive(15.0, VehicleKind.TRAIN), mid)
        val car = shotAt(drive(15.0), mid)
        assertTrue(train.zoom!! <= car.zoom!!)
    }

    @Test
    fun `ナビの60倍では、時速50kmでも建物の見える縮尺を保つ`() {
        // 50km/h を60倍で流すと、流れる速さの上限のままなら 14.6 まで引いて、建物が見えなくなる
        val city = shotAt(drive(50 / 3.6), mid, ReplaySpeed.X60)
        assertEquals(ReplayNavigation.STREET_ZOOM, city.zoom!!, 0.05)
        // 時速100kmでも、建物を立ち上げ始める縮尺より引かない
        val highway = shotAt(drive(100 / 3.6), mid, ReplaySpeed.X60)
        assertTrue("highway=${highway.zoom}", highway.zoom!! >= ReplayNavigation.BUILDINGS_FADE_IN_ZOOM)
        // 保つときも、流れる速さは許す上限まで
        val scroll = 100 / 3.6 * 60 / ReplayCameraPolicy.metersPerDp(35.0, highway.zoom!!)
        assertTrue("scroll=$scroll", scroll <= ReplayNavigation.MAX_STREET_SCROLL_DP_PER_S + 1.0)
    }

    @Test
    fun `街並みを保つのはナビのふつうの倍率と地面を進む手段だけ`() {
        val items = drive(50 / 3.6)
        // 速い倍率・2D・電車は、流れる速さの上限まで引く
        assertTrue(shotAt(items, mid, ReplaySpeed.X300).zoom!! < ReplayNavigation.BUILDINGS_FADE_IN_ZOOM)
        assertTrue(shotAt(items, mid, ReplaySpeed.X60, mode = ReplayViewMode.FOLLOW_2D).zoom!! < ReplayNavigation.STREET_ZOOM - 0.5)
        assertTrue(shotAt(drive(50 / 3.6, VehicleKind.TRAIN), mid, ReplaySpeed.X60).zoom!! < ReplayNavigation.STREET_ZOOM - 0.5)
    }

    @Test
    fun `折り返し・周回しても、経路に沿った距離で速さを測る`() {
        // 東へ5分・西へ5分、ずっと 4 m/s で走る（1分ごとの点。片道 1.2km）
        val step = 240.0 / (111_000.0 * Math.cos(Math.toRadians(35.0)))
        val outAndBack = TimelineItem(
            kind = TimelineItem.Kind.TRIP, startTime = 0, endTime = 10 * MINUTE, mode = MovementMode.BICYCLE,
            locations = (0..10).map { i -> point(i * MINUTE, 35.0, 139.0 + step * (if (i <= 5) i else 10 - i)) }
        )
        // 折り返し（5分）を挟む4分の幅でも、両端は同じ場所だが止まってはいない
        assertEquals(4.0, ReplayNavigation.groundSpeedMps(outAndBack, 5 * MINUTE, 4 * MINUTE)!!, 0.1)
        // 一周して戻る移動も同じ
        val loop = TimelineItem(
            kind = TimelineItem.Kind.TRIP, startTime = 0, endTime = 4 * MINUTE, mode = MovementMode.BICYCLE,
            locations = listOf(
                point(0, 35.0, 139.0), point(MINUTE, 35.0, 139.0 + step),
                point(2 * MINUTE, 35.0 + 240.0 / 111_000.0, 139.0 + step), point(3 * MINUTE, 35.0 + 240.0 / 111_000.0, 139.0),
                point(4 * MINUTE, 35.0, 139.0)
            )
        )
        assertEquals(4.0, ReplayNavigation.groundSpeedMps(loop, 2 * MINUTE, 4 * MINUTE)!!, 0.1)
    }

    @Test
    fun `止まっている間の測位の揺れは、速さに足さない`() {
        // 同じ場所で 5m ほど揺れている（移動の距離と同じく、揺れは進んだ距離に数えない）
        val jitter = TimelineItem(
            kind = TimelineItem.Kind.TRIP, startTime = 0, endTime = 10 * MINUTE, mode = MovementMode.WALKING,
            locations = (0..20).map { i -> point(i * 30_000L, 35.0 + if (i % 2 == 0) 0.0 else 0.00005) }
        )
        assertEquals(0.0, ReplayNavigation.groundSpeedMps(jitter, 5 * MINUTE, 4 * MINUTE)!!, 0.01)
    }

    @Test
    fun `ナビの地面移動は50〜60度の立体感のある傾きになり、街並みの縮尺は16以上に保つ`() {
        val groundModes = listOf(
            ReplayMotionProfile.WALK,
            ReplayMotionProfile.RUN,
            ReplayMotionProfile.BICYCLE,
            ReplayMotionProfile.ROAD,
            ReplayMotionProfile.TRAIN,
            ReplayMotionProfile.VEHICLE,
            ReplayMotionProfile.UNKNOWN
        )
        groundModes.forEach { profile ->
            assertTrue("${profile.name} tilt=${profile.movingTilt}", profile.movingTilt in 50.0..60.0)
        }
        assertTrue("STREET_ZOOM=${ReplayNavigation.STREET_ZOOM}", ReplayNavigation.STREET_ZOOM >= 16.0)
        assertTrue("MOVING_ANCHOR=${ReplayNavigation.MOVING_ANCHOR}", ReplayNavigation.MOVING_ANCHOR in 0.75..0.82)
    }
}
