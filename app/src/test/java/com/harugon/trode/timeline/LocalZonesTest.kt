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
    fun `アメリカの、時差の境目に近い街も合う`() {
        fun zone(lat: Double, lon: Double) = zones.of(lat, lon)!!.let { listOf(winter, summer).map { t -> it.offsetAt(t) / 3600.0 } }
        val eastern = listOf(-5.0, -4.0); val central = listOf(-6.0, -5.0); val mountain = listOf(-7.0, -6.0); val pacific = listOf(-8.0, -7.0); val arizona = listOf(-7.0, -7.0)
        assertEquals(eastern, zone(39.7684, -86.1581)) // インディアナポリス
        assertEquals(central, zone(41.5934, -87.3464)) // ゲーリー（同じインディアナ州）
        assertEquals(eastern, zone(38.2527, -85.7585)) // ルイビル
        assertEquals(central, zone(36.1627, -86.7816)) // ナッシュビル
        assertEquals(eastern, zone(35.9606, -83.9207)) // ノックスビル（同じテネシー州）
        assertEquals(central, zone(30.4213, -87.2169)) // ペンサコーラ（フロリダ州の西の端）
        assertEquals(mountain, zone(31.7619, -106.4850)) // エルパソ（テキサス州の西の端）
        assertEquals(arizona, zone(36.0544, -112.1401)) // グランドキャニオン（夏時間がない）
        assertEquals(mountain, zone(36.9980, -110.0985)) // モニュメントバレー（同じ州でも夏時間がある）
        assertEquals(pacific, zone(36.1699, -115.1398)) // ラスベガス
        assertEquals(listOf(-9.0, -8.0), zone(61.2181, -149.9003)) // アンカレッジ
    }

    @Test
    fun `アメリカ・ヨーロッパの国境の街は、すぐ隣の国と区別する`() {
        fun country(lat: Double, lon: Double) = zones.of(lat, lon)?.country
        assertEquals("US" to "CA", country(43.0962, -79.0377) to country(43.0896, -79.0849)) // ナイアガラの滝の両岸
        assertEquals("US" to "CA", country(42.3314, -83.0458) to country(42.3149, -83.0364)) // デトロイトとウィンザー
        assertEquals("US" to "MX", country(32.7157, -117.1611) to country(32.5149, -117.0382)) // サンディエゴとティフアナ
        assertEquals("FR" to "DE", country(48.5734, 7.7521) to country(48.5725, 7.8156)) // ストラスブールとケール
        assertEquals("CH" to "FR", country(47.5596, 7.5886) to country(47.5896, 7.5299)) // バーゼルと、フランスにあるその空港
        assertEquals("GB" to "IE", country(54.9966, -7.3086) to country(53.3498, -6.2603)) // デリーとダブリン
        assertEquals("DK" to "SE", country(55.6761, 12.5683) to country(55.6050, 13.0038)) // コペンハーゲンとマルメ
        assertEquals("AT" to "SK", country(48.2082, 16.3738) to country(48.1486, 17.1077)) // ウィーンとブラチスラバ
    }

    @Test
    fun `ヨーロッパの国の、離れた島の時差も合う`() {
        assertEquals("ES" to 1.0, hours(40.4168, -3.7038)) // マドリード
        assertEquals("ES" to 0.0, hours(28.4636, -16.2518)) // テネリフェ
        assertEquals("PT" to -1.0, hours(37.7412, -25.6756)) // アゾレス諸島
        assertEquals("RU" to 2.0, hours(54.7104, 20.4522)) // カリーニングラード
    }

    @Test
    fun `海外の領土は、本国ではなく、その島の時差になる`() {
        assertEquals("GP" to -4.0, hours(16.2411, -61.5331)) // グアドループ（国境のデータではフランス）
        assertEquals("RE" to 4.0, hours(-20.8823, 55.4504)) // レユニオン
        assertEquals("GF" to -3.0, hours(4.9224, -52.3135)) // 仏領ギアナ
        assertEquals("BQ" to -4.0, hours(12.1507, -68.2767)) // ボネール島（同じくオランダ）
        assertEquals("PF" to -10.0, hours(-17.5516, -149.5585)) // タヒチ
        assertEquals("PR" to -4.0, hours(18.4655, -66.1057)) // プエルトリコ
        assertEquals("GU" to 10.0, hours(13.4443, 144.7937)) // グアム
    }

    @Test
    fun `世界の空港の99パーセント以上で、時差が合う`() {
        val all = Airports.bundled.all
        val wrong = all.filter { a ->
            val place = zones.of(a.latitude, a.longitude) ?: return@filter false
            listOf(winter, summer).any { place.offsetAt(it) != LocalPlace.offsetOf(ZoneId.of(a.zone), it) }
        }
        // 残るのは、国境のすぐそばか、帰属の決まっていない所の空港だけ
        assertTrue(wrong.map { it.iata }.toString(), wrong.size <= 15)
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
    fun `どこの国に住む人も、ふだんの日は何も付けない`() {
        for ((zone, lat, lon) in listOf(
            Triple("America/New_York", 40.7580, -73.9855), Triple("America/Los_Angeles", 32.7157, -117.1611), Triple("America/Detroit", 42.3314, -83.0458),
            Triple("US/Pacific", 37.7749, -122.4194), Triple("Asia/Calcutta", 28.6139, 77.2090), Triple("Europe/Kiev", 50.4501, 30.5234), // 古い名前
            Triple("Europe/Paris", 48.5734, 7.7521), Triple("Europe/Berlin", 48.5725, 7.8156), Triple("Europe/London", 54.9966, -7.3086), // 国境の町
            Triple("Europe/Zurich", 46.2044, 6.1432), Triple("Europe/Luxembourg", 49.6116, 6.1319),
            Triple("America/Guadeloupe", 16.2411, -61.5331), Triple("Asia/Hong_Kong", 22.3193, 114.1694)
        )) assertNull(zone, zones.ofDay(listOf(visit(winter, winter + hour, lat, lon), visit(summer, summer + hour, lat, lon)), ZoneId.of(zone)))
    }

    @Test
    fun `国境を越えた日帰りは、時差がなくても隣の国が付く`() {
        val spans = zones.ofDay(listOf(visit(winter, winter + hour, 48.5734, 7.7521), visit(winter + hour, winter + 2 * hour, 48.5725, 7.8156)), ZoneId.of("Europe/Paris"))!!
        assertEquals(listOf("FR", "DE"), spans.map { it.start?.country })
        val fromDetroit = zones.ofDay(listOf(visit(winter, winter + hour, 42.3149, -83.0364)), ZoneId.of("America/Detroit"))!!
        assertEquals("CA", fromDetroit.single().start?.country)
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
