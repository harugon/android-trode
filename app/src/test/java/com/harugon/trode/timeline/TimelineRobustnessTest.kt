package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.service.filter.RejectReason
import com.harugon.trode.service.filter.StorageFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos

/**
 * 他のOSS実装との比較で見つかった弱点の回帰テスト
 *
 * - 時刻の逆転・未来の時刻
 * - 2〜3点続く跳び（scikit-mobility のループ除去 / Transistorsoft のバースト除去と同等）
 * - 極小の移動と、滞在の中心が動ける範囲の上限
 * - 地下鉄の推定
 */
class TimelineRobustnessTest {

    private val minute = 60_000L
    private val far = Long.MAX_VALUE / 2
    private val lat0 = 35.681236
    private val lon0 = 139.767125
    private val metersPerDegLon = 111_320.0 * cos(Math.toRadians(lat0))

    private fun point(
        t: Long,
        northM: Double,
        eastM: Double,
        accuracy: Float = 10f,
        speed: Float? = null,
        isAdopted: Boolean = true
    ) = LocationEntity(
        fixTime = t, receivedAt = t, savedAt = t,
        latitude = lat0 + northM / 111_320.0,
        longitude = lon0 + eastM / metersPerDegLon,
        accuracy = accuracy, speed = speed,
        provider = LocationEntity.PROVIDER_FUSED,
        isAdopted = isAdopted,
        rejectReason = if (isAdopted) null else RejectReason.POOR_ACCURACY.name
    )

    private fun build(points: List<LocationEntity>, coarse: List<LocationEntity> = emptyList(), now: Long = far) =
        TimelineEngine.build(points, emptyList(), 0L, far, now, coarseLocations = coarse)

    private fun List<TimelineSegment>.describe(): String = joinToString(" → ") {
        when (it) {
            is VisitSegment -> "滞在(${it.durationMs / minute}分)"
            is TripSegment -> "${it.displayLabel}(${it.durationMs / minute}分,${it.distanceMeters.toInt()}m)"
            is GapSegment -> "記録なし(${it.durationMs / minute}分)"
        }
    }

    /** 東へ一定速度で進む車（10秒間隔） */
    private fun carTrack(steps: Int, speedMps: Double, withSpeed: Boolean = false): MutableList<LocationEntity> =
        (0..steps).map { i ->
            point(i * 10_000L, 0.0, speedMps * 10 * i, speed = if (withSpeed) speedMps.toFloat() else null)
        }.toMutableList()

    // ============================================================
    // (4) 時刻の逆転・未来の時刻
    // ============================================================

    @Test
    fun 直前の採用点より古い点は時刻の逆転として却下する() {
        assertEquals(RejectReason.OUT_OF_ORDER, StorageFilter.timestampProblem(1_000, lastAdoptedFixTime = 2_000, now = 10_000))
        assertEquals(RejectReason.OUT_OF_ORDER, StorageFilter.timestampProblem(2_000, lastAdoptedFixTime = 2_000, now = 10_000))
        assertNull(StorageFilter.timestampProblem(3_000, lastAdoptedFixTime = 2_000, now = 10_000))
    }

    @Test
    fun 未来の時刻の点は却下する() {
        val now = 1_000_000_000L
        assertEquals(RejectReason.FUTURE_TIMESTAMP, StorageFilter.timestampProblem(now + 10 * minute, null, now))
        // 数十秒の時計のずれは許容
        assertNull(StorageFilter.timestampProblem(now + 30_000, null, now))
    }

    @Test
    fun 参照点が未来の時刻なら信用せず_以降の正しい点を却下し続けない() {
        val now = 1_000_000_000L
        // 以前に未来の時刻の点が参照点になってしまっていた場合（自己修復）
        assertNull(StorageFilter.timestampProblem(now, lastAdoptedFixTime = now + 60 * minute, now = now))
        assertTrue(!StorageFilter.isUsableReference(now + 60 * minute, now))
    }

    @Test
    fun タイムラインでも未来の時刻の点は使わない() {
        val now = 100 * minute
        val points = (0..30).map { point(it * minute, 0.0, 0.0) } + point(now + 60 * minute, 0.0, 5_000.0)
        val segments = build(points, now = now)
        assertTrue(segments.describe(), segments.none { it.endTime > now + TimelineConfig.FUTURE_TOLERANCE_MS })
    }

    // ============================================================
    // (2) 2〜3点続く跳び
    // ============================================================

