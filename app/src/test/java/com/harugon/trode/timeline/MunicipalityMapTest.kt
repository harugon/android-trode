package com.harugon.trode.timeline

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** 市区町村の境界の読み込みと、泊まった・立ち寄った・通過した の判定 */
class MunicipalityMapTest {
    private companion object {
        val map by lazy { MunicipalityMap.load() }
    }

    private val zone = ZoneId.of("Asia/Tokyo")
    private fun at(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()
    private fun nameAt(latitude: Double, longitude: Double) = map.at(latitude, longitude)?.let { map.prefectureName(it.prefecture) + it.name }

    @Test
    fun 全国の市区町村を都道府県ごとに数えられる() {
        assertEquals(47, map.prefectures.size)
        assertEquals("北海道", map.prefectureName(1))
        assertEquals("沖縄県", map.prefectureName(47))
        assertEquals(1741, map.municipalities.count { it.counted })
        assertEquals(33, map.of(14).size)
        assertEquals(62, map.of(13).size)
        assertEquals(179, map.of(1).count { it.counted })
        assertEquals("鎌倉市", map[14204]?.name)
    }

    @Test
    fun 名前は住所から読む市区町村の一覧と一致する() {
        // 「都市」の並び（住所から読む）と市区町村の塗り分けで、呼び方がずれないように
        val missing = map.municipalities.filter { it.counted }.map { map.prefectureName(it.prefecture) to it.name }
            .filter { (prefecture, name) -> PlaceCities.cityOf(prefecture + name) != City(prefecture, name) }
        // 国土数値情報と地理院地図で、字の書き方だけが違うもの（七ケ宿町・梼原町）
        assertEquals(listOf("宮城県" to "七ヶ宿町", "高知県" to "檮原町"), missing)
    }

    @Test
    fun 点のある市区町村が分かる() {
        assertEquals("神奈川県鎌倉市", nameAt(35.3192, 139.5505)) // 鎌倉駅
        assertEquals("東京都千代田区", nameAt(35.6812, 139.7671)) // 東京駅
        assertEquals("東京都新宿区", nameAt(35.6896, 139.7006)) // 新宿駅
        assertEquals("神奈川県横浜市", nameAt(35.4660, 139.6223)) // 横浜駅（区ではなく市まで）
        assertEquals("北海道札幌市", nameAt(43.0687, 141.3508)) // 札幌駅
        assertEquals("沖縄県那覇市", nameAt(26.2124, 127.6809)) // 那覇市
        assertEquals("山梨県富士河口湖町", nameAt(35.4984, 138.7687)) // 河口湖駅
        assertNull(nameAt(34.9, 139.4)) // 相模湾
        assertNull(nameAt(37.5665, 126.9780)) // ソウル
    }

    @Test
    fun 名前を置く点はその市区町村の中にある() {
        val outside = map.municipalities.filter { map.at(it.labelY / 1e4, it.labelX / 1e4) !== it }
        assertEquals(emptyList<String>(), outside.map { it.name })
    }

    @Test
    fun 海の上でも岸に近ければその市区町村とみなす() {
        // 江の島の南の海上と、相模湾の沖
        assertEquals("藤沢市", map.near(35.2935, 139.4800, 1_000.0)?.name)
        assertNull(map.near(35.1, 139.4, 1_000.0))
    }

    private fun place(id: Long, latitude: Double, longitude: Double) =
        PlaceEntity(placeId = id, latitude = latitude, longitude = longitude, radiusMeters = 50.0, createdAt = 0, updatedAt = 0)

    private fun visit(placeId: Long, from: String, to: String) =
        VisitEntity(placeId = placeId, startTime = at(from), endTime = at(to), latitude = 0.0, longitude = 0.0)

    private val hakone = place(1, 35.2324, 139.1069)
    private val kamakura = place(2, 35.3192, 139.5505)
    private val seoul = place(3, 37.5665, 126.9780)

    @Test
    fun 日付をまたいで泊まった滞在と立ち寄りを見分ける() {
        val events = MunicipalityVisits.stays(
            listOf(
                // 日付の境目で分かれた1泊
                visit(1, "2026-12-12T15:00:00", "2026-12-12T23:59:59"),
                visit(1, "2026-12-13T00:00:00", "2026-12-13T10:00:00"),
                visit(2, "2026-11-03T22:00:00", "2026-11-04T01:30:00"),
                visit(3, "2026-10-01T10:00:00", "2026-10-02T10:00:00")
            ),
            listOf(hakone, kamakura, seoul), map, zone
        )
        val records = MunicipalityVisits.records(events)
        assertEquals(mapOf(14382 to MunicipalityLevel.SLEPT, 14204 to MunicipalityLevel.STAYED), records.levels)
        // 同じ日に立ち寄って泊まったら、泊まっただけを並べる
        assertEquals(
            listOf(14382 to LocalDate.of(2026, 12, 12), 14204 to LocalDate.of(2026, 11, 3)),
            records.painted.map { it.code to it.date }
        )
        assertEquals(1, records.count(map.of(14), MunicipalityLevel.SLEPT))
        assertEquals(31, records.count(map.of(14), null))
        assertEquals(14, MunicipalityVisits.homePrefecture(records))
    }

    @Test
    fun 日付が変わってから着いた夜は着いた日にする() {
        assertEquals(LocalDate.of(2026, 12, 13), MunicipalityVisits.firstNight(at("2026-12-13T01:00:00"), at("2026-12-13T09:00:00"), zone))
        assertEquals(LocalDate.of(2026, 12, 12), MunicipalityVisits.firstNight(at("2026-12-12T09:00:00"), at("2026-12-13T09:00:00"), zone))
        assertNull(MunicipalityVisits.firstNight(at("2026-12-13T02:30:00"), at("2026-12-13T20:00:00"), zone))
    }

    @Test
    fun 三百メートル以上通った市区町村だけを通過とし飛行機は数えない() {
        fun path(from: String, airborne: Boolean, vararg points: Pair<Double, Double>) = MovementPath(
            MovementMode.VEHICLE, points.flatMap { listOf(it.second, it.first) }.toDoubleArray(), at(from), at(from) + 3_600_000, airborne
        )
        // 大船駅から鎌倉駅、逗子駅へ（鎌倉市と逗子市）
        val train = path("2026-06-07T09:00:00", false, 35.3540 to 139.5313, 35.3192 to 139.5505, 35.2978 to 139.5782)
        val flight = path("2026-06-08T09:00:00", true, 35.5494 to 139.7798, 34.7855 to 135.4382)
        val events = MunicipalityVisits.passes(MovementLines.Day(listOf(train)), map, zone) +
            MunicipalityVisits.passes(MovementLines.Day(listOf(flight)), map, zone)
        assertTrue(events.all { it.level == MunicipalityLevel.PASSED && it.date == LocalDate.of(2026, 6, 7) })
        assertTrue(events.map { it.code }.toSet().containsAll(setOf(14204, 14208)))
        assertTrue(events.size <= 3) // 大船駅は横浜市との境目にある

        // あとから立ち寄った日も、塗りが濃くなった日として残る
        val stayed = MunicipalityVisits.stays(listOf(visit(2, "2026-11-03T12:00:00", "2026-11-03T13:00:00")), listOf(kamakura), map, zone)
        val painted = MunicipalityVisits.records(events + stayed).painted.filter { it.code == 14204 }
        assertEquals(listOf(MunicipalityLevel.STAYED, MunicipalityLevel.PASSED), painted.map { it.level })
    }

    @Test
    fun 都道府県で呼び方を変える() {
        assertEquals(listOf("市区町村", "区市町村", "市町村"), listOf(null, 13, 14).map(MunicipalityMap::unit))
    }
}
