package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.PressureSampleEntity
import com.harugon.trode.data.local.StepSampleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * 気圧と歩数で、近くの滞在を分ける・位置の跳びを除く・乗り物と徒歩の境目を合わせる（合成データ）
 */
class StaySeparationTest {

    private val minute = 60_000L
    private val start = 1_700_000_000_000L

    private fun lat(north: Double) = 35.0 + north / 111_320.0
    private fun lon(east: Double) = 135.0 + east / (111_320.0 * cos(Math.toRadians(35.0)))

    /** 5秒ごとの位置・10秒ごとの歩数と気圧を積み上げる */
    private inner class Day {
        val points = mutableListOf<LocationEntity>()
        val steps = mutableListOf<StepSampleEntity>()
        val pressures = mutableListOf<PressureSampleEntity>()
        private var time = start
        private var counted = 0.0
        private var east = 0.0

        init {
            sample(1010.0)
        }

        private fun sample(pressure: Double) {
            steps += StepSampleEntity(time = time, elapsedMs = time - start + minute, receivedAt = time, steps = counted.toLong(), sessionId = 1)
            pressures += PressureSampleEntity(
                time = time, elapsedMs = time - start + minute, receivedAt = time, pressure = pressure.toFloat(), sampleCount = 10, sessionId = 1
            )
        }

        /** [minutes] の間に東へ [toEast] まで動く（[cadence] は1分あたりの歩数。[offset] は測位だけが北へずれる距離） */
        fun go(
            minutes: Double, toEast: Double = east, cadence: Double = 0.0, pressure: Double = 1010.0, offset: Double = 0.0, accuracy: Float = 10f
        ): Day {
            val count = (minutes * 12).toInt()
            val from = east
            for (i in 1..count) {
                time += 5_000
                counted += cadence / 12
                east = from + (toEast - from) * i / count
                val wobble = sin(points.size * 0.7) * 3
                points += LocationEntity(
                    fixTime = time, receivedAt = time, savedAt = time, latitude = lat(offset + wobble), longitude = lon(east),
                    accuracy = accuracy, speed = (kotlin.math.abs(toEast - from) / (minutes * 60)).toFloat(), provider = LocationEntity.PROVIDER_FUSED
                )
                if (i % 2 == 0) sample(pressure)
            }
            return this
        }

        fun build(withSteps: Boolean = true, withPressure: Boolean = true, decisions: StayDecisions? = null) = TimelineEngine.build(
            points, emptyList(), start, time, time,
            params = TimelineParams(stayMinDurationMs = 3 * minute),
            steps = if (withSteps) StepEvidence(steps, recordedBefore = false) else null,
            pressure = if (withPressure) PressureEvidence.of(pressures) else null,
            decisions = decisions
        )
    }

    private fun List<TimelineSegment>.visits() = filterIsInstance<VisitSegment>()
    private fun VisitSegment.minutes() = (startTime - start) / minute.toDouble() to (endTime - start) / minute.toDouble()

    /** 高い階で30分 → 降りて 90m 先まで歩く → そこで [second] 分 */
    private fun lunch(second: Double) = Day()
        .go(30.0)
        .go(1.0, toEast = 10.0, cadence = 30.0, pressure = 1013.0)
        .go(2.0, toEast = 90.0, cadence = 90.0, pressure = 1016.0)
        .go(second, cadence = 2.0, pressure = 1016.0)

    @Test
    fun `高い階から降りて近くの別の場所にいれば、滞在を分ける`() {
        val visits = lunch(second = 20.0).build().visits()
        assertEquals(2, visits.size)
        assertEquals(30.0, visits[0].minutes().second, 1.5)
        assertEquals(33.0, visits[1].minutes().first, 1.5)
    }

