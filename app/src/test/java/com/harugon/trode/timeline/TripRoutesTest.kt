package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.TripRouteEntity
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TripRoutesTest {

    /** 東西にまっすぐ進む経路の緯度（経度 0.001 度でおよそ 91m） */
    private val lat = 35.0

    private fun point(lon: Double, accuracy: Float = 10f, t: Long = 0) = LocationEntity(
        fixTime = t, receivedAt = t, savedAt = t, latitude = lat, longitude = lon, accuracy = accuracy, provider = "fused"
    )

    /** 経度 [fromLon] から [toLon] まで約 45m おきの経路 */
    private fun route(fromLon: Double, toLon: Double): List<LocationEntity> {
        val steps = ((toLon - fromLon) / 0.0005).toInt()
        return (0..steps).map { point(fromLon + it * 0.0005, t = it * 1000L) }
    }

    private fun line(offsetLat: Double, fromLon: Double, toLon: Double) =
        listOf(lat + offsetLat to fromLon, lat + offsetLat to toLon)

    /** 経路に沿った点（経度 [fromLon]〜[toLon] を [count] 点。各点は点の間隔の長さを受け持つ） */
    private fun samples(fromLon: Double, toLon: Double, count: Int): List<RouteSample> {
        val spacing = GeoMath.distance(lat, fromLon, lat, toLon) / (count - 1)
        return (0 until count).map { RouteSample(lat, fromLon + (toLon - fromLon) * it / (count - 1), spacing, part = 0) }
    }

    @Test
    fun `送る点は経路の本当の両端の近くを外し、間隔を空けて選び、粗い点は使わない`() {
        // 始点は精度の粗い点（自宅で取れた粗い位置など）。両端の判定は、精度で絞る前の両端から測る
        val points = listOf(point(138.999, accuracy = 500f)) + route(139.0, 139.05) + point(139.03, accuracy = 500f)
        val sorted = points.sortedBy { it.longitude }
        val result = TripRoutes.samplePoints(sorted)

        val first = sorted.first()
        val last = sorted.last()
        assertTrue(result.size >= TripRoutes.MIN_SAMPLES)
        result.forEach { s ->
            assertTrue(GeoMath.distance(s.latitude, s.longitude, first.latitude, first.longitude) > TripRoutes.END_TRIM_M)
            assertTrue(GeoMath.distance(s.latitude, s.longitude, last.latitude, last.longitude) > TripRoutes.END_TRIM_M)
        }
        result.zipWithNext().forEach { (a, b) ->
            assertTrue(GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude) >= TripRoutes.SAMPLE_SPACING_M)
        }
        assertTrue("途切れていなければひと続き", result.all { it.part == 0 })
    }

    @Test
    fun `長い移動は送る点の数を上限に収め、間引いた分だけ1点が受け持つ長さを長くする`() {
        val points = route(139.0, 139.5)
        val result = TripRoutes.samplePoints(points)

        assertEquals(TripRoutes.MAX_SAMPLES, result.size)
        // 1点あたり150mではなく、実際の間隔（約450m）を受け持つ
        assertTrue(result[50].weightM > 400.0)
        // 受け持つ長さの合計は、送った範囲の長さにおおよそ等しい
        val sentLength = GeoMath.distance(lat, result.first().longitude, lat, result.last().longitude)
        assertEquals(sentLength, result.sumOf { it.weightM }, sentLength * 0.05)
    }

    @Test
    fun `位置が途切れたところで分け、問い合わせでも線で結ばない`() {
        // 139.03〜139.05（約1.8km）は位置が取れていない（トンネルなど）
        val result = TripRoutes.samplePoints(route(139.0, 139.03) + route(139.05, 139.08))

        assertEquals(setOf(0, 1), result.map { it.part }.toSet())
        val query = TripRoutes.buildQuery(result)
        // ひと続きごとに別の around（線路・幹線・細い道の3つずつ）
        assertEquals(6, Regex("way\\(around:").findAll(query).count())
        // 途切れの両側の点は、途切れをまたいだ長さを受け持たない
        val lastOfFirst = result.last { it.part == 0 }
        assertTrue(lastOfFirst.weightM < TripRoutes.SAMPLE_SPACING_M * 1.5)
    }

    @Test
    fun `クエリは点を結んだ線の近くの線路と自動車の通る道路を探し、細い道は名前のあるものだけにして軽くする`() {
        val query = TripRoutes.buildQuery(
            listOf(RouteSample(35.0, 139.0, 150.0, 0), RouteSample(35.001, 139.002, 150.0, 0))
        )

        // 32MB では都市部で「メモリが足りない」と断られたので 64MB にし、点の範囲の矩形（余白600m。経度は緯度に合わせる）で絞る
        assertTrue(query.startsWith("[out:json][timeout:25][maxsize:67108864][bbox:34.99461,138.99342,35.00639,139.00858];"))
        assertTrue(query.contains("way(around:${TripRoutes.SEARCH_RADIUS_M},35.00000,139.00000,35.00100,139.00200)[\"railway\"~\"^(rail|subway"))
        assertTrue(query.contains("[\"highway\"~\"^(motorway|trunk|primary"))
        // 細い道は名前のあるものだけ取る
        assertTrue(query.contains("[\"highway\"~\"^(unclassified|residential|living_street)$\"][\"name\"];"))
        assertFalse(query.contains("residential|living_street|motorway_link"))
        // 路線は名前に使う項目だけを、線路・道路ごとに出す（すべての区間を出すと応答が何倍にもなる）
        // 線路・道路を1本ずつ回らず、路線をまとめて1回で探す（市街地で制限時間内に終わらなかったため）
        assertTrue(query.contains(")->.w;\n.w out tags geom qt;\nrel(bw.w)[\"route\"~\"^(train|subway|light_rail|monorail|tram|road)$\"]->.r;\n"))
        assertTrue(query.contains("foreach.r->.x(\n  .x out tags;\n  way.w(r.x);\n  out ids qt;\n);"))
        assertFalse(query.contains("foreach.w"))
        assertFalse("路線のすべての区間は出さない", query.contains("out body"))
        // 止まった場所が駅かを見るため、経路の近くの駅も探す
        assertTrue(query.contains("node(around:${TripRoutes.STATION_SEARCH_RADIUS_M},35.00000,139.00000,35.00100,139.00200)[\"railway\"~\"^(station|halt)$\"];"))
        assertTrue(query.trimEnd().endsWith("out skel;"))
    }

    @Test
    fun `応答から線路と道路を読み、日本語名を優先し、名前のない一般国道だけ番号から名前を作る`() {
        val json = """
            {"elements": [
              {"type": "way", "id": 1, "tags": {"railway": "rail", "name": "Yamanote Line", "name:ja": "山手線"},
               "geometry": [{"lat": 35.0, "lon": 139.0}, {"lat": 35.0, "lon": 139.1}]},
              {"type": "way", "id": 2, "tags": {"highway": "trunk", "ref": "246"},
               "geometry": [{"lat": 35.0, "lon": 139.0}, {"lat": 35.0, "lon": 139.1}]},
              {"type": "way", "id": 3, "tags": {"highway": "residential"},
               "geometry": [{"lat": 35.0, "lon": 139.0}, {"lat": 35.0, "lon": 139.1}]},
              {"type": "way", "id": 4, "tags": {"highway": "footway", "name": "遊歩道"},
               "geometry": [{"lat": 35.0, "lon": 139.0}, {"lat": 35.0, "lon": 139.1}]},
              {"type": "way", "id": 5, "tags": {"highway": "primary", "ref": "US 101"},
               "geometry": [{"lat": 37.4, "lon": -122.1}, {"lat": 37.5, "lon": -122.2}]},
              {"type": "way", "id": 6, "tags": {"highway": "primary", "ref": "26"},
               "geometry": [{"lat": 35.0, "lon": 139.0}, {"lat": 35.0, "lon": 139.1}]},
              {"type": "way", "id": 7, "tags": {"highway": "secondary", "ref": "48"},
               "geometry": [{"lat": 35.0, "lon": 139.0}, {"lat": 35.0, "lon": 139.1}]}
            ]}
        """.trimIndent()

        val ways = TripRoutes.parse(json).ways

        assertEquals(listOf(true, false, false, false, false, false), ways.map { it.isRail })
        // 日本の primary・secondary は県道のこともあるので、番号だけでは名前にしない
        assertEquals(listOf("山手線", "国道246号", null, "US 101", null, null), ways.map { it.name })
    }

    @Test(expected = JSONException::class)
    fun `時間切れなどで結果が欠けた応答は失敗として扱い、決めきれないとは残さない`() {
        TripRoutes.parse("""{"elements": [], "remark": "runtime error: Query timed out in \"query\" at line 3 after 26 seconds."}""")
    }

    @Test
    fun `ほとんどが線路に沿って道路から離れていれば電車で、路線の名前を出す`() {
        val ways = listOf(
            RouteWay(isRail = true, name = "山手線", geometry = line(0.0001, 139.0, 139.1)),
            // 線路の横を走る道路（離れている）
            RouteWay(isRail = false, name = "明治通り", geometry = line(0.002, 139.0, 139.1))
        )

        val route = TripRoutes.match(samples(139.01, 139.05, 20), ways)

        assertEquals(VehicleKind.TRAIN, route.kind)
        assertEquals(listOf("山手線"), route.names)
        assertEquals("山手線 経由", route.viaLabel)
    }

    @Test
    fun `線路沿いの道路を走ったときは、線路の近くでも電車とは言わない`() {
        // 線路から約11m、道路から約22m。どちらにも沿っている（線路沿いの道・高架下の道）
        val ways = listOf(
            RouteWay(isRail = true, name = "山手線", geometry = line(0.0001, 139.0, 139.1)),
            RouteWay(isRail = false, name = "山手通り", geometry = line(-0.0002, 139.0, 139.1))
        )

        assertEquals(TripRoute.UNKNOWN, TripRoutes.match(samples(139.01, 139.05, 20), ways))
    }

    @Test
    fun `線路から離れて道路に沿っていれば車で、長く通った道を通った順に2つまで出す`() {
        val ways = listOf(
            RouteWay(isRail = false, name = "West Dana Street", geometry = line(0.0, 139.0, 139.02)),
            RouteWay(isRail = false, name = "Bayshore Freeway", geometry = line(0.0, 139.02, 139.1)),
            RouteWay(isRail = true, name = "Caltrain", geometry = line(0.01, 139.0, 139.1))
        )

        val route = TripRoutes.match(samples(139.005, 139.08, 30), ways)

        assertEquals(VehicleKind.ROAD_VEHICLE, route.kind)
        assertEquals("車", route.kind?.label)
        assertEquals(listOf("West Dana Street", "Bayshore Freeway"), route.names)
        assertEquals("West Dana Street → Bayshore Freeway 経由", route.viaLabel)
    }

    @Test
    fun `一部だけ線路に沿っていて決めきれないときは種類も経由も出さない`() {
        val ways = listOf(
            RouteWay(isRail = true, name = "山手線", geometry = line(0.0, 139.0, 139.03)),
            RouteWay(isRail = false, name = "明治通り", geometry = line(0.0, 139.0, 139.1))
        )

        val route = TripRoutes.match(samples(139.01, 139.05, 20), ways)

        assertNull(route.kind)
        assertNull(route.viaLabel)
    }

    @Test
    fun `決めきれなかったときは、線路の近くの割合などの手がかりを残し、保存した形から読み戻せる`() {
        // 線路沿いの道路（線路から約11m、道路から約22m）
        val ways = listOf(
            RouteWay(isRail = true, name = "山手線", geometry = line(0.0001, 139.0, 139.1)),
            RouteWay(isRail = false, name = "山手通り", geometry = line(-0.0002, 139.0, 139.1))
        )
        val map = RouteMap(ways, stations = listOf(lat to 139.03))

        val (route, evidence) = TripRoutes.evaluate(samples(139.01, 139.05, 20), map)

        assertEquals(TripRoute.UNKNOWN, route)
        assertEquals(20, evidence.samples)
        assertEquals(1.0, evidence.railRatio, 1e-9)
        assertEquals(0.0, evidence.railOnlyRatio, 1e-9)
        assertEquals(0, evidence.stops)
        assertEquals(1, evidence.stations)
        val decoded = RouteEvidence.decode(evidence.encode())!!
        assertEquals(evidence.samples, decoded.samples)
        assertEquals(evidence.railRatio, decoded.railRatio, 1e-3)
        assertEquals(evidence.stations, decoded.stations)
        assertEquals(
            "線路の近く 100%（電車は80%以上）・そのうち道路から離れた所 0%（50%以上）・駅で止まった 0/0回・近くの駅 1か所",
            decoded.undecidedReason()
        )
        assertNull(RouteEvidence.decode(null))
        assertNull(RouteEvidence.decode("rail=0.5"))
    }

    @Test
    fun `点が少なすぎるときは決めない`() {
        val ways = listOf(RouteWay(isRail = true, name = "山手線", geometry = line(0.0, 139.0, 139.1)))

        assertEquals(TripRoute.UNKNOWN, TripRoutes.match(samples(139.01, 139.02, TripRoutes.MIN_SAMPLES - 1), ways))
    }

    @Test
    fun `交差点で一瞬近づいただけの道は経由に出さない`() {
        val names = List(10) { "国道1号" to 150.0 } + listOf("脇道" to 150.0) +
                List(10) { "国道1号" to 150.0 } + List(6) { "首都高速1号羽田線" to 150.0 }

        assertEquals(listOf("国道1号", "首都高速1号羽田線"), TripRoutes.routeNames(names))
    }

    @Test
    fun `経由の距離は点の数ではなく各点が受け持つ長さで数える`() {
        // 東名高速は点が少ないが1点が長い（間引いた区間）。点の数で数えると東名高速が落ちる
        val names = List(20) { "国道1号" to 150.0 } + List(4) { "東名高速道路" to 3_000.0 }

        assertEquals(listOf("国道1号", "東名高速道路"), TripRoutes.routeNames(names))
        assertEquals(listOf("東名高速道路"), TripRoutes.routeNames(List(2) { "国道1号" to 150.0 } + List(4) { "東名高速道路" to 3_000.0 }))
    }

    @Test
    fun `名前の分からない区間ばかりなら経由は空`() {
        assertEquals(emptyList<String>(), TripRoutes.routeNames(List(10) { null to 150.0 }))
    }

    @Test
    fun `点から折れ線までの距離はメートルで測る`() {
        // 経度方向に 0.001 度（緯度 35 度でおよそ 91m）離れた南北の線
        val d = TripRoutes.distanceToLine(35.0 to 139.0, listOf(34.99 to 139.001, 35.01 to 139.001))

        assertEquals(91.2, d, 1.0)
    }

    @Test
    fun `照合結果は時間の大半が重なる移動に当てはめ、大きく変わった移動には当てはめない`() {
        val record = TripRouteEntity(startTime = 1_000, endTime = 11_000, kind = "TRAIN", names = "山手線", checkedAt = 1)

        // 境目が少しずれただけ
        assertEquals(record, TripRoutes.findRecord(listOf(record), 1_500, 11_200))
        // 2つの移動がつながって長くなった
        assertNull(TripRoutes.findRecord(listOf(record), 1_000, 30_000))
        // 分かれて短くなった
        assertNull(TripRoutes.findRecord(listOf(record), 1_000, 4_000))

        val route = TripRoutes.routeOf(record)
        assertEquals(VehicleKind.TRAIN, route.kind)
        assertEquals(listOf("山手線"), route.names)
    }

    @Test
    fun `決めきれなかった結果は種類も経由もない`() {
        val record = TripRouteEntity(startTime = 0, endTime = 1, kind = null, names = "", checkedAt = 1)

        assertEquals(TripRoute.UNKNOWN, TripRoutes.routeOf(record))
    }

    @Test
    fun `応答の路線は、あとに並んだ ID の線路・道路に付け、駅の位置も読み、地下の線路は使わない`() {
        val json = """
            {"elements": [
              {"type": "way", "id": 1, "tags": {"highway": "trunk", "name": "青山通り"},
               "geometry": [{"lat": 35.0, "lon": 139.0}, {"lat": 35.0, "lon": 139.1}]},
              {"type": "way", "id": 2, "tags": {"highway": "footway", "name": "遊歩道"},
               "geometry": [{"lat": 35.0, "lon": 139.0}, {"lat": 35.0, "lon": 139.1}]},
              {"type": "way", "id": 3, "tags": {"railway": "rail", "name": "山手貨物線"},
               "geometry": [{"lat": 35.0, "lon": 139.0}, {"lat": 35.0, "lon": 139.1}]},
              {"type": "way", "id": 4, "tags": {"highway": "motorway", "name": "首都高速4号新宿線"},
               "geometry": [{"lat": 35.0, "lon": 139.0}, {"lat": 35.0, "lon": 139.1}]},
              {"type": "way", "id": 5, "tags": {"railway": "subway", "name": "東京メトロ半蔵門線", "tunnel": "yes", "layer": "-2"},
               "geometry": [{"lat": 35.0, "lon": 139.0}, {"lat": 35.0, "lon": 139.1}]},
              {"type": "way", "id": 6, "tags": {"railway": "subway", "name": "東京メトロ東西線", "layer": "-1"},
               "geometry": [{"lat": 35.0, "lon": 139.0}, {"lat": 35.0, "lon": 139.1}]},
              {"type": "relation", "id": 10, "tags": {"route": "road", "network": "JP:national", "ref": "246", "name": "国道246号", "name:ja": "国道246号"}},
              {"type": "way", "id": 1},
              {"type": "relation", "id": 11, "tags": {"route": "road", "network": "", "ref": "", "name": "東京都市計画道路 放射第4号線", "name:ja": ""}},
              {"type": "way", "id": 1},
              {"type": "relation", "id": 12, "tags": {"route": "road", "name": "歩道の路線"}},
              {"type": "way", "id": 2},
              {"type": "relation", "id": 13, "tags": {"route": "train", "network": "山手線", "ref": "JA", "name": "JR埼京線 (大崎 → 大宮)", "name:ja": "JR埼京線 (大崎 → 大宮)"}},
              {"type": "way", "id": 3},
              {"type": "relation", "id": 14, "tags": {"route": "bus", "name": "都01"}},
              {"type": "way", "id": 3},
              {"type": "way", "id": 4},
              {"type": "relation", "id": 15, "tags": {"route": "subway", "name": "東京メトロ半蔵門線 : 渋谷→押上"}},
              {"type": "way", "id": 5},
              {"type": "way", "id": 99},
              {"type": "node", "id": 100, "lat": 35.001, "lon": 139.05}
            ]}
        """.trimIndent()

        val map = TripRoutes.parse(json)

        // 地下鉄のトンネルの上を車で走っても電車にならないよう、地下の線路は読まない（地上の地下鉄の路線は読む）
        assertEquals(listOf("青山通り", "山手貨物線", "首都高速4号新宿線"), map.ways.map { it.name })
        assertEquals(
            listOf(RouteRelation("road", "JP:national", "246", "国道246号"), RouteRelation("road", "", "", "東京都市計画道路 放射第4号線")),
            map.ways[0].relations
        )
        // 読み飛ばした歩道の路線は、ほかの道に付けない。バスの路線は使わない
        assertEquals(listOf("JR埼京線 (大崎 → 大宮)"), map.ways[1].relations.map { it.name })
        assertEquals(listOf(false, false, true), map.ways.map { it.isMotorway })
        assertEquals(listOf(35.001 to 139.05), map.stations)
        // 地下の線路は、線路に乗せるときに線路をつなぐためだけに分けて持つ（路線も付ける）
        assertEquals(listOf("東京メトロ半蔵門線", "東京メトロ東西線"), map.undergroundRails.map { it.name })
        assertEquals(listOf("東京メトロ半蔵門線 : 渋谷→押上"), map.undergroundRails.first().relations.map { it.name })
        assertEquals(listOf("山手貨物線", "東京メトロ半蔵門線", "東京メトロ東西線"), map.allRails.map { it.name })
    }

    @Test
    fun `運行系統の名前は向きや区間の書き添えを除き、向きだけの名前や直通運転・列車の種別は使わない`() {
        fun name(n: String) = TripRoutes.serviceName(RouteRelation("train", name = n))

        assertEquals("JR山手線", name("JR山手線 (内回り)"))
        assertEquals("東京メトロ半蔵門線", name("東京メトロ半蔵門線 : 渋谷→押上"))
        assertEquals("湘南新宿ライン", name("湘南新宿ライン(宇都宮=>JS24:大宮=>JS06:逗子)"))
        assertEquals("JR中央線快速", name("JR中央線快速（下り）"))
        assertNull(name("新宿 => 海老名"))
        assertNull(name("千代田線・常磐緩行線 直通運転 (代々木上原 → 取手)"))
        assertNull(name("各駅停車"))
        assertNull(TripRoutes.serviceName(RouteRelation("road", name = "国道246号")))
    }

    @Test
    fun `電車は線路の名前より、そこを走る運行系統の名前を出す`() {
        val ways = listOf(
            RouteWay(
                isRail = true, name = "東北本線", geometry = line(0.0001, 139.0, 139.1),
                relations = listOf(
                    RouteRelation("train", name = "JR宇都宮線 (上野 → 宇都宮)"),
                    RouteRelation("train", name = "JR宇都宮線 (宇都宮 → 上野)")
                )
            )
        )

        val route = TripRoutes.match(samples(139.01, 139.05, 20), ways)

        assertEquals(VehicleKind.TRAIN, route.kind)
        assertEquals(listOf("JR宇都宮線"), route.names)
    }

    @Test
    fun `同じ線路を複数の系統が走っていてどれに乗ったか分からなければ、線路の名前を出す`() {
        val ways = listOf(
            RouteWay(
                isRail = true, name = "山手貨物線", geometry = line(0.0001, 139.0, 139.1),
                relations = listOf(
                    RouteRelation("train", name = "湘南新宿ライン (前橋=>小田原)"),
                    RouteRelation("train", name = "JR埼京線 (大崎 → 大宮)")
                )
            )
        )

        assertEquals(listOf("山手貨物線"), TripRoutes.match(samples(139.01, 139.05, 20), ways).names)
    }

    @Test
    fun `多くの区間を走る系統があれば、ほかの系統が一部だけ乗り入れていてもその系統の名前を出す`() {
        val ways = listOf(
            RouteWay(
                isRail = true, name = "東海道本線", geometry = line(0.0001, 139.0, 139.03),
                relations = listOf(RouteRelation("train", name = "JR東海道線"), RouteRelation("train", name = "湘南新宿ライン"))
            ),
            RouteWay(
                isRail = true, name = "東海道本線", geometry = line(0.0001, 139.03, 139.1),
                relations = listOf(RouteRelation("train", name = "JR東海道線"))
            )
        )

        assertEquals(listOf("JR東海道線"), TripRoutes.match(samples(139.01, 139.09, 30), ways).names)
    }

    /** [name] の運行系統だけが走る線路（北へ [north] メートル） */
    private fun rail(name: String, north: Double, from: Double = 139.0, to: Double = 139.1) =
        RouteWay(isRail = true, name = name, geometry = line(north / 111_320, from, to), relations = listOf(RouteRelation("train", name = "JR$name")))

    @Test
    fun `別の路線が並んで走っていても、移動の途中で近づいただけの路線の名前を混ぜない`() {
        // 乗った路線は 8m 北をずっと並んで走り、途中の2kmほどだけ、別の路線のほうが近い
        val ways = listOf(rail("本線", 8.0), rail("別線", -4.0, 139.03, 139.052))

        assertEquals(listOf("JR本線"), TripRoutes.match(samples(139.005, 139.095, 50), ways).names)
    }

    @Test
    fun `並んで走る2つの路線のどちらとも言えなければ、名前を出さずに電車とだけ出す`() {
        val route = TripRoutes.match(samples(139.005, 139.095, 50), listOf(rail("本線", 8.0), rail("別線", -10.0)))

        assertEquals(VehicleKind.TRAIN, route.kind)
        assertEquals(emptyList<String>(), route.names)
    }

    @Test
    fun `並んで走っていても、はっきり近い路線の名前は出す`() {
        val route = TripRoutes.match(samples(139.005, 139.095, 50), listOf(rail("本線", 3.0), rail("別線", -28.0)))

        assertEquals(listOf("JR本線"), route.names)
    }

    @Test
    fun `途中で別の路線へ直通したら、通った順に両方の名前を出す`() {
        val ways = listOf(rail("本線", 1.0, 139.0, 139.05), rail("支線", 1.0, 139.05, 139.1))

        assertEquals(listOf("JR本線", "JR支線"), TripRoutes.match(samples(139.005, 139.095, 50), ways).names)
    }

    @Test
    fun `道路は国道の番号を通りの名前より優先し、高速道路は名前、名前のない県道は県道の名前を出す`() {
        val national = RouteRelation("road", "JP:national", "246", "国道246号")
        val prefectural = RouteRelation("road", "", "413", "東京都道413号赤坂杉並線")
        val planning = RouteRelation("road", "", "", "東京都市計画道路 放射第4号線")
        val city = RouteRelation("road", "JP:city:shibuya", "1045", "特別区道第1045号路線")
        val geometry = line(0.0, 139.0, 139.1)

        assertEquals("国道246号", TripRoutes.roadLabel(RouteWay(false, "青山通り", geometry, relations = listOf(planning, national))))
        assertEquals("表参道", TripRoutes.roadLabel(RouteWay(false, "表参道", geometry, relations = listOf(prefectural, planning))))
        assertEquals("東京都道413号赤坂杉並線", TripRoutes.roadLabel(RouteWay(false, null, geometry, relations = listOf(planning, prefectural))))
        assertNull(TripRoutes.roadLabel(RouteWay(false, null, geometry, relations = listOf(planning, city))))
        assertEquals(
            "首都高速4号新宿線",
            TripRoutes.roadLabel(RouteWay(false, "首都高速4号新宿線", geometry, isMotorway = true, relations = listOf(national)))
        )
    }

    @Test
    fun `車の経由は、通りの名前が変わっても国道は番号でまとめて数える`() {
        val national = listOf(RouteRelation("road", "JP:national", "246", "国道246号"))
        val ways = listOf(
            RouteWay(false, "青山通り", line(0.0, 139.0, 139.03), relations = national),
            RouteWay(false, "玉川通り", line(0.0, 139.03, 139.1), relations = national),
            RouteWay(isRail = true, name = "東急田園都市線", geometry = line(0.01, 139.0, 139.1))
        )

        val route = TripRoutes.match(samples(139.005, 139.08, 30), ways)

        assertEquals(VehicleKind.ROAD_VEHICLE, route.kind)
        assertEquals(listOf("国道246号"), route.names)
    }

    /** 線路沿いの道路（線路から約11m、道路から約22m）。地図の線だけでは電車か車か決めきれない */
    private val parallelWays = listOf(
        RouteWay(isRail = true, name = "山手線", geometry = line(0.0001, 139.0, 139.1)),
        RouteWay(isRail = false, name = "山手通り", geometry = line(-0.0002, 139.0, 139.1))
    )

    @Test
    fun `線路と道路が並んでいても、駅ばかりで止まっていれば電車`() {
        val stations = listOf(lat to 139.02, lat to 139.035, lat to 139.05)
        val stops = listOf(lat to 139.0205, lat to 139.0348, lat to 139.0501)

        val route = TripRoutes.match(samples(139.01, 139.05, 20), RouteMap(parallelWays, stations), stops)

        assertEquals(VehicleKind.TRAIN, route.kind)
        assertEquals(listOf("山手線"), route.names)
    }

    @Test
    fun `線路と道路が並んでいても、駅ではないところで何度も止まっていれば車`() {
        val stations = listOf(lat to 139.0, lat to 139.06)
        val stops = listOf(lat to 139.015, lat to 139.022, lat to 139.03, lat to 139.059)

        val route = TripRoutes.match(samples(139.01, 139.05, 20), RouteMap(parallelWays, stations), stops)

        assertEquals(VehicleKind.ROAD_VEHICLE, route.kind)
        assertEquals(listOf("山手通り"), route.names)
    }

    @Test
    fun `止まり方からも決めきれなければ決めない`() {
        val stations = listOf(lat to 139.02)
        // 1回だけ駅で止まった・駅の近くとも遠いとも言えないところで止まった
        assertNull(TripRoutes.stopEvidence(listOf(lat to 139.02), stations))
        assertNull(TripRoutes.stopEvidence(listOf(lat to 139.02, lat to 139.0235, lat to 139.0237), stations))
        assertNull(TripRoutes.stopEvidence(emptyList(), stations))
        assertEquals(TripRoute.UNKNOWN, TripRoutes.match(samples(139.01, 139.05, 20), RouteMap(parallelWays, stations), emptyList()))
    }

    @Test
    fun `止まった場所は、しばらくとどまったところだけで、両端と長すぎる停止は数えない`() {
        // 約45mおき・1秒おきに進み、途中で30秒と10分止まり、終点にも長くいる
        val moving1 = (0..20).map { point(139.0 + it * 0.0005, t = it * 1_000L) }
        val stop30s = (1..30).map { point(139.010, t = 20_000L + it * 1_000L) }
        val moving2 = (1..20).map { point(139.010 + it * 0.0005, t = 50_000L + it * 1_000L) }
        val stop10min = (1..60).map { point(139.020, t = 70_000L + it * 10_000L) }
        val moving3 = (1..20).map { point(139.020 + it * 0.0005, t = 670_000L + it * 1_000L) }
        val atEnd = (1..60).map { point(139.030, t = 690_000L + it * 1_000L) }

        val stops = TripRoutes.findStops(moving1 + stop30s + moving2 + stop10min + moving3 + atEnd)

        assertEquals(1, stops.size)
        assertEquals(139.010, stops.single().second, 0.0002)
    }

    @Test
    fun `駅を探していない場所で止まっても、駅ではないところで止まったとはみなさない`() {
        // 送る点を結んだ線から約220m離れた場所で止まった（その周りの駅は探していないので、駅がないとは言えない）
        val farStops = listOf(lat + 0.002 to 139.015, lat + 0.002 to 139.025, lat + 0.002 to 139.035)

        assertEquals(TripRoute.UNKNOWN, TripRoutes.match(samples(139.01, 139.05, 20), RouteMap(parallelWays, emptyList()), farStops))
        // 線の上で止まり、探した範囲に駅がなければ、駅ではないところで止まったとみなす
        val onLine = listOf(lat to 139.015, lat to 139.025, lat to 139.035)
        assertEquals(VehicleKind.ROAD_VEHICLE, TripRoutes.match(samples(139.01, 139.05, 20), RouteMap(parallelWays, emptyList()), onLine).kind)
    }

    @Test
    fun `駅を探す範囲は、駅ではないとみなす距離と、止まった場所と線とのずれを足した範囲を覆う`() {
        assertTrue(TripRoutes.STATION_SEARCH_RADIUS_M >= TripRoutes.OFF_STATION_STOP_M + TripRoutes.STOP_MAX_OFFSET_M)
        assertTrue(TripRoutes.STOP_MAX_OFFSET_M > 0)
    }

    @Test
    fun `位置が途切れた前後の点が近くても、止まったとはみなさない`() {
        val before = (0..20).map { point(139.0 + it * 0.0005, t = it * 1_000L) }
        // 2分間位置が取れず（トンネルなど）、取れた点は途切れる前の点から約30m
        val after = (0..20).map { point(139.0103 + it * 0.0005, t = 140_000L + it * 1_000L) }

        assertEquals(emptyList<Pair<Double, Double>>(), TripRoutes.findStops(before + after))
    }

    @Test
    fun `止まっている間に位置を取る間隔が延びても、止まったと数える`() {
        val before = (0..20).map { point(139.0 + it * 0.0005, t = it * 1_000L) }
        // 静止で1分おきになった
        val stopped = listOf(point(139.0100, t = 60_000L), point(139.0101, t = 120_000L))
        val after = (1..20).map { point(139.0101 + it * 0.0005, t = 121_000L + it * 1_000L) }

        assertEquals(1, TripRoutes.findStops(before + stopped + after).size)
    }

    @Test
    fun `乗り物の手直しは時間の大半が重なる移動に当てはめる`() {
        val correction = VehicleKindCorrectionEntity(startTime = 1_000, endTime = 11_000, kind = "TRAIN", createdAt = 1)

        assertEquals(VehicleKind.TRAIN, TripRoutes.correctedKind(listOf(correction), 1_500, 11_200))
        assertNull(TripRoutes.correctedKind(listOf(correction), 1_000, 30_000))
        val newer = correction.copy(kind = "ROAD_VEHICLE", createdAt = 2)
        assertEquals(VehicleKind.ROAD_VEHICLE, TripRoutes.correctedKind(listOf(correction, newer), 1_000, 11_000))
    }

    @Test
    fun `日付変更線の線路は近くで一致し反対側では一致しない`() {
        val way = listOf(lat to 179.999, lat to -179.999)
        assertEquals(0.0, TripRoutes.distanceToLine(lat to 180.0, way), 0.01)
        assertTrue(TripRoutes.distanceToLine(lat to 0.0, way) > 1_000_000)
        val result = TripRoutes.buildQuery(listOf(RouteSample(lat, 179.999, 100.0, part = 0), RouteSample(lat, -179.999, 100.0, part = 0)))
        val bbox = result.substringAfter("[bbox:").substringBefore("]").split(",").map(String::toDouble)
        assertTrue(bbox[1] > bbox[3])
        assertTrue(bbox[1] in 170.0..180.0 && bbox[3] in -180.0..-170.0)
    }

}
