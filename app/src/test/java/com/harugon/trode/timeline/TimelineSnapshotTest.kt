package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.TimelineItemEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class TimelineSnapshotTest {

    private val minute = 60_000L

    // 翌日の0時
    private val midnight = 1_000 * 24 * 60 * minute

    private fun point(t: Long, lat: Double) = LocationEntity(
        fixTime = t, receivedAt = t, savedAt = t, latitude = lat, longitude = 139.0, accuracy = 10f,
        provider = LocationEntity.PROVIDER_GPS
    )

    // 23:55 に地下へ入り、翌 0:10 に地上へ出た（間は GPS が取れない）
    private val locations = listOf(point(midnight - 5 * minute, 35.68), point(midnight + 10 * minute, 35.70))

    private fun undergroundTrip(dayStart: Long, start: Long, end: Long) = TimelineItemEntity(
        dayStart = dayStart, kind = TimelineItemEntity.KIND_TRIP, startTime = start, endTime = end,
        mode = MovementMode.VEHICLE.name, inference = TripInference.UNDERGROUND.name, distanceMeters = 2200.0
    )

    private fun render(item: TimelineItemEntity) =
        (TimelineSnapshot.render(listOf(item), locations, TimelineParams(), emptyMap()).single().segment as TripSegment)

    @Test
    fun `0時をまたぐ推定の移動は、日付の外側の端点も補って線にする（翌日側）`() {
        val trip = render(undergroundTrip(midnight, midnight, midnight + 10 * minute))
        assertEquals(listOf(midnight - 5 * minute, midnight + 10 * minute), trip.points.map { it.fixTime })
    }

    @Test
    fun `0時をまたぐ推定の移動は、日付の外側の端点も補って線にする（前日側）`() {
        val trip = render(undergroundTrip(midnight - 24 * 60 * minute, midnight - 5 * minute, midnight - 1))
        assertEquals(listOf(midnight - 5 * minute, midnight + 10 * minute), trip.points.map { it.fixTime })
    }
}
