package com.harugon.trode.timeline

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceDirectoryTest {

    private val hour = 60 * 60 * 1000L
    private val day = 24 * hour

    private fun place(id: Long, name: String? = null, category: String = PlaceEntity.CATEGORY_NONE, poiName: String? = null, poiType: String? = null) =
        PlaceEntity(placeId = id, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = name, category = category,
            poiName = poiName, poiType = poiType, createdAt = 0, updatedAt = 0)

    private fun visit(placeId: Long, start: Long, end: Long) = VisitEntity(placeId = placeId, startTime = start, endTime = end, latitude = 35.0, longitude = 139.0)

    private val home = place(1, category = PlaceEntity.CATEGORY_HOME)
    private val cafe = place(2, poiName = "珈琲店", poiType = "amenity=cafe")
    private val station = place(3, name = "駅", poiType = "railway=station")
    private val unknown = place(4).copy(addressShort = "渋谷区神南")

    @Test
    fun `名前なしは、自分の名前・施設の名前がなく、自宅・職場でもない場所`() {
        assertFalse(PlaceDirectory.isUnnamed(home))
        assertFalse(PlaceDirectory.isUnnamed(cafe))
        assertFalse(PlaceDirectory.isUnnamed(station))
        assertTrue(PlaceDirectory.isUnnamed(unknown))
        // 施設の名前を断った場所は、名前なしに戻る
        assertTrue(PlaceDirectory.isUnnamed(cafe.copy(poiDismissedAt = 1L)))
        assertTrue(PlaceDirectory.isUnnamed(place(5, name = " ")))
    }

    @Test
    fun `0時で切れた訪問はつなげて1回に数え、合計時間と最後に来た時刻を出す`() {
        val listings = PlaceDirectory.listings(
            listOf(home, cafe, station),
            listOf(
                // 自宅: 22時〜翌7時（0時で切れて2つ）と、翌日の夜
                visit(1, 22 * hour, day - 1),
                visit(1, day, day + 7 * hour),
                visit(1, day + 20 * hour, 2 * day),
                visit(2, 10 * hour, 11 * hour),
                // 場所が消えた訪問は数えない
                visit(99, 0, hour)
            )
        ).associateBy { it.place.placeId }
        assertEquals(setOf(1L, 2L), listings.keys)
        assertEquals(2, listings.getValue(1).visitCount)
        // 0時の1ms前で切れた訪問は、つなげると0時をまたいで続く
        assertEquals(13 * hour, listings.getValue(1).totalDurationMs)
        assertEquals(2 * day, listings.getValue(1).lastVisitAt)
        assertEquals(PlaceKind.FOOD, listings.getValue(2).kind)
    }

    @Test
    fun `期間の始まりをまたぐ訪問は期間の中の分だけ数え、ちょうど始まりに終わった訪問は数えない`() {
        val since = 10 * day
        val listings = PlaceDirectory.listings(
            listOf(home, cafe, station),
            listOf(
                // 自宅: 期間の2日前から続いて、始まりの3時間後まで（0時で切れて3つ）
                visit(1, since - 2 * day, since - day - 1),
                visit(1, since - day, since - 1),
                visit(1, since, since + 3 * hour),
                visit(1, since + day, since + day + hour),
                // 店: ちょうど期間の始まりに出た訪問だけ
                visit(2, since - hour, since),
                visit(3, since + 2 * hour, since + 4 * hour)
            ),
            since
        ).associateBy { it.place.placeId }
        assertEquals(setOf(1L, 3L), listings.keys)
        // またいだ訪問も1回と数え、時間は期間の中の3時間だけ
        assertEquals(2, listings.getValue(1).visitCount)
        assertEquals(4 * hour, listings.getValue(1).totalDurationMs)
        assertEquals(since + day + hour, listings.getValue(1).lastVisitAt)
        assertEquals(2 * hour, listings.getValue(3).totalDurationMs)
    }

    private fun listing(place: PlaceEntity, visits: Int, duration: Long, last: Long) =
        PlaceListing(place, visits, duration, last, PlaceKinds.of(place))

    @Test
    fun `最近・回数・合計時間の順に並べ、同じなら名前の順`() {
        val a = listing(cafe, visits = 5, duration = 2 * hour, last = 300)
        val b = listing(station, visits = 9, duration = hour, last = 100)
        val c = listing(unknown, visits = 5, duration = 8 * hour, last = 200)
        assertEquals(listOf(a, c, b), PlaceDirectory.sort(listOf(b, c, a), PlaceSort.RECENT))
        // 回数が同じなら合計時間の長い方
        assertEquals(listOf(b, c, a), PlaceDirectory.sort(listOf(a, b, c), PlaceSort.VISITS))
        assertEquals(listOf(c, a, b), PlaceDirectory.sort(listOf(a, b, c), PlaceSort.DURATION))
    }

    @Test
    fun `名前なし・種類で絞り込み、種類の候補は場所の多い順`() {
        val shop = place(6, poiName = "服屋", poiType = "shop=clothes")
        val cafe3 = place(7, poiName = "食堂", poiType = "amenity=restaurant")
        val all = listOf(home, cafe, station, unknown, cafe3, shop).map { listing(it, 1, hour, 0) }
        assertEquals(listOf(4L), PlaceDirectory.filter(all, PlaceFilter(unnamedOnly = true)).map { it.place.placeId })
        assertEquals(listOf(2L, 7L), PlaceDirectory.filter(all, PlaceFilter(kind = PlaceKind.FOOD)).map { it.place.placeId })
        assertEquals(all, PlaceDirectory.filter(all, PlaceFilter()))
        assertEquals(
            listOf(PlaceKind.FOOD to 2, PlaceKind.SHOPPING to 1, PlaceKind.TRANSIT to 1),
            PlaceDirectory.kindsIn(all)
        )
    }
}
