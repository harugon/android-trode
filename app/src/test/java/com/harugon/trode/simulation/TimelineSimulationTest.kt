package com.harugon.trode.simulation

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.simulation.GpsSimulator.Env
import com.harugon.trode.simulation.GpsSimulator.LatLon
import com.harugon.trode.simulation.GpsSimulator.Leg
import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.timeline.GapSegment
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.PressureEvidence
import com.harugon.trode.timeline.StepEvidence
import com.harugon.trode.timeline.TimelineEngine
import com.harugon.trode.timeline.TimelineParams
import com.harugon.trode.timeline.TimelineSegment
import com.harugon.trode.timeline.TripInference
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VisitSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/**
 * 実際のGPS誤差を再現したシミュレーションで、1日の判定結果を確かめる
 *
 * 数値の判定は常に実行する（乱数の種を固定しているので結果は毎回同じ）。
 * 環境変数 SIMULATION_RENDER=1 のときは、地図に重ねた画像を app/build/reports/simulation/ に書き出す。
 *
 *   SIMULATION_RENDER=1 ./gradlew :app:testDebugUnitTest --tests '*TimelineSimulationTest*'
 */
class TimelineSimulationTest {

    private val zone = ZoneId.of("Asia/Tokyo")
    private val far = Long.MAX_VALUE / 2
    private val render = System.getenv("SIMULATION_RENDER") == "1"
    private val outputDir = File("build/reports/simulation")
    private val renderer by lazy { SimulationRenderer(File("build/simulation-tiles")) }

