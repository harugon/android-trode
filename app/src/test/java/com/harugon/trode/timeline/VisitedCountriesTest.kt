package com.harugon.trode.timeline

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.ui.PlacesMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** 記録のある国と、日本だけの機能・国の塗り分けを出すかどうか */
class VisitedCountriesTest {

    @Test
    fun 日本の記録だけならこれまでどおり() {
        for (visited in listOf(Visited(setOf("JP"), "JP"), Visited(setOf("JP"), "US"), Visited(emptySet(), "JP"), Visited(emptySet(), null))) {
            assertTrue(visited.japan)
            assertFalse(visited.abroad)
            assertEquals(PlacesMode.entries, PlacesMode.available(visited))
            assertEquals("市区町村", PlacesMode.MUNICIPALITIES.label(visited))
        }
    }

    @Test
    fun 日本の外の記録があれば国を塗り日本の記録がなければ鉄道を出さない() {
        val both = Visited(setOf("JP", "US"), "JP")
        assertTrue(both.japan && both.abroad)
        assertTrue(PlacesMode.RAILWAYS in PlacesMode.available(both))
        assertEquals("訪れた国", PlacesMode.MUNICIPALITIES.label(both))
        for (visited in listOf(Visited(setOf("US"), "JP"), Visited(emptySet(), "US"))) {
            assertFalse(visited.japan)
            assertTrue(visited.abroad)
            assertFalse(PlacesMode.RAILWAYS in PlacesMode.available(visited))
        }
    }

    @Test
    fun 滞在から国を塗る() {
        val world = CountryMap.load().paintable { it }
        val zone = ZoneId.of("Asia/Tokyo")
        val places = listOf(place(1, 35.68, 139.76), place(2, 1.29, 103.85), place(3, 0.0, -30.0))
        val visits = places.map { VisitEntity(placeId = it.placeId, startTime = it.placeId * DAY, endTime = it.placeId * DAY + 3_600_000, latitude = it.latitude, longitude = it.longitude) }
        val events = MunicipalityVisits.stays(visits, places, world, zone, CountryMap.COAST_M)
        assertEquals(setOf("JP", "SG"), events.map { world[it.code]!!.name }.toSet())
        assertFalse("南極は描けないので除く", world.municipalities.any { it.name == "AQ" })
    }

    private fun place(id: Long, latitude: Double, longitude: Double) =
        PlaceEntity(placeId = id, latitude = latitude, longitude = longitude, radiusMeters = 50.0, createdAt = 0, updatedAt = 0)

    private companion object { const val DAY = 86_400_000L }
}
