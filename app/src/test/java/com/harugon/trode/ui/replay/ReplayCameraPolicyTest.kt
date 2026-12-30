package com.harugon.trode.ui.replay

import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.VehicleKind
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * リプレイのカメラの決め方（縮尺・向き・傾き・余白・全体表示）
 */
class ReplayCameraPolicyTest {

    @Test
    fun `縮尺の基準は移動手段と乗り物で決め、記録なしは決めない`() {
        assertEquals(18.0, ReplayCameraPolicy.baseZoom(visit(0, HOUR))!!, 0.0)
        assertEquals(18.0, ReplayCameraPolicy.baseZoom(tripNorth(0, HOUR, 35.0, 35.01))!!, 0.0)
        assertEquals(17.0, ReplayCameraPolicy.baseZoom(tripNorth(0, HOUR, 35.0, 35.01, MovementMode.BICYCLE))!!, 0.0)
        assertEquals(16.0, ReplayCameraPolicy.baseZoom(tripNorth(0, HOUR, 35.0, 35.1, MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE))!!, 0.0)
        assertEquals(14.5, ReplayCameraPolicy.baseZoom(tripNorth(0, HOUR, 35.0, 35.5, MovementMode.VEHICLE, VehicleKind.TRAIN))!!, 0.0)
        assertEquals(15.5, ReplayCameraPolicy.baseZoom(tripNorth(0, HOUR, 35.0, 35.5, MovementMode.VEHICLE))!!, 0.0)
        assertEquals(16.5, ReplayCameraPolicy.baseZoom(tripNorth(0, HOUR, 35.0, 35.5, mode = null))!!, 0.0)
        // 飛行機の手段はないので、平均の速さで見分ける
        assertEquals(9.0, ReplayCameraPolicy.baseZoom(tripNorth(0, HOUR, 35.0, 40.0, MovementMode.VEHICLE, averageSpeedKmh = 600.0))!!, 0.0)
        assertNull(ReplayCameraPolicy.baseZoom(gap(0, HOUR)))
    }

    @Test
    fun `速い倍率ほど広く見せる`() {
        assertEquals(0.0, ReplayCameraPolicy.speedZoomOffset(ReplaySpeed.X60), 0.0)
        assertEquals(-0.5, ReplayCameraPolicy.speedZoomOffset(ReplaySpeed.X300), 0.0)
        assertEquals(-1.5, ReplayCameraPolicy.speedZoomOffset(ReplaySpeed.X1200), 0.0)
    }

    @Test
    fun `縮尺はスタイルの上限と地図の下限に収める`() {
        // 国土地理院は 17 まで
        assertEquals(17.0, ReplayCameraPolicy.clampZoom(18.5, maxZoom = 17.0), 0.0)
        assertEquals(ReplayCameraPolicy.MIN_ZOOM, ReplayCameraPolicy.clampZoom(1.0, maxZoom = 20.0), 0.0)
    }

    @Test
    fun `進む向きは経路を先へたどった点への方角にする`() {
        val north = tripNorth(0, 10 * MINUTE, 35.0, 35.01)
        assertEquals(0.0, ReplayCameraPolicy.headingAt(north, 5 * MINUTE + 30_000)!!, 0.5)
        val east = TimelineItem(
            kind = TimelineItem.Kind.TRIP, startTime = 0, endTime = 10 * MINUTE, mode = MovementMode.WALKING,
            locations = (0..10).map { point(it * MINUTE, 35.0, 139.0 + it * 0.001) }
        )
        assertEquals(90.0, ReplayCameraPolicy.headingAt(east, 3 * MINUTE)!!, 0.5)
        // 終わり近くで先がなければ、後ろからの方角
        assertEquals(90.0, ReplayCameraPolicy.headingAt(east, 10 * MINUTE - 1)!!, 0.5)
    }

