package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.PressureSampleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 国道の真上を高速道路が走る区間（架空の座標）で、乗っていない高速道路の名前を出さない */
class RoadConflictsTest {

    private val lat = 35.0

    /** 経度1度の長さ（メートル） */
    private val perDegree = GeoMath.distance(lat, 139.0, lat, 139.1) * 10

    private fun line(offsetM: Double, fromM: Double, toM: Double) =
        listOf(lat + offsetM / 111_320 to 139.0 + fromM / perDegree, lat + offsetM / 111_320 to 139.0 + toM / perDegree)

    private fun ground(fromM: Double = 0.0, toM: Double = LENGTH_M, name: String = "国道1号") =
        RouteWay(isRail = false, name = name, geometry = line(-2.0, fromM, toM))

    private fun motorway(fromM: Double = 0.0, toM: Double = LENGTH_M, level: RoadLevel = RoadLevel(3, bridge = true)) =
        RouteWay(isRail = false, name = "高速1号線", geometry = line(2.0, fromM, toM), isMotorway = true, level = level)

    /**
     * 東へ走った記録（3秒ごと）。左右に数 m ぶれ、2本の線のどちらが近いかは点ごとに入れ替わる
     *
     * @param stopsAtM 30秒止まった場所
     * @param longStopsAtM 6分止まった場所
     * @param swayEvery この数の点ごとに、左右の [swayM] を入れ替える
     */
    private fun drive(
        stopsAtM: List<Double>, speed: Double = 15.0, gnss: Boolean = false, lengthM: Double = LENGTH_M,
        longStopsAtM: List<Double> = emptyList(), swayM: Double = 4.0, swayEvery: Int = 7, speedAt: (Double) -> Double = { speed }
    ): List<LocationEntity> {
        val points = mutableListOf<LocationEntity>()
        var x = 0.0
        var t = START
        fun add(v: Double) {
            points += LocationEntity(
                fixTime = t, receivedAt = t, savedAt = t, latitude = lat + (if (points.size / swayEvery % 2 == 0) swayM else -swayM) / 111_320,
                longitude = 139.0 + x / perDegree, accuracy = 10f, speed = v.toFloat(), provider = "fused",
                gnssUsed = if (gnss) 20 else null, gnssCn0 = if (gnss) 35f else null
            )
            t += 3_000
        }
        while (x < lengthM) {
            add(speedAt(x))
            val next = x + speedAt(x) * 3
            if (stopsAtM.any { it in x..<next }) repeat(11) { add(0.0) }
            if (longStopsAtM.any { it in x..<next }) repeat(121) { add(0.0) }
            x = next
        }
        return points
    }

    /** 走った時間とその前後の気圧（10秒ごと）。前後の5分を除き、[raisedHpa] だけ低い（高いところにいる） */
    private fun pressure(points: List<LocationEntity>, raisedHpa: Double): PressureEvidence {
        val start = points.first().fixTime
        val end = points.last().fixTime
        return PressureEvidence((start - 600_000..end + 600_000 step 10_000).map { time ->
            PressureSampleEntity(
                time = time, elapsedMs = time, receivedAt = time, sampleCount = 1, sessionId = 1,
                pressure = (1013.0 - if (time in start..end) raisedHpa else 0.0).toFloat()
            )
        }.toList())!!
    }

    private fun evaluate(points: List<LocationEntity>, ways: List<RouteWay>, pressure: PressureEvidence? = null) =
        TripRoutes.evaluate(TripRoutes.samplePoints(points), RouteMap(ways), TripRoutes.findStops(points), points, pressure)

    private val overlapped = listOf(ground(), motorway())

    @Test
    fun `近い線を選ぶだけでは、下の国道を走っても上の高速道路の名前が混ざる`() {
        // 上下の重なりが分からなければ今までどおり（この誤りを、重なりが分かるときに防ぐ）
        val (route, _) = evaluate(drive(listOf(2_000.0, 4_000.0, 6_000.0)), listOf(ground(), motorway(level = RoadLevel())))
        assertEquals(setOf("国道1号", "高速1号線"), route.names.toSet())
    }

    @Test
    fun `重なって走る区間で信号らしい停止を繰り返したら、一般道の名前だけを出す`() {
        val (route, evidence) = evaluate(drive(listOf(2_000.0, 4_000.0, 6_000.0)), overlapped)

        assertEquals(TripRoute(VehicleKind.ROAD_VEHICLE, listOf("国道1号")), route)
        val conflict = evidence.conflicts.single()
        assertTrue(conflict.isGround)
        assertEquals(3, conflict.signalStops)
        assertNull("気圧の記録がない", conflict.raised)
    }

