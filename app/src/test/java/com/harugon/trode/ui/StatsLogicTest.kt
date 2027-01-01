package com.harugon.trode.ui

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.timeline.DaySummary
import com.harugon.trode.timeline.ImportedTripTypes
import com.harugon.trode.timeline.ModeTotal
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.PeriodSummary
import com.harugon.trode.timeline.StatsPeriod
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.timeline.VisitSegment
import com.harugon.trode.ui.screens.bestBucketUnit
import com.harugon.trode.ui.screens.modeDistanceShares
import com.harugon.trode.ui.screens.trackShares
import com.harugon.trode.ui.track.TrackShape
import com.harugon.trode.ui.screens.periodFootnote
import com.harugon.trode.ui.screens.periodTitle
import com.harugon.trode.ui.screens.placeSupporting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/**
 * 統計画面の計算: 日の統計の前後の日への移動、場所ごとの滞在、見出し・補足の文
 */
class StatsLogicTest {

    private val today = LocalDate.of(2026, 12, 8)
    private val hour = 60 * 60_000L

    @Test
    fun `日の統計は前の日へ移れ、今日より先へは進まない`() {
        val yesterday = StatsViewModel.shiftedAnchor(StatsPeriod.DAY, null, today, -1)
        assertEquals(today.minusDays(1), yesterday)
        // 今日から翌日へは進まない（今日のまま）
        assertNull(StatsViewModel.shiftedAnchor(StatsPeriod.DAY, null, today, 1))
        // 前の日から今日へ戻ると、今日に追従する（null）
        assertNull(StatsViewModel.shiftedAnchor(StatsPeriod.DAY, yesterday, today, 1))
        assertEquals(today.minusDays(3), StatsViewModel.shiftedAnchor(StatsPeriod.DAY, today.minusDays(2), today, -1))
    }

    @Test
    fun `週・月・年も今の期間に戻ったら今日に追従する`() {
        val lastWeek = StatsViewModel.shiftedAnchor(StatsPeriod.WEEK, null, today, -1)
        assertEquals(today.minusWeeks(1), lastWeek)
        assertNull(StatsViewModel.shiftedAnchor(StatsPeriod.WEEK, lastWeek, today, 1))
        // 来月へは進まない
        assertNull(StatsViewModel.shiftedAnchor(StatsPeriod.MONTH, null, today, 1))
        // 前の年から次の年（今年）へ移ると今日に追従する
        assertNull(StatsViewModel.shiftedAnchor(StatsPeriod.YEAR, LocalDate.of(2025, 6, 1), today, 1))
        assertEquals(LocalDate.of(2024, 6, 1), StatsViewModel.shiftedAnchor(StatsPeriod.YEAR, LocalDate.of(2025, 6, 1), today, -1))
    }

    private fun place(id: Long, name: String, category: String = PlaceEntity.CATEGORY_NONE) =
        PlaceEntity(placeId = id, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = name, category = category, createdAt = 0L, updatedAt = 0L)

    private fun visit(start: Long, end: Long, place: PlaceEntity?) = TimelineEntry(
        VisitSegment(startTime = start, endTime = end, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, points = emptyList()),
        place
    )

    @Test
    fun `滞在は場所ごとにまとめて長い順に並べ、場所のない滞在は1行にまとめて詳細を開けない`() {
        val home = place(1, "自宅", PlaceEntity.CATEGORY_HOME)
        val cafe = place(2, "カフェ")
        val entries = listOf(
            visit(0, 2 * hour, home),
            TimelineEntry(
                TripSegment(
                    startTime = 2 * hour, endTime = 3 * hour, mode = MovementMode.WALKING, points = emptyList(),
                    distanceMeters = 500.0, medianSpeedMps = 1.2, maxSpeedMps = 1.5
                )
            ),
            visit(3 * hour, 4 * hour, cafe),
            visit(4 * hour, 5 * hour, null),
            visit(5 * hour, 8 * hour, home),
            visit(8 * hour, 8 * hour + 30 * 60_000L, null)
        )
        val places = StatsViewModel.placeTimes(entries)
        assertEquals(listOf("自宅", PlaceEntity.UNKNOWN_PLACE_NAME, "カフェ"), places.map { it.name })
        assertEquals(5 * hour, places[0].durationMs)
        assertEquals(1L, places[0].placeId)
        assertNull(places[1].placeId)
        assertEquals(90 * 60_000L, places[1].durationMs)
    }