    @Test
    fun `滞在を分けた・分けなかった理由を控え、控えても判定は変わらない`() {
        fun reasons(day: Day): List<String> {
            val decisions = StayDecisions()
            assertEquals(day.build(), day.build(decisions = decisions))
            return StayDecisions.describe(decisions.within(start..start + 24 * 60 * minute), java.time.ZoneOffset.UTC)
        }
        val split = reasons(lunch(second = 20.0)).single { "滞在を分けた" in it }
        assertTrue(split, "1010.0hPa → 1016.0hPa" in split && "歩" in split)
        val floor = Day().go(30.0).go(20.0, toEast = 25.0, cadence = 50.0, pressure = 1013.0).go(20.0, toEast = 0.0, cadence = 50.0)
        assertTrue(reasons(floor).any { "近くとみて分けなかった" in it })
        val jump = Day().go(3.0, toEast = 200.0, cadence = 100.0)
            .go(1.0, toEast = 220.0, cadence = 60.0, offset = 130.0, accuracy = 4f)
            .go(3.0, toEast = 420.0, cadence = 100.0)
        assertTrue(reasons(jump).any { "跳びの 12点を除いた" in it })
        assertTrue("位置は書かない", (reasons(jump) + split).none { "35." in it || "135." in it })
    }

    @Test
    fun `気圧がない端末では、今までと同じ1つの滞在のまま`() {
        assertEquals(1, lunch(second = 20.0).build(withPressure = false).visits().size)
    }

    @Test
    fun `歩数で確かめられなければ、階が変わって横にずれていても分けない`() {
        // 屋内では、精度が良いと言いながら位置だけが何十m もずれることがある
        val drift = Day().go(30.0).go(20.0, pressure = 1013.0, offset = 80.0).go(20.0)
        assertEquals(1, drift.build(withSteps = false).visits().size)
        assertEquals(1, lunch(second = 20.0).build(withSteps = false).visits().size)
    }

    @Test
    fun `移ったあとで歩数が途切れても、移る前後に歩いていれば分ける`() {
        // 前の場所のほうが長いとき・移った先のほうが長いとき
        for (second in listOf(20.0, 60.0)) {
            val day = lunch(second)
            assertEquals("$second", 2, day.build().visits().size)
            // 移って10分後から、歩数を数えていない
            day.steps.removeAll { it.time > start + 43 * minute }
            assertEquals("$second（途切れ）", 2, day.build().visits().size)
        }
    }

    @Test
    fun `降りたあとに歩き回っていただけなら、滞在ではなく移動にする`() {
        val segments = Day().go(30.0)
            .go(9.0, toEast = 95.0, cadence = 60.0, pressure = 1016.0)
            .go(20.0, toEast = 95.0, pressure = 1016.0).build()
        val visits = segments.visits()
        assertEquals(30.0, visits.first().minutes().second, 1.5)
        assertTrue(segments.any { it is TripSegment })
    }

    @Test
    fun `同じ建物の別の階へ移っただけなら分けない`() {
        val day = Day().go(30.0)
            .go(20.0, toEast = 25.0, cadence = 50.0, pressure = 1013.0)
            .go(20.0, toEast = 0.0, cadence = 50.0, pressure = 1010.0)
        assertEquals(1, day.build().visits().size)
    }

    @Test
    fun `別の階で位置だけがずれても、歩いていなければ分けない`() {
        val day = Day().go(30.0).go(20.0, pressure = 1013.0, offset = 80.0).go(20.0)
        assertEquals(1, day.build().visits().size)
    }

    @Test
    fun `歩数では届かない跳びを除く`() {
        val day = Day().go(3.0, toEast = 200.0, cadence = 100.0)
            .go(1.0, toEast = 220.0, cadence = 60.0, offset = 130.0, accuracy = 4f)
            .go(3.0, toEast = 420.0, cadence = 100.0)
        val steps = StepEvidence(day.steps, recordedBefore = false)
        assertEquals(12, day.points.size - TimelineEngine.removeStepJumps(day.points, steps).size)
        val trip = day.build().filterIsInstance<TripSegment>().single()
        assertEquals(420.0, trip.distanceMeters, 45.0)
    }

    @Test
    fun `歩いて寄り道した・歩いていないときの跳びは残す`() {
        fun kept(day: Day) = TimelineEngine.removeStepJumps(day.points, StepEvidence(day.steps, recordedBefore = false)).size == day.points.size
        assertTrue("歩いて行って戻る", kept(Day().go(3.0).go(1.2, toEast = 90.0, cadence = 110.0).go(1.2, toEast = 0.0, cadence = 110.0).go(3.0)))
        assertTrue("座っている", kept(Day().go(3.0).go(1.0, offset = 130.0).go(3.0)))
        assertTrue("戻ってこない", kept(Day().go(3.0, cadence = 60.0).go(8.0, cadence = 60.0, offset = 130.0)))
    }