    @Test
    fun `止まっている・点の間が長く空いたところでは向きを決めない`() {
        val still = TimelineItem(
            kind = TimelineItem.Kind.TRIP, startTime = 0, endTime = 10 * MINUTE, mode = MovementMode.WALKING,
            locations = (0..10).map { point(it * MINUTE, 35.0, 139.0 + it * 0.000001) }
        )
        assertNull(ReplayCameraPolicy.headingAt(still, 5 * MINUTE))
        val sparse = TimelineItem(
            kind = TimelineItem.Kind.TRIP, startTime = 0, endTime = 20 * MINUTE, mode = MovementMode.VEHICLE,
            locations = listOf(point(0, 35.0), point(20 * MINUTE, 35.1))
        )
        assertNull(ReplayCameraPolicy.headingAt(sparse, 10 * MINUTE))
        assertTrue(ReplayCameraPolicy.isSparseAt(sparse, 10 * MINUTE))
        assertNull(ReplayCameraPolicy.headingAt(visit(0, HOUR), 10 * MINUTE))
    }

    @Test
    fun `角度は近い方へ回る`() {
        assertEquals(2.0, ReplayCameraPolicy.shortestDelta(359.0, 1.0), 1e-9)
        assertEquals(-2.0, ReplayCameraPolicy.shortestDelta(1.0, 359.0), 1e-9)
        assertEquals(1.0, ReplayCameraPolicy.normalizeAngle(361.0), 1e-9)
        assertEquals(359.0, ReplayCameraPolicy.normalizeAngle(-1.0), 1e-9)
    }

    @Test
    fun `ナビだけ傾けられ、低い地図では傾きの上限を下げる`() {
        assertEquals(ReplayCameraPolicy.MAX_NAVIGATION_TILT, ReplayCameraPolicy.tiltFor(ReplayViewMode.NAVIGATION, phone), 0.0)
        assertEquals(0.0, ReplayCameraPolicy.tiltFor(ReplayViewMode.FOLLOW_2D, phone), 0.0)
        assertEquals(0.0, ReplayCameraPolicy.tiltFor(ReplayViewMode.OVERVIEW, phone), 0.0)
        val landscape = ReplayViewport(860.0, 400.0, ReplayInsets(top = 72.0, bottom = 140.0))
        assertEquals(25.0, ReplayCameraPolicy.tiltFor(ReplayViewMode.NAVIGATION, landscape), 0.0)
        val tiny = ReplayViewport(860.0, 360.0, ReplayInsets(top = 72.0, bottom = 140.0))
        assertEquals(0.0, ReplayCameraPolicy.tiltFor(ReplayViewMode.NAVIGATION, tiny), 0.0)
    }

    @Test
    fun `余白は見えている範囲の中の決めた高さに印を置く`() {
        val padding = ReplayCameraPolicy.padding(phone, 0.65)
        // 余白を除いた範囲の中心 = 見出しの下から、見えている高さの 65%
        val center = padding.top + (phone.heightDp - padding.top - padding.bottom) / 2
        assertEquals(72.0 + 0.65 * phone.visibleHeight, center, 1e-6)
        assertTrue(padding.top >= 0 && padding.bottom >= 0 && padding.top + padding.bottom < phone.heightDp)

        val middle = ReplayCameraPolicy.padding(phone, 0.5)
        assertEquals(72.0 + 0.5 * phone.visibleHeight, middle.top + (phone.heightDp - middle.top - middle.bottom) / 2, 1e-6)

        // 上に寄せるときは下の余白を増やす
        val high = ReplayCameraPolicy.padding(ReplayViewport(400.0, 800.0, ReplayInsets(top = 0.0, bottom = 0.0)), 0.2)
        assertEquals(0.0, high.top, 1e-9)
        assertEquals(800.0 - 2 * 160.0, high.bottom, 1e-9)

        // 隠れる部分が地図より大きいときは余白をなくす
        val broken = ReplayCameraPolicy.padding(ReplayViewport(400.0, 200.0, ReplayInsets(top = 150.0, bottom = 150.0)), 0.5)
        assertEquals(0.0, broken.top, 0.0)
        assertEquals(0.0, broken.bottom, 0.0)
    }

