package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.TimelineParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.random.Random

/**
 * 速度の精度の診断（SpeedAccuracyCheck）のテスト
 *
 * 屋内のずれで出た偽の速度が今の判定の出発を早めてしまうこと、条件を変えて速度を外すと本当の出発に近づくこと、
 * ゆっくり歩く移動を消さないこと、差を数で出せることを確かめる。
 */
class SpeedAccuracyCheckTest {

    private val minute = 60_000L
    private val lat0 = 35.681236
    private val lon0 = 139.767125

    private fun point(time: Long, northM: Double, eastM: Double, accuracy: Float, speed: Float?, speedAccuracy: Float?) =
        LocationEntity(
            fixTime = time, receivedAt = time, savedAt = time,
            latitude = lat0 + northM / 111_320.0,
            longitude = lon0 + eastM / (111_320.0 * cos(Math.toRadians(lat0))),
            accuracy = accuracy, speed = speed, speedAccuracy = speedAccuracy,
            provider = LocationEntity.PROVIDER_FUSED
        )

    @Test
    fun `精度の幅に 0 が入る速度だけを、精度の悪い速度とする`() {
        assertTrue(SpeedAccuracyCheck.isUntrusted(point(0, 0.0, 0.0, 15f, 1.6f, 3f)))
        assertTrue(SpeedAccuracyCheck.isUntrusted(point(0, 0.0, 0.0, 15f, 1.0f, 1.0f)))
        assertFalse(SpeedAccuracyCheck.isUntrusted(point(0, 0.0, 0.0, 8f, 1.4f, 0.3f)))
        assertFalse("精度がない点は今までどおり使う", SpeedAccuracyCheck.isUntrusted(point(0, 0.0, 0.0, 8f, 1.4f, null)))
        assertFalse("速度がない点", SpeedAccuracyCheck.isUntrusted(point(0, 0.0, 0.0, 8f, null, 2f)))
        assertFalse("止まっている点", SpeedAccuracyCheck.isUntrusted(point(0, 0.0, 0.0, 8f, 0f, 0.5f)))
    }

    @Test
    fun `条件ごとに、信じない速度が変わる`() {
        val slowWalk = point(minute, 0.0, 66.0, 8f, 1.1f, 0.7f)
        val before = point(0, 0.0, 0.0, 8f, 1.1f, 0.3f)

        assertFalse(SpeedTrustRule.ONE_SIGMA.distrusts(slowWalk, before))
        assertTrue("精度の2倍の幅には 0 が入る", SpeedTrustRule.TWO_SIGMA.distrusts(slowWalk, before))

        val fake = point(minute, 5.0, 0.0, 15f, 1.6f, 3f)
        val moved = point(minute, 0.0, 120.0, 15f, 1.6f, 3f)
        assertTrue("位置もほとんど動いていない", SpeedTrustRule.ONE_SIGMA_STILL_POSITION.distrusts(fake, before))
        assertFalse("位置は1分で120m動いている", SpeedTrustRule.ONE_SIGMA_STILL_POSITION.distrusts(moved, before))
        assertFalse("前の点がなければ位置では分からないので使う", SpeedTrustRule.ONE_SIGMA_STILL_POSITION.distrusts(fake, null))
    }

    @Test
    fun `信じない点の速度だけを外し、ほかの値は変えない`() {
        val points = listOf(point(0, 0.0, 0.0, 15f, 1.6f, 3f), point(minute, 0.0, 10.0, 8f, 1.4f, 0.3f))

        val filtered = SpeedAccuracyCheck.withoutDistrustedSpeeds(points, SpeedTrustRule.ONE_SIGMA)

        assertNull(filtered[0].speed)
        assertEquals(points[0].copy(speed = null), filtered[0])
        assertEquals(points[1], filtered[1])
    }

    @Test
    fun `精度の付き方を数える`() {
        val points = listOf(
            point(0, 0.0, 0.0, 15f, 1.6f, 3f),
            point(1, 0.0, 0.0, 15f, 0.5f, 0.6f),
            point(2, 0.0, 0.0, 8f, 1.4f, 0.3f),
            point(3, 0.0, 0.0, 30f, 1.0f, null),
            point(4, 0.0, 0.0, 30f, null, null).copy(bearingAccuracy = 10f, verticalAccuracy = 4f)
        )

        val stats = SpeedAccuracyCheck.stats(points)

        assertEquals(5, stats.total)
        assertEquals(4, stats.withSpeed)
        assertEquals(3, stats.withSpeedAccuracy)
        assertEquals(2, stats.untrusted)
        assertEquals("動いているとみなされる速さの、精度の悪い速度", 1, stats.untrustedMoving)
        assertEquals(0.6, stats.medianSpeedAccuracy!!, 1e-6)
        assertEquals(1, stats.withBearingAccuracy)
        assertEquals(1, stats.withVerticalAccuracy)
    }

