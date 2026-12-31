package com.harugon.trode.ui.screens

import com.harugon.trode.timeline.CountryFinder
import com.harugon.trode.timeline.LocalPlace
import com.harugon.trode.timeline.LocalZones
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.VisitSegment
import com.harugon.trode.ui.TimelineItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId

/** 一覧のどこに国の名前を挟むか（[countryMarks]）と、時差の言い方（[timeDifference]） */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ja-rJP")
class CountryMarksTest {
    private val hour = 3_600_000L
    private val base = Instant.parse("2026-12-30T00:00:00Z").toEpochMilli()
    private val tokyo = ZoneId.of("Asia/Tokyo")
    private val japan = LocalPlace("JP", tokyo)
    private val america = LocalPlace("US", ZoneId.of("America/Los_Angeles"))
    private val newYork = LocalPlace("US", ZoneId.of("America/New_York"))

    private fun visit(from: Int, to: Int, place: LocalPlace?) =
        TimelineItem(TimelineItem.Kind.VISIT, base + from * hour, base + to * hour, startPlace = place, endPlace = place)

    private fun trip(from: Int, to: Int, start: LocalPlace?, end: LocalPlace?) =
        TimelineItem(TimelineItem.Kind.TRIP, base + from * hour, base + to * hour, mode = MovementMode.VEHICLE, startPlace = start, endPlace = end)

    private fun shown(items: List<TimelineItem>) = countryMarks(items).mapValues { (_, m) -> m.above?.place to m.below?.place }

    @Test
    fun `国が付いていない日は、何も挟まない`() {
        assertTrue(countryMarks(listOf(visit(1, 2, null), trip(0, 1, null, null))).isEmpty())
        assertTrue(countryMarks(emptyList()).isEmpty())
    }

    @Test
    fun `国をまたいだ移動の、上に着いた国、下に出た国を挟む`() {
        assertEquals(mapOf(1 to (japan to america)), shown(listOf(visit(12, 13, japan), trip(1, 12, america, japan), visit(0, 1, america))))
    }

    @Test
    fun `同じ国の中でも、時差が変われば挟む`() {
        assertEquals(mapOf(0 to (newYork to america)), shown(listOf(trip(1, 6, america, newYork), visit(0, 1, america))))
    }

    @Test
    fun `外国にずっといた日は、いちばん上に1つだけ出す`() {
        assertEquals(mapOf(0 to (america to null)), shown(listOf(visit(2, 3, america), trip(1, 2, america, america), visit(0, 1, america))))
    }

    @Test
    fun `移動の記録がないまま国が変わったら、境に両方を出す`() {
        assertEquals(mapOf(0 to (null to japan), 1 to (america to null)), shown(listOf(visit(12, 13, japan), visit(0, 1, america))))
    }

    @Test
    fun `夏時間が切り替わる夜に同じ所にいても、別の所へ移ったことにしない`() {
        // アメリカは 2026-03-08 の2時に、ヨーロッパは 2026-03-29 の1時（UTC）に進む
        for ((place, night) in listOf(newYork to "2026-03-08T03:00:00Z", LocalPlace("FR", ZoneId.of("Europe/Paris")) to "2026-03-28T22:00:00Z")) {
            val from = Instant.parse(night).toEpochMilli()
            val stay = TimelineItem(TimelineItem.Kind.VISIT, from, from + 8 * hour, startPlace = place, endPlace = place)
            assertEquals(false, stay.changesPlace)
            assertEquals(mapOf(0 to (place to null)), shown(listOf(stay)))
        }
    }

    @Test
    fun `ヨーロッパの中で時差のない国へ移ったら、国は挟むが、現地時間とは断らない`() {
        val france = LocalPlace("FR", ZoneId.of("Europe/Paris")); val germany = LocalPlace("DE", ZoneId.of("Europe/Berlin"))
        val train = trip(1, 3, france, germany)
        assertEquals(mapOf(0 to (germany to france)), shown(listOf(train)))
        assertEquals(false, train.changesClock)
        assertEquals(true, trip(1, 3, france, LocalPlace("GB", ZoneId.of("Europe/London"))).changesClock)
    }

    @Test
    fun `プエルトリコやモナコに住む人も、ふだんの日は何も出さない`() {
        val zones = LocalZones(CountryFinder())
        for ((id, lat, lon) in listOf(
            Triple("America/Puerto_Rico", 18.4655, -66.1057), Triple("Europe/Monaco", 43.7384, 7.4246), Triple("Europe/San_Marino", 43.9424, 12.4578),
            Triple("Europe/Andorra", 42.5063, 1.5218), Triple("Arctic/Longyearbyen", 78.2232, 15.6267), Triple("US/Pacific", 37.7749, -122.4194)
        )) assertNull(id, zones.ofDay(listOf(TimelineEntry(VisitSegment(base, base + hour, lat, lon, 10.0, emptyList()))), ZoneId.of(id)))
    }

    @Test
    fun `乗り継いだ日は、間の国を2回出す`() {
        val korea = LocalPlace("KR", ZoneId.of("Asia/Seoul"))
        val marks = shown(listOf(trip(6, 14, korea, america), visit(3, 6, korea), trip(1, 3, japan, korea), visit(0, 1, japan)))
        assertEquals(mapOf(0 to (america to korea), 2 to (korea to japan)), marks)
    }

    @Test
    fun `時差は、端末の国との差を言う`() {
        fun text(zone: String, country: String, time: Long = base) = timeDifference(CountryMark(LocalPlace(country, ZoneId.of(zone)), time), tokyo, "JP")
        assertEquals("日本より17時間遅れ", text("America/Los_Angeles", "US"))
        assertEquals("日本より16時間遅れ", text("America/Los_Angeles", "US", Instant.parse("2026-07-01T00:00:00Z").toEpochMilli()))
        assertEquals("日本より2時間進んでいる", text("Australia/Sydney", "AU"))
        assertEquals("日本より3時間30分遅れ", text("Asia/Kolkata", "IN"))
        assertNull(text("Asia/Seoul", "KR"))
        // 端末の国が分からない・同じ国の中の時差
        assertEquals("端末の時計より3時間遅れ", timeDifference(CountryMark(america, base), newYork.zone, "US"))
    }

    @Test
    fun `見出しの時刻は、出た所と着いた所の現地時間で書く`() {
        val start = Instant.parse("2026-12-30T19:31:00Z").toEpochMilli()
        val end = Instant.parse("2026-12-31T06:22:00Z").toEpochMilli()
        assertEquals("12月30日(水) 11:31〜15:22（現地時間）・10時間51分", detailSubtitle(start, end, live = false, zone = america.zone, endZone = tokyo))
        assertEquals("12月31日(木) 4:31〜15:22・10時間51分", detailSubtitle(start, end, live = false, zone = tokyo))
    }
}