    @Test
    fun 移動中に3点続けて横へ跳んでも除去され_距離が水増しされない() {
        val points = carTrack(60, 12.0)
        for (i in 30..32) points[i] = points[i].copy(latitude = points[i].latitude + 400.0 / 111_320.0)

        val cleaned = TimelineEngine.preprocess(points)
        assertEquals(points.size - 3, cleaned.size)

        val trip = build(points).filterIsInstance<TripSegment>().single()
        val truth = 12.0 * 10 * 60
        assertTrue("距離 ${trip.distanceMeters} / 真値 $truth", trip.distanceMeters in truth * 0.97..truth * 1.03)
    }

    @Test
    fun 移動中の2点の跳びも除去される() {
        val points = carTrack(40, 15.0)
        for (i in 20..21) points[i] = points[i].copy(latitude = points[i].latitude - 300.0 / 111_320.0)
        assertEquals(points.size - 2, TimelineEngine.preprocess(points).size)
    }

    @Test
    fun GPS速度に裏付けのある本物のUターンは消さない() {
        // 東へ進み、20秒で北へ200m寄り道して戻る（GPS速度が見かけの速度と一致）
        val points = carTrack(30, 12.0, withSpeed = true)
        points[15] = points[15].copy(latitude = points[15].latitude + 200.0 / 111_320.0, speed = 20f)
        points[16] = points[16].copy(latitude = points[16].latitude + 200.0 / 111_320.0, speed = 20f)
        assertEquals(points.size, TimelineEngine.preprocess(points).size)
    }

    @Test
    fun 直角の曲がり角は消さない() {
        // 東へ10点、その後北へ10点（10秒間隔・12m/s）
        val points = (0..20).map { i ->
            val east = 120.0 * minOf(i, 10)
            val north = 120.0 * maxOf(0, i - 10)
            point(i * 10_000L, north, east)
        }
        assertEquals(points.size, TimelineEngine.preprocess(points).size)
    }

    @Test
    fun 徒歩でゆっくり行って戻る寄り道は消さない() {
        // 30秒間隔で150m先まで歩いて戻る
        val points = listOf(0.0, 50.0, 100.0, 150.0, 100.0, 50.0, 0.0)
            .mapIndexed { i, north -> point(i * 30_000L, north, 0.0) }
        assertEquals(points.size, TimelineEngine.preprocess(points).size)
    }

    // ============================================================
    // (3) 極小の移動・滞在の中心が動ける範囲
    // ============================================================

    @Test
    fun ゆっくり歩き続けても極小の移動が挟まらない() {
        // ウィンドウショッピング（0.15m/s、精度60m、1分間隔）40分
        val points = (0..40).map { i -> point(i * minute, 0.0, 0.15 * 60 * i, accuracy = 60f) }
        val segments = build(points)
        val tiny = segments.filterIsInstance<TripSegment>().filter { it.distanceMeters < TimelineConfig.MIN_TRIP_DISTANCE_M }
        assertTrue(segments.describe(), tiny.isEmpty())
    }

    @Test
    fun 滞在は最初の点から半径の一定倍以上に伸びない() {
        val points = (0..40).map { i -> point(i * minute, 0.0, 0.15 * 60 * i, accuracy = 60f) }
        val stays = TimelineEngine.detectStays(TimelineEngine.preprocess(points))
        val maxRadius = TimelineConfig.STAY_RADIUS_MAX_M * TimelineConfig.STAY_DRIFT_CAP_FACTOR
        stays.forEach { stay ->
            val first = points[stay.inliers.first()]
            stay.inliers.forEach { idx ->
                val d = GeoMath.distance(first.latitude, first.longitude, points[idx].latitude, points[idx].longitude)
                assertTrue("最初の点から $d m", d <= maxRadius)
            }
        }
    }

    @Test
    fun 滞在と滞在の間の数mの切れ端は前の滞在に吸収される() {
        val visitA = VisitSegment(0, 10 * minute, lat0, lon0, 50.0, emptyList())
        val tinyTrip = TripSegment(10 * minute, 11 * minute, MovementMode.WALKING, emptyList(), 8.0, 0.1, 0.2)
        val visitB = VisitSegment(11 * minute, 30 * minute, lat0 + 0.002, lon0, 50.0, emptyList())

        val result = TimelineEngine.dropTinyTrips(listOf(visitA, tinyTrip, visitB))
        assertEquals(2, result.size)
        assertEquals(11 * minute, (result[0] as VisitSegment).endTime)
    }

