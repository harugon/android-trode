package com.harugon.trode.service

import com.google.android.gms.location.DetectedActivity
import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.data.local.CarLinkEntity
import com.harugon.trode.diagnostics.VehicleSignals
import com.harugon.trode.timeline.TimelineDay
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
class DetectedActivityNamesTest {
    private fun names(vararg activities: Pair<Int, Int>): List<String>? =
        DetectedActivityNames.candidatesJson(activities.map { DetectedActivity(it.first, it.second) })
            ?.let(::JSONArray)?.let { a -> List(a.length()) { a.getJSONObject(it).getString("type") } }

    @Test
    fun `道路の乗り物と鉄道が届いたら乗り物として扱い、細かい名前は候補に残す`() {
        assertEquals("ライブラリが番号をそのまま返す", listOf(16, 17), listOf(16, 17).map { DetectedActivity(it, 50).type })
        assertEquals(ActivityEntity.TYPE_IN_VEHICLE, DetectedActivityNames.typeOf(16))
        assertEquals(ActivityEntity.TYPE_IN_VEHICLE, DetectedActivityNames.typeOf(17))
        assertEquals(ActivityEntity.TYPE_UNKNOWN, DetectedActivityNames.typeOf(DetectedActivity.TILTING))
        assertEquals(
            "細かい種類は、上位3件を押し出さず、信頼度が低くても残す",
            listOf("IN_VEHICLE", "STILL", "WALKING", "IN_RAIL_VEHICLE", "IN_ROAD_VEHICLE"),
            names(0 to 80, 17 to 60, 3 to 15, 7 to 12, 8 to 11, 16 to 5)
        )
        assertEquals(listOf("STILL"), names(3 to 90, 4 to 5))
        assertNull(names(4 to 5))
    }

    @Test
    fun `技術診断は、その日の接続と届いた種類を数える`() {
        val date = LocalDate.of(2026, 12, 10)
        val day = TimelineDay.of(date, ZoneId.of("Asia/Tokyo"))
        fun activity(type: String, vararg candidates: Pair<Int, Int>) = ActivityEntity(
            eventId = "e", detectedAt = day.start, receivedAt = day.start, savedAt = day.start, mostType = type, mostConfidence = 80,
            top3Json = DetectedActivityNames.candidatesJson(candidates.map { DetectedActivity(it.first, it.second) }), source = "AR_UPDATES"
        )
        val minute = 60_000L
        val signals = VehicleSignals.of(
            date, day,
            listOf(activity("IN_VEHICLE", 0 to 80, 16 to 70), activity("IN_VEHICLE", 0 to 80, 17 to 70), activity("IN_VEHICLE", 0 to 80), activity("STILL", 3 to 90)),
            listOf(
                CarLinkEntity(startTime = day.start - 10 * minute, endTime = day.start + 20 * minute),
                CarLinkEntity(startTime = day.start + 60 * minute, endTime = day.start + 90 * minute)
            )
        )
        assertEquals(VehicleSignals(date, links = 2, linkedMs = 50 * minute, vehicle = 3, road = 1, rail = 1), signals)
    }
}
