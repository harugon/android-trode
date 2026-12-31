package com.harugon.trode.timeline

import com.harugon.trode.data.local.PlaceEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class DaySummariesTest {
    @Test
    fun `飛行機の印がない前の版の日も、地上では出せない速さなら飛行機に数える`() {
        fun summary(meters: Double, hours: Int, corrected: Boolean = false) = DaySummaries.of(
            listOf(TimelineEntry(TripSegment(0, hours * 3_600_000L, MovementMode.VEHICLE, emptyList(), meters, 1.0, 1.0, isCorrected = corrected)))
        )
        assertEquals(800_000.0, summary(800_000.0, 1).flight.distanceMeters, 0.1)
        assertEquals("新幹線", 0.0, summary(270_000.0, 1).flight.distanceMeters, 0.1)
        assertEquals("リニア", 0.0, summary(430_000.0, 1).flight.distanceMeters, 0.1)
        val jump = TripSegment(0, 10_000, MovementMode.VEHICLE, emptyList(), 3_000.0, 1.0, 1.0)
        assertEquals("短い位置の跳び", 0.0, DaySummaries.of(listOf(TimelineEntry(jump))).flight.distanceMeters, 0.1)
        assertEquals("手で車/電車に直した", 0.0, summary(800_000.0, 1, corrected = true).flight.distanceMeters, 0.1)
    }


    private val minute = 60_000L

    private fun place(id: Long, category: String = PlaceEntity.CATEGORY_NONE) = PlaceEntity(
        placeId = id, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0,
        category = category, createdAt = 0, updatedAt = 0
    )

    private fun visit(startMin: Long, endMin: Long, place: PlaceEntity?) =
        TimelineEntry(VisitSegment(startMin * minute, endMin * minute, 35.0, 139.0, 50.0, emptyList()), place)

    private fun trip(startMin: Long, endMin: Long, mode: MovementMode, distance: Double) = TimelineEntry(
        TripSegment(
            startTime = startMin * minute,
            endTime = endMin * minute,
            mode = mode,
            points = emptyList(),
            distanceMeters = distance,
            medianSpeedMps = 1.0,
            maxSpeedMps = 2.0
        )
    )

    private val home = place(1, PlaceEntity.CATEGORY_HOME)
    private val work = place(2, PlaceEntity.CATEGORY_WORK)

    /** 自宅 → 徒歩 → 電車 → 徒歩 → 職場 → 記録なし → 職場 */
    private val commute = listOf(
        visit(0, 480, home),
        trip(480, 490, MovementMode.WALKING, 800.0),
        trip(490, 520, MovementMode.VEHICLE, 15_000.0),
        trip(520, 530, MovementMode.WALKING, 700.0),
        visit(530, 700, work),
        TimelineEntry(GapSegment(700 * minute, 730 * minute)),
        visit(730, 900, work)
    )

    @Test
    fun `通勤日は距離・移動時間・手段別・場所の種別ごとに集計される`() {
        val summary = DaySummaries.of(commute)

        assertEquals(3, summary.visitCount)
        assertEquals(3, summary.tripCount)
        assertEquals(16_500.0, summary.distanceMeters, 0.0)
        assertEquals(50 * minute, summary.movingMs)
        assertEquals((480 + 170 + 170) * minute, summary.visitMs)
        assertEquals(30 * minute, summary.gapMs)
        assertEquals(
            mapOf(
                MovementMode.WALKING to ModeTotal(20 * minute, 1_500.0),
                MovementMode.VEHICLE to ModeTotal(30 * minute, 15_000.0)
            ),
            summary.byMode
        )
        assertEquals("手段は定義順に並ぶ", listOf(MovementMode.WALKING, MovementMode.VEHICLE), summary.byMode.keys.toList())
        assertEquals(
            mapOf(PlaceEntity.CATEGORY_HOME to 480 * minute, PlaceEntity.CATEGORY_WORK to 340 * minute),
            summary.visitMsByCategory
        )
        assertEquals("同じ職場は1か所と数える", 2, summary.placeCount)
    }

    @Test
    fun `種別のない場所はOTHERにまとめ、場所が決まっていない滞在は1回ずつ数える`() {
        val summary = DaySummaries.of(
            listOf(visit(0, 30, place(3)), visit(40, 60, null), visit(70, 80, null))
        )

        assertEquals(mapOf(PlaceEntity.CATEGORY_OTHER to 60 * minute), summary.visitMsByCategory)
        assertEquals(3, summary.placeCount)
    }

    @Test
    fun `0時で切った最後の区間は翌日0時までとして数える`() {
        val nextDayStart = 1440 * minute
        val summary = DaySummaries.of(
            listOf(TimelineEntry(VisitSegment(1380 * minute, nextDayStart - 1, 35.0, 139.0, 50.0, emptyList()), home)),
            nextDayStart
        )

        assertEquals(60 * minute, summary.visitMs)
    }

    @Test
    fun `記録がなければすべて0`() {
        assertEquals(DaySummary(), DaySummaries.of(emptyList()))
    }
}
