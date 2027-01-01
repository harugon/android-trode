package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.timeline.GapSegment
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VisitSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * タイムラインの区間ごとの歩数（StepComparison）のテスト。判定は変えず、歩数を当てるだけ
 */
class StepComparisonTest {

    private val minute = 60_000L
    private val t0 = 1_700_000_000_000L

    private val cafe = PlaceEntity(
        placeId = 1, latitude = 35.68, longitude = 139.76, radiusMeters = 50.0, name = "いつものカフェ",
        createdAt = 0, updatedAt = 0
    )

    @Test
    fun `滞在・移動・記録なしのそれぞれに、重なる歩数を当てる`() {
        val entries = listOf(
            TimelineEntry(VisitSegment(t0, t0 + 30 * minute, 35.68, 139.76, 50.0, emptyList()), cafe),
            TimelineEntry(TripSegment(t0 + 30 * minute, t0 + 40 * minute, MovementMode.WALKING, emptyList(), 800.0, 1.3, 1.8)),
            TimelineEntry(GapSegment(t0 + 40 * minute, t0 + 60 * minute))
        )
        val intervals = listOf(
            // 滞在中に少しだけ歩いた
            StepInterval(t0 + 10 * minute, t0 + 10 * minute + 20_000, 20, StepInterval.Kind.COUNTED),
            // 移動の間ずっと歩いた
            StepInterval(t0 + 30 * minute, t0 + 40 * minute, 1100, StepInterval.Kind.COUNTED),
            // 記録なしの間に増えたが、いつ歩いたかは分からない
            StepInterval(t0 + 40 * minute, t0 + 60 * minute, 500, StepInterval.Kind.UNATTRIBUTED)
        )

        val rows = StepComparison.rows(entries, intervals)

        assertEquals(listOf("滞在: いつものカフェ", "移動: 徒歩", "記録なし"), rows.map { it.label })
        assertEquals(20.0, rows[0].steps, 0.001)
        assertEquals(1100.0, rows[1].steps, 0.001)
        assertEquals(110.0, rows[1].stepsPerMinute, 0.001)
        assertEquals(1.3, rows[1].medianSpeedMps!!, 0.001)
        assertEquals("いつ歩いたか分からない歩数は区間に当てない", 0.0, rows[2].steps, 0.001)
    }

    @Test
    fun `いつ歩いたか分からない歩数は、重なる区間がいくつあっても区間には出さず、日の合計に1回だけ数える`() {
        // 記録を止めていた3時間に 3000歩増えた。その間にタイムラインの区間が3つある
        val entries = (0 until 3).map { i ->
            TimelineEntry(GapSegment(t0 + i * 60 * minute, t0 + (i + 1) * 60 * minute))
        }
        val intervals = listOf(StepInterval(t0, t0 + 3 * 60 * minute, 3000, StepInterval.Kind.UNATTRIBUTED))

        val rows = StepComparison.rows(entries, intervals)

        assertTrue(rows.all { it.steps == 0.0 })
        assertEquals(3000L, StepCounts.summarize(intervals, t0, t0 + 3 * 60 * minute).unattributed)
    }
}
