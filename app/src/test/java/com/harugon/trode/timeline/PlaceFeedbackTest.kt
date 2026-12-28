package com.harugon.trode.timeline

import com.harugon.trode.data.local.ConfirmationEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitCorrectionEntity
import com.harugon.trode.data.local.VisitEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** 滞在の場所の「正しい」「正しくない」からの学習（位置はすべて架空のもの） */
class PlaceFeedbackTest {
    private val hour = 60 * 60 * 1000L
    private val day = 24 * hour
    private val base = 1_780_000_000_000L
    private val latitude = 35.0
    private val longitude = 139.0

    /** 基準の点から東へ [meters] の経度 */
    private fun east(meters: Double) = longitude + meters / (111_320 * Math.cos(Math.toRadians(latitude)))

    // 40m 離れた隣り合う2つの店
    private val cafe = place(1, 0.0)
    private val shop = place(2, 40.0)
    private val places = listOf(cafe, shop)

    private fun place(id: Long, x: Double) =
        PlaceEntity(placeId = id, latitude = latitude, longitude = east(x), radiusMeters = 50.0, createdAt = 0, updatedAt = 0)

    private fun visit(placeId: Long, n: Int, x: Double) =
        VisitEntity(placeId = placeId, startTime = base + n * day, endTime = base + n * day + hour, latitude = latitude, longitude = east(x))

    private fun mark(target: String, placeId: Long?, n: Int) = ConfirmationEntity(
        confirmationId = n.toLong(), target = target, localDate = 0, startTime = base + n * day, endTime = base + n * day + hour, placeId = placeId, createdAt = n.toLong()
    )

    private fun correction(placeId: Long, n: Int) =
        VisitCorrectionEntity(startTime = base + n * day, endTime = base + n * day + hour, placeId = placeId, createdAt = 0)

    /** [n] 日目の、東へ [x] メートルの滞在に当てはめる場所 */
    private fun find(
        x: Double, n: Int, visits: List<VisitEntity>,
        marks: List<ConfirmationEntity> = emptyList(), corrections: List<VisitCorrectionEntity> = emptyList()
    ): Long? {
        val priors = PlacePriors(visits, ZoneId.of("Asia/Tokyo"), PlaceFeedback(marks, corrections, visits))
        val start = base + n * day
        return PlaceMatcher.findPlace(latitude, east(x), places, 30.0, start + hour / 2, priors, TimeRange(start, start + hour))?.placeId
    }

    /** よく行くカフェ（20回）と、たまに行く店（1回） */
    private val history = (0 until 20).map { visit(1, it, 5.0) } + visit(2, 20, 30.0)

    @Test
    fun 正誤がなければ今までどおりよく行く場所が選ばれる() {
        assertEquals(1L, find(25.0, 30, history))
        assertEquals(1L, find(25.0, 30, history, marks = listOf(mark(ConfirmationEntity.VISIT, null, 3))))
    }

    @Test
    fun 別の場所に直した滞在の近くでは次から直した場所を選ぶ() {
        val visits = history + visit(2, 21, 25.0)
        assertEquals(2L, find(25.0, 30, visits, corrections = listOf(correction(2, 21))))
        // 離れたところでは、直したことに引っ張られない
        assertEquals(1L, find(-10.0, 30, visits, corrections = listOf(correction(2, 21))))
    }

    @Test
    fun まとめて確かめた滞在はその場所のままにするがほかの滞在には使わない() {
        val visits = history + visit(2, 21, 25.0)
        assertEquals("1つずつの正しいは、近くの滞在でも選びやすくする", 2L, find(25.0, 30, visits, listOf(mark(ConfirmationEntity.VISIT, 2, 21))))
        val marks = listOf(mark(ConfirmationEntity.DAY_VISIT, 2, 21))
        assertEquals(2L, find(25.0, 21, visits, marks))
        assertEquals(1L, find(25.0, 30, visits, marks))
        assertTrue(PlaceFeedback(marks, emptyList(), visits).chosen(2).isEmpty())
        assertEquals("あとで正しくないとした", 1L, find(25.0, 21, visits, marks + mark(ConfirmationEntity.VISIT_NOT, 2, 21)))
    }

    @Test
    fun 正しくないとした場所はその滞在には当てはめず近くの滞在でも選びにくくする() {
        val visits = history + visit(1, 21, 25.0)
        val marks = listOf(mark(ConfirmationEntity.VISIT_NOT, 1, 21))
        assertEquals(2L, find(25.0, 21, visits, marks))
        assertEquals(2L, find(25.0, 30, visits, marks))
        assertEquals(1L, find(0.0, 30, visits, marks))
        // どちらも正しくなければ、当てはめない（新しい場所を作る）
        assertNull(find(25.0, 21, visits, marks + mark(ConfirmationEntity.VISIT_NOT, 2, 21)))
    }