    @Test
    fun `場所の補足は自宅・職場の種別を添え、名前が種別と同じなら繰り返さない`() {
        assertEquals("12回", placeSupporting(place(2, "カフェ"), 12))
        assertEquals("自宅・3回", placeSupporting(place(1, "実家", PlaceEntity.CATEGORY_HOME), 3))
        assertEquals("1回", placeSupporting(null, 1))
    }

    @Test
    fun `移動手段の距離の内訳は長い順で、距離のない手段は出さない`() {
        val summary = DaySummary(
            byMode = mapOf(
                MovementMode.WALKING to ModeTotal(durationMs = hour, distanceMeters = 1_200.0),
                MovementMode.VEHICLE to ModeTotal(durationMs = hour, distanceMeters = 15_000.0),
                MovementMode.BICYCLE to ModeTotal(durationMs = 60_000L, distanceMeters = 0.0)
            )
        )
        assertEquals(listOf(MovementMode.VEHICLE, MovementMode.WALKING), modeDistanceShares(summary).map { it.first })
        assertEquals(emptyList<Any>(), modeDistanceShares(DaySummary()))
        assertEquals(emptyList<Any>(), trackShares(DaySummary(), emptyList()))
    }

    @Test
    fun `距離の帯では、分かっている分だけ電車と車に分ける`() {
        fun trip(kind: VehicleKind?, meters: Double) = TimelineItem(
            kind = TimelineItem.Kind.TRIP, startTime = 0, endTime = 1, mode = MovementMode.VEHICLE, vehicleKind = kind, distanceMeters = meters
        )
        val summary = DaySummary(
            byMode = mapOf(MovementMode.WALKING to ModeTotal(1, 900.0), MovementMode.VEHICLE to ModeTotal(1, 10_000.0))
        )
        val shares = trackShares(summary, listOf(trip(VehicleKind.TRAIN, 6_000.0), trip(null, 4_000.0)))
        assertEquals(listOf("電車", "車/電車", "徒歩"), shares.map { it.label })
        assertEquals(listOf(TrackShape.RAIL, TrackShape.VEHICLE, TrackShape.WALK), shares.map { it.shape })
        assertEquals(10_900.0, shares.sumOf { it.meters }, 0.01)
    }

    @Test
    fun `距離の帯の名前は一覧と同じで、手で選んだバスや取り込んだ地下鉄も、車や電車と分ける`() {
        fun trip(meters: Double, kind: VehicleKind? = null, detail: ImportedTripTypes.Detail? = null, mode: MovementMode = MovementMode.VEHICLE) = TimelineItem(
            kind = TimelineItem.Kind.TRIP, startTime = 0, endTime = 1, mode = mode, vehicleKind = kind, tripDetail = detail, distanceMeters = meters
        )
        val items = listOf(
            trip(6_000.0, VehicleKind.ROAD_VEHICLE), trip(5_000.0, VehicleKind.ROAD_VEHICLE, ImportedTripTypes.Detail.BUS),
            trip(4_000.0, VehicleKind.TRAIN, ImportedTripTypes.Detail.SUBWAY), trip(3_000.0, detail = ImportedTripTypes.Detail.ROPEWAY), trip(2_000.0),
            trip(1_000.0, detail = ImportedTripTypes.Detail.WHEELCHAIR, mode = MovementMode.WALKING), trip(900.0, mode = MovementMode.WALKING)
        )
        val summary = DaySummary(byMode = items.groupBy { it.mode!! }.mapValues { (_, trips) -> ModeTotal(1, trips.sumOf { it.distanceMeters }) })
        val shares = trackShares(summary, items)
        assertEquals(items.map { it.tripTitle }, shares.map { it.label })
        assertEquals(items.map { it.distanceMeters }, shares.map { it.meters })
    }

    @Test
    fun `期間の見出しと補足の文`() {
        assertEquals("2026年12月8日(火)", periodTitle(StatsPeriod.DAY, today, today))
        assertEquals("2026年12月", periodTitle(StatsPeriod.MONTH, today.withDayOfMonth(1), today))
        assertEquals("記録した日 4日・1日平均 2.5km", periodFootnote(DaySummary(distanceMeters = 10_000.0), 4))
        assertNull(periodFootnote(DaySummary(), 0))
    }

    @Test
    fun `グラフのいちばん動いた棒は、年なら月、週・月なら日と呼ぶ`() {
        fun summary(first: LocalDate, last: LocalDate) =
            PeriodSummary(first, last, DaySummary(), buckets = emptyList(), places = emptyList(), recordedDays = 0)
        assertEquals("日", bestBucketUnit(summary(today.minusDays(6), today)))
        assertEquals("日", bestBucketUnit(summary(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))))
        assertEquals("月", bestBucketUnit(summary(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))))
    }
}
