package com.harugon.trode.export

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.timeline.GapSegment
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VisitSegment
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import javax.xml.parsers.DocumentBuilderFactory

class TimelineExportFormatTest {

    private val tokyo = ZoneId.of("Asia/Tokyo")
    private val minute = 60_000L

    // 2026-10-05 09:00 JST
    private val base = 1_791_158_400_000L

    private fun point(t: Long, lat: Double, lon: Double) = LocationEntity(
        fixTime = t, receivedAt = t, savedAt = t,
        latitude = lat, longitude = lon, accuracy = 8f, speed = 1.3f,
        provider = LocationEntity.PROVIDER_GPS
    )

    // 名前に XML/CSV/JSON の特殊文字を含めて、エスケープを検証する
    private val place = PlaceEntity(
        placeId = 7, latitude = 35.0, longitude = 139.0, radiusMeters = 60.0,
        name = "Café \"A&B\" <本店>, 2F", address = "東京都千代田区丸の内1丁目",
        createdAt = 0, updatedAt = 0
    )

    private val entries = listOf(
        TimelineEntry(
            VisitSegment(base, base + 60 * minute, 35.0, 139.0, 40.0, emptyList()),
            place
        ),
        TimelineEntry(
            TripSegment(
                startTime = base + 60 * minute,
                endTime = base + 70 * minute,
                mode = MovementMode.WALKING,
                points = (0..10).map { point(base + (60 + it) * minute, 35.0 + it * 0.0001, 139.0) },
                distanceMeters = 111.0,
                medianSpeedMps = 1.3,
                maxSpeedMps = 1.5
            )
        ),
        TimelineEntry(GapSegment(base + 70 * minute, base + 100 * minute))
    )

    @Test
    fun GPXは妥当なXMLで_滞在は地点_移動は経路として出力される() {
        val gpx = buildString {
            append(TimelineExportFormat.gpxHeader(base))
            entries.forEach { e -> TimelineExportFormat.gpxWaypoint(e, tokyo)?.let { append(it) } }
            entries.forEach { e -> TimelineExportFormat.gpxTrack(e, tokyo)?.let { append(it) } }
            append(TimelineExportFormat.GPX_FOOTER)
        }
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(gpx.byteInputStream())

        val wpts = doc.getElementsByTagName("wpt")
        assertEquals(1, wpts.length)
        assertEquals("Café \"A&B\" <本店>, 2F", doc.getElementsByTagName("name").item(1).textContent)
        assertEquals(1, doc.getElementsByTagName("trk").length)
        assertEquals(11, doc.getElementsByTagName("trkpt").length)
        assertEquals("walking", doc.getElementsByTagName("type").item(1).textContent)
        // GPX 1.1 の順序: wpt は trk より前
        assertTrue(gpx.indexOf("<wpt") < gpx.indexOf("<trk>"))
    }

    @Test
    fun 書き出す範囲の外の測位点は移動から除き_点が足りない経路はGPXに出さない() {
        val trip = entries[1]
        // 範囲は移動の途中（60〜65分）から。前の点（日をまたぐ線をつなぐ補助の点）は出さない
        val clipped = TimelineExportFormat.withinRange(trip, base + 65 * minute, base + 200 * minute)
        val points = (clipped.segment as TripSegment).points
        assertEquals(6, points.size)
        assertTrue(points.all { it.fixTime >= base + 65 * minute })
        // 範囲に1点しか残らなければ、経路は出さない
        val single = TimelineExportFormat.withinRange(trip, base + 70 * minute, base + 200 * minute)
        assertEquals(null, TimelineExportFormat.gpxTrack(single, tokyo))
        // 範囲の中に収まっていれば、そのまま
        assertTrue(TimelineExportFormat.withinRange(trip, base, base + 200 * minute) === trip)
        assertTrue(TimelineExportFormat.withinRange(entries[0], base + 30 * minute, base + 40 * minute) === entries[0])
    }

    @Test
    fun 場所の一覧は書き出す滞在が参照する場所だけ() {
        val other = place.copy(placeId = 8, name = "期間の外の場所")
        assertEquals(7L, TimelineExportFormat.placeIdOf(entries[0]))
        assertEquals(null, TimelineExportFormat.placeIdOf(entries[1]))
        assertEquals(listOf(place), TimelineExportFormat.referencedPlaces(listOf(place, other), setOf(7L)))
    }

