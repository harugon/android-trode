package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RailPathMatcherTest {

    /** 基準の緯度（緯度 0.0001 度でおよそ 11m、経度 0.0001 度でおよそ 9m） */
    private val lat = 35.0

    private fun point(time: Long, latitude: Double, longitude: Double, accuracy: Float = 10f) = LocationEntity(
        fixTime = time, receivedAt = time, savedAt = time, latitude = latitude, longitude = longitude,
        accuracy = accuracy, provider = "fused"
    )

    private fun rail(name: String, vararg geometry: Pair<Double, Double>, relations: List<RouteRelation> = emptyList()) =
        RouteWay(isRail = true, name = name, geometry = geometry.toList(), relations = relations)

    /** 点から折れ線までの距離（メートル） */
    private fun offRail(p: RailPathPoint, line: List<Pair<Double, Double>>) =
        TripRoutes.distanceToLine(p.latitude to p.longitude, line)

    /** 東西の線路に沿って、北へ [offsetLat] 度ずれた点を [count] 点（経度 0.001 度・10秒おき） */
    private fun eastward(count: Int, offsetLat: (Int) -> Double = { 0.0 }) =
        (0 until count).map { point(it * 10_000L, lat + offsetLat(it), 139.0 + it * 0.001) }

    @Test
    fun `ずれた点を線路の上に乗せ、時刻はそのまま残す`() {
        val line = listOf(lat to 138.99, lat to 139.03)
        // 北と南へ 10m ほど揺れる点
        val points = eastward(20) { if (it % 2 == 0) 0.0001 else -0.00008 }

        val runs = RailPathMatcher.match(points, listOf(rail("山手線", *line.toTypedArray())))

        assertNotNull(runs)
        val path = runs!!.flatten()
        assertEquals(points.map { it.fixTime }, path.filter { it.isRecorded }.map { it.time })
        path.forEach { assertTrue("線路から ${offRail(it, line)}m", offRail(it, line) < 0.5) }
    }

    @Test
    fun `点の間で線路が曲がっていたら、曲がり目を通る点を足し、時刻は距離の割合で決める`() {
        // 東へ進んで、(35.0, 139.005) で北へ曲がる線路（2本の線路が曲がり目の点を共有する）
        val corner = lat to 139.005
        val rails = listOf(
            rail("東西", lat to 138.99, corner),
            rail("南北", corner, lat + 0.02 to 139.005)
        )
        // 曲がり目の手前は東へ、曲がった後は北へ。曲がり目の前後の点は、曲がり目から 30m ほど離れている
        val before = (0..5).map { point(it * 10_000L, lat, 139.0 + it * 0.00094) }
        val after = (0..5).map { point(60_000L + it * 10_000L, lat + 0.00025 + it * 0.0009, 139.005) }

        val path = RailPathMatcher.match(before + after, rails)!!.flatten()

        val turn = path.single { !it.isRecorded }
        assertEquals(corner.first, turn.latitude, 1e-9)
        assertEquals(corner.second, turn.longitude, 1e-9)
        // 曲がり目の前後の点は、曲がり目までがほぼ同じ距離なので、時刻はほぼ真ん中
        assertTrue("曲がり目の時刻 ${turn.time}", turn.time in 54_000L..56_000L)
        assertEquals(path.map { it.time }.sorted(), path.map { it.time })
    }

    @Test
    fun `乗った路線が分かれば、並んで走る別の路線より乗った路線に乗せる`() {
        // 南の線路が乗った路線（JR埼京線）、15m 北に並ぶ私鉄。点は2本の真ん中より少し私鉄寄り
        val jr = listOf(lat to 138.99, lat to 139.03)
        val rails = listOf(
            rail("山手貨物線", *jr.toTypedArray(), relations = listOf(RouteRelation("train", name = "JR埼京線 (大崎 → 大宮)"))),
            rail("私鉄", lat + 0.000135 to 138.99, lat + 0.000135 to 139.03)
        )
        val points = eastward(12) { 0.00008 }

        val withLine = RailPathMatcher.match(points, rails, preferredLines = listOf("JR埼京線"))!!.flatten()
        val withoutLine = RailPathMatcher.match(points, rails)!!.flatten()

        withLine.forEach { assertTrue(offRail(it, jr) < 0.5) }
        withoutLine.forEach { assertTrue("名前がなければ近い方", offRail(it, jr) > 10) }
    }

    @Test
    fun `つながっていない並行の線路へ、点の揺れに合わせて飛び移らない`() {
        // 8m 離れた、つながっていない2本の線路。点は交互に北・南の線路に近い
        val south = listOf(lat to 138.99, lat to 139.03)
        val north = listOf(lat + 0.00007 to 138.99, lat + 0.00007 to 139.03)
        val rails = listOf(rail("南", *south.toTypedArray()), rail("北", *north.toTypedArray()))
        val points = eastward(16) { if (it % 2 == 0) 0.0 else 0.00007 }

        val runs = RailPathMatcher.match(points, rails)!!

        assertEquals("1つのひと続き", 1, runs.size)
        val onSouth = runs.single().all { offRail(it, south) < 0.5 }
        val onNorth = runs.single().all { offRail(it, north) < 0.5 }
        assertTrue("どちらか一方の線路だけに乗せる", onSouth || onNorth)
    }

    @Test
    fun `精度の粗い点は、前後の点をつないだ線路の上に時刻の割合で置く`() {
        val line = listOf(lat to 138.99, lat to 139.03)
        val points = eastward(10).toMutableList()
        // 5番目は精度が粗く、北へ 200m 跳んでいる
        points[5] = point(50_000L, lat + 0.0018, 139.005, accuracy = 300f)

        val path = RailPathMatcher.match(points, listOf(rail("線", *line.toTypedArray())))!!.flatten()

        val jumped = path.single { it.time == 50_000L }
        assertTrue(offRail(jumped, line) < 0.5)
        assertEquals(139.005, jumped.longitude, 1e-6)
    }

    @Test
    fun `位置が取れずに前後を結んだ区間では、線路の形をなぞらない`() {
        val corner = lat to 139.005
        val rails = listOf(
            rail("東西", lat to 138.99, corner),
            rail("南北", corner, lat + 0.02 to 139.005)
        )
        val before = (0..5).map { point(it * 10_000L, lat, 139.0 + it * 0.00094) }
        // 曲がり目の前後で、位置が取れなかった（トンネルなど）
        val after = (0..5).map { point(60_000L + TimelineConfig.INFER_MIN_GAP_MS + it * 10_000L, lat + 0.00025 + it * 0.0009, 139.005) }

        val path = RailPathMatcher.match(before + after, rails)!!.flatten()

        assertTrue("曲がり目の点を足さない", path.all { it.isRecorded })
        assertEquals((before + after).map { it.fixTime }, path.map { it.time })
    }

    @Test
    fun `近くに線路がなければ乗せない`() {
        val points = eastward(10)
        val farRail = rail("遠い線路", lat + 0.01 to 138.99, lat + 0.01 to 139.03)

        assertNull(RailPathMatcher.match(points, listOf(farRail)))
        assertNull(RailPathMatcher.match(points, emptyList()))
    }

    @Test
    fun `線路の近くを通ったのが移動の半分に満たなければ乗せない`() {
        // 12 点のうち前の 5 点だけ線路の近く。残りは線路から北へ離れていく
        val line = listOf(lat to 138.99, lat to 139.0028)
        val points = (0 until 12).map { i ->
            point(i * 10_000L, if (i < 5) lat else lat + (i - 4) * 0.002, 139.0 + minOf(i, 4) * 0.0007)
        }

        assertNull(RailPathMatcher.match(points, listOf(rail("線", *line.toTypedArray()))))
    }

    @Test
    fun `精度のよい点が線路から離れていたら、そこで切り、その点を線路へ動かさない`() {
        // 20 点。前後 5 点ずつだけ線路の上、真ん中の 10 点は精度がよいまま北へ 300m 離れている（並ぶ道路を走ったなど）
        val line = listOf(lat to 138.99, lat to 139.03)
        val points = eastward(20) { if (it in 5..14) 0.0027 else 0.0 }

        // 候補が見つかったのは 10/20 点（半分）なので乗せるが、離れた点は動かさない
        val runs = RailPathMatcher.match(points, listOf(rail("線", *line.toTypedArray())))!!
        assertEquals(2, runs.size)
        val moved = runs.flatten().filter { it.isRecorded }.map { it.time }.toSet()
        assertTrue(points.subList(5, 15).none { it.fixTime in moved })

        // 線路の上が前後 3 点ずつ（候補は 6/20 点）なら、両端が線路で結べても乗せない
        val few = eastward(20) { if (it in 3..16) 0.0027 else 0.0 }
        assertNull(RailPathMatcher.match(few, listOf(rail("線", *line.toTypedArray()))))
    }

    @Test
    fun `地下の線路には点を乗せず、地上の線路どうしをつなぐためだけに使う`() {
        // 地上の線路の 15m 北の真上に、地下鉄が並んで走る。点は2本の真ん中より少し地下鉄寄り
        val surface = listOf(lat to 138.99, lat to 139.03)
        val subway = rail("地下鉄", lat + 0.000135 to 138.99, lat + 0.000135 to 139.03)
        val points = eastward(12) { 0.00009 }

        val path = RailPathMatcher.match(points, listOf(rail("地上", *surface.toTypedArray())), connectingRails = listOf(subway))!!.flatten()

        path.forEach { assertTrue("地上の線路から ${offRail(it, surface)}m", offRail(it, surface) < 0.5) }
        // 地下の線路だけでは乗せない
        assertNull(RailPathMatcher.match(points, emptyList(), connectingRails = listOf(subway)))
    }
}
