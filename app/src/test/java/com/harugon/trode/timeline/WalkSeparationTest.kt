package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.StepSampleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** 近所の散歩を滞在から分ける（合成データ） */
class WalkSeparationTest {

    private val minute = 60_000L
    private val start = 1_700_000_000_000L

    private fun lat(north: Double) = 35.0 + north / 111_320.0
    private fun lon(east: Double) = 135.0 + east / (111_320.0 * cos(Math.toRadians(35.0)))

    /** 5秒ごとの位置と10秒ごとの歩数を積み上げる */
    private inner class Day {
        val points = mutableListOf<LocationEntity>()
        val steps = mutableListOf<StepSampleEntity>()
        var time = start
        private var counted = 0.0
        private var east = 0.0

        init {
            sample()
        }

        private fun sample() {
            steps += StepSampleEntity(time = time, elapsedMs = time - start + minute, receivedAt = time, steps = counted.toLong(), sessionId = 1)
        }

        /** [offset] は測位だけが北へずれる距離、[speed] は測位の速さ（指定しなければ動いた速さ） */
        fun go(minutes: Double, toEast: Double = east, cadence: Double = 0.0, offset: Double = 0.0, accuracy: Float = 10f, speed: Float? = null): Day {
            val count = (minutes * 12).toInt()
            val from = east
            for (i in 1..count) {
                time += 5_000
                counted += cadence / 12
                east = from + (toEast - from) * i / count
                points += LocationEntity(
                    fixTime = time, receivedAt = time, savedAt = time, latitude = lat(offset + sin(points.size * 0.7) * 3), longitude = lon(east),
                    accuracy = accuracy, speed = speed ?: (abs(toEast - from) / (minutes * 60)).toFloat(), provider = LocationEntity.PROVIDER_FUSED
                )
                if (i % 2 == 0) sample()
            }
            return this
        }

        fun build(withSteps: Boolean = true, walks: Boolean = true, wifi: WifiEvidence? = null, decisions: StayDecisions? = null) = TimelineEngine.build(
            points, emptyList(), start, time, time,
            steps = if (withSteps) StepEvidence(steps, recordedBefore = false) else null, wifi = wifi, walks = walks, decisions = decisions
        )
    }

    private fun List<TimelineSegment>.visits() = filterIsInstance<VisitSegment>()
    private fun at(ms: Long) = (ms - start) / minute.toDouble()

    /** 家に60分 → 200m 先まで歩いて戻る（10分）→ 家に60分 */
    private fun dogWalk() = Day().go(60.0).go(5.0, toEast = 200.0, cadence = 95.0, speed = 1.1f).go(5.0, toEast = 0.0, cadence = 95.0, speed = 1.1f).go(60.0)

    @Test
    fun `近所を歩いて戻った時間は、滞在に含めず徒歩として残す`() {
        for (withSteps in listOf(true, false)) {
            val segments = dogWalk().build(withSteps)
            assertEquals("歩数 $withSteps: $segments".take(300), 3, segments.size)
            val walk = segments[1] as TripSegment
            assertEquals(MovementMode.WALKING, walk.mode)
            assertEquals(60.0, at(walk.startTime), 1.0)
            assertEquals(70.0, at(walk.endTime), 1.0)
            assertEquals(400.0, walk.distanceMeters, 60.0)
        }
    }

    @Test
    fun `前の判定では、散歩が消えて1つの滞在だった`() {
        assertEquals(1, dogWalk().build(walks = false).size)
    }

    @Test
    fun `途中で家の近くを通っても、1つの散歩とする`() {
        val segments = Day().go(60.0)
            .go(4.0, toEast = 200.0, cadence = 95.0, speed = 1.0f).go(8.0, toEast = -200.0, cadence = 95.0, speed = 1.0f).go(4.0, toEast = 0.0, cadence = 95.0, speed = 1.0f)
            .go(60.0).build()
        assertEquals(2, segments.visits().size)
        assertTrue(segments.filterIsInstance<TripSegment>().sumOf { it.durationMs } > 14 * minute)
    }

