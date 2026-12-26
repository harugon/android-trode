package com.harugon.trode.ui.replay

import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.DayReplay
import com.harugon.trode.ui.ReplaySpeed
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.replay.ReplayTestData.HOUR
import com.harugon.trode.ui.replay.ReplayTestData.MINUTE
import com.harugon.trode.ui.replay.ReplayTestData.phone
import com.harugon.trode.ui.replay.ReplayTestData.point
import com.harugon.trode.ui.replay.ReplayTestData.tripNorth
import com.harugon.trode.ui.replay.ReplayTestData.visit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * シネマのカメラの狙い（手段ごとの画角・速い倍率・進路の斜めの向き・Uターンと記録なし・到着・滞在の向け直し）
 */
class ReplayCinematicTest {

    private val mid = HOUR + 5 * MINUTE

    /** 北へ [mps] m/s で10分進む（前後に滞在） */
    private fun dayNorth(mps: Double, mode: MovementMode, kind: VehicleKind? = null, averageKmh: Double? = null): List<TimelineItem> {
        val lat = mps * 600 / 111_000.0
        return listOf(
            visit(0, HOUR),
            tripNorth(HOUR, HOUR + 10 * MINUTE, 35.0, 35.0 + lat, mode, kind, averageKmh),
            visit(HOUR + 10 * MINUTE, 2 * HOUR, lat = 35.0 + lat)
        )
    }

    /** 点を並べた移動（[path] は 1分ごとの緯度・経度） */
    private fun trip(start: Long, path: List<Pair<Double, Double>>, mode: MovementMode = MovementMode.VEHICLE, kind: VehicleKind? = VehicleKind.ROAD_VEHICLE) =
        TimelineItem(
            kind = TimelineItem.Kind.TRIP, startTime = start, endTime = start + (path.size - 1) * MINUTE, mode = mode, vehicleKind = kind,
            locations = path.mapIndexed { i, (lat, lng) -> point(start + i * MINUTE, lat, lng) }
        )

    private fun shot(items: List<TimelineItem>, time: Long, speed: ReplaySpeed = ReplaySpeed.X10): ReplayShot {
        val replay = DayReplay.of(items, speed)!!
        return ReplayNavigation.shot(replay, replay.frameAt(time), speed, ReplayViewMode.CINEMATIC, phone, 20.0)
    }

    private fun bearing(items: List<TimelineItem>, time: Long, speed: ReplaySpeed = ReplaySpeed.X10): Double? {
        val replay = DayReplay.of(items, speed)!!
        return ReplayCinematic.bearing(replay, replay.frameAt(time), speed)
    }

    @Test
    fun `手段ごとに寄りと引きを変える（歩きは街路、車は道の先、電車は広く）`() {
        val walk = shot(dayNorth(1.3, MovementMode.WALKING), mid)
        val car = shot(dayNorth(12.0, MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE), mid)
        val train = shot(dayNorth(25.0, MovementMode.VEHICLE, VehicleKind.TRAIN), mid)
        assertTrue("walk=${walk.zoom} car=${car.zoom} train=${train.zoom}", walk.zoom!! > car.zoom!! && car.zoom!! > train.zoom!!)
        val walkRange = ReplayCinematic.framing(ReplayMotionProfile.WALK)
        assertTrue(walk.zoom!! in walkRange.farthestZoom..walkRange.closestZoom)
        val trainRange = ReplayCinematic.framing(ReplayMotionProfile.TRAIN)
        assertTrue(train.zoom!! in trainRange.farthestZoom..trainRange.closestZoom)
        // 電車は浅く、歩きは深く傾ける
        assertTrue("walk=${walk.tilt} train=${train.tilt}", walk.tilt > train.tilt)
        // 印はほぼ真ん中（通った経路も見せる）
        assertEquals(ReplayCinematic.MOVING_ANCHOR, walk.anchor, 0.01)
    }