    @Test
    fun `移動を重なりで対応づけ、ずれ・消えた移動・増えた移動・移動手段の変化に分ける`() {
        fun visit(start: Long, end: Long) = SegmentOutline(SegmentOutline.Kind.VISIT, start, end)
        fun trip(start: Long, end: Long, mode: MovementMode) = SegmentOutline(SegmentOutline.Kind.TRIP, start, end, mode)
        val current = listOf(
            visit(0, 40 * minute),
            trip(40 * minute, 55 * minute, MovementMode.WALKING),
            visit(55 * minute, 70 * minute),
            trip(70 * minute, 72 * minute, MovementMode.WALKING),
            visit(72 * minute, 90 * minute),
            trip(90 * minute, 120 * minute, MovementMode.WALKING)
        )
        val variant = listOf(
            visit(0, 43 * minute),
            trip(43 * minute, 55 * minute, MovementMode.WALKING),
            visit(55 * minute, 90 * minute),
            trip(90 * minute, 120 * minute, MovementMode.VEHICLE),
            visit(120 * minute, 130 * minute),
            trip(130 * minute, 140 * minute, MovementMode.WALKING)
        )

        val delta = TimelineDelta.of(current, variant)

        assertTrue(delta.changed)
        assertEquals(3, delta.tripsBefore)
        assertEquals(3, delta.tripsAfter)
        assertEquals(listOf(trip(70 * minute, 72 * minute, MovementMode.WALKING)), delta.removedTrips)
        assertEquals(listOf(trip(130 * minute, 140 * minute, MovementMode.WALKING)), delta.addedTrips)
        assertEquals(listOf(3 * minute), delta.shifted.map { it.startShiftMs })
        assertEquals(1, delta.modeChanges)
        assertEquals(47 * minute, delta.tripMsBefore)
    }

    @Test
    fun `最も長く重なる相手を先に取らず、対応づく移動が最も多くなるように対応づける`() {
        fun trip(start: Long, end: Long) = SegmentOutline(SegmentOutline.Kind.TRIP, start, end, MovementMode.WALKING)
        // A は X と 50分・Y と 49分重なるが、A を X に取ると B の相手がなくなる
        val a = trip(0, 100 * minute)
        val b = trip(100 * minute, 200 * minute)
        val x = trip(50 * minute, 150 * minute)
        val y = trip(0, 49 * minute)

        val delta = TimelineDelta.of(listOf(a, b), listOf(x, y))

        assertEquals(listOf(a to y, b to x), delta.shifts.map { it.current to it.variant })
        assertTrue(delta.removedTrips.isEmpty())
        assertTrue(delta.addedTrips.isEmpty())
    }

    @Test
    fun `同じ判定なら差はない`() {
        val same = listOf(SegmentOutline(SegmentOutline.Kind.TRIP, 0, minute, MovementMode.WALKING))

        assertFalse(TimelineDelta.of(same, same).changed)
    }

    /**
     * 家に40分 → まだ家にいるのに屋内のずれで偽の速度（1.6m/s・精度3m/s）が3分出る → 本当に歩いて出発 → 着いた先に40分
     */
    private fun departureWithFakeSpeed(): Pair<List<LocationEntity>, Long> {
        val random = Random(2)
        val points = mutableListOf<LocationEntity>()
        var time = 0L
        repeat(40) {
            points += point(time, random.nextDouble(-10.0, 10.0), random.nextDouble(-10.0, 10.0), 15f, 0.1f, 0.5f)
            time += minute
        }
        repeat(3) { i ->
            points += point(time, 10.0 + i * 5, 0.0, 15f, 1.6f, 3f)
            time += minute
        }
        val departure = time
        var east = 0.0
        repeat(180) {
            east += 7.0
            points += point(time, 0.0, east, 8f, 1.4f, 0.3f)
            time += 5_000
        }
        repeat(40) {
            points += point(time, random.nextDouble(-10.0, 10.0), east + random.nextDouble(-10.0, 10.0), 15f, 0.1f, 0.5f)
            time += minute
        }
        return points to departure
    }

    @Test
    fun `滞在の終わりの偽の速度で早まった出発が、どの条件で速度を外しても本当の出発に近づく`() {
        val (points, departure) = departureWithFakeSpeed()
        val end = points.last().fixTime

        val result = SpeedAccuracyCheck.compare(points, emptyList(), 0, end, end + 600 * minute, TimelineParams())

        val currentTrip = result.current.single { it.kind == SegmentOutline.Kind.TRIP }
        assertTrue("今の判定は出発が早すぎる", departure - currentTrip.start >= 3 * minute)
        assertEquals("動いているとみなされる偽の速度は3点", 3, result.stats.untrustedMoving)
        for ((rule, delta) in result.variants) {
            val shift = delta.shifts.single()
            assertEquals(rule.label, MovementMode.WALKING, shift.variant.mode)
            assertTrue("${rule.label}: 出発が遅くなる", shift.startShiftMs >= 2 * minute)
            assertTrue("${rule.label}: 本当の出発に近い", abs(shift.variant.start - departure) <= 2 * minute)
            assertTrue(delta.removedTrips.isEmpty() && delta.addedTrips.isEmpty())
        }
    }

