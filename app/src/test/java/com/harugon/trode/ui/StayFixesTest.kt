package com.harugon.trode.ui

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.timeline.CommuteFixture
import com.harugon.trode.timeline.PoiCandidate
import com.harugon.trode.timeline.TimeRange
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 別の場所にするとき、ほかの訪問も変える・今回だけ変える・聞かずに決める、のそれぞれで何が変わるか */
@RunWith(RobolectricTestRunner::class)
class StayFixesTest {
    private lateinit var f: CommuteFixture
    private lateinit var fixes: StayFixes
    private val date get() = f.date(10)
    private val places get() = f.db.placeDao()

    /** 10日の昼、自動で施設名が付いた場所（2）にいた */
    private val stay
        get() = TimelineItem(
            TimelineItem.Kind.VISIT, f.at(date, 10), f.at(date, 12), placeId = 2, placeName = "見本石油", centerLatitude = 35.2, centerLongitude = 139.0
        )

    @Before
    fun setUp() = runBlocking<Unit> {
        f = CommuteFixture()
        fixes = StayFixes(f.timeline, f.clock)
        places.updatePoi(2, "見本石油", "fsq:travel_and_transportation/fuel_station", null, 0)
    }

    @After
    fun tearDown() = f.close()

    private suspend fun visited(vararg ranges: Pair<Long, Long>) =
        places.insertVisits(ranges.map { (start, end) -> VisitEntity(placeId = 2, startTime = start, endTime = end, latitude = 35.2, longitude = 139.0) })

    private suspend fun visitedNow() = visited(stay.startTime to stay.endTime)

    /** ほかに2回来た（1回は0時をまたいで、日ごとに分かれている） */
    private suspend fun visitedBefore() = visited(
        f.at(f.date(6), 22) to f.at(f.date(7), 0), f.at(f.date(7), 0) to f.at(f.date(7), 3), f.at(f.date(8), 9) to f.at(f.date(8), 11)
    )

    private suspend fun corrections() = f.db.timelineSnapshotDao().getVisitCorrections(0, Long.MAX_VALUE).map { TimeRange(it.startTime, it.endTime) to it.placeId }

    private suspend fun place(id: Long) = places.getPlace(id)!!

    @Test
    fun `ほかに来た回数は、0時をまたいだ訪問を1回と数え、今回は入れない`() = runBlocking<Unit> {
        visitedNow()
        assertEquals(0, fixes.otherVisits(stay))
        visitedBefore()
        assertEquals(2, fixes.otherVisits(stay))
        assertEquals(0, fixes.otherVisits(stay.copy(placeId = null)))
    }

    @Test
    fun `ほかの訪問も変えると、前に行った場所へすべて移り、1件の編集として元に戻せる`() = runBlocking<Unit> {
        visitedNow()
        visitedBefore()
        val fix = fixes.assignPlace(stay, 1, everyVisit = true)!!
        assertEquals(1, fix.edits.size)
        assertEquals(4, corrections().size)
        assertTrue(corrections().all { it.second == 1L })
        assertTrue(corrections().any { it.first == TimeRange(stay.startTime, stay.endTime) })
        assertEquals("「見本石油」への3回の訪問 → ${place(1).displayName}", f.db.editHistoryDao().get(fix.edits.single())!!.summary)

        assertNull(fixes.revert(fix))
        assertTrue(corrections().isEmpty())
    }

    @Test
    fun `前の日から続いている滞在は、続きもまとめて移し、回数には数えない`() = runBlocking<Unit> {
        visitedNow()
        visited(stay.startTime - 3_600_000 to stay.startTime)
        visitedBefore()
        assertEquals(2, fixes.otherVisits(stay))
        val fix = fixes.assignPlace(stay, 1, everyVisit = true)!!
        assertEquals(5, corrections().size)
        assertTrue(f.db.editHistoryDao().get(fix.edits.single())!!.summary.contains("3回の訪問"))
    }

