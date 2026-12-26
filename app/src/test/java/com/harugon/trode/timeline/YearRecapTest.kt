package com.harugon.trode.timeline

import com.harugon.trode.data.local.PlaceEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * 年間のまとめ
 */
class YearRecapTest {

    private val home = PlaceEntity(
        placeId = 1, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = "家",
        category = PlaceEntity.CATEGORY_HOME, createdAt = 0, updatedAt = 0
    )
    private val office = home.copy(placeId = 2, name = "会社", category = PlaceEntity.CATEGORY_WORK)
    private val cafe = home.copy(placeId = 3, name = "カフェ", category = PlaceEntity.CATEGORY_NONE)
    private val museum = home.copy(placeId = 4, name = "美術館", category = PlaceEntity.CATEGORY_NONE)
    private val hour = 60 * 60 * 1000L
    private val day = 24 * hour

    private fun visit(start: Long, end: Long, place: PlaceEntity?) =
        TimelineEntry(VisitSegment(start, end, 35.0, 139.0, 30.0, emptyList()), place)

    private fun trip(start: Long, end: Long, meters: Double, mode: MovementMode = MovementMode.WALKING) =
        TimelineEntry(TripSegment(start, end, mode, emptyList(), meters, 1.0, 1.0))

    private fun date(month: Int, dayOfMonth: Int) = LocalDate.of(2026, month, dayOfMonth)

    /** 1月: 家 → 会社（電車 20km）→ 家。3月: 家 → カフェ（徒歩 2km）→ 美術館（電車 300km）→ 家 */
    private val days = listOf(
        date(1, 10) to listOf(
            visit(0, 8 * hour, home), trip(8 * hour, 9 * hour, 20_000.0, MovementMode.VEHICLE),
            visit(9 * hour, 18 * hour, office), trip(18 * hour, 19 * hour, 20_000.0, MovementMode.VEHICLE),
            visit(19 * hour, day - 1, home)
        ),
        date(3, 1) to listOf(
            visit(60 * day, 60 * day + 9 * hour, home), trip(60 * day + 9 * hour, 60 * day + 10 * hour, 2_000.0),
            visit(60 * day + 10 * hour, 60 * day + 11 * hour, cafe),
            trip(60 * day + 11 * hour, 60 * day + 14 * hour, 300_000.0, MovementMode.VEHICLE),
            visit(60 * day + 14 * hour, 60 * day + 16 * hour, museum),
            trip(60 * day + 16 * hour, 60 * day + 19 * hour, 298_000.0, MovementMode.VEHICLE),
            visit(60 * day + 19 * hour, 61 * day - 1, home)
        ),
        date(3, 2) to listOf(visit(61 * day, 61 * day + 10 * hour, home), visit(61 * day + 11 * hour, 61 * day + 12 * hour, cafe))
    )

    /** 2026年の始まり（1/10 の0時を 0 とした時刻。タイムラインの日の区切りで決めたもの） */
    private val yearStart = -9 * day

    /** カフェ・美術館は今年初めて、家と会社は去年から */
    private val firstVisits = mapOf(
        1L to yearStart - 200 * day,
        2L to yearStart - 199 * day,
        3L to 60 * day + 10 * hour,
        4L to 60 * day + 14 * hour
    )

    @Test
    fun `距離・記録した日・月ごとの距離を出す`() {
        val recap = YearRecaps.summarize(2026, days, firstVisits, yearStart)
        assertEquals(640_000.0, recap.total.distanceMeters, 0.1)
        assertEquals(3, recap.recordedDays)
        assertEquals(12, recap.months.size)
        assertEquals(40_000.0, recap.months[0].distanceMeters, 0.1)
        assertEquals(0.0, recap.months[1].distanceMeters, 0.0)
        assertEquals(600_000.0, recap.months[2].distanceMeters, 0.1)
        assertEquals(3, recap.busiestMonth!!.month)
        assertEquals(640_000.0 / YearRecap.EARTH_CIRCUMFERENCE_M, recap.earthLaps, 1e-9)
        assertEquals(2_000.0, recap.onFootMeters, 0.1)
    }

    @Test
    fun `いちばん移動した日と、いちばん長い移動（出発地と到着地つき）`() {
        val recap = YearRecaps.summarize(2026, days, firstVisits, yearStart)
        assertEquals(date(3, 1), recap.farthestDay!!.date)
        val trip = recap.longestTrip!!
        assertEquals(300_000.0, trip.distanceMeters, 0.1)
        assertEquals(MovementMode.VEHICLE, trip.mode)
        assertEquals("カフェ", trip.from?.name)
        assertEquals("美術館", trip.to?.name)
        assertEquals(3 * hour, trip.durationMs)
    }

    @Test
    fun `長く過ごした場所は自宅を除き、いちばん通った場所は自宅と職場を除く`() {
        val recap = YearRecaps.summarize(2026, days, firstVisits, yearStart)
        assertEquals(listOf("会社", "カフェ", "美術館"), recap.favoritePlaces.map { it.place.name })
        assertEquals("カフェ", recap.mostVisited!!.place.name)
        assertEquals(2, recap.mostVisited!!.visits)
        assertTrue(recap.homeMs > 0)
    }

    @Test
    fun `この年に初めて訪れた場所を、初めて訪れた日の順に出す`() {
        val recap = YearRecaps.summarize(2026, days, firstVisits, yearStart)
        assertEquals(listOf("カフェ", "美術館"), recap.newPlaces.map { it.name })
        assertEquals(4, recap.visitedPlaces)
    }

