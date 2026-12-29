package com.harugon.trode.timeline

import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.TimelineItemEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 1秒ごとに測った点の間引きと、経路への戻し方 */
class DenseFixesTest {

    private val t0 = 1_700_000_000_000L
    private val mPerLat = 111_320.0
    private val mPerLng = mPerLat * cos(Math.toRadians(35.0))

    /** [t] 秒の点（x: 東へ、y: 北へ、m） */
    private fun point(t: Double, x: Double, y: Double = 0.0) = LocationEntity(
        fixTime = t0 + (t * 1000).toLong(), receivedAt = 0, savedAt = 0, latitude = 35.0 + y / mPerLat, longitude = 139.0 + x / mPerLng,
        accuracy = 5f, provider = "GPS"
    )

    private fun seconds(points: List<LocationEntity>) = points.map { (it.fixTime - t0) / 1000.0 }

    @Test
    fun `3秒・5秒ごとの記録は、近い時刻の点が混ざっていても間引かない`() {
        val every3 = (0..100).map { point(it * 3.0, it * 45.0) }
        assertSame(every3, DenseFixes.thin(every3))
        assertSame(every3, DenseFixes.restore(every3, every3))
        assertNull(DenseFixes.varianceFactors(every3))
        // ほかのアプリの測位で、1〜2秒の間隔が何回か続いた
        val mixed = (listOf(0.0, 3.0, 4.0, 5.0, 6.5, 7.5, 12.0, 13.0, 17.0)).map { point(it, it * 15) }
        assertSame(mixed, DenseFixes.thin(mixed))
    }

    @Test
    fun `1秒ごとのところだけを3秒ごとにし、前後の点と、途切れる直前の点は残す`() {
        // 0〜9秒は3秒ごと、9〜20秒は1秒ごと、トンネルで途切れて 60秒から3秒ごと
        val times = listOf(0, 3, 6) + (9..20) + listOf(60, 63, 66)
        val points = times.map { point(it.toDouble(), it * 15.0) }
        assertEquals(listOf(0, 3, 6, 9, 12, 15, 18, 20, 60, 63, 66).map { it.toDouble() }, seconds(DenseFixes.thin(points)))
    }

    @Test
    fun `記録中は、3秒たつまで計算し直すきっかけが変わらない`() {
        fun thinned(last: Int) = DenseFixes.settled((0..last).map { point(it.toDouble(), it * 15.0) })
        assertEquals(thinned(30), thinned(31))
        assertEquals(thinned(30), thinned(32))
        assertEquals(thinned(30).size + 1, thinned(33).size)
    }

    @Test
    fun `判定で除いた点と、線から離れた点は戻さない`() {
        val points = (0..30).map { t ->
            when (t) {
                // 判定に使わない時刻の点だけが横へ跳んだ
                10 -> point(10.0, 150.0, 80.0)
                else -> point(t.toDouble(), t * 15.0)
            }
        }
        val judged = DenseFixes.thin(points)
        assertEquals((0..30).filter { it != 10 }.map { it.toDouble() }, seconds(DenseFixes.restore(judged, points)))
        // 15秒の点を外れ点として除いたら、その前後（12〜18秒）には戻さない
        val removed = judged.filter { seconds(listOf(it)).single() != 15.0 }
        assertEquals((0..30).filter { it != 10 && it !in 13..17 }.map { it.toDouble() }, seconds(DenseFixes.restore(removed, points)))
    }

    @Test
    fun `平滑化の係数は、1秒ごとのところだけ約3になる`() {
        val points = (listOf(0, 3, 6) + (9..20)).map { point(it.toDouble(), it * 15.0) }
        val factors = DenseFixes.varianceFactors(points)!!
        assertEquals(listOf(1.0, 1.0, 1.0), factors.take(3))
        assertTrue(factors.drop(3).all { it in 2.9..3.1 })
    }

    // ── タイムラインを通した確認 ──