    @Test
    fun `同じ移動でも、ナビより引いて流れを見せる`() {
        val items = dayNorth(12.0, MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE)
        val replay = DayReplay.of(items, ReplaySpeed.X60)!!
        val navigation = ReplayNavigation.shot(replay, replay.frameAt(mid), ReplaySpeed.X60, ReplayViewMode.NAVIGATION, phone, 20.0)
        val cinematic = ReplayNavigation.shot(replay, replay.frameAt(mid), ReplaySpeed.X60, ReplayViewMode.CINEMATIC, phone, 20.0)
        assertTrue("navi=${navigation.zoom} cinema=${cinematic.zoom}", cinematic.zoom!! < navigation.zoom!!)
    }

    @Test
    fun `速い倍率では、手段の引く限度を超えてでも、地図が流れる速さを抑える`() {
        val items = dayNorth(15.0, MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE)
        val fast = shot(items, mid, ReplaySpeed.X1200)
        val replay = DayReplay.of(items, ReplaySpeed.X1200)!!
        val rate = ReplayNavigation.playRate(replay, items[1], ReplaySpeed.X1200)
        val scroll = 15.0 * rate / ReplayCameraPolicy.metersPerDp(35.04, fast.zoom!!)
        assertTrue("scroll=$scroll", scroll <= ReplayCinematic.MAX_SCROLL_DP_PER_S + 1.0)
        assertTrue(fast.zoom!! < ReplayCinematic.framing(ReplayMotionProfile.ROAD).farthestZoom)
    }

    @Test
    fun `飛行機は広く、ほぼ真上から見せる`() {
        // 30分で約 300km（時速 600km）
        val flight = dayNorth(166.0, MovementMode.VEHICLE, null, averageKmh = 600.0)
        val s = shot(flight, mid, ReplaySpeed.X60)
        assertTrue("zoom=${s.zoom}", s.zoom!! <= ReplayCinematic.framing(ReplayMotionProfile.FLIGHT).closestZoom)
        assertTrue("tilt=${s.tilt}", s.tilt <= ReplayCinematic.framing(ReplayMotionProfile.FLIGHT).movingTilt + 1e-9)
    }

    @Test
    fun `向きは進路から斜めにずらす（北へ進むなら北から少し回した向き）`() {
        val items = dayNorth(12.0, MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE)
        assertEquals(ReplayCinematic.DIAGONAL_OFFSET_DEG, bearing(items, mid)!!, 1.0)
    }

    @Test
    fun `東へ進むなら、東から少し回した向き（359度と1度をまたいでも 0〜360 に収める）`() {
        val east = trip(HOUR, (0..10).map { 35.0 to 139.0 + it * 0.01 })
        val items = listOf(visit(0, HOUR), east, visit(east.endTime, east.endTime + HOUR, lng = 139.1))
        assertEquals(90.0 + ReplayCinematic.DIAGONAL_OFFSET_DEG, bearing(items, HOUR + 5 * MINUTE)!!, 1.0)
        // 北西へ進むと 315 + 25 = 340 度（360 をまたいで回さない）
        val northWest = trip(HOUR, (0..10).map { 35.0 + it * 0.007 to 139.0 - it * 0.0086 })
        val nw = listOf(visit(0, HOUR), northWest, visit(northWest.endTime, northWest.endTime + HOUR))
        val b = bearing(nw, HOUR + 5 * MINUTE)!!
        assertTrue("b=$b", b in 330.0..350.0)
    }

    @Test
    fun `Uターンの折り返しでは向きを決めない（直前の向きを保つ）`() {
        // 5分北へ行って、同じ道を5分で戻る
        val out = (0..5).map { 35.0 + it * 0.005 to 139.0 }
        val back = (4 downTo 0).map { 35.0 + it * 0.005 to 139.0 }
        val uTurn = trip(HOUR, out + back)
        val items = listOf(visit(0, HOUR), uTurn, visit(uTurn.endTime, uTurn.endTime + HOUR))
        // 前後の範囲（両側1分）の真ん中が折り返し点なので、両端が重なる
        assertNull(bearing(items, HOUR + 5 * MINUTE))
    }