    @Test
    fun `ゆっくり歩く移動は、精度 ≥ 速度の条件ならずれないが、精度の2倍を使う厳しい条件では短くなる`() {
        // 家に30分 → 1.1m/s（速度の精度0.7m/s。精度の2倍の幅には 0 が入る）で15分歩く → 着いた先に30分
        val random = Random(3)
        val points = mutableListOf<LocationEntity>()
        var time = 0L
        repeat(30) {
            points += point(time, random.nextDouble(-10.0, 10.0), random.nextDouble(-10.0, 10.0), 15f, 0.1f, 0.5f)
            time += minute
        }
        var east = 0.0
        repeat(180) {
            east += 5.5
            points += point(time, random.nextDouble(-3.0, 3.0), east + random.nextDouble(-3.0, 3.0), 10f, 1.1f, 0.7f)
            time += 5_000
        }
        repeat(30) {
            points += point(time, random.nextDouble(-10.0, 10.0), east + random.nextDouble(-10.0, 10.0), 15f, 0.1f, 0.5f)
            time += minute
        }
        val end = points.last().fixTime

        val result = SpeedAccuracyCheck.compare(points, emptyList(), 0, end, end + 600 * minute, TimelineParams())

        assertEquals(1, result.current.count { it.kind == SegmentOutline.Kind.TRIP })
        for ((rule, delta) in result.variants) {
            assertTrue("${rule.label}: 移動は消えない", delta.removedTrips.isEmpty() && delta.tripsAfter == 1)
            assertEquals(rule.label, MovementMode.WALKING, delta.shifts.single().variant.mode)
        }
        for (rule in listOf(SpeedTrustRule.ONE_SIGMA, SpeedTrustRule.ONE_SIGMA_STILL_POSITION)) {
            assertFalse("${rule.label}: 本当の歩行の時刻は変えない", result.variants.getValue(rule).changed)
        }
        // 歩いている本当の速度まで外すので、出発が遅れ、到着が早まる（判定に入れるなら厳しい条件は使わない）
        val strict = result.variants.getValue(SpeedTrustRule.TWO_SIGMA).shifts.single()
        assertTrue("出発が遅れる: ${strict.startShiftMs}", strict.startShiftMs >= minute)
        assertTrue("到着が早まる: ${strict.endShiftMs}", strict.endShiftMs < 0)
    }

    @Test
    fun `速度の精度がない記録では、どの条件でも判定は同じ`() {
        val (points, _) = departureWithFakeSpeed()
        val withoutAccuracy = points.map { it.copy(speedAccuracy = null) }
        val end = points.last().fixTime

        val result = SpeedAccuracyCheck.compare(withoutAccuracy, emptyList(), 0, end, end + 600 * minute, TimelineParams())

        assertTrue(result.variants.values.none { it.changed })
        assertEquals(0, result.stats.withSpeedAccuracy)
    }

    @Test
    fun `却下した点も、保存時の判定ごとに速度の精度の付き方を数える`() {
        val fastIssue = """[{"type":"FAST_MOVEMENT_CONFIRMED","actual":90.0,"threshold":83.3,"unit":"m/s"}]"""
        val points = listOf(
            point(0, 0.0, 0.0, 8f, 1.4f, 0.3f),
            point(1, 0.0, 0.0, 8f, 70f, 2f).copy(issuesJson = fastIssue),
            point(2, 0.0, 0.0, 8f, 1.5f, 3f).copy(issuesJson = fastIssue),
            point(3, 0.0, 0.0, 30f, 40f, 1f).copy(isAdopted = false, rejectReason = "WARP"),
            point(4, 0.0, 0.0, 30f, 1.2f, 2f).copy(isAdopted = false, rejectReason = "WARP"),
            point(5, 0.0, 0.0, 200f, null, null).copy(isAdopted = false, rejectReason = "POOR_ACCURACY")
        )

        val raw = SpeedAccuracyCheck.rawAnalysis(points)

        assertEquals(listOf(null, "POOR_ACCURACY", "WARP"), raw.groups.map { it.reason })
        val warp = raw.groups.single { it.reason == "WARP" }
        assertEquals(2, warp.count)
        assertEquals("速度が動きを裏付けるワープの却下", 1, warp.trustedMoving)
        assertEquals(1, warp.untrustedMoving)
        assertEquals(2, raw.fastConfirmed)
        assertEquals("精度の悪い速度で裏付けた採用", 1, raw.fastConfirmedUntrusted)
    }
}