    @Test
    fun 正しいとした滞在はほかの日の訪問が増えても変わらない() {
        val visits = history + visit(2, 21, 25.0)
        assertEquals(1L, find(25.0, 21, visits))
        assertEquals(2L, find(25.0, 21, visits, listOf(mark(ConfirmationEntity.VISIT, 2, 21))))
    }

    @Test
    fun あとから付けた答えを使う() {
        val visits = history + visit(2, 21, 25.0)
        // カフェで正しいとしたあとで、店に直した
        val feedback = PlaceFeedback(listOf(mark(ConfirmationEntity.VISIT, 1, 21)), listOf(correction(2, 21)), visits)
        assertTrue(feedback.score(2, latitude, east(25.0)) > 0)
        assertEquals(0.0, feedback.score(1, latitude, east(25.0)), 1e-9)
        assertNull(feedback.confirmedPlace(base + 21 * day, base + 21 * day + hour))
    }

    @Test
    fun 何度正しいとしても重みには上限があり離れた場所は選ばない() {
        val visits = (0 until 200).map { visit(1, it, 0.0) }
        val marks = (0 until 200).map { mark(ConfirmationEntity.VISIT, 1, it) }
        assertTrue(PlaceFeedback(marks, emptyList(), visits).score(1, latitude, longitude) <= PlaceFeedback.WEIGHT)
        // 店の真上の滞在は、カフェを何度確かめていても店になる
        assertEquals(2L, find(75.0, 300, visits + visit(2, 250, 45.0), marks))
    }

    @Test
    fun 手動で店を選んだ滞在は正しいと同じに扱い近くの次の滞在の手がかりにする() {
        val named = visit(2, 21, 25.0)
        val visits = history + named
        fun find(n: Int, marks: List<ConfirmationEntity> = emptyList()): Long? {
            val start = base + n * day
            val priors = PlacePriors(visits, ZoneId.of("Asia/Tokyo"), PlaceFeedback(marks, emptyList(), visits, listOf(named)))
            return PlaceMatcher.findPlace(latitude, east(25.0), places, 30.0, start + hour / 2, priors, TimeRange(start, start + hour))?.placeId
        }
        assertEquals(2L, find(21))
        assertEquals(2L, find(30))
        // あとから「正しくない」にしたら、そちらを使う
        assertEquals(1L, find(21, listOf(mark(ConfirmationEntity.VISIT_NOT, 2, 21))))
    }

    @Test
    fun 正しくないとしたあとで選び直した場所はもう拒まない() {
        val visits = history + visit(2, 21, 25.0)
        val range = TimeRange(base + 21 * day, base + 21 * day + hour)
        fun feedback(chosenAt: Long) =
            PlaceFeedback(listOf(mark(ConfirmationEntity.VISIT_NOT, 2, 21)), listOf(correction(2, 21).copy(createdAt = chosenAt)), visits)
        // 誤って「正しくない」としたあとで、同じ店に選び直した
        assertFalse(feedback(chosenAt = 22).isRejected(2, range.start, range.end))
        assertTrue(feedback(chosenAt = 22).score(2, latitude, east(25.0)) > 0)
        // 選んだあとで「正しくない」としたなら、そちらを使う
        assertTrue(feedback(chosenAt = 20).isRejected(2, range.start, range.end))
        assertTrue(feedback(chosenAt = 20).score(2, latitude, east(25.0)) < 0)
        assertTrue(feedback(chosenAt = 20).chosen(2).isEmpty())
    }

    @Test
    fun 同じ滞在への答えはいくつ重なっても1回と数える() {
        val named = visit(2, 21, 25.0)
        val visits = history + named
        fun score(feedback: PlaceFeedback) = feedback.score(2, latitude, east(25.0))
        val once = score(PlaceFeedback(listOf(mark(ConfirmationEntity.VISIT, 2, 21)), emptyList(), visits))
        assertEquals(PlaceFeedback.WEIGHT / 2, once, 1e-6)
        assertEquals(once, score(PlaceFeedback(listOf(mark(ConfirmationEntity.VISIT, 2, 21)), listOf(correction(2, 21)), visits, listOf(named))), 1e-9)
        val twice = score(PlaceFeedback(listOf(21, 22).map { mark(ConfirmationEntity.VISIT, 2, it) }, emptyList(), visits + visit(2, 22, 25.0)))
        assertTrue("別の滞在なら増える", twice > once)
    }
}
