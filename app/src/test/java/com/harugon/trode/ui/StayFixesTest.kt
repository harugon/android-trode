package com.harugon.trode.ui

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitCorrectionEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.timeline.CommuteFixture
import com.harugon.trode.timeline.PlacePoiNamer
import com.harugon.trode.timeline.PoiCandidate
import com.harugon.trode.timeline.TimeRange
import com.harugon.trode.timeline.VisitSegment
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        // 編集として保存すると、裏で日を作り直して訪問の記録も変わるので、修正だけを入れる
        f.db.timelineSnapshotDao().insertVisitCorrection(VisitCorrectionEntity(startTime = whole.start, endTime = whole.end, placeId = 2, createdAt = 0))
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
    fun `今回だけ新しい場所にしたら、違うと言われた施設の名前を、その場所にまた自動で付けない`() = runBlocking<Unit> {
        visitedNow()
        visitedBefore()
        val fix = fixes.assignNew(stay, NewPlace(), everyVisit = false, date)!!
        val made = corrections().single().second!!
        assertNotNull(place(made).poiDismissedAt)
        assertFalse(PlacePoiNamer.needsLookup(place(made), f.clock.millis() + 30L * 24 * 3_600_000))
        assertEquals("今の場所の施設名はそのまま", "見本石油" to null, place(2).let { it.poiName to it.poiDismissedAt })
        assertNull(fixes.revert(fix))
        assertTrue(corrections().isEmpty())

        // 外した施設がなければ、今までどおり自動で調べる
        places.updatePoi(2, null, null, null, 0)
        fixes.assignNew(stay, NewPlace(), everyVisit = false, date)!!
        assertNull(place(corrections().single().second!!).poiDismissedAt)
    }

    @Test
    fun `新しい場所を選んだなら、施設の名前を含む名前でも、同じ施設とは推測しない`() = runBlocking<Unit> {
        visitedNow()
        visitedBefore()
        val house = NewPlace("見本石油の隣の家")
        fixes.assignNew(stay, house, everyVisit = false, date)!!
        assertNotNull(place(corrections().single().second!!).poiDismissedAt)
        assertEquals("見本石油", place(2).poiName)
        fixes.assignNew(stay, house, everyVisit = true, date)!!
        assertEquals("見本石油の隣の家" to null, place(2).let { it.name to it.poiName })
        assertNotNull(place(2).poiDismissedAt)
    }

    @Test
    fun `今いる滞在がまだ訪問の記録になくても、ほかに来た回数に入れ、聞かずに場所全体を変えない`() = runBlocking<Unit> {
        visitedNow()
        assertEquals(0, fixes.otherVisits(stay))
        stayToday(0, 40)
        assertEquals(1, fixes.otherVisits(stay))
        val live = stay.copy(startTime = f.at(f.date(14), 10), endTime = f.clock.now, isOngoing = true)
        assertEquals("今いる滞在を直すなら、今回には入れない", 1, fixes.otherVisits(live))
        fixes.assignNew(stay, NewPlace("見本さんの家"), everyVisit = null, date)!!
        assertEquals(null to "見本石油", place(2).let { it.name to it.poiName })

        // 記録に書かれた後も、2回とは数えない
        visited(f.at(f.date(14), 10) to f.at(f.date(14), 10, 20))
        assertEquals(1, fixes.otherVisits(stay))
    }

    /** 今日（14日）の10時から、場所2にいる（[from]〜[to] 分の記録を足し、時計を進める） */
    private suspend fun stayToday(from: Int, to: Int) {
        val start = f.at(f.date(14), 10)
        for (minute in from..to step 2) (start + minute * 60_000L).let { time ->
            f.db.locationDao().insert(
                LocationEntity(fixTime = time, receivedAt = time, savedAt = time, latitude = 35.2, longitude = 139.0, accuracy = 10f, provider = "fused", isAdopted = true)
            )
        }
        f.clock.now = start + to * 60_000L + 5_000
    }

    @Test
    fun `過去の滞在から全部変えるとき、今もその場所にいれば、保存した後の分も移る`() = runBlocking<Unit> {
        val today = f.date(14)
        stayToday(0, 40)
        visitedNow()
        // 訪問の記録は、今の滞在の途中までしか書かれていない
        visited(f.at(today, 10) to f.at(today, 10, 20))
        assertEquals(2L, f.timeline.ongoingStay()!!.place!!.placeId)
        fixes.assignPlace(stay, 1, everyVisit = true)!!
        val saved = f.db.timelineSnapshotDao().getVisitCorrections(0, Long.MAX_VALUE)
        assertEquals("終わった滞在は伸ばさない", listOf(false, true), saved.map { it.openEnd })

        stayToday(42, 100)
        val visits = f.timeline.buildDay(today, places.getPlaces(), f.zone).filter { it.segment is VisitSegment }
        assertEquals(listOf<Long?>(1), visits.map { it.place?.placeId })
        assertTrue(visits.single().segment.endTime >= f.at(today, 11, 40))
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