    @Test
    fun `記録が長く空いたところでは向きを決めず、空いた間をまたいで画角を決めない`() {
        val points = listOf(
            point(HOUR, 35.0), point(HOUR + MINUTE, 35.01), point(HOUR + 2 * MINUTE, 35.02),
            // 20分空いて、遠くへ飛ぶ
            point(HOUR + 22 * MINUTE, 36.0), point(HOUR + 23 * MINUTE, 36.01)
        )
        val item = TimelineItem(
            kind = TimelineItem.Kind.TRIP, startTime = HOUR, endTime = HOUR + 23 * MINUTE,
            mode = MovementMode.VEHICLE, vehicleKind = VehicleKind.ROAD_VEHICLE, locations = points
        )
        val items = listOf(visit(0, HOUR), item, visit(item.endTime, item.endTime + HOUR, lat = 36.01))
        // 空いている間
        assertNull(bearing(items, HOUR + 10 * MINUTE))
        // 空く前: 範囲は空いたところで切れるので、遠くの点まで収めようと引かない
        val window = ReplayCinematic.window(item, HOUR + 2 * MINUTE - 1, rate = 1_200.0)!!
        assertTrue(window.second <= HOUR + 2 * MINUTE)
    }

    @Test
    fun `長い移動では着く前に寄せて傾きを緩め、短い移動では寄せない`() {
        val items = dayNorth(12.0, MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE)
        val cruising = shot(items, mid)
        val arriving = shot(items, HOUR + 10 * MINUTE - 3_000)
        assertTrue("cruise=${cruising.tilt} arrive=${arriving.tilt}", arriving.tilt < cruising.tilt)
        assertTrue("cruise=${cruising.zoom} arrive=${arriving.zoom}", arriving.zoom!! >= cruising.zoom!!)

        // 1分の移動（1200倍では最短の長さまで延ばして再生する）は寄せない
        val short = listOf(visit(0, HOUR), tripNorth(HOUR, HOUR + MINUTE, 35.0, 35.007, MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE), visit(HOUR + MINUTE, 2 * HOUR, lat = 35.007))
        val replay = DayReplay.of(short, ReplaySpeed.X1200)!!
        val rate = ReplayNavigation.playRate(replay, short[1], ReplaySpeed.X1200)
        assertNull(ReplayCinematic.arrivalFraction(replay, short[1], HOUR + MINUTE - 1_000, rate))
    }

    @Test
    fun `滞在では寄って起こし、次の移動の出だしの進路へ向けておく`() {
        val east = trip(HOUR, (0..10).map { 35.0 to 139.0 + it * 0.01 })
        val items = listOf(visit(0, HOUR), east, visit(east.endTime, east.endTime + HOUR, lng = 139.1))
        val stay = shot(items, 30 * MINUTE)
        assertEquals(ReplayCinematic.STOPPED_TILT, stay.tilt, 1e-9)
        assertEquals(ReplayCinematic.STOPPED_ANCHOR, stay.anchor, 1e-9)
        assertNotNull(stay.zoom)
        assertEquals(90.0 + ReplayCinematic.DIAGONAL_OFFSET_DEG, bearing(items, 30 * MINUTE)!!, 1.0)
        // 最後の滞在（次の移動がない）は向きを決めない
        assertNull(bearing(items, east.endTime + 30 * MINUTE))
    }

    @Test
    fun `記録なしの間は縮尺を決めない`() {
        val items = listOf(visit(0, HOUR), ReplayTestData.gap(HOUR, 2 * HOUR), visit(2 * HOUR, 3 * HOUR))
        assertNull(shot(items, HOUR + 30 * MINUTE).zoom)
    }

    @Test
    fun `低い地図では傾けない`() {
        val items = dayNorth(1.3, MovementMode.WALKING)
        val replay = DayReplay.of(items, ReplaySpeed.X10)!!
        val low = ReplayViewport(400.0, 200.0, ReplayInsets(top = 30.0, bottom = 40.0))
        val s = ReplayNavigation.shot(replay, replay.frameAt(mid), ReplaySpeed.X10, ReplayViewMode.CINEMATIC, low, 20.0)
        assertEquals(0.0, s.tilt, 1e-9)
    }
}