    @Test
    fun `車を止めて降りるまでは、徒歩に入れない`() {
        val segments = Day().go(10.0, toEast = 6000.0)
            .go(2.0, toEast = 6003.0)
            .go(8.0, toEast = 6600.0, cadence = 110.0).build()
        val walk = segments.filterIsInstance<TripSegment>().last()
        assertEquals(MovementMode.WALKING, walk.mode)
        assertEquals(12.0, (walk.startTime - start) / minute.toDouble(), 0.3)
    }

    @Test
    fun `車に乗って走り出すまでは、徒歩に入れない`() {
        val segments = Day().go(8.0, toEast = 600.0, cadence = 110.0)
            .go(2.0, toEast = 603.0)
            .go(10.0, toEast = 6600.0).build()
        val walk = segments.filterIsInstance<TripSegment>().first()
        assertEquals(MovementMode.WALKING, walk.mode)
        assertEquals(8.0, (walk.endTime - start) / minute.toDouble(), 0.3)
    }

    @Test
    fun `降りた先の1つの滞在を、短いはみ出しで2つに割らない`() {
        // 降りた先で10分 → 測位だけが北へ2分・南へ2分ずれる → 同じ場所で10分
        val visits = lunch(second = 10.0)
            .go(2.0, cadence = 2.0, pressure = 1016.0, offset = 170.0)
            .go(2.0, cadence = 2.0, pressure = 1016.0, offset = -170.0)
            .go(10.0, cadence = 2.0, pressure = 1016.0).build().visits()
        assertEquals(visits.map { it.minutes() }.toString(), 2, visits.size)
        assertEquals(33.0, visits[1].minutes().first, 1.5)
        assertEquals(57.0, visits[1].minutes().second, 1.5)
    }

    @Test
    fun `歩かない時間が長すぎるときは、徒歩と乗り物の境目を変えない`() {
        fun walkEnd(waiting: Double): Double {
            val day = Day().go(8.0, toEast = 600.0, cadence = 110.0).go(waiting, toEast = 603.0).go(10.0, toEast = 6600.0)
            val segments = TimelineEngine.build(
                day.points, emptyList(), start, day.points.last().fixTime, day.points.last().fixTime,
                params = TimelineParams(stayMinDurationMs = 15 * minute), steps = StepEvidence(day.steps, recordedBefore = false)
            )
            val walk = segments.filterIsInstance<TripSegment>().first()
            assertEquals(MovementMode.WALKING, walk.mode)
            return (walk.endTime - start) / minute.toDouble()
        }
        assertEquals("短ければ乗り物に入れる", 8.0, walkEnd(3.0), 0.5)
        assertEquals("途中の半端な時刻で切らない", 17.0, walkEnd(9.0), 1.0)
    }

    @Test
    fun `Wi-Fi で合わせた短い滞在の時間は、階の移動で分けても落とさない`() {
        fun separate(day: Day, joined: Int) = day.points.lastIndex.let { last ->
            val stay = TimelineEngine.Stay(0, last, (joined..last).toList(), lat(0.0), lon(0.0), 50.0)
            TimelineEngine.separateByHeight(
                day.points, listOf(stay), PressureEvidence.of(day.pressures)!!, StepEvidence(day.steps, recordedBefore = false), 3 * minute
            ).stays
        }
        fun Day.lunch() = go(1.0, toEast = 10.0, cadence = 30.0, pressure = 1013.0).go(2.0, toEast = 90.0, cadence = 90.0, pressure = 1016.0).go(20.0, cadence = 2.0, pressure = 1016.0)
        // はじめの10分は位置だけが北へずれていて、重心の計算に入っていない
        val ahead = separate(Day().go(10.0, offset = 130.0).go(30.0).lunch(), 120)
        assertEquals(2, ahead.size)
        assertEquals(0, ahead.first().startIdx)
        // ずれていた10分のすぐあとに、階を移って離れ、戻ってきた
        val apart = separate(Day().go(10.0, offset = 130.0).lunch().go(3.0, toEast = 0.0, cadence = 90.0, pressure = 1013.0).go(60.0), 120)
        assertEquals(3, apart.size)
        assertTrue("${apart.first().startIdx}〜${apart.first().endIdx}", apart.first().startIdx <= 2 && apart.first().endIdx >= 110)
    }
}
