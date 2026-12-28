package com.harugon.trode.ui.replay

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.DayReplay
import com.harugon.trode.ui.ReplaySpeed
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.replay.ReplayTestData.phone
import com.harugon.trode.ui.replay.ReplayTestData.visit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos

/**
 * ナビの動き（進む向き・曲がり角での減速・なめらかな経路・案内）
 */
class ReplayTrackTest {
    private val start = 3_600_000L

    /** 始点から東へ [x]m・北へ [y]m の点（[t] 秒後） */
    private fun at(t: Double, x: Double, y: Double, bearing: Float? = null, error: Float? = null, speed: Float? = null) = LocationEntity(
        fixTime = start + (t * 1000).toLong(), receivedAt = 0, savedAt = 0,
        latitude = 35.0 + y / 111_320.0, longitude = 139.0 + x / (111_320.0 * cos(Math.toRadians(35.0))),
        accuracy = 5f, provider = "GPS", bearing = bearing, bearingAccuracy = error, speed = speed
    )

    private fun trip(points: List<LocationEntity>, mode: MovementMode = MovementMode.VEHICLE) = TimelineItem(
        kind = TimelineItem.Kind.TRIP, startTime = points.first().fixTime, endTime = points.last().fixTime,
        mode = mode, vehicleKind = VehicleKind.ROAD_VEHICLE.takeIf { mode == MovementMode.VEHICLE }, locations = points
    )

    /** 時速50km ほど（14m/s）で北へ 1.4km 走り、右へ直角に曲がって東へ 1.4km 走る車（2秒ごとの点） */
    private val corner = trip((0..100).map { i ->
        val d = i * 28.0
        if (d <= 1_400) at(i * 2.0, 0.0, d) else at(i * 2.0, d - 1_400, 1_400.0)
    })

    private fun day(trip: TimelineItem) = listOf(visit(0, start), trip, visit(trip.endTime, trip.endTime + 3_600_000))

    @Test
    fun `曲がる手前では直進の向きのまま、角でちょうど半分、過ぎたら曲がった先を向く`() {
        val track = ReplayTrack.of(corner)
        assertEquals(0.0, ReplayCameraPolicy.shortestDelta(0.0, track.headingAt(start + 96_000, 21.0)!!), 1.0)
        assertEquals(45.0, track.headingAt(start + 100_000, 21.0)!!, 2.0)
        assertEquals(90.0, track.headingAt(start + 104_000, 21.0)!!, 1.0)
    }

    @Test
    fun `信号待ちの間は、止まる前の向きを保つ`() {
        val stop = trip((0..20).map { at(it * 2.0, 28.0 * it, 0.0) } + (21..60).map { at(it * 2.0, 560.0, 0.0) } + (61..80).map { at(it * 2.0, 560.0 + 28.0 * (it - 60), 0.0) })
        val track = ReplayTrack.of(stop)
        (40..120 step 5).forEach { assertEquals(90.0, track.headingAt(start + it * 1_000L, 21.0)!!, 0.5) }
    }

    @Test
    fun `精度のよい移動方位は混ぜ、精度の悪い・遅い・食い違う方位は使わない`() {
        fun heading(bearing: Float, error: Float, speed: Float) =
            ReplayTrack.of(trip((0..20).map { at(it * 2.0, 0.0, 28.0 * it, bearing, error, speed) })).headingAt(start + 20_000, 21.0)!!
        assertTrue(heading(10f, 3f, 14f) in 3.0..6.0)
        listOf(heading(10f, 40f, 14f), heading(10f, 3f, 1f), heading(120f, 3f, 14f)).forEach {
            assertEquals(0.0, ReplayCameraPolicy.shortestDelta(0.0, it), 0.5)
        }
    }

    @Test
    fun `長く空いた間は、空く前の向きを保ち、動いていなければ決めない`() {
        val sparse = trip((0..10).map { at(it * 2.0, 0.0, 28.0 * it) } + (0..10).map { at(1_000 + it * 2.0, 5_000.0 + 28.0 * it, 280.0) })
        val track = ReplayTrack.of(sparse)
        assertEquals(0.0, ReplayCameraPolicy.shortestDelta(0.0, track.headingAt(start + 500_000, 21.0)!!), 0.5)
        assertEquals(90.0, track.headingAt(start + 1_010_000, 21.0)!!, 0.5)
        assertNull(ReplayTrack.of(trip((0..10).map { at(it * 2.0, 0.0, 0.0) })).headingAt(start + 10_000, 21.0))
    }

    @Test
    fun `直進は選んだ倍率のまま、曲がり角と出発・到着はゆっくり進む`() {
        val replay = DayReplay.of(day(corner), ReplaySpeed.X60, paced = true)!!
        assertEquals(60.0, replay.rateAt(start + 60_000), 6.0)
        assertTrue("角=${replay.rateAt(start + 100_000)}", replay.rateAt(start + 100_000) < 15.0)
        assertTrue(replay.rateAt(start) < 30.0)
        assertTrue(replay.rateAt(corner.endTime - 1) < 30.0)
        // 再生の位置と実際の時刻は、速さが変わっても行き来できる
        for (t in start..corner.endTime step 1_777) {
            assertTrue(abs(replay.timeAt(replay.progressOf(t)) - t) <= 1)
        }
        // 1倍より遅くはしない
        val real = DayReplay.of(day(corner), ReplaySpeed.X1, paced = true)!!
        val plain = DayReplay.of(day(corner), ReplaySpeed.X1)!!
        assertEquals(plain.totalPlayMs, real.totalPlayMs, 1.0)
    }

