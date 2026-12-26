package com.harugon.trode.ui.replay

import com.harugon.trode.ui.TimelineItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * シネマの滞在地点（訪れた場所だけを小さな点で、同じ場所は1つに、今いる場所は名前だけ）
 */
class ReplayCinemaPlacesTest {

    private fun visit(start: Long, end: Long, placeId: Long?, lat: Double, name: String?) = TimelineItem(
        kind = TimelineItem.Kind.VISIT, startTime = start, endTime = end,
        placeId = placeId, placeName = name, centerLatitude = lat, centerLongitude = 139.0
    )

    private fun trip(start: Long, end: Long) = TimelineItem(kind = TimelineItem.Kind.TRIP, startTime = start, endTime = end)

    // 自宅 → 駅 → 自宅（同じ場所にもう一度）→ 名前のない場所
    private val items = listOf(
        visit(0, 100, 1, 35.0, "自宅"),
        trip(100, 200),
        visit(200, 300, 2, 35.1, "JR岐阜駅"),
        trip(300, 400),
        visit(400, 500, 1, 35.0, "自宅"),
        trip(500, 600),
        visit(600, 700, null, 35.2, null)
    )
    private val places = ReplayCinemaPlaces(items)

    @Test
    fun `今いる場所は点を出さず名前だけを添え、まだ行っていない場所は出さない`() {
        val frame = places.at(50)
        assertEquals(emptyList<ReplayPlaceDot>(), frame.visited)
        assertEquals(ReplayPlaceLabel(35.0, 139.0, "自宅"), frame.current)
    }

    @Test
    fun `移動中は名前を出さず、訪れた場所を点で出す`() {
        val frame = places.at(350)
        assertNull(frame.current)
        assertEquals(listOf(ReplayPlaceDot(35.0, 139.0), ReplayPlaceDot(35.1, 139.0)), frame.visited)
    }

    @Test
    fun `同じ場所に何度来ても点は1つで、今いる場所の点は前に来ていても出さない`() {
        assertEquals(listOf(ReplayPlaceDot(35.1, 139.0)), places.at(450).visited)
        assertEquals(listOf(ReplayPlaceDot(35.0, 139.0), ReplayPlaceDot(35.1, 139.0)), places.at(550).visited)
    }

    @Test
    fun `名前のない場所は名前を出さない。1日の最後の瞬間も最後の滞在にいるとみなす`() {
        val frame = places.at(700)
        assertNull(frame.current)
        assertEquals(2, frame.visited.size)
        assertEquals(places.at(650).key, frame.key)
    }

    @Test
    fun `出すものが同じあいだは、同じものを返す（地図を書き直さない）`() {
        val first = places.at(210)
        assertSame(first, places.at(290))
    }
}