    @Test
    fun `位置のずれでは分けない`() {
        fun drifted(cadence: Double, speed: Float) = Day().go(60.0).go(10.0, offset = 90.0, cadence = cadence, speed = speed).go(60.0)
        assertEquals("動いていない", 1, drifted(0.0, 0f).build().size)
        assertEquals("歩数がなくても", 1, drifted(0.0, 0f).build(withSteps = false).size)
        assertEquals("偽の速度が付いても、歩いていなければ", 1, drifted(0.0, 1.2f).build().size)
        assertEquals("家の中を歩き回っていても", 1, drifted(60.0, 0f).build().size)
    }

    @Test
    fun `いつもずれる場所では、ずれの癖を使うと偽の滞在ができない`() {
        val day = Day().go(60.0).go(10.0, offset = 130.0).go(60.0)
        assertEquals("癖を使わなければ、ずれた所にも滞在ができる", 3, day.build().visits().size)
        val samples = (1..2).map { n ->
            val other = Day().go(20.0, offset = 130.0).go(60.0)
            DriftProfiles.sample(1, start - n * 24 * 60 * minute, lat(0.0), lon(0.0), other.points, StepEvidence(other.steps, recordedBefore = false))
        }
        fun build(day: Day) = TimelineEngine.build(
            day.points, emptyList(), start, day.time, day.time, steps = StepEvidence(day.steps, recordedBefore = false), drift = DriftProfiles.learn(samples)
        )
        assertEquals(1, build(day).size)
        val north = Day().go(60.0).go(20.0, toEast = 1500.0, cadence = 100.0).go(60.0)
        assertEquals("本当の外出は変わらない", north.build().map { it.startTime to it.endTime }, build(north).map { it.startTime to it.endTime })
    }

    @Test
    fun `短い用事と、すぐ近くだけの動きでは分けない`() {
        assertEquals(1, Day().go(60.0).go(2.0, toEast = 100.0, cadence = 95.0).go(2.0, toEast = 0.0, cadence = 95.0).go(60.0).build().visits().size)
        assertEquals(1, Day().go(60.0).go(10.0, toEast = 50.0, cadence = 60.0, speed = 1f).go(10.0, toEast = 0.0, cadence = 60.0, speed = 1f).go(60.0).build().visits().size)
    }

    @Test
    fun `置いてある Wi-Fi につながったままなら分けない`() {
        val day = dogWalk()
        val wifi = WifiEvidence(listOf(WifiEvidence.Span(start, day.time, 0, WifiEvidence.Anchor(lat(0.0), lon(0.0), isCertain = true))))
        assertEquals(1, day.build(wifi = wifi).visits().size)
    }

    @Test
    fun `前か後ろに滞在が残らないなら、滞在を消さない`() {
        val day = Day().go(3.0).go(5.0, toEast = 140.0, cadence = 95.0, speed = 1f).go(5.0, toEast = 0.0, cadence = 95.0, speed = 1f).go(60.0)
        val stay = TimelineEngine.Stay(0, day.points.lastIndex, day.points.indices.toList(), lat(0.0), lon(0.0), 50.0)
        val separated = TimelineEngine.separateWalks(
            day.points, TimelineEngine.Separation(listOf(stay)), StepEvidence(day.steps, recordedBefore = false), null, 5 * minute
        )
        assertEquals(listOf(stay), separated.stays)
    }

    @Test
    fun `分けた理由を控え、位置は書かない`() {
        val day = dogWalk()
        val decisions = StayDecisions()
        assertEquals(day.build(), day.build(decisions = decisions))
        val reasons = StayDecisions.describe(decisions.within(start..day.time), java.time.ZoneOffset.UTC)
        val reason = reasons.single { "滞在から分けた" in it }
        assertTrue(reason, "200m" in reason || "199m" in reason)
        assertTrue(reasons.none { "35." in it || "135." in it })
    }
}
