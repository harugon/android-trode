package com.harugon.trode.timeline

import com.harugon.trode.data.local.CarLinkEntity
import com.harugon.trode.data.local.TripRouteEntity
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarLinksTest {
    private val t0 = 1_800_000_000_000L
    private fun at(minute: Int) = t0 + minute * 60_000L
    private fun links(vararg minutes: Pair<Int, Int>) = CarLinks(minutes.map { (from, to) -> CarLinkEntity(startTime = at(from), endTime = at(to)) })

    @Test
    fun `移動の大半でつながっていれば車とし、つながっていなければ分からないままにする`() {
        val car = VehicleKind.ROAD_VEHICLE
        assertEquals("無線で2分遅れてつながった", car, links(2 to 11).kindOf(at(0), at(10)))
        assertEquals("降りたあともつながったまま", car, links(0 to 60).kindOf(at(0), at(10)))
        assertNull(links(20 to 40).kindOf(at(0), at(10)))
        assertNull(CarLinks.NONE.kindOf(at(0), at(10)))
        assertNull("駅まで車で行き、そのまま電車に乗った", links(0 to 10).kindOf(at(0), at(50)))
        assertNull("長さのない移動", links(0 to 10).kindOf(at(5), at(5)))
    }

    @Test
    fun `短い切断はつなぎ、重なった記録は二重に数えない`() {
        assertEquals(1, links(0 to 4, 6 to 10).spans.size)
        assertEquals(2, links(0 to 4, 9 to 12).spans.size)
        assertNull(links(0 to 4, 0 to 4, 1 to 3).kindOf(at(0), at(10)))
        assertEquals("長い接続の中に短い接続", at(30), links(0 to 30, 5 to 6).spans.single().last)
    }

    @Test
    fun `手直しには譲り、地図と推定より優先する`() {
        val links = links(1 to 20)
        val train = TripRouteEntity(startTime = at(0), endTime = at(20), kind = "TRAIN", names = "東海道線", checkedAt = 0)
        val road = train.copy(kind = "ROAD_VEHICLE", names = "国道1号")
        val fixed = VehicleKindCorrectionEntity(startTime = at(0), endTime = at(20), kind = "TRAIN", createdAt = 0)
        val estimates = mapOf(at(0) to SectionEstimate(VehicleKind.TRAIN, 0, count = 3, corrected = 0, settled = true))
        val pass = HerePass(at(0), at(20), MovementMode.VEHICLE, emptyList())
        fun name(routes: List<TripRouteEntity>, corrections: List<VehicleKindCorrectionEntity> = emptyList()) =
            PassNames(routes, corrections, emptyList(), estimates, links).of(pass).title
        assertEquals("車", name(emptyList()))
        assertEquals("車", name(listOf(train)))
        assertEquals("東海道線", name(listOf(train), listOf(fixed)))
        fun known(routes: List<TripRouteEntity>, corrections: List<VehicleKindCorrectionEntity> = emptyList()) =
            VehicleKinds(routes, corrections, emptyList(), links).of(at(0), at(20))
        assertEquals(RailMatcher.Known.NOT_TRAIN, known(listOf(train)))
        assertEquals(RailMatcher.Known.NOT_TRAIN, known(listOf(road)))
        assertEquals(RailMatcher.Known.TRAIN, known(emptyList(), listOf(fixed)))
    }
}