    @Test
    fun `まとめて移すとき、2つの訪問にまたがる前の修正は、元に戻すと元の形に戻る`() = runBlocking<Unit> {
        visitedNow()
        visitedBefore()
        val whole = TimeRange(f.at(f.date(6), 20), f.at(f.date(7), 5))
        f.timeline.correctVisits(whole, listOf(com.harugon.trode.data.local.VisitCorrectionEntity(startTime = whole.start, endTime = whole.end, placeId = 2, createdAt = 0)), "前の修正")
        val before = corrections()
        val fix = fixes.assignPlace(stay, 1, everyVisit = true)!!
        assertEquals("訪問の外は、前の修正のまま残る", listOf(TimeRange(whole.start, f.at(f.date(6), 22)), TimeRange(f.at(f.date(7), 3), whole.end)), corrections().filter { it.second == 2L }.map { it.first })
        assertNull(fixes.revert(fix))
        assertEquals(before, corrections())
    }

    @Test
    fun `今回だけなら、名前の付いた新しい場所を作ってこの滞在に付け、今の場所は変えない`() = runBlocking<Unit> {
        visitedNow()
        visitedBefore()
        val fix = fixes.assignNew(stay, NewPlace("見本さんの家"), everyVisit = false, date)!!
        val (range, placeId) = corrections().single()
        assertEquals(TimeRange(stay.startTime, stay.endTime), range)
        assertNotEquals(2L, placeId)
        assertEquals("見本さんの家", place(placeId!!).name)
        assertEquals(null to "見本石油", place(2).let { it.name to it.poiName })

        assertNull(fixes.revert(fix))
        assertTrue(corrections().isEmpty())
    }

    @Test
    fun `ほかの訪問も新しい場所にするなら、場所を増やさずに名前を付け替えて施設名を外し、元に戻せる`() = runBlocking<Unit> {
        visitedNow()
        visitedBefore()
        val count = places.getPlaces().size
        val fix = fixes.assignNew(stay, NewPlace("見本さんの家"), everyVisit = true, date)!!
        assertTrue(corrections().isEmpty())
        assertEquals(count, places.getPlaces().size)
        assertEquals("見本さんの家" to null, place(2).let { it.name to it.poiName })
        assertNotNull(place(2).poiDismissedAt)
        assertEquals(listOf<Long?>(2), f.db.confirmationDao().getBetween(0, Long.MAX_VALUE).map { it.placeId })

        assertNull(fixes.revert(fix))
        assertEquals(null to "見本石油", place(2).let { it.name to it.poiName })
        assertTrue(f.db.confirmationDao().getBetween(0, Long.MAX_VALUE).isEmpty())
    }

    @Test
    fun `来たのが今回だけの自動の場所は、聞かずに名前を付け替え、同じ位置に場所を2つ作らない`() = runBlocking<Unit> {
        visitedNow()
        val count = places.getPlaces().size
        val shop = PoiCandidate("となりの店", "fsq:shop", 35.2, 139.0, 10.0, externalId = "abc")
        fixes.assignFacility(stay, shop, everyVisit = null, date)!!
        assertEquals(count, places.getPlaces().size)
        assertEquals(Triple("となりの店", "abc", null), place(2).let { Triple(it.name, it.externalPlaceId, it.poiName) })
        assertTrue(corrections().isEmpty())
    }

    @Test
    fun `聞いていなくて、手で付けた名前がある・ほかにも来ているなら、今の場所の名前は変えない`() = runBlocking<Unit> {
        visitedNow()
        f.timeline.renamePlace(2, "いつもの店", PlaceEntity.CATEGORY_NONE)
        fixes.assignNew(stay, NewPlace("見本さんの家"), everyVisit = null, date)!!
        assertEquals("いつもの店", place(2).name)

        f.timeline.renamePlace(2, null, PlaceEntity.CATEGORY_NONE)
        visitedBefore()
        fixes.assignNew(stay, NewPlace("見本さんの家"), everyVisit = null, date)!!
        assertNull(place(2).name)
    }

    @Test
    fun `自宅だった場所を、ほかの訪問も含めて別の場所にすると、自宅の種別も外れる`() = runBlocking<Unit> {
        visitedNow()
        f.timeline.renamePlace(2, null, PlaceEntity.CATEGORY_HOME)
        fixes.assignNew(stay, NewPlace("見本さんの家"), everyVisit = true, date)!!
        assertEquals("見本さんの家" to PlaceEntity.CATEGORY_OTHER, place(2).let { it.name to it.category })
    }
}
