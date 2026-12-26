package com.harugon.trode.importer

import com.harugon.trode.timeline.ImportedTripTypes
import com.harugon.trode.timeline.MovementMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.OffsetDateTime

/** 書き出しファイルの読み取り（android.util.JsonReader を使うので Robolectric で動かす） */
@RunWith(RobolectricTestRunner::class)
class GoogleTimelineParserTest {

    private fun parse(json: String) = GoogleTimelineParser.parse(json.byteInputStream())
    private fun at(text: String) = OffsetDateTime.parse(text).toInstant().toEpochMilli()

    private fun reasonOf(bytes: ByteArray): UnsupportedTimelineException.Reason {
        try {
            GoogleTimelineParser.parse(bytes.inputStream())
        } catch (e: UnsupportedTimelineException) {
            return e.reason
        }
        fail("断られなかった")
        error("")
    }

    private val android = """
        {
          "semanticSegments": [
            {
              "startTime": "2024-04-03T08:00:00.000+09:00", "endTime": "2024-04-03T10:00:00.000+09:00",
              "timelinePath": [
                { "point": "35.6812000°, 139.7671000°", "time": "2024-04-03T09:32:00.000+09:00" },
                { "point": "35.6900000°, 139.7000000°", "time": "2024-04-03T09:40:00.000+09:00" }
              ]
            },
            {
              "startTime": "2024-04-03T08:00:00.000+09:00", "endTime": "2024-04-03T09:30:00.000+09:00",
              "startTimeTimezoneUtcOffsetMinutes": 540, "endTimeTimezoneUtcOffsetMinutes": 540,
              "visit": {
                "hierarchyLevel": 0, "probability": 0.8,
                "topCandidate": {
                  "placeId": "ChIJ-tokyo", "semanticType": "INFERRED_WORK", "probability": 0.7,
                  "placeLocation": { "latLng": "35.6812°, 139.7671°" }
                }
              }
            },
            {
              "startTime": "2024-04-03T08:10:00.000+09:00", "endTime": "2024-04-03T08:40:00.000+09:00",
              "visit": { "hierarchyLevel": 1, "topCandidate": { "placeId": "ChIJ-shop", "placeLocation": { "latLng": "35.6813°, 139.7672°" } } }
            },
            {
              "startTime": "2024-04-03T09:30:00.000+09:00", "endTime": "2024-04-03T09:50:00.000+09:00",
              "activity": {
                "start": { "latLng": "35.6812°, 139.7671°" }, "end": { "latLng": "35.7000°, 139.6900°" },
                "distanceMeters": 7421.5, "probability": 0.9,
                "topCandidate": { "type": "IN_TRAIN", "probability": 0.6 }
              }
            },
            {
              "startTime": "2024-04-04T00:00:00.000+09:00", "endTime": "2024-04-10T00:00:00.000+09:00",
              "timelineMemory": { "trip": { "distanceFromOriginKms": 100, "destinations": [ { "identifier": { "placeId": "x" } } ] } }
            }
          ],
          "rawSignals": [ { "position": { "LatLng": "35.0°, 139.0°", "timestamp": "2024-04-03T08:00:00.000+09:00" } }, { "wifiScan": { "devicesRecords": [] } } ],
          "userLocationProfile": { "frequentPlaces": [] }
        }
    """.trimIndent()

    @Test
    fun `Android の書き出しから滞在・移動・経路の点を読む`() {
        val result = parse(android)
        assertEquals("階層の内側の滞在と、旅の思い出は使わない", 2, result.records.size)
        val visit = result.records[0] as ImportedRecord.Visit
        assertEquals(at("2024-04-03T08:00:00+09:00"), visit.start)
        assertEquals(at("2024-04-03T09:30:00+09:00"), visit.end)
        assertEquals(35.6812, visit.latitude, 1e-9)
        assertEquals("ChIJ-tokyo", visit.placeId)
        assertEquals("INFERRED_WORK", visit.type)
        val trip = result.records[1] as ImportedRecord.Trip
        assertEquals("IN_TRAIN", trip.type)
        assertEquals(7421.5, trip.distanceMeters!!, 1e-9)
        assertEquals("経路の2点と、移動の両端", 4, result.points.size)
        assertEquals(at("2024-04-03T09:32:00+09:00"), result.points.time(1))
        assertEquals(35.6812, result.points.latitude(1), 1e-7)
        assertEquals(1, result.placeCount)
    }