    @Test
    fun CSVは1行1エントリで_特殊文字が正しくクオートされる() {
        val csv = TimelineExportFormat.CSV_HEADER + entries.joinToString("") { TimelineExportFormat.csvRow(it, tokyo) }
        val lines = csv.trimEnd().split("\n")
        assertEquals(4, lines.size)
        assertTrue(lines[1], lines[1].startsWith("滞在,2026-10-05 09:00:00,2026-10-05 10:00:00,60,"))
        assertTrue(lines[1], lines[1].contains("\"Café \"\"A&B\"\" <本店>, 2F\""))
        assertTrue(lines[2], lines[2].startsWith("移動,") && lines[2].contains(",歩行,"))
        assertTrue(lines[3], lines[3].startsWith("記録なし,"))
        // 列数が全行で揃っている（クオート内のカンマを除く）
        val columnCounts = lines.map { splitCsv(it).size }
        assertEquals(columnCounts.first(), columnCounts.toSet().single())
    }

    @Test
    fun JSONは妥当で_場所とタイムラインを含む() {
        val json = buildString {
            append(TimelineExportFormat.jsonHeader(base, base, base + 100 * minute, listOf(place)))
            entries.forEachIndexed { i, e -> append(TimelineExportFormat.jsonEntry(e, isFirst = i == 0)) }
            append(TimelineExportFormat.JSON_FOOTER)
        }
        val root = JSONObject(json)
        assertEquals("Café \"A&B\" <本店>, 2F", root.getJSONArray("places").getJSONObject(0).getString("name"))
        val timeline = root.getJSONArray("timeline")
        assertEquals(3, timeline.length())
        assertEquals("visit", timeline.getJSONObject(0).getString("type"))
        assertEquals(7, timeline.getJSONObject(0).getLong("placeId"))
        val trip = timeline.getJSONObject(1)
        assertEquals("WALKING", trip.getString("mode"))
        assertEquals(11, trip.getJSONArray("points").length())
        assertEquals("gap", timeline.getJSONObject(2).getString("type"))
    }

    @Test
    fun 制御文字もJSONで正しくエスケープされる() {
        val text = "改行\nタブ\t\u0001\"引用\"\\"
        val entry = TimelineEntry(
            VisitSegment(base, base + 60 * minute, 35.0, 139.0, 40.0, emptyList()),
            place.copy(name = text)
        )
        val json = JSONObject(TimelineExportFormat.jsonEntry(entry, isFirst = true))
        assertEquals(text, json.getString("placeName"))
    }

    @Test
    fun JSONの値の形を決めたとおりに保つ() {
        val json = buildString {
            append(TimelineExportFormat.jsonHeader(base, base, base + 100 * minute, listOf(place)))
            entries.forEachIndexed { i, e -> append(TimelineExportFormat.jsonEntry(e, isFirst = i == 0)) }
            append(TimelineExportFormat.JSON_FOOTER)
        }
        val root = JSONObject(json)
        assertEquals("Trode", root.getString("app"))
        assertEquals(1, root.getInt("formatVersion"))
        assertEquals("2026-10-05T00:00:00Z", root.getJSONObject("range").getString("start"))

        val p = root.getJSONArray("places").getJSONObject(0)
        assertEquals(60, p.getInt("radiusMeters"))
        assertTrue(p.isNull("poiName"))

        val timeline = root.getJSONArray("timeline")
        val visit = timeline.getJSONObject(0)
        assertEquals("2026-10-05T00:00:00Z", visit.getString("start"))
        assertEquals(35.0, visit.getDouble("latitude"), 1e-9)

        val trip = timeline.getJSONObject(1)
        assertTrue(trip.isNull("inferred"))
        assertEquals(111.0, trip.getDouble("distanceMeters"), 1e-9)
        val point = trip.getJSONArray("points").getJSONObject(0)
        assertEquals(8.0, point.getDouble("accuracy"), 1e-9)
        assertEquals(1.3, point.getDouble("speed"), 1e-9)

        // 精度・速度のない点は、その項目を書かない
        val bare = TimelineEntry(
            TripSegment(
                startTime = base, endTime = base + minute, mode = MovementMode.WALKING,
                points = listOf(point(base, 35.0, 139.0).copy(accuracy = null, speed = null)),
                distanceMeters = 0.0, medianSpeedMps = 0.0, maxSpeedMps = 0.0
            )
        )
        val barePoint = JSONObject(TimelineExportFormat.jsonEntry(bare, isFirst = true))
            .getJSONArray("points").getJSONObject(0)
        assertTrue(!barePoint.has("accuracy") && !barePoint.has("speed"))
    }

    private fun splitCsv(line: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && quoted && i + 1 < line.length && line[i + 1] == '"' -> { current.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> { result += current.toString(); current.clear() }
                else -> current.append(c)
            }
            i++
        }
        result += current.toString()
        return result
    }
}
