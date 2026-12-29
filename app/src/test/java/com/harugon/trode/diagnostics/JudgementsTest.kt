package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.PlaceMatcher
import com.harugon.trode.timeline.PlacePriors
import com.harugon.trode.timeline.RouteEvidence
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.timeline.VisitSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class JudgementsTest {
    private val minute = 60_000L
    private val dayMs = 24 * 60 * minute

    /** 緯度 0.0001 度は約 11m */
    private fun place(id: Long, name: String, latitude: Double = 35.0, category: String = PlaceEntity.CATEGORY_NONE) =
        PlaceEntity(placeId = id, latitude = latitude, longitude = 139.0, radiusMeters = 80.0, name = name, category = category, createdAt = 0, updatedAt = 0)

    private fun visit(day: Int, minutes: Int, placeId: Long = 1) =
        VisitEntity(placeId = placeId, startTime = day * dayMs, endTime = day * dayMs + minutes * minute, latitude = 35.0, longitude = 139.0)

    private fun stay(minutes: Int) = VisitSegment(10 * dayMs, 10 * dayMs + minutes * minute, 35.0, 139.0, 30.0, emptyList())

    private fun decide(stay: VisitSegment, places: List<PlaceEntity>, visits: List<VisitEntity>) =
        PlaceMatcher.compare(stay, places.first(), places, PlacePriors(visits, ZoneId.of("Asia/Tokyo")))

    private fun doubt(stay: VisitSegment, places: List<PlaceEntity>, visits: List<VisitEntity>) =
        Judgements.placeDoubt(stay, decide(stay, places, visits), Judgements.usualMs(stay, 1, visits))

    @Test
    fun `ふだんよりかなり短い滞在は、待っていただけかを聞く`() {
        val shop = listOf(place(1, "駅の中の店"))
        // 店に入ったのは1回（1時間44分）で、ほかは駅で待っていただけ（15分・11分）
        val visits = listOf(visit(1, 104), visit(2, 15), visit(10, 11))
        assertTrue(doubt(stay(11), shop, visits)!!.contains("待っていただけ"))
        assertNull("ふだんどおりの長さ", doubt(stay(60), shop, visits))
        assertNull("比べる訪問がない", doubt(stay(11), shop, listOf(visit(10, 11))))
        assertNull("ふだんから短い場所", doubt(stay(5), shop, listOf(visit(1, 20), visit(2, 20))))
        assertNull("自宅には少しだけ戻ることも多い", doubt(stay(11), listOf(place(1, "家", category = PlaceEntity.CATEGORY_HOME)), visits))
    }

    @Test
    fun `自動で決めなかった施設を挙げ、その場所だと答えてあれば聞き直さない`() {
        val unnamed = listOf(place(1, ""))
        val decision = decide(stay(60), unnamed, emptyList())
        assertEquals("近くに「カフェ」があり、どこにいたかを自動では決めませんでした。行っていれば選んでください", Judgements.placeDoubt(stay(60), decision, null, listOf("カフェ")))
        assertNull(Judgements.placeDoubt(stay(60), decision, null))
        assertNull(Judgements.placeDoubt(stay(60), decision.copy(timesChosen = 1), null, listOf("カフェ")))
    }

    @Test
    fun `住所しか分からない場所は、名前の分かる候補が近くにあるときだけ、どこにいたかを聞く`() {
        val address = place(1, "").copy(addressShort = "見本市見本町")
        val other = place(2, "", 35.0001).copy(addressShort = "見本市隣町")
        assertNull("近くも住所だけなら、選べるものがない", doubt(stay(60), listOf(address, other), emptyList()))
        assertNull("短いことでは聞かない", doubt(stay(11), listOf(address), listOf(visit(1, 104), visit(2, 104))))
        assertEquals("近くの「書店」にいたのかもしれません", doubt(stay(60), listOf(address, place(2, "書店", 35.0001)), emptyList()))
        assertEquals("選んだわけは書かない", emptyList<String>(), Judgements.placeReasons(decide(stay(60), listOf(address), listOf(visit(1, 60)))))
        assertTrue("施設名が付いていれば分かっている", address.copy(poiName = "カフェ").isIdentified)
        assertTrue("自宅は分かっている", address.copy(autoCategory = PlaceEntity.CATEGORY_HOME).isIdentified)
        assertTrue("住所だけでは分かっていない", !address.isIdentified)
    }

    @Test
    fun `近くの場所と差が小さいときだけ聞き、選んだ理由を書く`() {
        val near = listOf(place(1, "カフェ"), place(2, "書店", 35.0001))
        assertTrue(doubt(stay(60), near, emptyList())!!.contains("「書店」"))
        val far = listOf(place(1, "カフェ"), place(2, "書店", 35.0006))
        val visits = listOf(visit(1, 60), visit(2, 60))
        assertNull(doubt(stay(60), far, visits))
        val decision = decide(stay(60), far, visits)
        assertEquals(listOf("近くの「書店」より近い", "ほかの日に2回訪れている"), Judgements.placeReasons(decision))
        assertEquals("答えたことと Wi-Fi を先に、2つまで出す", listOf("前に3回、ここだと答えた場所", "見えた Wi-Fi が、前にここを選んだときと似ている"),
            Judgements.placeReasons(decision.copy(timesChosen = 3, sameWifi = true)))
        assertEquals("初めての場所", listOf("場所の中心から約0m"), Judgements.placeReasons(decide(stay(60), near.take(1), emptyList())))
        // 確定した日の場所より、今の記録ではほかの場所のほうがありそう
        val replaced = listOf(place(1, "カフェ", 35.0006), place(2, "書店"))
        assertTrue(doubt(stay(60), replaced, emptyList())!!.contains("「書店」のほうが"))
        val lower = decide(stay(60), replaced, emptyList()).let { it.copy(chosen = it.chosen.copy(visits = 2)) }
        assertEquals("「書店」のほうがありそうと聞くときは、「書店」よりよいわけを並べない",
            listOf("ほかの日に2回訪れている", "場所の中心から約67m"), Judgements.placeReasons(lower))
    }

    @Test
    fun `電車か車かは、地図と照らし合わせても決めきれなかったときだけ聞く`() {
        val trip = TripSegment(0, 20 * minute, MovementMode.VEHICLE, emptyList(), 10_000.0, 10.0, 20.0)
        val evidence = RouteEvidence(samples = 1, railRatio = 0.0, railOnlyRatio = 0.0, roadRatio = 0.0, stops = 0, stationStops = 0, offStationStops = 0, stations = 0)
        val issue = Judgements.tripIssue(trip, null, evidence, null)!!
        assertEquals(QualityKind.VEHICLE, issue.kind)
        assertTrue(issue.reasons.single().contains("平均時速30km"))
        assertNull("分かっている", Judgements.tripIssue(trip, VehicleKind.TRAIN, evidence, null))
        assertNull("まだ照らし合わせていない", Judgements.tripIssue(trip, null, null, null))
        assertNull("続いている移動", Judgements.tripIssue(trip.copy(isOngoing = true), null, evidence, null))
        assertNotNull(issue.mode)
    }

    @Test
    fun `電車か車か決めきれないわけは、割合を並べずにひとことで書く`() {
        fun summary(samples: Int, rail: Double, road: Double = 0.0) = RouteEvidence(samples = samples, railRatio = rail, roadRatio = road).undecidedSummary()
        assertEquals("精度のよい位置が少なく、見分けられませんでした", summary(1, 0.0))
        assertEquals("線路と道路が近く、見分けられませんでした", summary(20, 0.85, 0.9))
        assertEquals("線路に沿う所と離れた所があり、見分けられませんでした", summary(20, 0.6, 0.9))
        assertEquals("地図の道路とも線路とも重ならず、見分けられませんでした", summary(20, 0.1, 0.3))
    }

    @Test
    fun `同じ滞在の候補は1つにまとめる`() {
        val walked = QualityIssue(QualityKind.VISIT, 5, 10, "歩いた")
        val gap = QualityIssue(QualityKind.GAP, 20, 30, "途切れ")
        val found = listOf(walked.copy(kind = QualityKind.PLACE), QualityIssue(QualityKind.PLACE, 20, 40, "短い"))
        assertEquals(listOf(QualityKind.GAP, QualityKind.PLACE, QualityKind.VISIT), Judgements.merge(listOf(gap, walked), found).map { it.kind })
    }
}