    @Test
    fun `0時をまたいだ自宅の滞在は1回と数える`() {
        val recap = YearRecaps.summarize(2026, days, firstVisits, yearStart)
        // 1/10 の家2回 + 3/1 の家2回（夜は 3/2 の朝とつながる）+ 会社・カフェ2回・美術館
        assertEquals(8, recap.total.visitCount)
    }

    @Test
    fun `ほかの年の日は数えない`() {
        val recap = YearRecaps.summarize(2026, days + (LocalDate.of(2025, 12, 31) to listOf(trip(-hour, 0, 9_999.0))), firstVisits, yearStart)
        assertEquals(640_000.0, recap.total.distanceMeters, 0.1)
    }

    @Test
    fun `記録がなければ、まとめるものはない`() {
        val recap = YearRecaps.summarize(2026, emptyList(), emptyMap(), yearStart)
        assertFalse(recap.hasData)
        assertNull(recap.busiestMonth)
        assertNull(recap.farthestDay)
        assertNull(recap.longestTrip)
        assertTrue(recap.newPlaces.isEmpty())
    }

    @Test
    fun `0時をまたぐ移動は、つなげた長さで最長を選び、始めた日・出発地・到着地を日をまたいで出す`() {
        // 4/1 23:00〜4/2 02:00 の電車（100 km + 200 km）と、別の日の 250 km
        val d = 81 * day
        val overnight = listOf(
            date(4, 1) to listOf(visit(d, d + 23 * hour, cafe), trip(d + 23 * hour, d + day - 1, 100_000.0, MovementMode.VEHICLE)),
            date(4, 2) to listOf(trip(d + day, d + day + 2 * hour, 200_000.0, MovementMode.VEHICLE), visit(d + day + 2 * hour, d + day + 9 * hour, museum)),
            date(4, 10) to listOf(visit(90 * day, 90 * day + 9 * hour, home), trip(90 * day + 9 * hour, 90 * day + 12 * hour, 250_000.0, MovementMode.VEHICLE))
        )
        val trip = YearRecaps.summarize(2026, overnight, firstVisits, yearStart).longestTrip!!
        assertEquals(300_000.0, trip.distanceMeters, 0.1)
        assertEquals(3 * hour, trip.durationMs)
        assertEquals(date(4, 1), trip.date)
        assertEquals("カフェ", trip.from?.name)
        assertEquals("美術館", trip.to?.name)
    }

    @Test
    fun `出発地・到着地は乗り換えの移動を飛ばして探し、記録なしをまたいでは探さない`() {
        val d = 100 * day
        val transfer = listOf(
            date(4, 11) to listOf(
                visit(d, d + 8 * hour, home),
                trip(d + 8 * hour, d + 8 * hour + 600_000, 800.0),
                trip(d + 8 * hour + 600_000, d + 10 * hour, 120_000.0, MovementMode.VEHICLE),
                trip(d + 10 * hour, d + 10 * hour + 600_000, 700.0),
                TimelineEntry(GapSegment(d + 10 * hour + 600_000, d + 12 * hour)),
                visit(d + 12 * hour, d + 13 * hour, museum)
            )
        )
        val trip = YearRecaps.summarize(2026, transfer, firstVisits, yearStart).longestTrip!!
        assertEquals("家", trip.from?.name)
        assertNull("記録なしの先の滞在は、着いた場所とは言えない", trip.to)
    }

    @Test
    fun `年始の0時をまたいで続く移動は、その年の分だけを1月1日の移動として数える`() {
        // 2027年のまとめ: 12/31 から続く移動の 1/1 の部分（前の日は渡されない）
        val newYear = LocalDate.of(2027, 1, 1)
        val days2027 = listOf(newYear to listOf(trip(0, 2 * hour, 150_000.0, MovementMode.VEHICLE), visit(2 * hour, 10 * hour, museum)))
        val recap = YearRecaps.summarize(2027, days2027, firstVisits, 0)
        val trip = recap.longestTrip!!
        assertEquals(newYear, trip.date)
        assertEquals(150_000.0, trip.distanceMeters, 0.1)
        assertNull(trip.from)
        assertEquals("美術館", trip.to?.name)
        assertEquals(150_000.0, recap.total.distanceMeters, 0.1)
    }

    @Test
    fun `初めて訪れた場所は、年の始まりの時刻と比べて見分ける（タイムゾーンを移っても年がずれない）`() {
        // 日本時間の 1/1 0:30 に初めて訪れた場所は、今のタイムゾーンがロサンゼルスでも、2026年の初めての場所
        val justAfter = mapOf(1L to yearStart - 200 * day, 2L to yearStart - 199 * day, 3L to yearStart + 30 * 60_000L, 4L to yearStart - 1)
        val recap = YearRecaps.summarize(2026, days, justAfter, yearStart)
        assertEquals(listOf("カフェ"), recap.newPlaces.map { it.name })
    }

    @Test
    fun `まとめを案内するのは12月（今年）と1月（前の年）だけ`() {
        assertEquals(2026, YearRecaps.bannerYear(LocalDate.of(2026, 12, 8)))
        assertEquals(2026, YearRecaps.bannerYear(LocalDate.of(2027, 1, 15)))
        assertNull(YearRecaps.bannerYear(LocalDate.of(2026, 6, 1)))
    }
}