    @Test
    fun 出発直後の車の移動は短時間でも隠さない() {
        val stay = (0..20).map { point(it * minute, 0.0, 0.0) }
        val t0 = 20 * minute
        val departure = (1..2).map { i -> point(t0 + i * 7_500L, 0.0, 75.0 * i) } // 15秒で150m
        val segments = build(stay + departure)
        assertTrue(segments.describe(), segments.last() is TripSegment)
    }

    // ============================================================
    // (1) 地下鉄の推定
    // ============================================================

    /**
     * 地上で滞在 → 駅まで徒歩 → 地下鉄（粗い測位だけが届く）→ 地上で滞在
     */
    private fun subwayDay(subwayMinutes: Int, withCoarse: Boolean): Pair<List<LocationEntity>, List<LocationEntity>> {
        val points = mutableListOf<LocationEntity>()
        val coarse = mutableListOf<LocationEntity>()
        var t = 0L
        repeat(20) { points += point(t, 0.0, 0.0, accuracy = 20f); t += minute }
        repeat(10) { points += point(t, 0.0, 1.3 * 60 * it, accuracy = 15f); t += minute }
        val stationA = 1.3 * 60 * 9
        val speed = 10.0 // m/s
        repeat(subwayMinutes) { i ->
            if (withCoarse) {
                coarse += point(t, 0.0, stationA + speed * 60 * i, accuracy = 1500f, isAdopted = false)
            }
            t += minute
        }
        val stationB = stationA + speed * 60 * subwayMinutes
        repeat(20) { points += point(t, 0.0, stationB, accuracy = 20f); t += minute }
        return points to coarse
    }

    @Test
    fun 地下鉄の区間は記録なしではなく電車_推定_になる() {
        val (points, coarse) = subwayDay(subwayMinutes = 25, withCoarse = true)
        val segments = build(points, coarse)
        val inferred = segments.filterIsInstance<TripSegment>().singleOrNull { it.inference != null }

        assertTrue(segments.describe(), inferred != null)
        assertEquals(TripInference.UNDERGROUND, inferred!!.inference)
        assertEquals(MovementMode.VEHICLE, inferred.mode)
        assertTrue(segments.describe(), segments.none { it is GapSegment })
        // 直線距離（25分×10m/s = 15km の下限）
        assertTrue("距離 ${inferred.distanceMeters}", inferred.distanceMeters in 14_000.0..16_000.0)
    }

    @Test
    fun 二十分未満の短い地下鉄も電車_推定_になる() {
        val (points, coarse) = subwayDay(subwayMinutes = 8, withCoarse = true)
        val segments = build(points, coarse)
        assertTrue(segments.describe(), segments.filterIsInstance<TripSegment>().any { it.inference == TripInference.UNDERGROUND })
    }

    @Test
    fun 証拠のない空白は推定せず記録なしのまま() {
        val (points, _) = subwayDay(subwayMinutes = 25, withCoarse = false)
        val segments = build(points)
        assertTrue(segments.describe(), segments.any { it is GapSegment })
        assertTrue(segments.describe(), segments.filterIsInstance<TripSegment>().none { it.inference != null })
    }

    @Test
    fun 同じ場所で電波が悪いだけなら移動と推定しない() {
        val points = (0..10).map { point(it * minute, 0.0, 0.0) } + (40..50).map { point(it * minute, 0.0, 0.0) }
        val coarse = (11..39).map { point(it * minute, 0.0, 200.0, accuracy = 800f, isAdopted = false) }
        val segments = build(points, coarse)
        assertEquals(segments.describe(), 1, segments.size)
        assertTrue(segments.first() is VisitSegment)
    }

    @Test
    fun 経路から大きく外れた粗い測位は根拠にしない() {
        val (points, _) = subwayDay(subwayMinutes = 25, withCoarse = false)
        // 前後を結ぶ線から 20km 離れた場所の粗い測位（無関係なノイズ）
        val noise = (31..54).map { point(it * minute, 20_000.0, 5_000.0, accuracy = 1500f, isAdopted = false) }
        val segments = build(points, noise)
        assertTrue(segments.describe(), segments.filterIsInstance<TripSegment>().none { it.inference != null })
    }

    // ============================================================
    // (2) 乗り物の移動の途中で位置が取れない区間（トンネル・地下）
    // ============================================================

