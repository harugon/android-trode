package com.harugon.trode.integration

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.timeline.GapSegment
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VisitSegment
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class WebhookPayloadTest {

    private val tokyo = ZoneId.of("Asia/Tokyo")
    private val minute = 60_000L
    private val date = LocalDate.of(2026, 10, 5)
    private val dayStart = date.atStartOfDay(tokyo).toInstant().toEpochMilli()
    private val nextDayStart = date.plusDays(1).atStartOfDay(tokyo).toInstant().toEpochMilli()

    // 2026-10-05 09:00 JST
    private val base = dayStart + 9 * 60 * minute

    private fun point(t: Long, lat: Double) = LocationEntity(
        fixTime = t, receivedAt = t, savedAt = t,
        latitude = lat, longitude = 139.0, accuracy = 8f, speed = 1.3f,
        provider = LocationEntity.PROVIDER_GPS
    )

    private val home = PlaceEntity(
        placeId = 1, latitude = 35.0, longitude = 139.0, radiusMeters = 60.0,
        autoCategory = PlaceEntity.CATEGORY_HOME, address = "東京都千代田区丸の内1丁目9",
        createdAt = 0, updatedAt = 0
    )
    private val cafe = PlaceEntity(
        placeId = 2, latitude = 35.001, longitude = 139.0, radiusMeters = 40.0,
        poiName = "Café \"A&B\"", poiType = "amenity=cafe", createdAt = 0, updatedAt = 0
    )

    private fun entries(ongoing: Boolean = false) = listOf(
        // 0時から（前日から続く）自宅
        TimelineEntry(VisitSegment(dayStart, base, 35.0, 139.0, 30.0, emptyList()), home),
        TimelineEntry(
            TripSegment(
                startTime = base,
                endTime = base + 10 * minute,
                mode = MovementMode.WALKING,
                // 直線上の点は間引かれて始点と終点だけになる
                points = (0..10).map { point(base + it * minute, 35.0 + it * 0.0001) },
                distanceMeters = 111.0,
                medianSpeedMps = 1.3,
                maxSpeedMps = 1.5
            )
        ),
        TimelineEntry(
            VisitSegment(base + 10 * minute, base + 70 * minute, 35.001, 139.0, 20.0, emptyList(), isOngoing = ongoing),
            cafe
        ),
        TimelineEntry(GapSegment(base + 70 * minute, base + 100 * minute)),
        // 翌日まで続く自宅（エンジンは翌日0時の1ms前で切る）
        TimelineEntry(VisitSegment(base + 100 * minute, nextDayStart - 1, 35.0, 139.0, 30.0, emptyList()), home)
    )

    private fun dayData(detail: WebhookDetail = WebhookDetail.FULL, ongoing: Boolean = false): JSONObject {
        val content = WebhookPayload.day(date, tokyo, dayStart, nextDayStart, entries(ongoing), isFinal = false, detail)
        val root = JSONObject(WebhookPayload.body(WebhookPayload.EVENT_DAY, content, "install-1", "delivery-1", base, tokyo))
        assertEquals("timeline.day", root.getString("event"))
        assertEquals("install-1", root.getString("installationId"))
        assertEquals("2026-10-05T09:00:00+09:00", root.getString("sentAt"))
        return root.getJSONObject("data")
    }

    @Test
    fun 手で直した移動には印が付き_直していない移動には書かない() {
        val trip = dayData().getJSONArray("timeline").getJSONObject(1)
        assertFalse(trip.has("corrected"))

        val corrected = entries().mapIndexed { i, e ->
            if (i == 1) TimelineEntry((e.segment as TripSegment).copy(mode = MovementMode.BICYCLE, isCorrected = true)) else e
        }
        val content = WebhookPayload.day(date, tokyo, dayStart, nextDayStart, corrected, isFinal = false, WebhookDetail.FULL)
        val data = JSONObject(WebhookPayload.body(WebhookPayload.EVENT_DAY, content, "i", "d", base, tokyo)).getJSONObject("data")
        val correctedTrip = data.getJSONArray("timeline").getJSONObject(1)
        assertTrue(correctedTrip.getBoolean("corrected"))
        assertEquals("BICYCLE", correctedTrip.getString("mode"))
        // 直すと中身が変わったことになり、送り直される
        val original = WebhookPayload.day(date, tokyo, dayStart, nextDayStart, entries(), isFinal = false, WebhookDetail.FULL)
        assertNotEquals(original.contentHash, content.contentHash)
    }

    @Test
    fun 時刻は端末のタイムゾーンのオフセットつきで_日付で切れた滞在には印が付く() {
        val timeline = dayData().getJSONArray("timeline")
        val first = timeline.getJSONObject(0)
        assertEquals("2026-10-05T00:00:00+09:00", first.getString("start"))
        assertEquals("2026-10-05T09:00:00+09:00", first.getString("end"))
        assertTrue(first.getBoolean("startsBeforeDay"))
        assertFalse(first.has("endsAfterDay"))
        assertEquals(540, first.getInt("minutes"))

        val last = timeline.getJSONObject(4)
        assertEquals("2026-10-06T00:00:00+09:00", last.getString("end"))
        assertTrue(last.getBoolean("endsAfterDay"))
        assertEquals(13 * 60 + 20, last.getInt("minutes"))
    }

    @Test
    fun 移動には前後の滞在先と_間引いた経路が付く() {
        val trip = dayData().getJSONArray("timeline").getJSONObject(1)
        assertEquals("trip", trip.getString("type"))
        assertEquals(1, trip.getLong("fromPlaceId"))
        assertEquals(2, trip.getLong("toPlaceId"))
        assertEquals(2, trip.getInt("pathPoints"))
        val path = PathEncoding.decode(trip.getString("path"))
        assertEquals(35.0, path.first().first, 1e-5)
        assertEquals(35.001, path.last().first, 1e-5)
    }

    @Test
    fun 滞在には場所のIDと名前と種別が付き_場所は名前の出どころつきで1回だけ載る() {
        val data = dayData()
        val cafeVisit = data.getJSONArray("timeline").getJSONObject(2)
        assertEquals(2, cafeVisit.getLong("placeId"))
        assertEquals("Café \"A&B\"", cafeVisit.getString("placeName"))

        val places = data.getJSONArray("places")
        assertEquals(2, places.length())
        val homePlace = places.getJSONObject(0)
        assertEquals("自宅", homePlace.getString("name"))
        assertEquals("category", homePlace.getString("nameSource"))
        assertEquals("HOME", homePlace.getString("category"))
        assertEquals("auto", homePlace.getString("categorySource"))
        assertEquals("poi", places.getJSONObject(1).getString("nameSource"))
        assertEquals("amenity=cafe", places.getJSONObject(1).getString("poiType"))
    }

    @Test
    fun 要約は手段別と場所の種別ごとに集計する() {
        val summary = dayData().getJSONObject("summary")
        assertEquals(3, summary.getInt("visits"))
        assertEquals(1, summary.getInt("trips"))
        assertEquals(30, summary.getInt("gapMinutes"))
        val walking = summary.getJSONObject("byMode").getJSONObject("WALKING")
        assertEquals(10, walking.getInt("minutes"))
        assertEquals(111, walking.getInt("distanceMeters"))
        val byCategory = summary.getJSONObject("minutesByCategory")
        assertEquals(540 + 800, byCategory.getInt("HOME"))
        assertEquals(60, byCategory.getInt("OTHER"))
    }

    @Test
    fun 詳しさを下げると座標と経路を送らない() {
        val places = dayData(WebhookDetail.PLACES)
        assertTrue(places.getJSONArray("timeline").getJSONObject(0).has("latitude"))
        assertFalse(places.getJSONArray("timeline").getJSONObject(1).has("path"))

        val names = dayData(WebhookDetail.NAMES)
        assertFalse(names.toString().contains("latitude"))
        assertFalse(names.toString().contains("\"path\""))
        assertEquals("東京都千代田区丸の内1丁目9", names.getJSONArray("places").getJSONObject(0).getString("address"))

        val snapshot = WebhookPayload.places(listOf(home, cafe), WebhookDetail.NAMES)
        assertFalse(snapshot.data.toString().contains("latitude"))
    }

    @Test
    fun 内容のハッシュは送信IDや時刻に左右されず_内容が変わると変わる() {
        fun hash(isFinal: Boolean = false, ongoing: Boolean = false, detail: WebhookDetail = WebhookDetail.FULL) =
            WebhookPayload.day(date, tokyo, dayStart, nextDayStart, entries(ongoing), isFinal, detail).contentHash

        assertEquals(hash(), hash())
        assertNotEquals(hash(), hash(isFinal = true))
        assertNotEquals(hash(), hash(ongoing = true))
        assertNotEquals(hash(), hash(detail = WebhookDetail.NAMES))
        assertTrue(dayData(ongoing = true).getJSONArray("timeline").getJSONObject(2).getBoolean("ongoing"))

        val renamed = cafe.copy(name = "いつものカフェ")
        assertNotEquals(
            WebhookPayload.places(listOf(home, cafe), WebhookDetail.FULL).contentHash,
            WebhookPayload.places(listOf(home, renamed), WebhookDetail.FULL).contentHash
        )
    }

    @Test
    fun 続いている滞在が伸びただけでは中身が変わったとみなさず_滞在が終わると変わる() {
        fun day(entries: List<TimelineEntry>) =
            WebhookPayload.day(date, tokyo, dayStart, nextDayStart, entries, isFinal = false, WebhookDetail.FULL)

        val arrived = entries().take(2) + TimelineEntry(
            VisitSegment(base + 10 * minute, base + 20 * minute, 35.001, 139.0, 20.0, emptyList(), isOngoing = true), cafe
        )
        // 30分後: 終了時刻・中心・半径が少し変わっている
        val stillThere = entries().take(2) + TimelineEntry(
            VisitSegment(base + 10 * minute, base + 50 * minute, 35.00101, 139.00001, 25.0, emptyList(), isOngoing = true), cafe
        )
        assertEquals(day(arrived).contentHash, day(stillThere).contentHash)
        // 本文には新しい終了時刻が入っている（送るときは最新）
        assertNotEquals(day(arrived).data, day(stillThere).data)

        val left = entries().take(2) + TimelineEntry(
            VisitSegment(base + 10 * minute, base + 50 * minute, 35.00101, 139.00001, 25.0, emptyList()), cafe
        )
        assertNotEquals(day(stillThere).contentHash, day(left).contentHash)
    }

    @Test
    fun statusは最後の滞在と最後に記録された時刻を表す() {
        val last = point(base + 65 * minute, 35.001)
        val atCafe = entries(ongoing = true).take(3)
        val data = JSONObject(
            WebhookPayload.status(atCafe, last, trackingEnabled = true, tokyo, WebhookDetail.FULL).data.toString()
        )
        assertEquals("visit", data.getString("state"))
        assertTrue(data.getBoolean("ongoing"))
        assertEquals("2026-10-05T09:10:00+09:00", data.getString("since"))
        assertEquals("Café \"A&B\"", data.getString("placeName"))
        assertEquals("2026-10-05T10:05:00+09:00", data.getString("lastLocationAt"))
        assertEquals(35.001, data.getDouble("latitude"), 1e-6)
        assertTrue(data.getBoolean("trackingEnabled"))

        val walking = JSONObject(
            WebhookPayload.status(entries().take(2), last, trackingEnabled = true, tokyo, WebhookDetail.NAMES).data.toString()
        )
        assertEquals("trip", walking.getString("state"))
        assertEquals("WALKING", walking.getString("mode"))
        assertEquals(1, walking.getLong("fromPlaceId"))
        assertFalse(walking.has("latitude"))

        val nothing = JSONObject(WebhookPayload.status(emptyList(), null, trackingEnabled = false, tokyo, WebhookDetail.FULL).data.toString())
        assertEquals("unknown", nothing.getString("state"))
        assertTrue(nothing.isNull("lastLocationAt"))
    }

    @Test
    fun 記録のない日と場所の一覧とpingも妥当なJSONになる() {
        val empty = WebhookPayload.day(date, tokyo, dayStart, nextDayStart, emptyList(), isFinal = true, WebhookDetail.FULL)
        val data = JSONObject(WebhookPayload.body(WebhookPayload.EVENT_DAY, empty, "i", "d", base, tokyo)).getJSONObject("data")
        assertEquals(0, data.getJSONArray("timeline").length())
        assertEquals(0, data.getJSONObject("summary").getJSONObject("byMode").length())

        val places = WebhookPayload.places(listOf(cafe, home), WebhookDetail.FULL)
        val placesRoot = JSONObject(WebhookPayload.body(WebhookPayload.EVENT_PLACES, places, "i", "d", base, tokyo))
        assertEquals("places.snapshot", placesRoot.getString("event"))
        assertEquals(1, placesRoot.getJSONObject("data").getJSONArray("places").getJSONObject(0).getLong("id"))

        val ping = JSONObject(WebhookPayload.pingBody("i", "p-1", base, tokyo))
        assertEquals("ping", ping.getString("event"))
    }

    @Test
    fun 本文は同じモデルで読み戻せる() {
        val content = WebhookPayload.day(date, tokyo, dayStart, nextDayStart, entries(), isFinal = true, WebhookDetail.FULL)
        val body = WebhookPayload.body(WebhookPayload.EVENT_DAY, content, "install-1", "delivery-1", base, tokyo)

        val envelope = WebhookPayload.json.decodeFromString(WebhookEnvelope.serializer(), body)
        assertEquals(WebhookPayload.FORMAT_VERSION, envelope.formatVersion)
        val day = WebhookPayload.json.decodeFromJsonElement(WebhookDayData.serializer(), envelope.data)
        assertTrue(day.isFinal)
        assertEquals(
            listOf(WebhookVisit::class, WebhookTrip::class, WebhookVisit::class, WebhookGap::class, WebhookVisit::class),
            day.timeline.map { it::class }
        )
        val trip = day.timeline[1] as WebhookTrip
        assertEquals(1L, trip.fromPlaceId)
        assertEquals(null, trip.inferred)
        assertTrue((day.timeline[0] as WebhookVisit).startsBeforeDay)
        assertFalse((day.timeline[2] as WebhookVisit).startsBeforeDay)
    }

    @Test
    fun nullは書き_既定値の印は書かない() {
        val timeline = dayData().getJSONArray("timeline")
        val trip = timeline.getJSONObject(1)
        assertTrue(trip.has("inferred") && trip.isNull("inferred"))
        assertFalse(trip.has("ongoing"))
        assertFalse(trip.has("startsBeforeDay"))
        val place = dayData().getJSONArray("places").getJSONObject(1)
        assertTrue(place.has("userName") && place.isNull("userName"))
    }

    @Test
    fun 署名はタイムスタンプと本文のHMAC_SHA256() {
        // python3: hmac.new(b"s3cret", b'1700000000.{"event": "ping"}', hashlib.sha256).hexdigest()
        assertEquals(
            "sha256=dea3c13f062abb5feeed3405c3d570a89e2539ed6ef8dda0bb2f037980fa7964",
            WebhookSignature.sign("s3cret", 1_700_000_000L, "{\"event\": \"ping\"}")
        )
    }

    @Test
    fun 初回は昨日と今日を送り_以後は未確定の日から今日まで() {
        val today = LocalDate.of(2026, 10, 18)
        assertEquals(listOf(today.minusDays(1), today), WebhookSchedule.daysToSend(null, today))
        assertEquals(listOf(today), WebhookSchedule.daysToSend(today, today))
        assertEquals(emptyList<LocalDate>(), WebhookSchedule.daysToSend(today.plusDays(1), today))

        // 長くオフラインだった場合は1回あたりの日数を抑え、古い日から送る
        val days = WebhookSchedule.daysToSend(today.minusDays(30), today)
        assertEquals(WebhookSchedule.MAX_DAYS_PER_RUN, days.size)
        assertEquals(today.minusDays(30), days.first())
        assertEquals(31, WebhookSchedule.daysToSend(today.minusDays(30), today, Int.MAX_VALUE).size)
    }

    @Test
    fun 日付が変わって4時間たつと確定() {
        assertFalse(WebhookSchedule.isFinal(nextDayStart, nextDayStart + 3 * 60 * minute))
        assertTrue(WebhookSchedule.isFinal(nextDayStart, nextDayStart + 4 * 60 * minute))
    }
}