    @Test
    fun `全体表示は1日の範囲を見えている範囲に収める`() {
        val bounds = ReplayBounds(south = 35.0, west = 139.0, north = 35.02, east = 139.01)
        val pose = ReplayCameraPolicy.overviewPose(bounds, phone, maxZoom = 20.0)!!
        assertEquals(35.01, pose.latitude, 1e-4)
        assertEquals(139.005, pose.longitude, 1e-9)
        assertEquals(0.0, pose.bearing, 0.0)
        assertEquals(0.0, pose.tilt, 0.0)
        // 南北 2.2km が、見えている高さから端の余白を除いた幅に収まる
        val meters = 0.02 * 111_195.0
        val usable = phone.visibleHeight - 2 * ReplayCameraPolicy.OVERVIEW_EDGE_DP
        assertTrue(meters / ReplayCameraPolicy.metersPerDp(35.01, pose.zoom) <= usable + 1.0)
        assertTrue(meters / ReplayCameraPolicy.metersPerDp(35.01, pose.zoom) >= usable * 0.95)
        // 1か所だけなら決めた縮尺
        val single = ReplayCameraPolicy.overviewPose(ReplayBounds(35.0, 139.0, 35.0, 139.0), phone, maxZoom = 17.0)!!
        assertEquals(ReplayCameraPolicy.SINGLE_POINT_ZOOM, single.zoom, 0.0)
        assertNull(ReplayCameraPolicy.overviewPose(null, phone, 20.0))
        assertNotNull(ReplayBounds.of(listOf(35.0, 35.1), listOf(139.0, 139.2)))
        assertNull(ReplayBounds.of(emptyList(), emptyList()))
    }

    @Test
    fun `時刻より後の最初の点を探す（同じ時刻の点は越える）`() {
        val points = listOf(point(10, 35.0), point(20, 35.0), point(20, 35.0), point(30, 35.0))
        assertEquals(0, ReplayCameraPolicy.indexAfter(points, 5))
        assertEquals(1, ReplayCameraPolicy.indexAfter(points, 10))
        assertEquals(3, ReplayCameraPolicy.indexAfter(points, 20))
        assertEquals(4, ReplayCameraPolicy.indexAfter(points, 30))
        assertEquals(0, ReplayCameraPolicy.indexAfter(emptyList(), 30))
    }

    @Test
    fun `シネマもナビと同じく傾け、全体と2Dは傾けない`() {
        assertEquals(ReplayCameraPolicy.MAX_NAVIGATION_TILT, ReplayCameraPolicy.tiltFor(ReplayViewMode.CINEMATIC, ReplayTestData.phone), 1e-9)
        assertEquals(0.0, ReplayCameraPolicy.tiltFor(ReplayViewMode.FOLLOW_2D, ReplayTestData.phone), 1e-9)
        assertEquals(0.0, ReplayCameraPolicy.tiltFor(ReplayViewMode.OVERVIEW, ReplayTestData.phone), 1e-9)
    }

    @Test
    fun `見せ方の能力（傾き・向き・建物）`() {
        assertEquals(ReplayViewMode.Bearing.COURSE, ReplayViewMode.CINEMATIC.bearing)
        assertEquals(ReplayViewMode.Bearing.HEADING, ReplayViewMode.NAVIGATION.bearing)
        assertEquals(ReplayViewMode.Bearing.NORTH, ReplayViewMode.FOLLOW_2D.bearing)
        assertTrue(ReplayViewMode.CINEMATIC.showsBuildings && ReplayViewMode.NAVIGATION.showsBuildings)
        assertTrue(!ReplayViewMode.FOLLOW_2D.showsBuildings && !ReplayViewMode.OVERVIEW.showsBuildings)
        assertTrue(ReplayViewMode.CINEMATIC.follows)
        // 保存する値は変えない。シネマは cinematic、知らない値はナビ
        assertEquals(ReplayViewMode.CINEMATIC, ReplayViewMode.fromKey("cinematic"))
        assertEquals(ReplayViewMode.NAVIGATION, ReplayViewMode.fromKey("unknown"))
        assertEquals(listOf("overview", "follow_2d", "navigation", "cinematic"), ReplayViewMode.entries.map { it.key })
    }

    @Test
    fun `日付変更線の全体表示は世界一周せず経路を囲む`() {
        val bounds = ReplayBounds.of(listOf(35.0, 35.001), listOf(179.999, -179.999))!!
        assertTrue(bounds.east - bounds.west < 0.003)
        val pose = ReplayCameraPolicy.overviewPose(bounds, ReplayViewport(400.0, 800.0), 19.0)!!
        assertTrue(kotlin.math.abs(pose.longitude) > 179.99)
        assertTrue(pose.zoom > 12.0)
    }

}