    /**
     * 滞在 → 車（10秒間隔、20m/s）→ トンネル（GPSなし）→ 車 → 滞在
     *
     * @param withCoarse トンネルの中で基地局の測位（毎分、トンネルの中を進む）が届くか
     */
    private fun tunnelDrive(
        driveMinutes: Int,
        tunnelMinutes: Int,
        withCoarse: Boolean
    ): Pair<List<LocationEntity>, List<LocationEntity>> {
        val speed = 20.0
        val points = mutableListOf<LocationEntity>()
        val coarse = mutableListOf<LocationEntity>()
        var t = 0L
        var x = 0.0
        repeat(20) { points += point(t, 0.0, x, accuracy = 20f); t += minute }
        repeat(driveMinutes * 6) { points += point(t, 0.0, x, speed = speed.toFloat()); t += 10_000L; x += speed * 10 }
        repeat(tunnelMinutes) {
            if (withCoarse) coarse += point(t, 0.0, x, accuracy = 1500f, isAdopted = false)
            t += minute
            x += speed * 60
        }
        repeat(driveMinutes * 6) { points += point(t, 0.0, x, speed = speed.toFloat()); t += 10_000L; x += speed * 10 }
        repeat(20) { points += point(t, 0.0, x, accuracy = 20f); t += minute }
        return points to coarse
    }

    @Test
    fun `トンネルで推定した区間を挟んでも、車の移動は1つにまとまりトンネルだけを推定の区間とする`() {
        val (points, coarse) = tunnelDrive(driveMinutes = 10, tunnelMinutes = 8, withCoarse = true)
        val segments = build(points, coarse)
        val trips = segments.filterIsInstance<TripSegment>()

        assertEquals(segments.describe(), 1, trips.size)
        // 大半は実際に測れているので、全体を推定の移動にはしない
        assertNull(segments.describe(), trips.single().inference)
        assertEquals(MovementMode.VEHICLE, trips.single().mode)
        assertEquals(1, trips.single().inferredSpans.size)
        assertTrue(segments.describe(), segments.none { it is GapSegment })
    }

    @Test
    fun `圏外のトンネルも、移動の中の推定の区間として区別する`() {
        val (points, _) = tunnelDrive(driveMinutes = 10, tunnelMinutes = 8, withCoarse = false)
        val segments = build(points)
        val trips = segments.filterIsInstance<TripSegment>()

        assertEquals(segments.describe(), 1, trips.size)
        val span = trips.single().inferredSpans.single()
        assertTrue("推定の区間 ${span.second.fixTime - span.first.fixTime}ms", span.second.fixTime - span.first.fixTime >= 8 * minute)
    }

    @Test
    fun `まとめた移動の大半が推定の区間なら、推定の移動として表示する`() {
        val (points, coarse) = tunnelDrive(driveMinutes = 2, tunnelMinutes = 15, withCoarse = true)
        val segments = build(points, coarse)
        val trips = segments.filterIsInstance<TripSegment>()

        assertEquals(segments.describe(), 1, trips.size)
        assertEquals(TripInference.UNDERGROUND, trips.single().inference)
        // 車でトンネルを抜けただけかもしれないので、「電車」とは表示しない
        assertTrue(trips.single().displayLabel, "電車" !in trips.single().displayLabel)
        // 推定の移動でも、実際に測れた部分（トンネルの前後）は推定の区間に含めない
        assertEquals(1, trips.single().inferredSpans.size)
        assertTrue(trips.single().points.size > 2)
    }

    @Test
    fun `確定した日の描き直しでも、推定の区間をまたいで平滑化せず作ったときと同じ経路になる`() {
        val (points, coarse) = tunnelDrive(driveMinutes = 10, tunnelMinutes = 8, withCoarse = true)
        val trip = build(points, coarse).filterIsInstance<TripSegment>().single()

        val items = TimelineSnapshot.toItems(0L, listOf(TimelineEntry(trip, null)))
        val redrawn = TimelineSnapshot.render(items, points, TimelineParams(), emptyMap()).single().segment as TripSegment

        assertEquals(trip.points.map { it.fixTime }, redrawn.points.map { it.fixTime })
        assertEquals(trip.points.map { it.latitude to it.longitude }, redrawn.points.map { it.latitude to it.longitude })
    }

