package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** 場所の国と、現地のタイムゾーン（[LocalZones]） */
class LocalZonesTest {
    private val zones = LocalZones(CountryFinder())
    private val tokyo = ZoneId.of("Asia/Tokyo")
    private val summer = Instant.parse("2026-07-01T00:00:00Z").toEpochMilli()
    private val winter = Instant.parse("2026-12-30T00:00:00Z").toEpochMilli()
    private val hour = 3_600_000L

    private fun hours(lat: Double, lon: Double, time: Long = winter) = zones.of(lat, lon)!!.let { it.country to it.offsetAt(time) / 3600.0 }

    @Test
    fun `街の国と時差が分かる`() {
        assertEquals("JP" to 9.0, hours(35.6812, 139.7671))
        assertEquals("US" to -8.0, hours(37.7749, -122.4194)) // サンフランシスコ
        assertEquals("US" to -7.0, hours(37.7749, -122.4194, summer)) // 夏時間
        assertEquals("US" to -5.0, hours(40.7580, -73.9855)) // ニューヨーク
        assertEquals("US" to -10.0, hours(21.2793, -157.8293)) // ホノルル
        assertEquals("US" to -7.0, hours(33.4484, -112.0740, summer)) // フェニックス（夏時間がない）
        assertEquals("GB" to 0.0, hours(51.5074, -0.1278))
        assertEquals("FR" to 1.0, hours(48.8566, 2.3522))
        assertEquals("KR" to 9.0, hours(37.5665, 126.9780))
        assertEquals("TW" to 8.0, hours(25.0330, 121.5654))
        assertEquals("TH" to 7.0, hours(13.7563, 100.5018))
        assertEquals("IN" to 5.5, hours(28.6139, 77.2090))
        assertEquals("NP" to 5.75, hours(27.7172, 85.3240))
        assertEquals("AU" to 11.0, hours(-33.8688, 151.2093)) // シドニー（南半球の夏時間）
        assertEquals("AU" to 9.5, hours(-12.4634, 130.8456)) // ダーウィン
        assertEquals("CN" to 8.0, hours(31.2304, 121.4737))
    }

    @Test
    fun `国境の近くの街は、隣の国の空港が近くても、その国の時差になる`() {
        assertEquals("ES", hours(42.4245, -8.6430).first) // ポンテベドラ（ポルトの空港に近い）
        assertEquals(1.0, hours(42.4245, -8.6430).second, 0.0)
        assertEquals("PT" to 0.0, hours(41.8060, -6.7567)) // ブラガンサ
        assertEquals("SM" to 1.0, hours(43.9424, 12.4578)) // 空港のない国（サンマリノ）は、近い空港の時差にする
    }

    @Test
    fun `海の上は分からない`() {
        assertNull(zones.of(40.0, -170.0))
    }

    private fun point(lat: Double, lon: Double, time: Long) =
        LocationEntity(fixTime = time, receivedAt = time, savedAt = time, latitude = lat, longitude = lon, accuracy = 10f, provider = "fused")

    private fun visit(start: Long, end: Long, lat: Double, lon: Double) = TimelineEntry(VisitSegment(start, end, lat, lon, 10.0, emptyList()))

    private fun flight(start: Long, end: Long, vararg points: LocationEntity) =
        TimelineEntry(TripSegment(start, end, MovementMode.VEHICLE, points.toList(), 1.0, 1.0, 1.0, inference = TripInference.FLIGHT))

    @Test
    fun `日本だけにいた日は、何も付けない`() {
        val entries = listOf(visit(winter, winter + hour, 35.68, 139.76), visit(winter + hour, winter + 2 * hour, 26.21, 127.68))
        assertNull(zones.ofDay(entries, tokyo))
        assertNull(zones.ofDay(emptyList(), tokyo))
        assertNull(zones.ofDay(listOf(TimelineEntry(GapSegment(winter, winter + hour))), tokyo))
    }

    @Test
    fun `時差のない国へ行った日も、国は付ける`() {
        val spans = zones.ofDay(listOf(visit(winter, winter + hour, 37.5665, 126.9780)), tokyo)
        assertEquals("KR", spans!!.single().start!!.country)
    }

    @Test
    fun `飛行機は、出た国と着いた国が付く`() {
        val sfo = point(37.6189, -122.3750, winter + hour)
        val nrt = point(35.7720, 140.3929, winter + 12 * hour)
        val spans = zones.ofDay(
            listOf(
                visit(winter, winter + hour, 37.6189, -122.3750), flight(winter + hour, winter + 12 * hour, sfo, nrt),
                visit(winter + 12 * hour, winter + 13 * hour, 35.7720, 140.3929)
            ), tokyo
        )!!
        assertEquals(listOf("US" to "US", "US" to "JP", "JP" to "JP"), spans.map { it.start?.country to it.end?.country })
        assertEquals(ZoneId.of("America/Los_Angeles"), spans[1].start!!.zone)
    }

    @Test
    fun `日付で切った飛行機は、その日にいた側の国だけが付く`() {
        val sfo = point(37.6189, -122.3750, winter - 5 * hour)
        val nrt = point(35.7720, 140.3929, winter + 6 * hour)
        val spans = zones.ofDay(listOf(flight(winter, winter + 6 * hour, sfo, nrt), visit(winter + 6 * hour, winter + 7 * hour, 35.7720, 140.3929)), tokyo)
        // 0時にはまだ飛んでいて、着いてからは日本だけ
        assertNull(spans)
    }

    @Test
    fun `記録のない間は、前後の区間に合わせる`() {
        val gap = TimelineEntry(GapSegment(winter + hour, winter + 2 * hour))
        val spans = zones.ofDay(listOf(visit(winter, winter + hour, 21.2793, -157.8293), gap), tokyo)!!
        assertEquals("US", spans[1].start!!.country)
        assertEquals("US", spans[1].end!!.country)
    }

    @Test
    fun `空港のデータは、どれもこの端末で使えるタイムゾーンを持つ`() {
        assertTrue(Airports.bundled.all.size > 7_000)
        val names = Airports.bundled.all.map { it.zone }.distinct()
        assertEquals(emptyList<String>(), names.filter { runCatching { ZoneId.of(it) }.isFailure })
        assertEquals("HND", Airports.bundled.near(35.5494, 139.7798, 5_000.0)?.iata)
        assertEquals("ISG", Airports.bundled.near(24.3964, 124.2450, 1_000.0)?.iata) // 移転した後の位置（tools/airports）
        assertNull(Airports.bundled.near(35.6812, 139.7671, 5_000.0)) // 東京駅
    }
}
