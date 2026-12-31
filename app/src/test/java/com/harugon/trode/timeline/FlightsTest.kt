package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.PressureSampleEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.math.cos
import kotlin.random.Random

/**
 * 飛行機での移動の見分け方（[Flights]）を、架空の1日で確かめる
 *
 * 見落とし（飛行機なのに出ない）だけでなく、取り違え（新幹線・フェリー・位置の誤りを飛行機にする）も確かめる。
 */
class FlightsTest {
    private val minute = 60_000L
    private val hour = 60 * minute
    private val start = LocalDateTime.of(2026, 10, 1, 0, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    private class Place(val lat: Double, val lon: Double)

    private val haneda = Place(35.5494, 139.7798)
    private val narita = Place(35.7720, 140.3929)
    private val itami = Place(34.7855, 135.4382)
    private val kansai = Place(34.4320, 135.2304)
    private val chitose = Place(42.7752, 141.6923)
    private val fukuoka = Place(33.5859, 130.4507)
    private val tsushima = Place(34.2849, 129.3306)
    private val naha = Place(26.1958, 127.6459)
    private val ishigaki = Place(24.3964, 124.2450)
    private val sanFrancisco = Place(37.6189, -122.3750)
    private val losAngeles = Place(33.9425, -118.4081)

    private val tokyo = Place(35.6812, 139.7671)
    private val shinYokohama = Place(35.5075, 139.6175)
    private val nagoya = Place(35.1709, 136.8815)
    private val kyoto = Place(34.9858, 135.7588)
    private val shinOsaka = Place(34.7335, 135.5003)
    private val hiroshima = Place(34.3976, 132.4754)
    private val hakata = Place(33.5897, 130.4207)
    private val omiya = Place(35.9064, 139.6239)
    private val sendai = Place(38.2601, 140.8822)
    private val home = Place(35.7110, 139.8107)

    /** 位置を順に積み上げる */
    private inner class Day(var time: Long = start) {
        val points = mutableListOf<LocationEntity>()
        private val random = Random(7)

        fun fix(lat: Double, lon: Double, at: Long = time, accuracy: Float = 20f, jitter: Double = 15.0) {
            points += LocationEntity(
                fixTime = at, receivedAt = at, savedAt = at,
                latitude = lat + (random.nextDouble() * 2 - 1) * jitter / 111_320, longitude = lon + (random.nextDouble() * 2 - 1) * jitter / (111_320 * cos(Math.toRadians(lat))),
                accuracy = accuracy, provider = LocationEntity.PROVIDER_FUSED
            )
        }

        fun stay(p: Place, ms: Long, interval: Long = minute) {
            val end = time + ms
            while (time <= end) {
                fix(p.lat, p.lon)
                time += interval
            }
        }

        /** 位置の取れない間（電源オフ・機内モード・圏外） */
        fun silent(ms: Long) {
            time += ms
        }

        /** [from] から [to] まで、[ms] かけて同じ速さで進む（[lost] の割合の区間だけ、位置が取れない） */
        fun go(from: Place, to: Place, ms: Long, interval: Long = minute, lost: (Double) -> Boolean = { false }) {
            val steps = (ms / interval).toInt()
            for (i in 1..steps) {
                time += interval
                val f = i.toDouble() / steps
                if (!lost(f)) fix(from.lat + (to.lat - from.lat) * f, from.lon + (to.lon - from.lon) * f)
            }
        }

        fun build(from: Long = start, to: Long = maxOf(time, start + 24 * hour), pressure: PressureEvidence? = null): List<TimelineSegment> =
            TimelineEngine.build(points, emptyList(), from, to, now = maxOf(time, to), pressure = pressure)
    }

    private fun day(block: Day.() -> Unit) = Day().apply(block)

    private fun List<TimelineSegment>.flights() = filterIsInstance<TripSegment>().filter { it.inference == TripInference.FLIGHT }

    /** 滞在・飛行機・地上の移動・記録なしの並び（例: 滞飛滞） */
    private fun List<TimelineSegment>.shape() = joinToString("") {
        when {
            it is VisitSegment -> "滞"
            it is GapSegment -> "無"
            (it as TripSegment).inference == TripInference.FLIGHT -> "飛"
            else -> "地"
        }
    }

    private fun km(s: TripSegment) = s.distanceMeters / 1000

    // ---- 飛行機と分かる ----

    @Test
    fun `機内で位置が取れない国際線は、出発と到着の空港の間の1つの飛行機になる`() {
        val day = day {
            stay(sanFrancisco, 74 * minute)
            silent(10 * hour + 51 * minute)
            stay(narita, 52 * minute)
        }
        val segments = day.build()
        assertEquals("滞飛滞", segments.shape())
        val flight = segments.flights().single()
        // 日付変更線をまたいでも、近い側（太平洋の上）で測る
        assertEquals(8_220.0, km(flight), 60.0)
        assertEquals(10.9, (flight.endTime - flight.startTime) / hour.toDouble(), 0.1)
    }

    @Test
    fun `国内線は、待ち時間を含めて平均が遅くても、両端が空港なら飛行機になる`() {
        // 羽田〜伊丹（約400km）。搭乗・降機を含めて75分なので、平均は時速320km ほど
        for ((from, to, minutes) in listOf(Triple(haneda, itami, 75), Triple(haneda, itami, 110), Triple(haneda, chitose, 100), Triple(fukuoka, naha, 110), Triple(naha, ishigaki, 70), Triple(fukuoka, tsushima, 55))) {
            val segments = day { stay(from, hour); silent(minutes * minute); stay(to, hour) }.build()
            assertEquals("滞飛滞", segments.shape())
        }
    }

    @Test
    fun `機内で位置が取れた便も、地上走行から着陸まで1つの飛行機になる`() {
        for (interval in listOf(1L, 3L)) {
            val day = day {
                stay(haneda, hour)
                val runway = Place(haneda.lat - 0.012, haneda.lon + 0.012)
                go(haneda, runway, 12 * minute)
                go(runway, chitose, 85 * minute, interval * minute)
                stay(chitose, hour)
            }
            val segments = day.build()
            assertEquals("${interval}分ごと", 1, segments.flights().size)
            assertFalse("${interval}分ごと: ${segments.shape()}", segments.shape().contains("無"))
            assertEquals(800.0, km(segments.flights().single()), 60.0)
        }
    }

    @Test
    fun `途中だけ位置が取れた便も、分かれずに1つになる`() {
        val day = day {
            stay(haneda, hour)
            silent(10 * minute)
            go(haneda, naha, 150 * minute, 2 * minute) { it < 0.12 || it in 0.3..0.55 || it > 0.85 }
            silent(12 * minute)
            stay(naha, hour)
        }
        val segments = day.build()
        assertEquals("滞飛滞", segments.shape())
    }

    @Test
    fun `空港までと空港からの電車は、飛行機に含めない`() {
        val day = day {
            stay(home, 2 * hour)
            go(home, haneda, 50 * minute)
            stay(haneda, hour)
            silent(100 * minute)
            stay(chitose, 40 * minute)
            go(chitose, Place(43.0687, 141.3508), 40 * minute)
            stay(Place(43.0687, 141.3508), 2 * hour)
        }
        val segments = day.build()
        val flight = segments.flights().single()
        assertEquals(100.0, (flight.endTime - flight.startTime) / minute.toDouble(), 8.0)
        val shape = segments.shape()
        assertTrue(shape, Regex("滞地+滞飛滞地+滞").matches(shape))
    }

    @Test
    fun `着いてすぐ電車に乗り、空港の滞在がなくても、電車は飛行機に含めない`() {
        val sapporo = Place(43.0687, 141.3508)
        val day = day {
            stay(haneda, hour)
            silent(100 * minute)
            stay(chitose, 2 * minute)
            go(chitose, sapporo, 40 * minute)
            stay(sapporo, 2 * hour)
        }
        val segments = day.build()
        val flight = segments.flights().single()
        assertEquals(100.0, (flight.endTime - flight.startTime) / minute.toDouble(), 10.0)
        assertTrue(segments.shape(), Regex("滞飛地+滞").matches(segments.shape()))
    }

    @Test
    fun `乗り継ぎは2つの飛行機になる`() {
        val day = day {
            stay(narita, hour)
            silent(9 * hour + 40 * minute)
            stay(sanFrancisco, 2 * hour)
            silent(95 * minute)
            stay(losAngeles, hour)
        }
        assertEquals("滞飛滞飛滞", day.build().shape())
    }

    @Test
    fun `家を出てから着いた先のホテルまで電源を切っていても、長距離便なら分かる`() {
        val honolulu = Place(21.2793, -157.8293)
        // 自宅〜空港〜ホテルまで合わせて14時間（平均は時速440km）
        assertEquals("滞飛滞", day { stay(home, 2 * hour); silent(14 * hour); stay(honolulu, hour) }.build().shape())
        // 30時間切っていて平均が時速210kmでも、6200km を走る列車はない
        val late = day { stay(home, 2 * hour); silent(29 * hour); stay(honolulu, hour) }
        assertEquals(1, late.build(to = start + 48 * hour).flights().size)
    }

    @Test
    fun `気圧が機内の値まで下がっていれば、平均が遅くても飛行機になる`() {
        // 空港から離れた所で電源を入れ直し、平均は時速130km
        val town = Place(34.70, 135.20)
        val day = day { stay(home, hour); silent(3 * hour + 10 * minute); stay(town, hour) }
        fun pressure(inFlight: Float) = PressureEvidence((0..310 step 5).map { m ->
            val value = if (m in 120..200) inFlight else 1_012f
            (start + m * minute).let { PressureSampleEntity(time = it, elapsedMs = it, receivedAt = it, pressure = value, sampleCount = 1, sessionId = 1) }
        })
        assertEquals(0, day.build().flights().size)
        assertEquals(0, day.build(pressure = pressure(1_005f)).flights().size)
        assertEquals(1, day.build(pressure = pressure(800f)).flights().size)
    }

    // ---- 飛行機と取り違えない ----

    @Test
    fun `新幹線は、位置が取れても、トンネルで途切れても、電源を切っていても、飛行機にしない`() {
        val tunnel = { f: Double -> f in 0.2..0.35 || f in 0.5..0.75 }
        for (lost in listOf({ _: Double -> false }, tunnel, { _: Double -> true })) {
            val nozomi = day {
                stay(tokyo, hour)
                go(tokyo, shinYokohama, 18 * minute, lost = lost)
                go(shinYokohama, nagoya, 77 * minute, lost = lost)
                go(nagoya, kyoto, 34 * minute, lost = lost)
                go(kyoto, shinOsaka, 14 * minute, lost = lost)
                go(shinOsaka, hiroshima, 82 * minute, lost = lost)
                go(hiroshima, hakata, 62 * minute, lost = lost)
                stay(hakata, hour)
            }
            assertEquals(0, nozomi.build().flights().size)
            // 日本でいちばん速い区間（大宮〜仙台、直線で約285kmを66分）
            val hayabusa = day { stay(omiya, hour); go(omiya, sendai, 66 * minute, lost = lost); stay(sendai, hour) }
            assertEquals(0, hayabusa.build().flights().size)
        }
    }

    @Test
    fun `空港の近くの駅から新幹線に乗っても、飛行機にしない`() {
        // 博多駅は福岡空港から約3km。羽田から電車で品川へ出て新幹線に乗り、途中の位置が取れなかった場合も
        assertEquals(0, day { stay(hakata, hour); silent(152 * minute); stay(shinOsaka, hour) }.build().flights().size)
        assertEquals(0, day { stay(haneda, hour); silent(345 * minute); stay(hakata, hour) }.build().flights().size)
        assertEquals(0, day { stay(haneda, hour); silent(210 * minute); stay(itami, hour) }.build().flights().size)
    }

    @Test
    fun `夜行バス・フェリー・長い運転は、飛行機にしない`() {
        assertEquals(0, day { stay(tokyo, hour); silent(8 * hour); stay(shinOsaka, hour) }.build().flights().size)
        val oarai = Place(36.3080, 140.5740)
        val tomakomai = Place(42.6380, 141.6230)
        assertEquals(0, day { stay(oarai, hour); silent(18 * hour); stay(tomakomai, hour) }.build().flights().size)
        assertEquals(0, day { stay(tokyo, hour); go(tokyo, nagoya, 4 * hour); stay(nagoya, hour) }.build().flights().size)
    }

    @Test
    fun `空港へ見送りに行っただけなら、飛行機にしない`() {
        val day = day {
            stay(home, hour); go(home, haneda, 45 * minute); stay(haneda, 2 * hour); go(haneda, home, 45 * minute); stay(home, hour)
        }
        assertEquals(0, day.build().flights().size)
    }

    @Test
    fun `位置が一時的に遠くへ跳んでも、飛行機にしない`() {
        for (minutes in listOf(1, 3, 10, 25)) {
            val day = day { stay(home, 3 * hour); silent(20 * minute); stay(shinOsaka, minutes * minute); silent(20 * minute); stay(home, 3 * hour) }
            assertEquals("$minutes 分", 0, day.build().flights().size)
        }
    }

    @Test
    fun `旅客機では出せない速さの跳びは、飛行機にしない`() {
        val day = day { stay(home, 3 * hour); silent(30 * minute); stay(sanFrancisco, 3 * hour) }
        assertEquals(0, day.build().flights().size)
    }

    @Test
    fun `折り返しの日帰りは、往復とも飛行機になる`() {
        val day = day { stay(haneda, hour); silent(75 * minute); stay(itami, 50 * minute); silent(75 * minute); stay(haneda, hour) }
        assertEquals("滞飛滞飛滞", day.build().shape())
    }

    // ---- アメリカ・ヨーロッパ ----

    private val jfk = Place(40.6413, -73.7781)
    private val laGuardia = Place(40.7769, -73.8740)
    private val boston = Place(42.3656, -71.0096)
    private val chicago = Place(41.9742, -87.9073)
    private val denver = Place(39.8561, -104.6737)
    private val frankfurt = Place(50.0379, 8.5622)
    private val heathrow = Place(51.4700, -0.4543)
    private val deGaulle = Place(49.0097, 2.5479)

    /** [from] に1時間 → [minutes] 分、位置が取れない → [to] に1時間 */
    private fun lost(from: Place, to: Place, minutes: Int) = day { stay(from, hour); silent(minutes * minute); stay(to, hour) }.build()

    @Test
    fun `アメリカの国内線は、近い都市の間でも大陸の横断でも飛行機になる`() {
        for ((name, segments) in mapOf(
            "ロサンゼルス〜サンフランシスコ" to lost(losAngeles, sanFrancisco, 100),
            "ボストン〜ニューヨーク" to lost(boston, laGuardia, 90),
            "ダラス〜ヒューストン" to lost(Place(32.8471, -96.8518), Place(29.6454, -95.2789), 85),
            "シアトル〜ポートランド" to lost(Place(47.4502, -122.3088), Place(45.5898, -122.5951), 70),
            "ホノルル〜マウイ" to lost(Place(21.3245, -157.9251), Place(20.8986, -156.4305), 65),
            "デンバー〜アスペン" to lost(denver, Place(39.2232, -106.8690), 65),
            "ニューヨーク〜ロサンゼルス" to lost(jfk, losAngeles, 385),
            "アンカレッジ〜シアトル" to lost(Place(61.1743, -149.9963), Place(47.4502, -122.3088), 230)
        )) assertEquals(name, "滞飛滞", segments.shape())
    }

    @Test
    fun `ヨーロッパの中の便も飛行機になる`() {
        for ((name, segments) in mapOf(
            "ロンドン〜パリ" to lost(heathrow, deGaulle, 85),
            "ロンドン〜アムステルダム" to lost(heathrow, Place(52.3105, 4.7683), 85),
            "ダブリン〜ロンドン" to lost(Place(53.4213, -6.2701), heathrow, 95),
            "バルセロナ〜マヨルカ" to lost(Place(41.2974, 2.0833), Place(39.5517, 2.7388), 65),
            "アテネ〜サントリーニ" to lost(Place(37.9364, 23.9445), Place(36.3992, 25.4793), 60),
            "マドリード〜テネリフェ" to lost(Place(40.4983, -3.5676), Place(28.4827, -16.3415), 190),
            "フランクフルト〜ニューヨーク" to lost(frankfurt, jfk, 540)
        )) assertEquals(name, "滞飛滞", segments.shape())
    }

    @Test
    fun `アメリカの乗り継ぎは、便ごとに分かれる`() {
        val day = day {
            stay(boston, hour); silent(180 * minute); stay(chicago, 50 * minute); silent(170 * minute); stay(denver, 70 * minute); silent(65 * minute)
            stay(Place(39.2232, -106.8690), hour)
        }
        assertEquals("滞飛滞飛滞飛滞", day.build().shape())
    }

    @Test
    fun `ヨーロッパとアメリカの高速鉄道は、位置が全部取れなくても飛行機にしない`() {
        val parisEast = Place(48.8768, 2.3591)
        val montparnasse = Place(48.8406, 2.3199)
        for ((name, ride) in mapOf(
            "ユーロスター（ロンドン〜パリ）" to Triple(Place(51.5316, -0.1263), Place(48.8809, 2.3553), 137),
            "TGV（パリ〜ストラスブール）" to Triple(parisEast, Place(48.5851, 7.7345), 106),
            "TGV（パリ〜ボルドー）" to Triple(montparnasse, Place(44.8256, -0.5567), 124),
            "TGV（パリ〜マルセイユ）" to Triple(Place(48.8443, 2.3744), Place(43.3026, 5.3804), 185),
            "ICE（ベルリン〜ミュンヘン）" to Triple(Place(52.5251, 13.3694), Place(48.1402, 11.5586), 235),
            "AVE（マドリード〜バルセロナ）" to Triple(Place(40.4066, -3.6893), Place(41.3790, 2.1403), 150),
            "フレッチャロッサ（ミラノ〜ローマ）" to Triple(Place(45.4862, 9.2045), Place(41.9010, 12.5018), 179),
            "アセラ（ボストン〜ニューヨーク）" to Triple(Place(42.3519, -71.0552), Place(40.7506, -73.9935), 220)
        )) {
            val (from, to, minutes) = ride
            assertEquals(name, 0, lost(from, to, minutes).flights().size)
            assertEquals("$name（位置あり）", 0, day { stay(from, hour); go(from, to, minutes * minute) { it in 0.3..0.6 }; stay(to, hour) }.build().flights().size)
        }
    }

    @Test
    fun `空港の間をレンタカーで走っても、飛行機にしない`() {
        for ((name, segments) in mapOf(
            "ニューヨーク〜ボストン" to lost(jfk, boston, 240),
            "ロサンゼルス〜サンディエゴ" to lost(losAngeles, Place(32.7338, -117.1933), 125),
            "ニューアーク〜フィラデルフィア" to lost(Place(40.6895, -74.1745), Place(39.8744, -75.2424), 85),
            "ロサンゼルス〜ラスベガス" to lost(losAngeles, Place(36.0840, -115.1537), 255),
            "フランクフルト〜シュトゥットガルト" to lost(frankfurt, Place(48.6899, 9.2220), 120)
        )) assertEquals(name, 0, segments.flights().size)
        // 1日中走って大陸を横断した日（デンバー〜シカゴ、約1450km を14時間）
        assertEquals(0, lost(denver, chicago, 14 * 60).flights().size)
    }

    @Test
    fun `空港の駅から空港の駅へのICEは、途中で1度でも位置が取れれば飛行機にしない`() {
        val cologne = Place(50.8659, 7.1427)
        val dusseldorf = Place(51.2895, 6.7668)
        for ((to, minutes) in listOf(cologne to 55, dusseldorf to 80)) {
            val ride = day { stay(frankfurt, hour); go(frankfurt, to, minutes * minute) { it !in 0.45..0.55 }; stay(to, hour) }
            assertEquals(0, ride.build().flights().size)
        }
    }

    // ---- 高速鉄道 ----

    private val lyonAirport = Place(45.7208, 5.0757)
    private val hongqiao = Place(31.1944, 121.3203)
    private val zhengzhouAirport = Place(34.5290, 113.8480)

    private fun cabin(day: Day, inFlight: Float) = PressureEvidence((start..day.time step 5 * minute).map {
        val value = if (it in day.points.last { p -> p.fixTime <= start + hour }.fixTime + 25 * minute..day.points.first { p -> p.fixTime > start + hour }.fixTime - 20 * minute) inFlight else 1_010f
        PressureSampleEntity(time = it, elapsedMs = it, receivedAt = it, pressure = value, sampleCount = 1, sessionId = 1)
    })

    @Test
    fun `空港の駅から空港の駅への高速鉄道は、位置が一度も取れなくても飛行機にしない`() {
        for ((name, segments) in mapOf(
            "TGV（シャルル・ド・ゴール〜リヨン空港）" to lost(deGaulle, lyonAirport, 120),
            "ICE（フランクフルト〜ケルン・ボン空港）" to lost(frankfurt, Place(50.8787, 7.1200), 55),
            "ICE（フランクフルト〜デュッセルドルフ空港）" to lost(frankfurt, Place(51.2920, 6.7869), 80),
            "ユーロスター（スキポール〜ブリュッセル空港）" to lost(Place(52.3094, 4.7623), Place(50.8986, 4.4828), 95),
            "中国（上海虹橋〜鄭州空港）" to lost(hongqiao, zhengzhouAirport, 175),
            "中国（鄭州空港〜武漢空港）" to lost(zhengzhouAirport, Place(30.7760, 114.2130), 120),
            "中国（海口美蘭〜三亜鳳凰）" to lost(Place(19.9410, 110.4570), Place(18.3080, 109.4090), 95)
        )) assertEquals(name, "滞無滞", segments.shape())
    }

    @Test
    fun `鉄道の駅がある空港どうしでも、鉄道では出せない速さか、機内の気圧なら飛行機になる`() {
        assertEquals("滞飛滞", lost(deGaulle, lyonAirport, 65).shape())
        assertEquals("滞飛滞", lost(hongqiao, zhengzhouAirport, 120).shape())
        val slow = day { stay(deGaulle, hour); silent(110 * minute); stay(lyonAirport, hour) }
        assertEquals("滞無滞", slow.build().shape())
        assertEquals("滞無滞", slow.build(pressure = cabin(slow, 1_005f)).shape())
        assertEquals("滞飛滞", slow.build(pressure = cabin(slow, 800f)).shape())
    }

    @Test
    fun `飛行機を降りて乗った高速鉄道は、飛行機に含めない`() {
        val strasbourg = Place(48.5851, 7.7345)
        val reims = Place(49.2150, 4.0000)
        // 空港に着いてすぐ次の位置が、TGV の中まで取れない・着いてから初めての位置が TGV の中・駅から続けて取れる
        val rides: Map<String, Day.() -> Unit> = mapOf(
            "空港のあと途切れる" to { fix(deGaulle.lat, deGaulle.lon); silent(24 * minute); go(reims, strasbourg, 62 * minute) },
            "TGV の中から" to { go(reims, strasbourg, 62 * minute) },
            "続けて取れる" to { fix(deGaulle.lat, deGaulle.lon); silent(minute); go(deGaulle, strasbourg, 88 * minute) }
        )
        for ((name, ride) in rides) {
            val day = day { stay(jfk, hour); silent(7 * hour); val landed = time; ride(); stay(strasbourg, hour); time = maxOf(time, landed) }
            val flight = day.build().flights().single()
            assertTrue("$name: ${flight.points.last().longitude}", flight.points.last().longitude < 4.2)
            // 行きも同じ（TGV で空港へ行き、すぐ搭乗する）
            val back = Day(start)
            day.points.asReversed().forEach { back.fix(it.latitude, it.longitude, at = start + (day.points.last().fixTime - it.fixTime), jitter = 0.0) }
            back.time = back.points.last().fixTime
            assertTrue("$name（行き）", back.build().flights().single().points.first().longitude < 4.2)
        }
    }

    @Test
    fun `中国の高速鉄道は、位置が取れても、途切れても、電源を切っていても、飛行機にしない`() {
        val beijingSouth = Place(39.8652, 116.3785)
        val nanjingSouth = Place(31.9690, 118.7980)
        for ((name, ride) in mapOf(
            "北京南〜上海虹橋" to Triple(beijingSouth, hongqiao, 258),
            "北京南〜南京南" to Triple(beijingSouth, nanjingSouth, 193),
            "広州南〜長沙南" to Triple(Place(22.9890, 113.2690), Place(28.1460, 113.0650), 139),
            "北京西〜鄭州東" to Triple(Place(39.8950, 116.3220), Place(34.7590, 113.7790), 133),
            "武漢〜広州南" to Triple(Place(30.6070, 114.4240), Place(22.9890, 113.2690), 220)
        )) {
            val (from, to, minutes) = ride
            for (gone in listOf({ _: Double -> false }, { f: Double -> f in 0.2..0.35 || f in 0.5..0.75 }, { _: Double -> true })) {
                assertEquals(name, 0, day { stay(from, hour); go(from, to, minutes * minute, lost = gone); stay(to, hour) }.build().flights().size)
            }
        }
        // 時速350km で走る間だけを見ても同じ（途中の駅の近くで測り直し、時刻が少しずれて 360km に見えることがある）
        val cruise = Place(38.0, 116.6)
        val fast = Place(cruise.lat - 3.2, cruise.lon)
        for (gone in listOf({ _: Double -> false }, { f: Double -> f in 0.3..0.7 })) {
            assertEquals(0, day { stay(cruise, hour); go(cruise, fast, 59 * minute, lost = gone); stay(fast, hour) }.build().flights().size)
        }
    }

    @Test
    fun `リニアは、時速500km で走っても飛行機にしない`() {
        val shinagawa = Place(35.6285, 139.7388)
        val nagoyaStation = Place(35.1709, 136.8815)
        for (gone in listOf({ _: Double -> false }, { f: Double -> f in 0.1..0.9 }, { _: Double -> true })) {
            for (minutes in listOf(32, 40)) {
                val ride = day { stay(shinagawa, hour); go(shinagawa, nagoyaStation, minutes * minute, lost = gone); stay(nagoyaStation, hour) }
                assertEquals("$minutes 分", 0, ride.build().flights().size)
                assertTrue("表示・統計でも飛行機にしない", ride.build().filterIsInstance<TripSegment>().none { it.craft != null })
            }
            // 上海（浦東空港〜竜陽路、30km を7分半。いちばん速いときは時速430km）
            val shanghai = day { stay(Place(31.1510, 121.8040), hour); go(Place(31.1510, 121.8040), Place(31.2040, 121.5570), 8 * minute, lost = gone); stay(Place(31.2040, 121.5570), hour) }
            assertEquals(0, shanghai.build().flights().size)
        }
    }

    // ---- 区間の広げ方 ----

    /** 南北に、時速 [kmh] で5分ずつ進んだ点 */
    private fun speeds(vararg kmh: Int) = day {
        var lat = 30.0
        fix(lat, 139.0, jitter = 0.0)
        for (v in kmh) { time += 5 * minute; lat += v / 12.0 / 111.2; fix(lat, 139.0, jitter = 0.0) }
    }.points

    @Test
    fun `飛んでいる途中で一度遅くなっても、落ちずに1つの飛行機になる`() {
        val points = speeds(800, 800, 800, 200, 800, 800, 800)
        assertEquals(listOf(Flights.Leg(0, points.lastIndex)), Flights.legs(points, null))
        assertEquals(1, TimelineEngine.build(points, emptyList(), start, start + hour, start + 2 * hour).flights().size)
    }

    @Test
    fun `どんな速さの並びでも、飛行の区間は点の範囲に収まり、重ならない`() {
        val random = Random(11)
        val choices = intArrayOf(0, 3, 40, 160, 200, 240, 260, 300, 340, 360, 500, 800, 900, 1_250, 1_500)
        repeat(20_000) {
            val points = speeds(*IntArray(random.nextInt(1, 14)) { choices[random.nextInt(choices.size)] })
            val legs = Flights.legs(points, null)
            var end = 0
            for (leg in legs) {
                assertTrue("$legs", leg.from >= end && leg.to > leg.from && leg.to <= points.lastIndex)
                end = leg.to
            }
        }
    }

    // ---- 日をまたぐ便 ----

    @Test
    fun `日をまたぐ便は、どちらの日にも飛行機として出て、経路は両方の空港まで届く`() {
        val midnight = start + 24 * hour
        val day = Day(midnight - 3 * hour).apply { stay(narita, 2 * hour); silent(11 * hour); stay(losAngeles, 3 * hour) }
        val first = day.build(start, midnight).flights().single()
        val second = day.build(midnight, midnight + 24 * hour).flights().single()
        assertEquals(midnight, first.endTime)
        assertEquals(midnight, second.startTime)
        for (flight in listOf(first, second)) {
            assertEquals(narita.lat, flight.points.first().latitude, 0.01)
            assertEquals(losAngeles.lat, flight.points.last().latitude, 0.01)
        }
    }

    @Test
    fun `読む範囲の外の点は、飛んだかもしれないときだけ足す`() = runBlocking {
        val before = day { fix(narita.lat, narita.lon) }.points
        val after = day { silent(30 * hour); fix(losAngeles.lat, losAngeles.lon) }.points
        val near = day { silent(30 * hour); fix(losAngeles.lat + 0.3, losAngeles.lon) }.points
        val read = day { silent(11 * hour); fix(losAngeles.lat, losAngeles.lon) }.points
        suspend fun edges(previous: List<LocationEntity>, next: List<LocationEntity>) =
            Flights.withEdges(read, start + 10 * hour, start + 20 * hour, { previous.firstOrNull() }, { next.firstOrNull() })
        assertEquals(before + read, edges(before, after))
        assertEquals(read, edges(emptyList(), near))
        assertEquals(emptyList<LocationEntity>(), Flights.withEdges(emptyList(), 0, 1, { before.first() }, { after.first() }))
    }
}
