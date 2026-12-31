package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.math.cos
import kotlin.random.Random

/**
 * 船での移動の見分け方（[Voyages]）を、架空の1日で確かめる
 *
 * 見落とし（船なのに出ない）だけでなく、取り違え（橋・海底トンネル・海沿いの道・位置の誤りを船にする）も確かめる。
 */
class VoyagesTest {
    private val minute = 60_000L
    private val hour = 60 * minute
    private val start = LocalDateTime.of(2026, 10, 1, 0, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    private inner class Day(var time: Long = start) {
        val points = mutableListOf<LocationEntity>()
        private val random = Random(3)

        fun fix(lat: Double, lon: Double, at: Long = time) {
            fun jitter() = (random.nextDouble() * 2 - 1) * 12 / 111_320
            points += LocationEntity(
                fixTime = at, receivedAt = at, savedAt = at, latitude = lat + jitter(), longitude = lon + jitter() / cos(Math.toRadians(lat)),
                accuracy = 15f, provider = LocationEntity.PROVIDER_FUSED
            )
        }

        fun stay(p: Pair<Double, Double>, ms: Long = hour) {
            val end = time + ms
            while (time <= end) { fix(p.first, p.second); time += minute }
        }

        /** [path] を [minutes] 分で進む（[lost] は位置の取れない割合の範囲） */
        fun go(path: List<Pair<Double, Double>>, minutes: Int, lost: ClosedFloatingPointRange<Double>? = null) {
            val lengths = path.zipWithNext { a, b -> GeoMath.distance(a.first, a.second, b.first, b.second) }
            val from = time
            while (time < from + minutes * minute) {
                val share = (time - from).toDouble() / (minutes * minute)
                if (lost == null || share !in lost) {
                    var rest = share * lengths.sum()
                    val i = lengths.indices.firstOrNull { k -> (rest <= lengths[k]).also { if (!it) rest -= lengths[k] } } ?: lengths.lastIndex
                    val t = (rest / lengths[i]).coerceIn(0.0, 1.0)
                    fix(path[i].first + (path[i + 1].first - path[i].first) * t, path[i].second + (path[i + 1].second - path[i].second) * t)
                }
                time += minute / 2
            }
            time = from + minutes * minute
        }

        fun build(from: Long = start, to: Long = maxOf(time, start + 24 * hour) - 1) = TimelineEngine.build(points, emptyList(), from, to, time + hour)
    }

    private fun day(block: Day.() -> Unit) = Day().apply(block)

    /** 滞在・船・移動・記録なしの並び */
    private fun List<TimelineSegment>.shape() = joinToString("") {
        when (it) {
            is VisitSegment -> "滞"
            is TripSegment -> if (it.inference == TripInference.SHIP) "船" else if (it.inference == TripInference.FLIGHT) "飛" else "移"
            is GapSegment -> "無"
        }
    }

    private fun List<TimelineSegment>.ships() = filterIsInstance<TripSegment>().filter { it.inference == TripInference.SHIP }

    private class Route(val name: String, val minutes: Int, vararg val path: Pair<Double, Double>)

    private val oarai = 36.3080 to 140.5740
    private val tomakomai = 42.6380 to 141.6230
    private val hakataPort = 33.6060 to 130.4010
    private val busan = 35.1030 to 129.0420

    private val ferries = listOf(
        Route("大洗〜苫小牧", 1080, oarai, 36.35 to 141.0, 38.0 to 142.2, 39.5 to 142.5, 41.5 to 141.9, tomakomai),
        Route("高松〜直島", 50, 34.3530 to 134.0480, 34.4000 to 134.0000, 34.4400 to 133.9620, 34.4560 to 133.9730),
        Route("鹿児島〜桜島", 15, 31.5955 to 130.5640, 31.5925 to 130.5990),
        Route("博多〜対馬の高速船", 135, hakataPort, 33.68 to 130.28, 34.1960 to 129.2920),
        Route("博多〜釜山", 220, hakataPort, 33.68 to 130.28, 34.80 to 129.65, busan),
        Route("ドーバー〜カレー", 90, 51.1270 to 1.3330, 50.9690 to 1.8700),
        Route("新潟〜佐渡のジェットフォイル", 67, 37.9270 to 139.0610, 37.96 to 139.05, 38.12 to 138.55, 38.0840 to 138.4400),
        Route("青森〜函館", 220, 40.8430 to 140.7160, 41.2 to 140.75, 41.4 to 140.6, 41.8010 to 140.7060),
        Route("シアトル〜ベインブリッジ島", 35, 47.6030 to -122.3390, 47.6230 to -122.5100),
        Route("ピレウス〜サントリーニ", 480, 37.9420 to 23.6350, 37.6 to 23.8, 37.0 to 24.1, 36.55 to 24.2, 36.45 to 24.9, 36.3870 to 25.4290),
        Route("ヘルシンキ〜タリン", 120, 60.1500 to 24.9150, 60.12 to 24.95, 59.62 to 24.66, 59.52 to 24.67, 59.4440 to 24.7670),
        Route("オークランド〜ワイヘキ島", 40, -36.8430 to 174.7680, -36.83 to 174.85, -36.7820 to 174.9900)
    )

    // ---- 船になる ----

    @Test
    fun `フェリーと高速船は船になる`() {
        for (route in ferries) {
            val segments = day { stay(route.path.first()); go(route.path.toList(), route.minutes); stay(route.path.last()) }.build()
            assertEquals(route.name, "滞船滞", segments.shape())
            val ship = segments.ships().single()
            assertEquals(route.name, route.minutes.toDouble(), ship.durationMs / 60_000.0, 5.0)
            val length = route.path.toList().zipWithNext { a, b -> GeoMath.distance(a.first, a.second, b.first, b.second) }.sum()
            assertEquals(route.name, length, ship.distanceMeters, length * 0.05)
        }
    }

    @Test
    fun `沖で位置が途切れても、記録なしに分かれず1件の船になる`() {
        for (route in ferries.filter { it.minutes >= 60 }) {
            val segments = day { stay(route.path.first()); go(route.path.toList(), route.minutes, 0.25..0.75); stay(route.path.last()) }.build()
            assertEquals(route.name, "滞船滞", segments.shape())
        }
    }

    @Test
    fun `沖で途切れて、次に取れた位置が港でも船になる`() {
        val segments = day { stay(hakataPort); go(ferries[4].path.toList(), 220, 0.2..1.0); stay(busan) }.build()
        assertEquals("滞船滞", segments.shape())
    }

    @Test
    fun `船の前後の車や電車は、船に含めない`() {
        val mito = 36.3710 to 140.4760
        val sapporo = 43.0680 to 141.3500
        val segments = day { stay(mito); go(listOf(mito, oarai), 14); go(ferries[0].path.toList(), 1080); go(listOf(tomakomai, sapporo), 70); stay(sapporo) }
            .build(to = start + 48 * hour)
        assertEquals("滞移船移滞", segments.shape())
        assertEquals(1080.0, segments.ships().single().durationMs / 60_000.0, 8.0)
        // 区間はすき間なくつながる
        segments.zipWithNext { a, b -> assertEquals(a.endTime, b.startTime) }
    }

    @Test
    fun `島めぐりで港に長くいれば、船は分かれる`() {
        val takamatsu = ferries[1].path.first()
        val naoshima = ferries[1].path.last()
        val segments = day { stay(takamatsu); go(ferries[1].path.toList(), 50); stay(naoshima, 3 * hour); go(ferries[1].path.reversed(), 50); stay(takamatsu) }.build()
        assertEquals("滞船滞船滞", segments.shape())
    }

    @Test
    fun `夜をまたぐ船は、どちらの日にも出て、距離を足すと1回分になる`() {
        val all = day { stay(oarai, 19 * hour); go(ferries[0].path.toList(), 1080); stay(tomakomai) }
        val midnight = start + 24 * hour
        val first = all.build(start, midnight - 1).ships().single()
        val second = all.build(midnight, midnight + 24 * hour - 1).ships().single()
        assertEquals(midnight - 1, first.endTime)
        assertEquals(midnight, second.startTime)
        val whole = all.build(start, start + 48 * hour).ships().single()
        assertEquals(whole.distanceMeters, first.distanceMeters + second.distanceMeters, 2_000.0)
    }

    @Test
    fun `夜の沖で途切れて次の日に着いた船も、日の外の点を足して船になる`() = runBlocking<Unit> {
        val sea = Day(start + 20 * hour).apply { go(ferries[0].path.toList(), 1080, 0.1..1.0) }.points.last()
        val port = Day(start + 38 * hour).apply { fix(tomakomai.first, tomakomai.second) }.points.single()
        assertTrue(Voyages.mayBeAtSea(sea, port))
        val loaded = Flights.withEdges(listOf(sea), start, start + 27 * hour, { null }, { port })
        assertEquals(listOf(sea, port), loaded)
        // 家で一晩、記録が止まっていただけの日には足さない
        val home = Day().apply { fix(35.7110, 139.8107); time += 10 * hour; fix(35.6812, 139.7671) }.points
        assertFalse(Voyages.mayBeAtSea(home[0], home[1]))
    }

    // ---- 船にしない ----

    @Test
    fun `海の上の橋を、車・電車・自転車で渡っても船にしない`() {
        for (route in listOf(
            Route("東京湾アクアライン", 14, 35.5210 to 139.7900, 35.4650 to 139.8730, 35.4200 to 139.9350),
            Route("アクアラインの渋滞", 60, 35.5210 to 139.7900, 35.4650 to 139.8730, 35.4200 to 139.9350),
            Route("瀬戸大橋の電車", 12, 34.4600 to 133.8060, 34.3900 to 133.8150, 34.3300 to 133.8300),
            Route("明石海峡大橋", 6, 34.6400 to 135.0400, 34.5900 to 135.0000),
            Route("来島海峡の自転車", 25, 34.1100 to 132.9550, 34.1210 to 132.9850, 34.1450 to 133.0200),
            Route("関西空港への電車", 8, 34.4050 to 135.3150, 34.4360 to 135.2530),
            Route("伊良部大橋の自転車", 25, 24.7930 to 125.2620, 24.8150 to 125.2180),
            Route("伊良部大橋を歩く", 75, 24.7930 to 125.2620, 24.8150 to 125.2180),
            Route("オーレスン橋の電車", 20, 55.6290 to 12.6600, 55.5980 to 12.7600, 55.5650 to 12.8950, 55.5700 to 12.9500),
            Route("グレートベルト橋", 14, 55.3000 to 10.8300, 55.3310 to 10.9700, 55.3550 to 11.1200),
            Route("フロリダの海上ハイウェイ", 60, 24.8200 to -80.8130, 24.7130 to -81.0900, 24.6830 to -81.2300, 24.6620 to -81.3900),
            Route("チェサピーク湾の橋とトンネル", 25, 36.9200 to -76.1250, 37.0300 to -76.0800, 37.1300 to -75.9680),
            Route("サンフランシスコのベイブリッジ", 10, 37.7870 to -122.3900, 37.8130 to -122.3600, 37.8250 to -122.3050),
            Route("連邦橋（カナダ）", 12, 46.1650 to -63.8200, 46.2500 to -63.7000),
            Route("英仏海峡トンネル（中でも位置が取れたとき）", 25, 51.0970 to 1.1600, 51.0100 to 1.4500, 50.9250 to 1.7800),
            Route("香港〜珠海の橋", 40, 22.3000 to 113.9500, 22.2830 to 113.7830, 22.2470 to 113.6450, 22.2130 to 113.5800)
        )) {
            val segments = day { stay(route.path.first()); go(route.path.toList(), route.minutes); stay(route.path.last()) }.build()
            assertEquals(route.name, 0, segments.ships().size)
        }
    }

    @Test
    fun `日本の鉄道のどの路線に乗っても、船にしない`() {
        val network = RailNetwork.load()
        val shore = Shoreline.bundled
        var checked = 0
        for (edge in 0 until network.edgeCount) {
            val path = network.shape(edge).toList().chunked(2) { it[1] to it[0] } // 経度・緯度の順
            val day = day { go(path, 20) }
            assertTrue("${path.first()}〜${path.last()}", Voyages.legs(day.points, shore).isEmpty())
            checked++
        }
        assertTrue(checked > 5_000)
    }

    @Test
    fun `海沿いの道・港の散歩・国境のデータで陸になっていない土地は船にしない`() {
        for (route in listOf(
            Route("湘南の海沿い", 60, 35.3090 to 139.4870, 35.3200 to 139.4500, 35.3220 to 139.4100, 35.3150 to 139.3500, 35.3100 to 139.3200),
            Route("横浜の港の散歩", 60, 35.4560 to 139.6380, 35.4500 to 139.6500, 35.4430 to 139.6510),
            Route("お台場・豊洲", 60, 35.6300 to 139.7780, 35.6450 to 139.7900, 35.6550 to 139.7960),
            Route("コートダジュール", 60, 43.6950 to 7.2650, 43.7384 to 7.4246),
            Route("ゴラン高原の車", 40, 32.8500 to 35.7500, 33.1500 to 35.7800),
            Route("パーム・ジュメイラ", 15, 25.0980 to 55.1560, 25.1300 to 55.1170)
        )) {
            val segments = day { stay(route.path.first()); go(route.path.toList(), route.minutes); stay(route.path.last()) }.build()
            assertEquals(route.name, 0, segments.ships().size)
        }
    }

    @Test
    fun `海の上への位置の誤り・空の便・海をまたぐ記録なしは、船にしない`() {
        val kamakura = 35.3190 to 139.5500
        val jump = day { stay(kamakura); go(listOf(kamakura, 35.3300 to 139.5400), 10); fix(35.20, 139.45); time += minute; fix(35.21, 139.44); time += minute; go(listOf(35.33 to 139.54, kamakura), 10); stay(kamakura) }
        assertEquals(0, jump.build().ships().size)
        // 羽田〜那覇（海の上を通るが、飛行機）
        val flight = day { stay(35.5494 to 139.7798); go(listOf(35.5494 to 139.7798, 26.1958 to 127.6459), 150); stay(26.1958 to 127.6459) }
        assertEquals("滞飛滞", flight.build().shape())
        // 海の上の点が1つもなければ、船か分からないので記録なしのまま（手で直せる）
        val silent = day { stay(hakataPort); time += 220 * minute; stay(busan) }
        assertEquals("滞無滞", silent.build().shape())
        // 岸に近い短い航路（宮島）も、自動では分からない
        val miyajima = day { stay(34.3115 to 132.3030); go(listOf(34.3115 to 132.3030, 34.3020 to 132.3220), 10); stay(34.3020 to 132.3220) }
        assertEquals(0, miyajima.build().ships().size)
    }

    @Test
    fun `船は地図に問い合わせず、統計では車・電車と分ける`() {
        val segments = day { stay(hakataPort); go(ferries[4].path.toList(), 220); stay(busan) }.build()
        val ship = segments.ships().single()
        assertFalse(TripRouteNamer.isEligible(ship))
        assertEquals(VehicleKind.SHIP, ship.carrier)
        val summary = DaySummaries.of(segments.map { TimelineEntry(it) })
        assertEquals(ship.distanceMeters, summary.voyage.distanceMeters, 0.1)
        assertNull(summary.byGroundMode[MovementMode.VEHICLE])
    }

    @Test
    fun `前に地図で「電車」と調べた結果が残っていても、「ここを通った移動」では船になり、鉄道には数えない`() {
        val segments = day { stay(hakataPort); go(ferries[4].path.toList(), 220); stay(busan) }.build()
        val ship = segments.ships().single()
        val old = com.harugon.trode.data.local.TripRouteEntity(startTime = ship.startTime, endTime = ship.endTime, kind = VehicleKind.TRAIN.name, names = "見本線", checkedAt = 0)
        val lines = MovementLines.day(segments.map { TimelineEntry(it) })
        val pass = VisitsHere.passes(listOf(lines), HereArea(34.3, 129.93, 20_000.0)).single()
        assertEquals(VehicleKind.SHIP.label, PassNames(listOf(old), emptyList(), emptyList()).of(pass).title)
        assertTrue(RailTrip.of(lines).none { it.start == ship.startTime })
    }
}