    private fun time(hour: Int, minute: Int) =
        ZonedDateTime.of(2026, 10, 19, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    // 架空の街の地点。駅の間の距離や線の曲がり方は東京に似せてあるが、実在の場所と重ならないよう、
    // どの座標も経度を2度ずらして海の上に置いている（地名は区間の役割を表すだけ）
    // 実在の場所と重ならないように経度をずらした、内陸の架空の街（海の上に置くと、歩いても船とみなされる）
    private val home = LatLon(35.7110, 139.0330) // 架空の自宅
    private val mihondai = LatLon(35.7047, 139.0358)
    private val shinjuku = LatLon(35.6900, 139.1003)
    private val office = LatLon(35.6896, 139.0922) // 西新宿
    private val nishiShinjuku = LatLon(35.6943, 139.0929)
    private val tokyo = LatLon(35.6812, 139.1671)
    private val cafe = LatLon(35.6825, 139.1640) // 丸の内

    private val chuoLine = listOf(
        mihondai,
        LatLon(35.7053, 139.0497),
        LatLon(35.7056, 139.0657),
        LatLon(35.7066, 139.0836),
        LatLon(35.7009, 139.0973), // 大久保
        shinjuku
    )
    private val shinjukuToOffice = listOf(
        shinjuku,
        LatLon(35.6905, 139.0975),
        LatLon(35.6898, 139.0950),
        office
    )
    private val marunouchiLine = listOf(
        nishiShinjuku,
        LatLon(35.6909, 139.1003), // 新宿
        LatLon(35.6907, 139.1046), // 新宿三丁目
        LatLon(35.6880, 139.1203), // 四谷三丁目
        LatLon(35.6862, 139.1303), // 四ツ谷
        LatLon(35.6770, 139.1372), // 赤坂見附
        LatLon(35.6740, 139.1451), // 国会議事堂前
        LatLon(35.6731, 139.1505), // 霞ケ関
        LatLon(35.6716, 139.1650), // 銀座
        tokyo
    )

    private fun build(
        result: GpsSimulator.Result,
        params: TimelineParams = TimelineParams(),
        steps: StepEvidence? = null,
        pressure: PressureEvidence? = null
    ): List<TimelineSegment> =
        TimelineEngine.build(
            result.locations,
            result.activities,
            result.truth.first().first,
            result.truth.last().first + 1,
            far,
            params,
            coarseLocations = result.locations.filter { !it.isAdopted && it.rejectReason == "POOR_ACCURACY" },
            steps = steps,
            pressure = pressure
        )

    // ============================================================
    // 1. 自宅の夜（屋内のぶれ）
    // ============================================================

    @Test
    fun `自宅で9時間過ごしても、ぶれは移動にならず1つの滞在になる`() {
        val result = GpsSimulator(seed = 7).run(time(0, 0) - 2 * 3_600_000L, listOf(Leg.Stay("自宅", home, 9 * 60)))
        val segments = build(result)
        val adopted = result.locations.filter { it.isAdopted }
        val errors = errorsFromTruth(result, adopted)

        assertEquals(1, segments.size)
        val visit = segments.single() as VisitSegment
        assertTrue("滞在の中心が実際の位置から離れすぎ", GeoMath.distance(visit.latitude, visit.longitude, home.lat, home.lon) < 30)

        if (render) renderer.render(
            File(outputDir, "1_home_night.svg"),
            "自宅の夜（屋内のぶれ）",
            listOf("自宅で9時間じっとしていた夜。", "屋内のWi-Fi測位は数十m揺れ、ときどき200m前後跳ぶ。"),
            result, segments,
            SimulationRenderer.boundsOf(listOf(home.lat to home.lon), paddingM = 280.0),
            listOf(
                "実際の位置からのずれ 平均${m(errors.average())} / 最大${m(errors.max())}",
                "100m以上の跳び ${errors.count { it > 100 }}回",
                "生の点をつないだ距離 ${km(pathLength(adopted))}（実際は0m）",
                "アプリの判定: 滞在1件・移動0件",
                "滞在の中心と実際の位置の差 ${m(GeoMath.distance(visit.latitude, visit.longitude, home.lat, home.lon))}"
            )
        )
    }

    // ============================================================
    // 2・3. 通勤（徒歩 → JR → 徒歩、ビル街のマルチパス）
    // ============================================================

    private fun commute() = GpsSimulator(seed = 3).run(
        time(8, 0),
        listOf(
            Leg.Stay("自宅", home, 30),
            Leg.Move("WALK", listOf(home, LatLon(35.7085, 139.0340), mihondai), 1.3, Env.URBAN),
            Leg.Stay("ホームで待つ", mihondai, 3, Env.URBAN),
            Leg.Move("TRAIN", chuoLine, 15.0, Env.TRAIN, dwellSec = 30),
            Leg.Move("WALK", shinjukuToOffice, 1.3, Env.URBAN, multipathAtEdge = 1),
            Leg.Stay("職場", office, 60)
        )
    )

    @Test
    fun `通勤は自宅・徒歩・電車・徒歩・職場に分かれる`() {
        val result = commute()
        val segments = build(result)
        val visits = segments.filterIsInstance<VisitSegment>()
        val trips = segments.filterIsInstance<TripSegment>()

        assertEquals(2, visits.size)
        assertTrue(GeoMath.distance(visits.first().latitude, visits.first().longitude, home.lat, home.lon) < 50)
        assertTrue(GeoMath.distance(visits.last().latitude, visits.last().longitude, office.lat, office.lon) < 50)
        assertTrue("電車の区間がない: ${trips.map { it.mode }}", trips.any { it.mode == MovementMode.VEHICLE })
        assertTrue("徒歩の区間がない: ${trips.map { it.mode }}", trips.any { it.mode == MovementMode.WALKING })
        val tripDistance = trips.sumOf { it.distanceMeters }
        val truthMoving = movingDistance(result)
        assertTrue("移動距離の誤差が大きい: $tripDistance vs $truthMoving", tripDistance in truthMoving * 0.85..truthMoving * 1.15)

        if (!render) return
        val adopted = result.locations.filter { it.isAdopted }
        renderer.render(
            File(outputDir, "2_commute.svg"),
            "朝の通勤（見本台 → 西新宿）",
            listOf("徒歩で駅へ → 中央線で新宿 → 徒歩で職場。", "出発直後は5秒間隔で記録（取りこぼし対策）。"),
            result, segments,
            SimulationRenderer.boundsOf(result.truth.map { it.second.lat to it.second.lon }, paddingM = 300.0),
            listOf(
                "実際の移動距離 ${km(truthMoving)}",
                "アプリの移動距離 ${km(tripDistance)}（誤差 ${pct(tripDistance, truthMoving)}）",
                "生の点をつないだ距離 ${km(pathLength(adopted))}"
            )
        )
    }

    @Test
    fun `ビル街の跳びは移動経路から除かれ、徒歩の距離はほぼ正しい`() {
        val result = commute()
        val walkLeg = result.legs.filter { (leg, _) -> leg is Leg.Move && leg.mode == "WALK" }.last()
        val range = walkLeg.second
        val segments = build(result)
        val walk = segments.filterIsInstance<TripSegment>()
            .filter { it.mode == MovementMode.WALKING }
            .maxBy { overlap(it, range) }
        val truthWalk = pathLength(shinjukuToOffice)
        val rawWalk = pathLength(result.locations.filter { it.isAdopted && it.fixTime in range })
        val rawSmoothOff = build(result, TimelineParams(smoothing = false)).filterIsInstance<TripSegment>()
            .filter { it.mode == MovementMode.WALKING }
            .maxBy { overlap(it, range) }

        val walkTimes = walk.points.map { it.fixTime }.toSet()
        val excluded = result.locations.count { it.isAdopted && it.fixTime in walk.startTime..walk.endTime && it.fixTime !in walkTimes }

        // マルチパスで250m跳んだ点は経路に残らない
        val maxOffset = walk.points.maxOf { p -> distanceToPath(p, shinjukuToOffice) }
        assertTrue("跳びが経路に残っている: ${maxOffset}m", maxOffset < 60)
        assertTrue("徒歩距離の誤差が大きい: ${walk.distanceMeters} vs $truthWalk", walk.distanceMeters in truthWalk * 0.8..truthWalk * 1.2)

        if (!render) return
        renderer.render(
            File(outputDir, "3_walk_multipath.svg"),
            "ビル街の跳びと経路の平滑化",
            listOf("新宿駅から西新宿の職場まで徒歩。", "途中でビル反射により3点連続で250m跳ぶ", "（精度12mと「良い」と報告される厄介な誤差）。"),
            result, segments.filter { overlap(it, range) > 0 || it.endTime in range.first - 600_000..range.last },
            SimulationRenderer.boundsOf(shinjukuToOffice.map { it.lat to it.lon } + listOf(35.6925 to 139.0975), paddingM = 150.0),
            listOf(
                "実際の徒歩距離 ${m(truthWalk)}",
                "跳んだ3点のうち、アプリが除外した点 ${excluded}点",
                "生の点をつないだ距離 ${m(rawWalk)}（${pct(rawWalk, truthWalk)}）",
                "跳び除去のみ ${m(rawSmoothOff.distanceMeters)}（${pct(rawSmoothOff.distanceMeters, truthWalk)}）",
                "跳び除去＋平滑化 ${m(walk.distanceMeters)}（${pct(walk.distanceMeters, truthWalk)}）",
                "経路と実際の道の最大のずれ ${m(maxOffset)}"
            )
        )
    }

    // ============================================================
    // 4. 地下鉄（GPSが届かない区間）
    // ============================================================

    @Test
    fun `地下鉄の区間は粗い測位から電車（推定）として表示される`() {
        val result = GpsSimulator(seed = 11).run(
            time(18, 0),
            listOf(
                Leg.Stay("職場", office, 20),
                Leg.Move("WALK", listOf(office, LatLon(35.6920, 139.0925), nishiShinjuku), 1.3, Env.URBAN),
                Leg.Subway(marunouchiLine, 11.0, dwellSec = 30),
                Leg.Move("WALK", listOf(tokyo, cafe), 1.2, Env.URBAN),
                Leg.Stay("カフェ", cafe, 40)
            )
        )
        val segments = build(result)
        val underground = segments.filterIsInstance<TripSegment>().filter { it.inference == TripInference.UNDERGROUND }

        assertEquals("推定区間: $segments", 1, underground.size)
        assertTrue(segments.none { it is GapSegment })

        if (!render) return
        val subwayRange = result.legs.first { it.first is Leg.Subway }.second
        val truthSubway = pathLength(marunouchiLine)
        renderer.render(
            File(outputDir, "4_subway.svg"),
            "地下鉄（GPSが届かない区間）",
            listOf("西新宿から丸ノ内線で東京駅へ。", "地下ではGPSが使えず、精度1〜2kmの", "基地局測位（オレンジの円）だけが届く。"),
            result, segments,
            SimulationRenderer.boundsOf(result.truth.map { it.second.lat to it.second.lon }, paddingM = 600.0),
            listOf(
                "地下の区間 ${(subwayRange.last - subwayRange.first) / 60_000}分・実際の距離 ${km(truthSubway)}",
                "アプリの推定 ${underground.single().displayLabel}・直線距離 ${km(underground.single().distanceMeters)}",
                "旧実装では「記録なし」になっていた区間"
            )
        )
    }

    // ============================================================
    // 5. 山間部の長いトンネル（車）
    // ============================================================

    // 関越トンネル付近（座標は概略）
    private val minakami = LatLon(36.7000, 138.3750)
    private val tunnelSouth = LatLon(36.8150, 138.3500)
    private val tunnelNorth = LatLon(36.9050, 138.2620)
    private val yuzawa = LatLon(36.9370, 138.2100)

    private fun tunnelDrive(coarseFixes: Boolean) = GpsSimulator(seed = 5).run(
        time(10, 0),
        listOf(
            Leg.Stay("水上", minakami, 20),
            Leg.Move("TRAIN", listOf(minakami, LatLon(36.7600, 138.3650), tunnelSouth), 22.0, Env.URBAN),
            Leg.Subway(listOf(tunnelSouth, tunnelNorth), 22.0, dwellSec = 0, coarseFixes = coarseFixes),
            Leg.Move("TRAIN", listOf(tunnelNorth, LatLon(36.9250, 138.2350), yuzawa), 22.0, Env.URBAN),
            Leg.Stay("湯沢", yuzawa, 20)
        )
    )

    @Test
    fun `圏外のトンネルを車で抜けても1つの移動のまま、トンネル内は推定の区間として分かる`() {
        val result = tunnelDrive(coarseFixes = false)
        val segments = build(result)
        renderTunnel(result, segments, "5_tunnel_no_signal.svg", "長いトンネル（圏外）", "トンネル内では基地局の測位も届かない。")

        val trips = segments.filterIsInstance<TripSegment>()
        assertEquals(segments.toString(), 1, trips.size)
        val trip = trips.single()
        assertEquals(MovementMode.VEHICLE, trip.mode)
        assertTrue(segments.none { it is GapSegment })
        // トンネルの約10分は、実際に測った経路ではなく推定の区間として扱う
        val tunnelRange = result.legs.first { it.first is Leg.Subway }.second
        val inferredMs = trip.inferredSpans.sumOf { (a, b) -> b.fixTime - a.fixTime }
        assertTrue("推定の区間 ${inferredMs / 1000}秒", inferredMs >= (tunnelRange.last - tunnelRange.first) * 0.9)
    }

    @Test
    fun `基地局の測位が届くトンネルでも、車の移動は細切れにならない`() {
        val result = tunnelDrive(coarseFixes = true)
        val segments = build(result)
        renderTunnel(result, segments, "6_tunnel_coarse.svg", "長いトンネル（基地局の測位あり）", "トンネル内では精度1〜2kmの基地局測位だけが届く。")

        val trips = segments.filterIsInstance<TripSegment>()
        assertEquals(segments.toString(), 1, trips.size)
        // 大半はGPSで測れているので、全体を「推定の移動」とはしない（トンネルの区間だけ推定）
        assertEquals(null, trips.single().inference)
        assertTrue(trips.single().inferredSpans.isNotEmpty())
    }

    private fun renderTunnel(result: GpsSimulator.Result, segments: List<TimelineSegment>, file: String, title: String, note: String) {
        if (!render) return
        val tunnelRange = result.legs.first { it.first is Leg.Subway }.second
        val trips = segments.filterIsInstance<TripSegment>()
        renderer.render(
            File(outputDir, file),
            title,
            listOf("水上から関越道で湯沢へ（座標は概略）。", "約12kmのトンネルでGPSが届かない。", note),
            result, segments,
            SimulationRenderer.boundsOf(result.truth.map { it.second.lat to it.second.lon }, paddingM = 1500.0),
            listOf(
                "トンネル内 ${(tunnelRange.last - tunnelRange.first) / 60_000}分・実際の距離 ${km(pathLength(listOf(tunnelSouth, tunnelNorth)))}",
                "移動の区間 ${trips.size}件: ${trips.joinToString(" / ") { it.displayLabel }}",
                "推定の区間 ${trips.sumOf { t -> t.inferredSpans.sumOf { (a, b) -> b.fixTime - a.fixTime } } / 60_000}分"
            )
        )
    }

    // ============================================================
    // 6. 地下鉄で駅のWi-Fiがときどき届く
    // ============================================================

    @Test
    fun `駅のWi-Fiで測位がときどき取れても、地下鉄は1つの移動にまとまり経路は駅を通る`() {
        val result = GpsSimulator(seed = 21).run(
            time(18, 0),
            listOf(
                Leg.Stay("職場", office, 20),
                Leg.Move("WALK", listOf(office, LatLon(35.6920, 139.0925), nishiShinjuku), 1.3, Env.URBAN),
                Leg.Subway(marunouchiLine, 11.0, dwellSec = 30, stationFixProbability = 0.5),
                Leg.Move("WALK", listOf(tokyo, cafe), 1.2, Env.URBAN),
                Leg.Stay("カフェ", cafe, 40)
            )
        )
        val segments = build(result)
        val subwayRange = result.legs.first { it.first is Leg.Subway }.second
        val stationFixes = result.locations.filter { it.isAdopted && it.fixTime in subwayRange && (it.accuracy ?: 0f) >= 30f }
        val inSubway = segments.filterIsInstance<TripSegment>().filter { overlap(it, subwayRange) > it.durationMs / 2 }

        if (render) renderer.render(
            File(outputDir, "7_subway_station_wifi.svg"),
            "地下鉄（駅のWi-Fiがときどき届く）",
            listOf("西新宿から丸ノ内線で東京駅へ。", "停車中の駅の半分ほどで、駅のWi-Fiにより", "精度30〜60mの測位が取れる。"),
            result, segments,
            SimulationRenderer.boundsOf(result.truth.map { it.second.lat to it.second.lon }, paddingM = 600.0),
            listOf(
                "駅で取れた測位 ${stationFixes.size}点",
                "地下鉄の区間の判定 ${inSubway.size}件: ${inSubway.joinToString(" / ") { it.displayLabel }}"
            )
        )

        assertTrue("駅の測位が取れていない（シナリオの前提）", stationFixes.size >= 3)
        assertEquals(segments.toString(), 1, inSubway.size)
        // 気圧があっても同じ（駅の測位で空白は短く、気圧で地下と推定する区間はできない）
        val withPressure = build(result, pressure = PressureEvidence.of(SensorSimulator(seed = 5).pressure(result)))
        assertEquals(describe(segments), describe(withPressure))
        val trip = inSubway.single()
        assertEquals(MovementMode.VEHICLE, trip.mode)
        assertTrue(segments.none { it is GapSegment })
        // 経路は駅で取れた点を通る（始点と終点だけの直線にしない）
        val pathTimes = trip.points.map { it.fixTime }.toSet()
        assertTrue("経路が駅の点を通らない", stationFixes.count { it.fixTime in pathTimes } >= stationFixes.size / 2)
    }

    // ============================================================
    // 7. 基地局の測位も届かない地下鉄（気圧で地下と分かる）
    // ============================================================

    @Test
    fun `基地局の測位も届かない地下鉄は、気圧が上がっていれば電車（推定）になる`() {
        val result = GpsSimulator(seed = 11).run(
            time(18, 0),
            listOf(
                Leg.Stay("職場", office, 20),
                Leg.Move("WALK", listOf(office, LatLon(35.6920, 139.0925), nishiShinjuku), 1.3, Env.URBAN),
                Leg.Subway(marunouchiLine, 11.0, dwellSec = 30, coarseFixes = false),
                Leg.Move("WALK", listOf(tokyo, cafe), 1.2, Env.URBAN),
                Leg.Stay("カフェ", cafe, 40)
            )
        )
        val samples = SensorSimulator(seed = 2).pressure(result, undergroundDepthM = 20.0)
        val pressure = PressureEvidence.of(samples)
        val without = build(result)
        val segments = build(result, pressure = pressure)
        val underground = segments.filterIsInstance<TripSegment>().filter { it.inference == TripInference.UNDERGROUND }
        val subwayRange = result.legs.first { it.first is Leg.Subway }.second

        // 気圧がなければ、証拠のない空白は推定しない（今までどおり）
        assertTrue(describe(without), without.none { it is TripSegment && it.inference == TripInference.UNDERGROUND })
        // それでも手段は、空白の間の行動認識（乗り物）で乗り物になる（速度だけなら自転車になる）
        val withoutSubway = without.filterIsInstance<TripSegment>().maxBy { overlap(it, subwayRange) }
        assertEquals(describe(without), MovementMode.VEHICLE, withoutSubway.mode)
        assertEquals(describe(segments), 1, underground.size)
        assertTrue(segments.none { it is GapSegment })
        val rise = pressure!!.riseDuring(underground.single().startTime, underground.single().endTime)!!

        // 気圧の記録が途中で途切れた（端末が眠った）・空白の前の地上の気圧がない、なら推定しない（気圧なしと同じ）
        val middle = subwayRange.first + (subwayRange.last - subwayRange.first) / 4 until subwayRange.last - (subwayRange.last - subwayRange.first) / 4
        val dropout = build(result, pressure = PressureEvidence.of(samples.filter { it.time !in middle }))
        assertEquals(describe(without), describe(dropout))
        val gapStart = underground.single().startTime
        val noBaseline = build(result, pressure = PressureEvidence.of(samples.filter { it.time !in gapStart - 10 * 60_000L..gapStart }))
        assertEquals(describe(without), describe(noBaseline))

        if (!render) return
        renderer.render(
            File(outputDir, "8_subway_pressure.svg"),
            "地下鉄（基地局の測位も届かない）",
            listOf("西新宿から丸ノ内線で東京駅へ。", "地下では基地局の測位も届かず、位置は何も残らない。", "端末の気圧センサー（深さ約20m）だけが手がかり。"),
            result, segments,
            SimulationRenderer.boundsOf(result.truth.map { it.second.lat to it.second.lon }, paddingM = 600.0),
            listOf(
                "地下の区間 ${(subwayRange.last - subwayRange.first) / 60_000}分・実際の距離 ${km(pathLength(marunouchiLine))}",
                "気圧なし: ${without.filter { overlap(it, subwayRange) > 0 }.joinToString(" / ") { label(it) }}",
                "気圧あり: ${underground.single().displayLabel}・直線距離 ${km(underground.single().distanceMeters)}",
                String.format(Locale.US, "前後の地上からの気圧の上がり方 %.2fhPa（約%.0fm）", rise, rise * 8.3),
                "気圧の値 ${samples.size}点（変わったとき・5分ごとに保存）"
            ),
            SimulationRenderer.Chart(
                "気圧（hPa）",
                "hPa",
                samples.map { it.time to it.pressure.toDouble() },
                highlight = listOf(subwayRange),
                highlightLabel = "地下にいた時間（実際）"
            )
        )
    }

    // ============================================================
    // 8. 乗り換えの短い徒歩（歩数で徒歩と分かる）
    // ============================================================

    // 新宿駅の構内（約230m）
    private val shinjukuTransfer = listOf(shinjuku, LatLon(35.6896, 139.1012), LatLon(35.6890, 139.1010), LatLon(35.6886, 139.1004))
    private val yamanoteLine = listOf(
        LatLon(35.6886, 139.1004),
        LatLon(35.6830, 139.1020), // 代々木
        LatLon(35.6702, 139.1027), // 原宿
        LatLon(35.6580, 139.1016)  // 渋谷
    )
    private val shibuyaCafe = LatLon(35.6597, 139.0993)

    @Test
    fun `電車の乗り換えで歩いた短い時間は、歩数があれば徒歩として残る`() {
        val result = GpsSimulator(seed = 4).run(
            time(9, 0),
            listOf(
                Leg.Stay("ホームで待つ", mihondai, 5, Env.URBAN),
                Leg.Move("TRAIN", chuoLine, 15.0, Env.TRAIN, dwellSec = 30),
                Leg.Move("WALK", shinjukuTransfer, 1.3, Env.URBAN),
                Leg.Move("TRAIN", yamanoteLine, 12.0, Env.TRAIN, dwellSec = 30),
                Leg.Move("WALK", listOf(yamanoteLine.last(), shibuyaCafe), 1.2, Env.URBAN),
                Leg.Stay("カフェ", shibuyaCafe, 30)
            )
        )
        val samples = SensorSimulator(seed = 3).steps(result)
        val steps = StepEvidence.of(samples, recordedBefore = true)
        val transferRange = result.legs.filter { (leg, _) -> leg is Leg.Move && leg.mode == "WALK" }.first().second
        val without = build(result)
        val segments = build(result, steps = steps)

        fun around(list: List<TimelineSegment>) = list.filterIsInstance<TripSegment>()
            .filter { overlap(it, transferRange.first - 300_000 until transferRange.last + 300_000) > 0 }
        // 歩数がなければ、2分未満の徒歩は前後の電車に吸収される
        assertEquals(describe(around(without)), listOf(MovementMode.VEHICLE), around(without).map { it.mode })
        assertEquals(
            describe(around(segments)),
            listOf(MovementMode.VEHICLE, MovementMode.WALKING, MovementMode.VEHICLE),
            around(segments).map { it.mode }
        )

        if (!render) return
        // 値と値の間の歩数を、その間ずっと同じ速さで歩いたとして階段状に描く
        val cadence = samples.zipWithNext().flatMap { (a, b) ->
            val perMinute = (b.steps - a.steps) * 60_000.0 / (b.time - a.time)
            listOf(a.time to perMinute, b.time to perMinute)
        }
        val walk = around(segments)[1]
        renderer.render(
            File(outputDir, "9_transfer_walk.svg"),
            "乗り換えの短い徒歩（歩数）",
            listOf("中央線で新宿へ → 構内を歩いて乗り換え → 山手線で渋谷へ。", "乗り換えの徒歩は約${(transferRange.last - transferRange.first) / 1000}秒。速度の判定では", "前後の電車に混ざり、2分未満の区間になる。"),
            result, segments,
            SimulationRenderer.boundsOf(shinjukuTransfer.map { it.lat to it.lon }, paddingM = 180.0),
            listOf(
                "歩数なし: ${around(without).joinToString(" → ") { label(it) }}",
                "歩数あり: ${around(segments).joinToString(" → ") { label(it) }}",
                "判定した徒歩 ${walk.durationMs / 1000}秒（実際 ${(transferRange.last - transferRange.first) / 1000}秒）"
            ),
            SimulationRenderer.Chart(
                "1分あたりの歩数",
                "歩/分",
                cadence,
                highlight = listOf(transferRange),
                highlightLabel = "乗り換えで歩いた時間（実際）"
            )
        )
    }

    // ============================================================
    // 10. 山あいの道で位置が途切れる（谷へ下りて上る）
    // ============================================================

    // 青梅から奥多摩へ、多摩川沿いの国道411号（座標・高さは概略）
    private val ome = LatLon(35.7880, 138.6580)
    private val sawai = LatLon(35.8060, 138.5950)
    private val kawai = LatLon(35.8120, 138.5720)
    private val kori = LatLon(35.8165, 138.5539)
    private val hatonosu = LatLon(35.8131, 138.5283)
    private val okutama = LatLon(35.8094, 138.4966)

    @Test
    fun `山あいの道で位置が途切れ、その間に谷へ下りて上っても、地下の移動とはみなさない`() {
        val valleyDepthM = 50.0
        val result = GpsSimulator(seed = 31).run(
            time(10, 0),
            listOf(
                Leg.Stay("駐車場", ome, 10, Env.URBAN),
                Leg.Move("CAR", listOf(ome, sawai), 12.0, Env.URBAN),
                // 深い谷の底の道でGPSが届かない。その間に約50m下りて上る（山の形）
                Leg.Move(
                    "CAR", listOf(sawai, kawai, kori, hatonosu), 8.0, Env.URBAN, fixes = false,
                    elevationM = { f -> -valleyDepthM * (1 - kotlin.math.abs(2 * f - 1)) }
                ),
                Leg.Move("CAR", listOf(hatonosu, okutama), 10.0, Env.URBAN),
                Leg.Stay("奥多摩", okutama, 20, Env.URBAN)
            )
        )
        val samples = SensorSimulator(seed = 7).pressure(result)
        val pressure = PressureEvidence.of(samples)!!
        val noFixRange = result.legs.first { (leg, _) -> leg is Leg.Move && !leg.fixes }.second
        val without = build(result)
        val segments = build(result, pressure = pressure)

        // 位置の空白（前後の測位の間）
        val adopted = result.locations.filter { it.isAdopted }
        val gapStart = adopted.last { it.fixTime < noFixRange.first }.fixTime
        val gapEnd = adopted.first { it.fixTime > noFixRange.last }.fixTime
        val rise = pressure.riseDuring(gapStart, gapEnd)!!
        // 上がり方の中央値は地下の目安を超える（上がり方だけを見ると地下と誤る）
        assertTrue("上がり方 $rise", rise >= PressureEvidence.UNDERGROUND_MIN_RISE_HPA)
        assertTrue(describe(segments), segments.none { it is TripSegment && it.inference == TripInference.UNDERGROUND })
        assertTrue(!pressure.suggestsUnderground(gapStart, gapEnd))
        // 気圧がないときと同じ
        assertEquals(describe(without), describe(segments))

        if (!render) return
        renderer.render(
            File(outputDir, "10_valley_no_fix.svg"),
            "山あいの道（谷へ下りて上る）",
            listOf("青梅から奥多摩へ車で（座標・高さは概略）。", "深い谷の底の道でGPSが約${(noFixRange.last - noFixRange.first) / 60_000}分届かず、", "その間に約${valleyDepthM.toInt()}m下りて上る。"),
            result, segments,
            SimulationRenderer.boundsOf(result.truth.map { it.second.lat to it.second.lon }, paddingM = 800.0),
            listOf(
                String.format(Locale.US, "空白の間の気圧の上がり方（中央値） %.2fhPa（約%.0fm）", rise, rise * 8.3),
                "上がり方だけなら地下と誤るが、ゆっくり上がって",
                "下がる（山の形）ので地下とみなさない",
                "判定: ${segments.filter { overlap(it, noFixRange) > 0 }.joinToString(" / ") { label(it) }}（気圧なしと同じ）"
            ),
            SimulationRenderer.Chart(
                "気圧（hPa）",
                "hPa",
                samples.map { it.time to it.pressure.toDouble() },
                highlight = listOf(noFixRange),
                highlightLabel = "位置が取れなかった時間（実際）"
            )
        )
    }

    // ============================================================
    // 11. 地下駐車場に車を停める
    // ============================================================

    private val parking = LatLon(35.7046, 139.0200) // 架空の商業施設

    @Test
    fun `地下駐車場に停めている間は気圧が上がっても、同じ場所に戻ったので地下の移動にはならない`() {
        val toParking = listOf(home, LatLon(35.7080, 139.0300), LatLon(35.7050, 139.0250), parking)
        val result = GpsSimulator(seed = 32).run(
            time(13, 0),
            listOf(
                Leg.Stay("自宅", home, 20),
                Leg.Move("CAR", toParking, 8.0, Env.URBAN),
                // 深さ約10mの地下駐車場と地下の売り場に45分。GPSは届かない
                Leg.Stay("地下駐車場", parking, 45, depthM = 10.0),
                Leg.Move("CAR", toParking.reversed(), 8.0, Env.URBAN),
                Leg.Stay("自宅", home, 30)
            )
        )
        val samples = SensorSimulator(seed = 8).pressure(result)
        val pressure = PressureEvidence.of(samples)!!
        val parkingRange = result.legs.first { (leg, _) -> leg is Leg.Stay && leg.depthM > 0 }.second
        val without = build(result)
        val segments = build(result, pressure = pressure)

        val adopted = result.locations.filter { it.isAdopted }
        val gapStart = adopted.last { it.fixTime < parkingRange.first }.fixTime
        val gapEnd = adopted.first { it.fixTime > parkingRange.last }.fixTime
        // 気圧では地下にいたと分かる
        assertTrue(pressure.suggestsUnderground(gapStart, gapEnd))
        // それでも、入った場所と出た場所が同じなので移動にはしない（気圧がないときと同じ）
        assertTrue(describe(segments), segments.none { it is TripSegment && it.inference == TripInference.UNDERGROUND })
        assertEquals(describe(without), describe(segments))

        if (!render) return
        renderer.render(
            File(outputDir, "11_underground_parking.svg"),
            "地下駐車場",
            listOf("自宅から車で商業施設へ（座標は概略）。", "深さ約10mの地下駐車場・地下の売り場に${(parkingRange.last - parkingRange.first + 1) / 60_000}分。", "地下ではGPSが届かない。"),
            result, segments,
            SimulationRenderer.boundsOf(result.truth.map { it.second.lat to it.second.lon }, paddingM = 400.0),
            listOf(
                String.format(Locale.US, "空白の間の気圧の上がり方 %.2fhPa（約%.0fm）", pressure.riseDuring(gapStart, gapEnd), pressure.riseDuring(gapStart, gapEnd)!! * 8.3),
                "気圧では地下にいたと分かるが、入った場所と出た場所が",
                "同じ（1km未満）なので、地下の移動にはしない（気圧なしと同じ）"
            ),
            SimulationRenderer.Chart(
                "気圧（hPa）",
                "hPa",
                samples.map { it.time to it.pressure.toDouble() },
                highlight = listOf(parkingRange),
                highlightLabel = "地下にいた時間（実際）"
            )
        )
    }

    // ============================================================
    // 12. 自転車のペダルの動きを歩数に数える端末
    // ============================================================

    // 見本台から街道を新宿方面へ（信号で止まる）
    private val oumeKaido = listOf(
        home,
        LatLon(35.7055, 139.0420),
        LatLon(35.6990, 139.0560),
        LatLon(35.6975, 139.0650),
        LatLon(35.6960, 139.0750),
        LatLon(35.6950, 139.0840),
        office
    )

    @Test
    fun `ペダルの動きが歩数に数えられても、自転車の移動は徒歩に分かれない`() {
        val result = GpsSimulator(seed = 33).run(
            time(8, 30),
            listOf(
                Leg.Stay("自宅", home, 15),
                Leg.Move("BIKE", oumeKaido.subList(0, 5), 4.5, Env.URBAN, dwellSec = 45),
                // 終わりの上り坂はゆっくり（徒歩の目安 2.2m/s に近い）
                Leg.Move("BIKE", oumeKaido.subList(4, 6), 2.4, Env.URBAN),
                Leg.Move("BIKE", oumeKaido.subList(5, 7), 4.5, Env.URBAN),
                Leg.Stay("職場", office, 30)
            )
        )
        val bikeLegs = result.legs.filter { (leg, _) -> leg is Leg.Move }.map { it.second }
        val bikeRange = bikeLegs.first().first..bikeLegs.last().last
        val pedaling = SensorSimulator(seed = 9).steps(result, pedalingCadence = 75.0)
        val notCounted = SensorSimulator(seed = 9).steps(result)
        val withPedaling = build(result, steps = StepEvidence.of(pedaling, recordedBefore = true))
        val withoutSteps = build(result)
        val stepsZero = build(result, steps = StepEvidence.of(notCounted, recordedBefore = true))

        fun trips(list: List<TimelineSegment>) = list.filterIsInstance<TripSegment>().filter { overlap(it, bikeRange) > 0 }
        // 自転車の区間が大半を占める
        val bikeMs = trips(withoutSteps).filter { it.mode == MovementMode.BICYCLE }.sumOf { overlap(it, bikeRange) }
        assertTrue(describe(withoutSteps), bikeMs >= (bikeRange.last - bikeRange.first) * 0.8)
        // ペダルの歩数があってもなくても、手段の分かれ方は変わらない（歩数で自転車と徒歩は見分けない）
        assertEquals(describe(withoutSteps), describe(withPedaling))
        assertEquals(describe(withoutSteps), describe(stepsZero))

        if (!render) return
        val cadence = pedaling.zipWithNext().filter { (a, b) -> b.time - a.time >= 5_000L }.flatMap { (a, b) ->
            val perMinute = (b.steps - a.steps) * 60_000.0 / (b.time - a.time)
            listOf(a.time to perMinute, b.time to perMinute)
        }
        renderer.render(
            File(outputDir, "12_bike_pedaling.svg"),
            "自転車（ペダルの動きを歩数に数える端末）",
            listOf("見本台から街道を西新宿へ自転車で。信号で止まる。", "端末はペダルの動きを1分あたり75歩として数える", "（徒歩の目安60歩/分を超える。止まっている間も数える）。"),
            result, withPedaling,
            SimulationRenderer.boundsOf(result.truth.map { it.second.lat to it.second.lon }, paddingM = 400.0),
            listOf(
                "歩数なし: ${trips(withoutSteps).joinToString(" → ") { label(it) }}",
                "ペダルの歩数あり: ${trips(withPedaling).joinToString(" → ") { label(it) }}"
            ),
            SimulationRenderer.Chart(
                "1分あたりの歩数",
                "歩/分",
                cadence,
                highlight = listOf(bikeRange),
                highlightLabel = "自転車に乗っていた時間（実際）"
            )
        )
    }

    private fun describe(segments: List<TimelineSegment>) = segments.joinToString(" → ") { label(it) }

    private fun label(segment: TimelineSegment): String = when (segment) {
        is TripSegment -> "${segment.displayLabel}(${segment.durationMs / 60_000}分)"
        is VisitSegment -> "滞在(${segment.durationMs / 60_000}分)"
        is GapSegment -> "記録なし(${segment.durationMs / 60_000}分)"
    }

    // ============================================================
    // 計測の補助
    // ============================================================

    private fun errorsFromTruth(result: GpsSimulator.Result, points: List<LocationEntity>): List<Double> {
        val truth = result.truth.toMap()
        return points.mapNotNull { p -> truth[p.fixTime]?.let { GeoMath.distance(p.latitude, p.longitude, it.lat, it.lon) } }
    }

    private fun movingDistance(result: GpsSimulator.Result): Double =
        result.legs.mapNotNull { (leg, _) ->
            when (leg) {
                is Leg.Move -> pathLength(leg.path)
                is Leg.Subway -> pathLength(leg.path)
                is Leg.Stay -> null
            }
        }.sum()

    private fun overlap(segment: TimelineSegment, range: LongRange): Long =
        (minOf(segment.endTime, range.last) - maxOf(segment.startTime, range.first)).coerceAtLeast(0)

    private fun distanceToPath(p: LocationEntity, path: List<LatLon>): Double {
        // 経路の各辺を細かく区切った点までの最短距離（数m単位で十分）
        return path.zipWithNext().minOf { (a, b) ->
            (0..100).minOf { i ->
                val f = i / 100.0
                GeoMath.distance(p.latitude, p.longitude, a.lat + (b.lat - a.lat) * f, a.lon + (b.lon - a.lon) * f)
            }
        }
    }

    @JvmName("pathLengthOfLatLon")
    private fun pathLength(path: List<LatLon>) =
        path.zipWithNext().sumOf { (a, b) -> GeoMath.distance(a.lat, a.lon, b.lat, b.lon) }

    private fun pathLength(points: List<LocationEntity>) =
        points.zipWithNext().sumOf { (a, b) -> GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude) }

    private fun m(meters: Double) = "${meters.toInt()}m"
    private fun km(meters: Double) = if (meters < 1000) m(meters) else String.format(Locale.US, "%.2fkm", meters / 1000)
    private fun pct(value: Double, truth: Double) = String.format(Locale.US, "%+.1f%%", (value / truth - 1) * 100)
}