    @Test
    fun `iPhone の書き出しは位置・数値の書き方が違っても同じに読む`() {
        val result = parse(
            """
            [
              { "endTime": "2024-05-01T10:00:00.000+09:00", "startTime": "2024-05-01T09:00:00.000+09:00",
                "visit": { "hierarchyLevel": "0", "topCandidate": { "probability": "0.9", "semanticType": "Inferred Home",
                  "placeID": "ChIJ-home", "placeLocation": "geo:35.100000,139.200000" }, "probability": "0.8" } },
              { "endTime": "2024-05-01T10:30:00.000+09:00", "startTime": "2024-05-01T10:00:00.000+09:00",
                "activity": { "probability": "0.9", "end": "geo:35.110000,139.210000", "start": "geo:35.100000,139.200000",
                  "topCandidate": { "type": "in passenger vehicle", "probability": "0.7" }, "distanceMeters": "1500.25" } },
              { "endTime": "2024-05-01T12:00:00.000+09:00", "startTime": "2024-05-01T10:00:00.000+09:00",
                "timelinePath": [ { "point": "geo:35.105000,139.205000", "durationMinutesOffsetFromStartTime": "9" } ] }
            ]
            """.trimIndent()
        )
        val visit = result.records[0] as ImportedRecord.Visit
        assertEquals("INFERRED_HOME", visit.type)
        assertEquals("ChIJ-home", visit.placeId)
        val trip = result.records[1] as ImportedRecord.Trip
        assertEquals(1500.25, trip.distanceMeters!!, 1e-9)
        assertEquals(MovementMode.VEHICLE, ImportedTripTypes.of(trip.type)?.mode)
        assertEquals(at("2024-05-01T10:09:00+09:00"), result.points.time(1))
    }

    @Test
    fun `位置のない滞在・時刻の決まっていない滞在・止まっていただけの移動は使わない`() {
        val result = parse(
            """
            {"semanticSegments": [
              {"startTime": "2024-05-01T00:00:00Z", "endTime": "2024-05-01T01:00:00Z", "visit": {"topCandidate": {"placeId": "a"}}},
              {"startTime": "2024-05-01T01:00:00Z", "endTime": "2024-05-01T02:00:00Z", "visit": {"isTimelessVisit": true, "topCandidate": {"placeLocation": {"latLng": "35.1°, 139.1°"}}}},
              {"startTime": "2024-05-01T02:00:00Z", "endTime": "2024-05-01T03:00:00Z", "activity": {"topCandidate": {"type": "STILL"}}},
              {"startTime": "2024-05-01T03:00:00Z", "endTime": "2024-05-01T04:00:00Z", "activity": {"topCandidate": {"type": "UNKNOWN_ACTIVITY_TYPE"}}}
            ]}
            """.trimIndent()
        )
        assertEquals(1, result.records.size)
        assertNull((result.records.single() as ImportedRecord.Trip).distanceMeters)
    }

    @Test
    fun `取り込めないファイルは理由を分けて断る`() {
        assertEquals(UnsupportedTimelineException.Reason.EMPTY, reasonOf(ByteArray(0)))
        assertEquals(UnsupportedTimelineException.Reason.ZIP, reasonOf(byteArrayOf(0x50, 0x4B, 3, 4, 0)))
        assertEquals(UnsupportedTimelineException.Reason.NOT_JSON, reasonOf("<?xml version=\"1.0\"?><gpx/>".toByteArray()))
        assertEquals(UnsupportedTimelineException.Reason.TAKEOUT, reasonOf("""{"locations": [{"latitudeE7": 1}]}""".toByteArray()))
        assertEquals(UnsupportedTimelineException.Reason.TAKEOUT, reasonOf("""{"timelineObjects": []}""".toByteArray()))
        assertEquals(UnsupportedTimelineException.Reason.NO_RECORDS, reasonOf("""{"semanticSegments": []}""".toByteArray()))
        assertEquals(UnsupportedTimelineException.Reason.NO_RECORDS, reasonOf("""{"name": "ほかのファイル"}""".toByteArray()))
        assertEquals("途中で切れている", UnsupportedTimelineException.Reason.BROKEN, reasonOf(android.take(900).toByteArray()))
    }

    @Test
    fun `先頭に BOM があっても読め、読んだ大きさを知らせる`() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + android.toByteArray()
        var read = 0L
        assertEquals(2, GoogleTimelineParser.parse(bytes.inputStream()) { read = it }.records.size)
        assertTrue(read >= android.toByteArray().size)
    }

    @Test
    fun `時刻は小数の桁とタイムゾーンの書き方が違っても読む`() {
        for (text in listOf("2024-02-29T23:59:59.123+09:00", "2024-02-29T14:59:59.123456Z", "2024-02-29T14:59:59Z", "2024-02-29T10:29:59.5-04:30")) {
            assertEquals(text, at(text), GoogleTimelineParser.parseTime(text))
        }
        assertNull(GoogleTimelineParser.parseTime("2024-02-30T00:00:00Z"))
        assertNull(GoogleTimelineParser.parseTime("きのう"))
        assertNull(GoogleTimelineParser.parseTime(null))
    }

    @Test
    fun `重なる記録は後のものを切り詰め、日に入る部分だけを距離も割り振って返す`() {
        val hour = 3_600_000L
        val records = ImportedRecords(
            listOf(
                ImportedRecord.Trip(2 * hour, 6 * hour, 4000.0, "WALKING"),
                ImportedRecord.Visit(0, 3 * hour, 35.0, 139.0, null, null)
            ),
            ImportedPoints.Builder().build()
        )
        assertEquals(3 * hour, records.records[1].start)
        assertEquals(3000.0, (records.records[1] as ImportedRecord.Trip).distanceMeters!!, 1e-6)
        val clipped = records.between(4 * hour, 5 * hour).single() as ImportedRecord.Trip
        assertEquals(1000.0, clipped.distanceMeters!!, 1e-6)
        assertTrue(records.between(6 * hour, 9 * hour).isEmpty())
    }
}