    @Test
    fun `止まらずに走ったら、どちらの名前も出さず、高速道路とも決めない`() {
        val (route, evidence) = evaluate(drive(emptyList(), speed = 22.0), overlapped)

        assertEquals(TripRoute(VehicleKind.ROAD_VEHICLE, emptyList()), route)
        assertFalse(evidence.conflicts.single().isGround)
    }

    @Test
    fun `停止が2回なら、気圧から高いところを走っていないと分かるときだけ一般道とみなす`() {
        val points = drive(listOf(3_000.0, 6_000.0))

        assertEquals(emptyList<String>(), evaluate(points, overlapped).first.names)
        assertEquals(listOf("国道1号"), evaluate(points, overlapped, pressure(points, 0.0)).first.names)
        // 高さ約10m
        assertEquals(emptyList<String>(), evaluate(points, overlapped, pressure(points, 1.2)).first.names)
    }

    @Test
    fun `何度止まっても、高いところを走り続けていたら一般道とは決めない`() {
        val points = drive(listOf(2_000.0, 4_000.0, 6_000.0))
        assertEquals(emptyList<String>(), evaluate(points, overlapped, pressure(points, 1.2)).first.names)
    }

    @Test
    fun `乗る前と降りた後の信号だけで、間を長く止まらずに走っていれば一般道とは決めない`() {
        val points = drive(listOf(800.0, 1_300.0, 7_700.0))
        val (route, evidence) = evaluate(points, overlapped, pressure(points, 0.0))

        assertEquals(emptyList<String>(), route.names)
        assertTrue(evidence.conflicts.single().longestRunM > RoadConflicts.MAX_RUN_M)
    }

    @Test
    fun `速さが戻らないまま止まることを繰り返す渋滞は、信号らしい停止に数えない`() {
        val points = drive((1..7).map { it * 1_000.0 }, speed = 8.0)
        val (route, evidence) = evaluate(points, overlapped, pressure(points, 0.0))

        assertEquals(0, evidence.conflicts.single().signalStops)
        assertEquals(emptyList<String>(), route.names)
    }

    @Test
    fun `衛星をよく受信できていれば、下のトンネルの高速道路は候補にしない`() {
        val ways = listOf(ground(), motorway(level = RoadLevel(-2, tunnel = true)))

        val (route, evidence) = evaluate(drive(emptyList(), gnss = true), ways)
        assertEquals(listOf("国道1号"), route.names)
        assertEquals(emptyList<RoadConflict>(), evidence.conflicts)
        // 衛星の状態が分からなければ、トンネルにいなかったとは言えない
        assertEquals(emptyList<String>(), evaluate(drive(emptyList()), ways).first.names)
    }

    @Test
    fun `交差するだけの高速道路は重なりとみなさない`() {
        val x = 139.0 + 4_000 / perDegree
        val crossing = RouteWay(
            isRail = false, name = "高速1号線", geometry = listOf(lat - 0.02 to x, lat + 0.02 to x), isMotorway = true, level = RoadLevel(3, bridge = true)
        )
        val (route, evidence) = evaluate(drive(emptyList()), listOf(ground(), crossing))

        assertEquals(listOf("国道1号"), route.names)
        assertEquals(emptyList<RoadConflict>(), evidence.conflicts)
    }

    @Test
    fun `一般道と重ならない高速道路は、今までどおり名前を出す`() {
        val (route, evidence) = evaluate(drive(emptyList(), speed = 25.0), listOf(motorway()))

        assertEquals(listOf("高速1号線"), route.names)
        assertEquals(emptyList<RoadConflict>(), evidence.conflicts)
    }

    @Test
    fun `大半を決めきれなかったら、少しだけ通った道を経由した道として出さない`() {
        val short = ground(0.0, 1_400.0, name = "県道1号")
        val ways = listOf(short, ground(1_400.0), motorway(1_400.0))
        val (route, evidence) = evaluate(drive(emptyList()), ways)

        assertTrue(evidence.conflicts.single().lengthM > 5_000)
        assertEquals(emptyList<String>(), route.names)
    }

    @Test
    fun `一時的に離れたところはひと続きの区間とみなし、長く離れたら分ける`() {
        val points = drive(emptyList())
        fun lengths(gapM: Double) = evaluate(points, listOf(ground(), motorway(0.0, 3_000.0), motorway(3_000 + gapM, LENGTH_M))).second.conflicts.size

        assertEquals(1, lengths(400.0))
        assertEquals(2, lengths(1_000.0))
    }