    /** 10分いて、曲がりくねった道を10分走り、10分いる（[step] 秒ごとに測る。止まっている間は1分ごと） */
    private fun day(step: Int, noise: (Int) -> Double = { 0.0 }): List<LocationEntity> {
        val stay1 = (0 until 600 step 60).map { point(it.toDouble(), 0.0) }
        val drive = (600..1200 step step).map { t ->
            val s = (t - 600) * 12.0
            point(t.toDouble(), s + noise(t), 60 * sin(s / 240 * 2 * PI))
        }
        val stay2 = (1260..1800 step 60).map { point(it.toDouble(), 7200.0) }
        return stay1 + drive + stay2
    }

    private fun build(points: List<LocationEntity>, smoothing: Boolean = true) = TimelineEngine.build(
        points,
        // 走っている間は、行動認識も車を知らせる
        (600L..1200L step 60).map {
            ActivityEntity(
                eventId = "e", detectedAt = t0 + it * 1000, receivedAt = 0, savedAt = 0,
                mostType = ActivityEntity.TYPE_IN_VEHICLE, mostConfidence = 90, source = ActivityEntity.SOURCE_AR_UPDATES
            )
        },
        t0, t0 + 1_800_000L, t0 + 1_800_000L, TimelineParams(smoothing = smoothing)
    )

    @Test
    fun `1秒ごとに測っても、3秒ごとに測ったときと同じ区間・手段・距離になり、経路だけが細かくなる`() {
        val dense = build(day(1))
        val sparse = build(day(3))
        assertEquals(sparse.map { it::class }, dense.map { it::class })
        assertEquals(sparse.map { it.startTime to it.endTime }, dense.map { it.startTime to it.endTime })
        val a = sparse.filterIsInstance<TripSegment>().single()
        val b = dense.filterIsInstance<TripSegment>().single()
        assertEquals(a.mode, b.mode)
        assertEquals(a.distanceMeters, b.distanceMeters, a.distanceMeters * 0.01)
        assertEquals(a.maxSpeedMps, b.maxSpeedMps, 0.5)
        assertTrue("${a.points.size} → ${b.points.size}", b.points.size > a.points.size * 2.5)
    }

    @Test
    fun `続けて跳んだ点は、1秒ごとに測っていても経路に入らない`() {
        // 900〜904秒の5点が、道から 400m 離れた（1秒ごとの点のまま調べると、続けて3点までしか除けない）
        val jumped = day(1).map {
            val t = ((it.fixTime - t0) / 1000).toInt()
            if (t in 900..904) it.copy(latitude = it.latitude + 400 / mPerLat) else it
        }
        val trip = build(jumped, smoothing = false).filterIsInstance<TripSegment>().single()
        assertTrue(trip.points.all { it.latitude < 35.0 + 100 / mPerLat })
    }

    @Test
    fun `確定した日の描き直しも、作ったときと同じ経路になる`() {
        val points = day(1)
        val trip = build(points).filterIsInstance<TripSegment>().single()
        val item = TimelineItemEntity(
            dayStart = t0, kind = TimelineItemEntity.KIND_TRIP, startTime = trip.startTime, endTime = trip.endTime,
            mode = trip.mode.name, distanceMeters = trip.distanceMeters
        )
        val drawn = TimelineSnapshot.render(listOf(item), points, TimelineParams(), emptyMap()).single().segment as TripSegment
        assertEquals(trip.points.map { Triple(it.fixTime, it.latitude, it.longitude) }, drawn.points.map { Triple(it.fixTime, it.latitude, it.longitude) })
    }

    @Test
    fun `1秒ごとに測っている途中で記録が終わっても、最後の点まで経路に残る`() {
        // 600〜1202秒を走り、そこで記録をやめた（3秒ごとに残すと 1200秒が最後になる）
        val points = day(1).filter { it.fixTime < t0 + 1_200_000L } + (1200..1202).map { point(it.toDouble(), (it - 600) * 12.0) }
        val judged = DenseFixes.thin(points)
        assertEquals(points.last(), judged.last())
        assertEquals(points, DenseFixes.restore(judged, points))
        val trip = build(points).filterIsInstance<TripSegment>().single()
        assertEquals(points.last().fixTime, trip.endTime)
        assertEquals(points.takeLast(3).map { it.fixTime }, trip.points.takeLast(3).map { it.fixTime })
    }
}