    @Test
    fun `電車を降りて2分以上歩いてから地下鉄に乗ると、徒歩は乗り物にまとめず残す`() {
        val points = mutableListOf<LocationEntity>()
        val coarse = mutableListOf<LocationEntity>()
        var t = 0L
        var x = 0.0
        repeat(20) { points += point(t, 0.0, x, accuracy = 20f); t += minute }
        repeat(60) { points += point(t, 0.0, x, speed = 20f); t += 10_000L; x += 200.0 } // 電車 10分
        repeat(24) { points += point(t, 0.0, x, speed = 1.3f); t += 10_000L; x += 13.0 } // 乗り換えの徒歩 4分
        repeat(10) { coarse += point(t, 0.0, x, accuracy = 1500f, isAdopted = false); t += minute; x += 600.0 } // 地下鉄 10分
        repeat(20) { points += point(t, 0.0, x, accuracy = 20f); t += minute }

        val segments = build(points, coarse)
        val trips = segments.filterIsInstance<TripSegment>()
        assertEquals(segments.describe(), listOf(MovementMode.VEHICLE, MovementMode.WALKING, MovementMode.VEHICLE), trips.map { it.mode })
        assertEquals(segments.describe(), listOf(null, null, TripInference.UNDERGROUND), trips.map { it.inference })
    }

    @Test
    fun `地下鉄の駅に停車中だけ取れた数点は、前後の推定の移動とまとめる`() {
        val points = mutableListOf<LocationEntity>()
        val coarse = mutableListOf<LocationEntity>()
        var t = 0L
        var x = 0.0
        repeat(20) { points += point(t, 0.0, x, accuracy = 20f); t += minute }
        repeat(6) { coarse += point(t, 0.0, x, accuracy = 1500f, isAdopted = false); t += minute; x += 600.0 } // 駅の間 6分
        repeat(3) { points += point(t, 0.0, x, accuracy = 40f); t += 10_000L } // 駅に停車中（駅のWi-Fi）
        repeat(6) { coarse += point(t, 0.0, x, accuracy = 1500f, isAdopted = false); t += minute; x += 600.0 } // 駅の間 6分
        repeat(20) { points += point(t, 0.0, x, accuracy = 20f); t += minute }

        val segments = build(points, coarse)
        val trips = segments.filterIsInstance<TripSegment>()
        assertEquals(segments.describe(), 1, trips.size)
        assertEquals(TripInference.UNDERGROUND, trips.single().inference)
        // 経路は停車中の駅の点を通る
        assertEquals(2, trips.single().inferredSpans.size)
    }

    /**
     * 電車（10分）→ 駅構内の徒歩（[walkSeconds]秒）→ 地下鉄（10分）→ 滞在
     *
     * @param undergroundMeasured 地下鉄の区間もGPSで測れたとする（推定をまたいだ結合が起きない比較用）
     */
    private fun transferDay(walkSeconds: Int, undergroundMeasured: Boolean): Pair<List<LocationEntity>, List<LocationEntity>> {
        val points = mutableListOf<LocationEntity>()
        val coarse = mutableListOf<LocationEntity>()
        var t = 0L
        var x = 0.0
        repeat(20) { points += point(t, 0.0, x, accuracy = 20f); t += minute }
        repeat(60) { points += point(t, 0.0, x, speed = 20f); t += 10_000L; x += 200.0 }
        repeat(walkSeconds / 10) { points += point(t, 0.0, x, speed = 1.3f); t += 10_000L; x += 13.0 }
        if (undergroundMeasured) {
            repeat(60) { points += point(t, 0.0, x, speed = 10f); t += 10_000L; x += 100.0 }
        } else {
            repeat(10) { coarse += point(t, 0.0, x, accuracy = 1500f, isAdopted = false); t += minute; x += 600.0 }
        }
        repeat(20) { points += point(t, 0.0, x, accuracy = 20f); t += minute }
        return points to coarse
    }

    @Test
    fun `推定した地下鉄とつなげても、短い乗り換えの徒歩の扱いは地下鉄を測れたときと変わらない`() {
        for (walkSeconds in listOf(60, 90, 110, 150, 240)) {
            val inferred = transferDay(walkSeconds, undergroundMeasured = false).let { (p, c) -> build(p, c) }
            val measured = transferDay(walkSeconds, undergroundMeasured = true).let { (p, c) -> build(p, c) }
            val walksInferred = inferred.filterIsInstance<TripSegment>().count { it.mode == MovementMode.WALKING }
            val walksMeasured = measured.filterIsInstance<TripSegment>().count { it.mode == MovementMode.WALKING }
            assertEquals("徒歩${walkSeconds}秒: ${inferred.describe()} / ${measured.describe()}", walksMeasured, walksInferred)
        }
    }
}