    @Test
    fun `点を間引くほど長い移動でも、長く離れたところで区間を分ける`() {
        val length = 100_000.0
        val points = drive(emptyList(), speed = 25.0, lengthM = length)
        val samples = TripRoutes.samplePoints(points)
        val ways = listOf(ground(0.0, length), motorway(0.0, 50_010.0), motorway(50_990.0, length))

        assertEquals("間引いている", TripRoutes.MAX_SAMPLES, samples.size)
        assertEquals(2, RoadConflicts.label(samples, ways, points, null).conflicts.size)
    }

    @Test
    fun `決めきれなくても、片方の道だけが近くにあるところの名前は残す`() {
        val points = drive(emptyList())
        val samples = TripRoutes.samplePoints(points)
        val ways = listOf(ground(0.0, 3_000.0), ground(3_400.0), motorway())
        val labels = RoadConflicts.label(samples, ways, points, null)

        assertEquals("ひと続きの区間", 1, labels.conflicts.size)
        val alone = samples.indices.filter { labels.names[it] != null }
        assertEquals(setOf<String?>("高速1号線"), alone.map { labels.names[it] }.toSet())
        assertTrue(alone.all { (samples[it].longitude - 139.0) * perDegree in 3_000.0..3_400.0 })
        // 残した長さは、決めきれなかった長さに数えない
        assertEquals(samples.sumOf { it.weightM }, labels.undecidedM + alone.sumOf { samples[it].weightM }, 1.0)
    }

    @Test
    fun `一般道とみなした区間では、つなぎ目で高速道路だけが近くても高速道路の名前を出さない`() {
        val points = drive(listOf(1_500.0, 4_500.0, 7_000.0))
        val ways = listOf(ground(0.0, 2_000.0), ground(2_450.0, 5_000.0), ground(5_450.0), motorway())
        val labels = RoadConflicts.label(TripRoutes.samplePoints(points), ways, points, null)

        assertTrue(labels.conflicts.single().isGround)
        assertEquals(setOf("国道1号"), labels.names.filterNotNull().toSet())
    }

    @Test
    fun `5分を超える停止のあと、速さが戻らないまま止まっても、信号らしい停止に数えない`() {
        // 速く走る → 6分止まる → ゆっくり進んで30秒止まる、を3回繰り返す渋滞
        val jams = listOf(1_000.0, 3_500.0, 6_000.0)
        val points = drive(
            jams.map { it + 600 }, longStopsAtM = jams,
            speedAt = { x -> if (jams.any { x in it..it + 1_000 }) 5.0 else 15.0 }
        )
        assertEquals(0, evaluate(points, overlapped).second.conflicts.single().signalStops)
    }

    @Test
    fun `止まらずに走った距離に、位置の左右の揺れを足さない`() {
        val points = drive(emptyList(), speed = 3.0, swayM = 6.0, swayEvery = 1)
        val conflict = evaluate(points, overlapped).second.conflicts.single()

        assertEquals(conflict.lengthM, conflict.longestRunM, conflict.lengthM * 0.1)
    }

    @Test
    fun `地図の応答から、道路の重なりの順番・高架・トンネルを読む`() {
        fun way(id: Int, tags: String) = """{"type": "way", "id": $id, "tags": {"highway": "motorway", "name": "高速$id"$tags},
            "geometry": [{"lat": 35.0, "lon": 139.0}, {"lat": 35.0, "lon": 139.1}]}"""
        val json = """{"elements": [${way(1, """, "layer": "3", "bridge": "viaduct"""")}, ${way(2, """, "layer": "-2", "tunnel": "yes"""")},
            ${way(3, """, "bridge": "no"""")}]}"""

        assertEquals(
            listOf(RoadLevel(3, bridge = true), RoadLevel(-2, tunnel = true), RoadLevel()),
            TripRoutes.parse(json).ways.map { it.level }
        )
    }

    @Test
    fun `見分けた手がかりを残し、保存した形から読み戻せる`() {
        val evidence = RouteEvidence(
            samples = 80, roadRatio = 1.0,
            conflicts = listOf(RoadConflict(11_438.0, 6, 3_012.0, 0.031, true), RoadConflict(900.0, 0, 900.0, null, false))
        )
        assertEquals(evidence, RouteEvidence.decode(evidence.encode()))
        // 重なりがなければ今までと同じ形
        assertFalse(evidence.copy(conflicts = emptyList()).encode().contains("conflicts"))
    }

    private companion object {
        const val LENGTH_M = 8_500.0
        const val START = 1_700_000_000_000L
    }
}