    @Test
    fun `曲がりくねった道でも、再生の長さは3倍まで`() {
        val zigzag = trip((0..200).map { at(it * 2.0, if (it % 2 == 0) 0.0 else 40.0, it * 20.0) })
        val plain = DayReplay.playLength(zigzag, ReplaySpeed.X60)
        assertTrue(ReplayPacing.of(zigzag, plain).last() <= plain * ReplayPacing.MAX_STRETCH + 1)
    }

    @Test
    fun `10倍でも60倍でも、カメラは曲がり角で矢印から大きく遅れない`() {
        listOf(ReplaySpeed.X10, ReplaySpeed.X60).forEach { speed ->
            val replay = DayReplay.of(ReplaySmoothPath.of(day(corner)), speed, paced = true)!!
            val tracker = ReplayCameraTracker()
            var progress = replay.progressOf(start + 40_000)
            var now = 0L
            var worst = 0.0
            var bearing = 0.0
            while (replay.timeAt(progress) < start + 160_000) {
                val time = replay.timeAt(progress)
                val input = ReplayCameraInput(replay, time, true, false, speed, ReplayViewMode.NAVIGATION, true, true, 1, 1)
                val current = ReplayCameraPose(35.0, 139.0, 16.0, 0.0, 0.0, 0.5)
                tracker.step(input, now, phone, current, null, 20.0)?.let { bearing = it.bearing }
                val arrow = ReplayNavigation.arrowHeading(replay, replay.frameAt(time))!!
                if (now > 500) worst = maxOf(worst, abs(ReplayCameraPolicy.shortestDelta(bearing, arrow)))
                // 角のずっと手前では、まだ曲がり始めない
                if (now > 500 && time < start + 92_000) assertEquals(0.0, ReplayCameraPolicy.shortestDelta(0.0, bearing), 2.0)
                progress += 16
                now += 16
            }
            assertTrue("$speed: カメラと矢印の差 $worst 度", worst < 25.0)
            assertEquals(90.0, bearing, 2.0)
        }
    }

    @Test
    fun `曲線は記録した点を通り、直線から離れすぎない。まっすぐなところと記録の点は変えない`() {
        val smooth = ReplaySmoothPath.of(listOf(corner)).single()
        val times = smooth.locations.associateBy { it.fixTime }
        corner.locations.forEach { assertEquals(it, times[it.fixTime]) }
        assertTrue("曲がり角に点を足す", smooth.locations.size > corner.locations.size)
        assertTrue("まっすぐなところには足さない", smooth.locations.size < corner.locations.size + 30)
        assertEquals(smooth.locations.map { it.fixTime }.sorted().distinct(), smooth.locations.map { it.fixTime })
        val plain = DayReplay.of(listOf(corner), ReplaySpeed.X10)!!
        smooth.locations.forEach { p ->
            val q = plain.frameAt(p.fixTime).position!!
            assertTrue(GeoMath.distance(p.latitude, p.longitude, q.latitude, q.longitude) <= ReplaySmoothPath.MAX_OFFSET_M + 0.1)
        }
        // 距離や速さの数字は、もとの点から測る
        assertSame(corner.locations, smooth.measuredLocations)
    }

    @Test
    fun `止まっている間の点は1か所にまとめ、線路に乗せた電車はそのまま使う`() {
        val jitter = (0..20).map { at(it * 2.0, if (it % 2 == 0) 0.0 else 4.0, 0.0) } + (21..30).map { at(it * 2.0, 28.0 * (it - 20), 0.0) }
        val merged = ReplaySmoothPath.mergeStops(jitter)
        assertEquals(jitter.size, merged.size)
        assertEquals(1, merged.take(21).map { it.latitude to it.longitude }.distinct().size)
        val rail = corner.copy(recordedLocations = corner.locations.take(5))
        assertSame(rail, ReplaySmoothPath.of(listOf(rail)).single())
    }

    @Test
    fun `次の曲がり角を左右と距離で案内し、過ぎたら着く場所までの距離にする`() {
        val items = day(corner)
        val replay = DayReplay.of(items, ReplaySpeed.X10)!!
        val guide = ReplayGuide(replay.items)
        assertEquals(ReplayGuidance.Kind.ARRIVE, guide.at(replay.frameAt(start + 20_000))!!.kind)
        val before = guide.at(replay.frameAt(start + 80_000))!!
        assertEquals(ReplayGuidance.Kind.RIGHT, before.kind)
        assertEquals("300m先 右へ", before.text)
        val after = guide.at(replay.frameAt(start + 120_000))!!
        assertEquals("場所35.0まで 1.1km", after.text)
        assertNull(guide.at(replay.frameAt(start - 1_000)))
        // 左へ曲がる
        val left = trip(corner.locations.map { it.copy(longitude = 278.0 - it.longitude) })
        assertTrue(ReplayTrack.of(left).turns(20.0).single().degrees < -80)
    }

    @Test
    fun `距離は近いほど細かく丸める`() {
        assertEquals("80m", ReplayGuide.distanceText(82.0))
        assertEquals("350m", ReplayGuide.distanceText(340.0))
        assertEquals("1.2km", ReplayGuide.distanceText(1_234.0))
    }
}
