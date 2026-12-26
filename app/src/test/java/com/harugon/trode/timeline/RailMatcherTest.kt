package com.harugon.trode.timeline

import com.harugon.trode.timeline.RailFixtures.Ride
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 移動の経路から、どの路線のどの駅間に乗ったかを決める */
class RailMatcherTest {
    private val network = RailFixtures.network
    private val matcher = RailMatcher(network)
    private val unknown = RailMatcher.Known.UNKNOWN

    private fun trip(vararg rides: Ride, kmh: Double = 45.0, hidden: Boolean = false) =
        RailTrip.of(RailFixtures.day(0L to rides.toList(), kmh = kmh, hidden = hidden)).single()

    private fun show(legs: List<RailLeg>) = legs.map { "${network.lines[it.line].name}:${it.from}-${it.to}" }

    private val enoden = Ride("江ノ島電鉄線", "江ノ島電鉄", "藤沢", "鎌倉")

    @Test
    fun 線路の上を駅から駅まで走った移動は電車と分からなくても塗る() {
        val match = matcher.match(trip(enoden), unknown)
        assertEquals(listOf("江ノ島電鉄線:藤沢-鎌倉"), show(match.legs))
        assertEquals(RailFixtures.edges(enoden), match.legs.flatMap { it.edges }.toSet())
        assertTrue(match.options.isEmpty())
    }

    @Test
    fun 別の路線へ続けて乗った移動は路線ごとに分ける() {
        val match = matcher.match(
            trip(Ride("東海道線", "JR東日本", "品川", "大船"), Ride("横須賀線", "JR東日本", "大船", "鎌倉"), kmh = 50.0), RailMatcher.Known.TRAIN
        )
        assertEquals(listOf("東海道線", "横須賀線"), match.legs.map { network.lines[it.line].name })
        assertEquals("大船" to "鎌倉", match.legs.last().let { it.from to it.to })
    }

    @Test
    fun 車と分かっている移動と飛行機は線路の上でも塗らない() {
        assertEquals(emptyList<RailLeg>(), matcher.match(trip(enoden), RailMatcher.Known.NOT_TRAIN).legs)
        val flight = trip(enoden).let {
            RailTrip(it.start, it.end, it.meters, it.startLatitude, it.startLongitude, it.endLatitude, it.endLongitude, airborne = true, it.paths)
        }
        assertEquals(emptyList<RailLeg>(), matcher.match(flight, RailMatcher.Known.TRAIN).legs)
    }

    @Test
    fun 線路から離れた道を走った移動は塗らない() {
        // 江ノ電の線路から北へ約400m ずらした道
        val shifted = trip(enoden).let { t ->
            val paths = t.paths.map { p ->
                MovementPath(p.mode, DoubleArray(p.size * 2) { i -> if (i % 2 == 0) p.longitude(i / 2) else p.latitude(i / 2) + 400 / 111_000.0 }, p.startTime, p.endTime)
            }
            RailTrip(t.start, t.end, t.meters, t.startLatitude + 400 / 111_000.0, t.startLongitude, t.endLatitude + 400 / 111_000.0, t.endLongitude, false, paths)
        }
        val match = matcher.match(shifted, unknown)
        assertTrue(match.legs.isEmpty() && match.options.isEmpty())
    }

    @Test
    fun 道路の上を走る路面電車は車と見分けられないので確かめる() {
        val match = matcher.match(trip(Ride("宇品線", "広島電鉄", "紙屋町東", "広島港（宇品）"), kmh = 15.0), unknown)
        assertTrue(match.legs.isEmpty())
        assertEquals(listOf("宇品線:紙屋町東-広島港（宇品）"), show(match.options.single().legs))
    }

    @Test
    fun 両端しか分からない地下鉄は考えられる路線を挙げて確かめる() {
        val match = matcher.match(trip(Ride("半蔵門線", "東京メトロ", "渋谷", "大手町"), kmh = 30.0, hidden = true), unknown)
        assertTrue(match.legs.isEmpty())
        assertTrue(match.options.any { show(it.legs) == listOf("半蔵門線:渋谷-大手町") })
        assertTrue(match.options.size <= 3)
    }
}
