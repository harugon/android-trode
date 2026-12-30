package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.random.Random

class TrackSmootherTest {

    private val originLat = 35.681236
    private val originLon = 139.767125
    private val metersPerDegLon = 111_320.0 * cos(Math.toRadians(originLat))

    /**
     * 1軸の誤差 σ = [noiseM] のときに端末が申告する accuracy（68% の円の半径 ≒ 1.515σ）
     *
     * Android の accuracy は 1軸の σ ではないので、テストの点もその定義で作る。
     */
    private fun accuracyFor(noiseM: Double): Float = (noiseM * TrackSmoother.ACCURACY_TO_SIGMA).toFloat()

    /** 東へ一定速度で進む経路に、精度相当のランダム誤差を加える */
    private fun noisyStraightTrack(
        count: Int,
        speedMps: Double,
        intervalMs: Long,
        noiseM: Double,
        accuracy: Float,
        seed: Int
    ): Pair<List<LocationEntity>, List<Pair<Double, Double>>> {
        val random = Random(seed)
        val truth = mutableListOf<Pair<Double, Double>>()
        val points = (0 until count).map { i ->
            val east = speedMps * i * intervalMs / 1000.0
            truth += 0.0 to east
            val n = random.nextGaussian() * noiseM
            val e = east + random.nextGaussian() * noiseM
            LocationEntity(
                fixTime = i * intervalMs,
                receivedAt = 0,
                savedAt = 0,
                latitude = originLat + n / 111_320.0,
                longitude = originLon + e / metersPerDegLon,
                accuracy = accuracy,
                provider = LocationEntity.PROVIDER_GPS
            )
        }
        return points to truth
    }

    private fun Random.nextGaussian(): Double {
        // Box-Muller
        val u1 = nextDouble().coerceAtLeast(1e-12)
        val u2 = nextDouble()
        return sqrt(-2.0 * kotlin.math.ln(u1)) * cos(2 * Math.PI * u2)
    }

    private fun rmsError(points: List<LocationEntity>, truth: List<Pair<Double, Double>>): Double {
        val sum = points.indices.sumOf { i ->
            val n = (points[i].latitude - originLat) * 111_320.0
            val e = (points[i].longitude - originLon) * metersPerDegLon
            val dn = n - truth[i].first
            val de = e - truth[i].second
            dn * dn + de * de
        }
        return sqrt(sum / points.size)
    }

    @Test
    fun 平滑化で真の経路からのずれが小さくなる() {
        val (raw, truth) = noisyStraightTrack(120, 12.0, 5_000L, noiseM = 12.0, accuracy = accuracyFor(12.0), seed = 3)
        val smoothed = TrackSmoother.smooth(raw, TrackSmoother.accelerationNoiseFor(MovementMode.VEHICLE))

        val rawError = rmsError(raw, truth)
        val smoothedError = rmsError(smoothed, truth)
        assertTrue("raw=$rawError smoothed=$smoothedError", smoothedError < rawError * 0.7)
    }

    @Test
    fun 平滑化でジグザグによる距離の水増しが減る() {
        // 30秒間隔の徒歩（1.4m/s）に精度15m相当の誤差
        val (raw, _) = noisyStraightTrack(60, 1.4, 30_000L, noiseM = 15.0, accuracy = accuracyFor(15.0), seed = 7)
        val trueDistance = 1.4 * 59 * 30
        val smoothed = TrackSmoother.smooth(raw, TrackSmoother.accelerationNoiseFor(MovementMode.WALKING))

        val rawError = kotlin.math.abs(TimelineEngine.pathLength(raw) - trueDistance)
        val smoothedError = kotlin.math.abs(TimelineEngine.pathLength(smoothed) - trueDistance)
        assertTrue("raw誤差=$rawError smoothed誤差=$smoothedError", smoothedError < rawError)
        assertTrue("smoothed誤差=$smoothedError", smoothedError < trueDistance * 0.08)
    }

    @Test
    fun 精度の良い点はほとんど動かさない() {
        val (raw, _) = noisyStraightTrack(30, 10.0, 5_000L, noiseM = 0.0, accuracy = 3f, seed = 1)
        val smoothed = TrackSmoother.smooth(raw, TrackSmoother.accelerationNoiseFor(MovementMode.VEHICLE))
        raw.zip(smoothed).forEach { (r, s) ->
            val d = GeoMath.distance(r.latitude, r.longitude, s.latitude, s.longitude)
            assertTrue("ずれ $d m", d < 1.0)
        }
    }

    @Test
    fun 時刻や精度などの属性は保持される() {
        val (raw, _) = noisyStraightTrack(10, 5.0, 5_000L, noiseM = 5.0, accuracy = accuracyFor(5.0), seed = 2)
        val smoothed = TrackSmoother.smooth(raw, 1.0)
        assertEquals(raw.map { it.fixTime }, smoothed.map { it.fixTime })
        assertEquals(raw.map { it.accuracy }, smoothed.map { it.accuracy })
    }

    // ---------------------------------------------------------------- GPS速度（ドップラー）

    /**
     * 東へ [leg]m 進んで北へ直角に曲がり、さらに [leg]m 進む経路
     *
     * 位置に [noiseM] の誤差、GPS速度に 0.3m/s・方位に 5° の誤差を加える。
     * [withDoppler] が false なら速度・方位を持たない点にする（従来の位置だけの平滑化）。
     */
    private fun noisyCornerTrack(
        speedMps: Double,
        intervalMs: Long,
        noiseM: Double,
        leg: Double,
        seed: Int,
        withDoppler: Boolean
    ): List<LocationEntity> {
        val random = Random(seed)
        val total = 2 * leg / speedMps
        val count = (total * 1000 / intervalMs).toInt() + 1
        return (0 until count).map { i ->
            val t = i * intervalMs / 1000.0
            val d = speedMps * t
            val (e, n) = if (d <= leg) d to 0.0 else leg to (d - leg)
            val bearing = if (d < leg) 90.0 else 0.0
            val measuredSpeed = speedMps + random.nextGaussian() * 0.3
            val measuredBearing = bearing + random.nextGaussian() * 5.0
            val pe = e + random.nextGaussian() * noiseM
            val pn = n + random.nextGaussian() * noiseM
            LocationEntity(
                fixTime = i * intervalMs,
                receivedAt = 0,
                savedAt = 0,
                latitude = originLat + pn / 111_320.0,
                longitude = originLon + pe / metersPerDegLon,
                accuracy = accuracyFor(noiseM),
                speed = if (withDoppler) measuredSpeed.toFloat() else null,
                bearing = if (withDoppler) ((measuredBearing + 360) % 360).toFloat() else null,
                speedAccuracy = if (withDoppler) 0.5f else null,
                bearingAccuracy = if (withDoppler) 5f else null,
                provider = LocationEntity.PROVIDER_GPS
            )
        }
    }

    /** 曲がり角（東 [leg]m の地点）から、平滑化した線までの最短距離 */
    private fun cornerCut(points: List<LocationEntity>, leg: Double): Double {
        val xy = points.map { (it.longitude - originLon) * metersPerDegLon to (it.latitude - originLat) * 111_320.0 }
        return xy.zipWithNext().minOf { (a, b) -> distanceToSegment(leg, 0.0, a, b) }
    }

    private fun distanceToSegment(px: Double, py: Double, a: Pair<Double, Double>, b: Pair<Double, Double>): Double {
        val dx = b.first - a.first
        val dy = b.second - a.second
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0.0) 0.0 else (((px - a.first) * dx + (py - a.second) * dy) / len2).coerceIn(0.0, 1.0)
        return hypot(px - (a.first + t * dx), py - (a.second + t * dy))
    }

    private val CORNER_LEG = 210.0

    private fun meanCornerCut(mode: MovementMode, speedMps: Double, intervalMs: Long, withDoppler: Boolean): Double {
        // 210m は各移動手段の1ステップ（15m・30m・7m）の整数倍で、曲がり角にちょうど点がある。
        // 角が点の間にあると、正確な点を直線で結んでも角が削れる（車の3秒間隔で約9m）ため
        val seeds = 1..20
        return seeds.map { seed ->
            val raw = noisyCornerTrack(speedMps, intervalMs, noiseM = 8.0, leg = CORNER_LEG, seed = seed, withDoppler = withDoppler)
            cornerCut(TrackSmoother.smooth(raw, TrackSmoother.accelerationNoiseFor(mode)), CORNER_LEG)
        }.average()
    }

    @Test
    fun GPS速度があると曲がり角を削りにくい_自転車() {
        val withoutDoppler = meanCornerCut(MovementMode.BICYCLE, 5.0, 3_000L, withDoppler = false)
        val withDoppler = meanCornerCut(MovementMode.BICYCLE, 5.0, 3_000L, withDoppler = true)
        assertTrue("速度なし=$withoutDoppler 速度あり=$withDoppler", withDoppler < withoutDoppler * 0.6)
        assertTrue("速度あり=$withDoppler", withDoppler < 6.0)
    }

    @Test
    fun GPS速度があると曲がり角を削りにくい_車() {
        val withoutDoppler = meanCornerCut(MovementMode.VEHICLE, 10.0, 3_000L, withDoppler = false)
        val withDoppler = meanCornerCut(MovementMode.VEHICLE, 10.0, 3_000L, withDoppler = true)
        assertTrue("速度なし=$withoutDoppler 速度あり=$withDoppler", withDoppler < withoutDoppler * 0.6)
        // 10m/s のまま瞬時に直角に曲がる（実際より厳しい）ので、角の点は元の精度（8m の誤差で平均約10m）程度になる
        assertTrue("速度あり=$withDoppler", withDoppler < 11.0)
    }

    @Test
    fun GPS速度があると曲がり角を削りにくい_徒歩() {
        val withoutDoppler = meanCornerCut(MovementMode.WALKING, 1.4, 5_000L, withDoppler = false)
        val withDoppler = meanCornerCut(MovementMode.WALKING, 1.4, 5_000L, withDoppler = true)
        assertTrue("速度なし=$withoutDoppler 速度あり=$withDoppler", withDoppler < withoutDoppler)
    }

    @Test
    fun GPS速度があっても直線のジグザグは抑えたまま() {
        val raw = noisyCornerTrack(5.0, 3_000L, noiseM = 8.0, leg = 300.0, seed = 5, withDoppler = true)
            .filter { (it.longitude - originLon) * metersPerDegLon < 280 && (it.latitude - originLat) * 111_320.0 < 5 }
        val smoothed = TrackSmoother.smooth(raw, TrackSmoother.accelerationNoiseFor(MovementMode.BICYCLE))
        // 真の経路は北 0m の直線
        val rawRms = sqrt(raw.sumOf { val n = (it.latitude - originLat) * 111_320.0; n * n } / raw.size)
        val smoothedRms = sqrt(smoothed.sumOf { val n = (it.latitude - originLat) * 111_320.0; n * n } / smoothed.size)
        assertTrue("raw=$rawRms smoothed=$smoothedRms", smoothedRms < rawRms * 0.5)
    }

    @Test
    fun 止まっている速度の観測で停止中のふらつきを抑える() {
        val random = Random(11)
        fun stillTrack(withSpeed: Boolean) = (0 until 40).map { i ->
            LocationEntity(
                fixTime = i * 5_000L,
                receivedAt = 0,
                savedAt = 0,
                latitude = originLat + random.nextGaussian() * 10.0 / 111_320.0,
                longitude = originLon + random.nextGaussian() * 10.0 / metersPerDegLon,
                accuracy = accuracyFor(10.0),
                speed = if (withSpeed) 0.1f else null,
                speedAccuracy = if (withSpeed) 0.3f else null,
                provider = LocationEntity.PROVIDER_GPS
            )
        }
        val spread = { ps: List<LocationEntity> ->
            TimelineEngine.pathLength(TrackSmoother.smooth(ps, TrackSmoother.accelerationNoiseFor(MovementMode.VEHICLE)))
        }
        val without = spread(stillTrack(false))
        val with = spread(stillTrack(true))
        assertTrue("速度なし=$without 速度あり=$with", with < without * 0.7)
    }

    @Test
    fun 速度の観測は速度と方位を東と北に分ける() {
        val p = LocationEntity(
            fixTime = 0, receivedAt = 0, savedAt = 0, latitude = originLat, longitude = originLon,
            accuracy = 5f, speed = 10f, bearing = 90f, speedAccuracy = 0.5f, bearingAccuracy = 3f,
            provider = LocationEntity.PROVIDER_GPS
        )
        val v = assertNotNullAndGet(TrackSmoother.velocityObservation(p))
        assertEquals(10.0, v.east, 1e-6)
        assertEquals(0.0, v.north, 1e-6)
        assertEquals(90.0, Math.toDegrees(atan2(v.east, v.north)), 1e-6)
    }

    @Test
    fun 精度の悪い点や方位のない速い点の速度は使わない() {
        val base = LocationEntity(
            fixTime = 0, receivedAt = 0, savedAt = 0, latitude = originLat, longitude = originLon,
            accuracy = 5f, speed = 10f, bearing = 90f, provider = LocationEntity.PROVIDER_GPS
        )
        assertNull(TrackSmoother.velocityObservation(base.copy(accuracy = 60f)))
        assertNull(TrackSmoother.velocityObservation(base.copy(bearing = null)))
        assertNull(TrackSmoother.velocityObservation(base.copy(speed = null)))
        assertNull(TrackSmoother.velocityObservation(base.copy(accuracy = null)))
    }

    @Test
    fun 遅い速度や精度の幅に0が入る速度は止まっている観測になる() {
        val base = LocationEntity(
            fixTime = 0, receivedAt = 0, savedAt = 0, latitude = originLat, longitude = originLon,
            accuracy = 5f, speed = 0.2f, bearing = null, provider = LocationEntity.PROVIDER_GPS
        )
        val slow = assertNotNullAndGet(TrackSmoother.velocityObservation(base))
        assertEquals(0.0, slow.east, 0.0)
        assertEquals(0.0, slow.north, 0.0)
        // 速度 2m/s でも精度が 3m/s なら向きはあてにならない
        val unsure = assertNotNullAndGet(TrackSmoother.velocityObservation(base.copy(speed = 2f, speedAccuracy = 3f, bearing = 45f)))
        assertEquals(0.0, unsure.east, 0.0)
        assertTrue("速さ分の幅を持つ σ=${unsure.sigma}", unsure.sigma > 2.0)
    }

    @Test
    fun 曲がり角のステップだけ加速度のばらつきを広げる() {
        val times = doubleArrayOf(0.0, 3.0, 6.0, 9.0)
        val east = TrackSmoother.VelocityObservation(5.0, 0.0, 0.25)
        val north = TrackSmoother.VelocityObservation(0.0, 5.0, 0.25)
        val noise = TrackSmoother.adaptiveNoise(times, listOf(east, east, north, null), 0.2)
        assertEquals(0.2, noise[1], 1e-9) // 直進
        assertTrue("曲がり角 ${noise[2]}", noise[2] > 1.5)
        assertEquals(0.2, noise[3], 1e-9) // 速度の観測がない
    }

    @Test
    fun 数値でない速度や精度は速度の観測にしない() {
        val base = LocationEntity(
            fixTime = 0, receivedAt = 0, savedAt = 0, latitude = originLat, longitude = originLon,
            accuracy = 5f, speed = 10f, bearing = 90f, provider = LocationEntity.PROVIDER_GPS
        )
        assertNull(TrackSmoother.velocityObservation(base.copy(speed = Float.NaN)))
        assertNull(TrackSmoother.velocityObservation(base.copy(speed = Float.POSITIVE_INFINITY)))
        assertNull(TrackSmoother.velocityObservation(base.copy(speed = -1f)))
        assertNull(TrackSmoother.velocityObservation(base.copy(accuracy = Float.NaN)))
        assertNull(TrackSmoother.velocityObservation(base.copy(bearing = Float.NaN)))
        // 精度の申告だけがおかしいときは、不明として既定の精度で使う
        val v = assertNotNullAndGet(
            TrackSmoother.velocityObservation(base.copy(speedAccuracy = Float.NaN, bearingAccuracy = Float.POSITIVE_INFINITY))
        )
        assertTrue("σ=${v.sigma}", v.sigma.isFinite())
    }

    @Test
    fun 異常な値が混ざっても平滑化した座標は数値のまま() {
        val raw = noisyCornerTrack(5.0, 3_000L, noiseM = 8.0, leg = 210.0, seed = 3, withDoppler = true)
            .mapIndexed { i, p ->
                when (i % 7) {
                    1 -> p.copy(speed = Float.NaN)
                    2 -> p.copy(bearing = Float.POSITIVE_INFINITY)
                    3 -> p.copy(speedAccuracy = Float.NaN, bearingAccuracy = -1f)
                    4 -> p.copy(accuracy = Float.NaN)
                    else -> p
                }
            }
        val smoothed = TrackSmoother.smooth(raw, TrackSmoother.accelerationNoiseFor(MovementMode.BICYCLE))
        smoothed.forEach { assertTrue("${it.latitude},${it.longitude}", it.latitude.isFinite() && it.longitude.isFinite()) }
    }

    // ---------------------------------------------------------------- 観測の誤差（accuracy → σ・衛星の状態）

    @Test
    fun accuracyは68パーセントの円の半径として1軸のσに直す() {
        val p = LocationEntity(
            fixTime = 0, receivedAt = 0, savedAt = 0, latitude = originLat, longitude = originLon,
            accuracy = 15.15f, provider = LocationEntity.PROVIDER_GPS
        )
        assertEquals(10.0, TrackSmoother.measurementSigma(p), 1e-3)
    }

    @Test
    fun 衛星の状態が悪い点は誤差を広げる() {
        val base = LocationEntity(
            fixTime = 0, receivedAt = 0, savedAt = 0, latitude = originLat, longitude = originLon,
            accuracy = 10f, provider = LocationEntity.PROVIDER_GPS
        )
        // 衛星の状態がない（Wi-Fi・基地局・古い記録）・良い点は申告どおり
        assertEquals(1.0, TrackSmoother.gnssInflation(base), 0.0)
        assertEquals(1.0, TrackSmoother.gnssInflation(base.copy(gnssUsed = 12, gnssCn0 = 38f)), 0.0)
        // 衛星が少ない・電波が弱い
        assertEquals(1.5, TrackSmoother.gnssInflation(base.copy(gnssUsed = 4, gnssCn0 = 38f)), 1e-9)
        assertEquals(1.5, TrackSmoother.gnssInflation(base.copy(gnssUsed = 12, gnssCn0 = 20f)), 1e-9)
        // 両方悪ければ掛け合わせる
        assertEquals(2.25, TrackSmoother.gnssInflation(base.copy(gnssUsed = 3, gnssCn0 = 18f)), 1e-9)
        // 衛星で位置を出せなかった点（Wi-Fi・基地局の測位）は申告どおり
        assertEquals(1.0, TrackSmoother.gnssInflation(base.copy(gnssUsed = 0)), 0.0)
        // その C/N0 は位置に使っていない衛星の値なので、弱くても広げない
        assertEquals(1.0, TrackSmoother.gnssInflation(base.copy(gnssUsed = 0, gnssCn0 = 20f)), 0.0)
        // 使えない値は無視する
        assertEquals(1.0, TrackSmoother.gnssInflation(base.copy(gnssCn0 = Float.NaN)), 0.0)
        assertTrue(
            TrackSmoother.measurementSigma(base.copy(gnssUsed = 3)) > TrackSmoother.measurementSigma(base)
        )
    }

    // ---------------------------------------------------------------- 外れた観測（ゲーティング）

    @Test
    fun ゲートの内側の観測は分散を変えない() {
        assertEquals(25.0, TrackSmoother.gatedVariance(25.0, 5.0, 10.0, -5.0, 10.0), 0.0)
    }

    @Test
    fun ゲートの外の観測は外れた分だけ分散を広げる() {
        val widened = TrackSmoother.gatedVariance(25.0, 80.0, 10.0, 0.0, 10.0)
        assertTrue("広げた分散=$widened", widened > 25.0 * 10)
        // 広げた後のマハラノビス距離²は閾値になる
        val d2 = 80.0 * 80.0 / (10.0 + widened)
        assertEquals(TrackSmoother.GATE_CHI2, d2, 1e-6)
    }

    @Test
    fun 東西と南北の予測の分散が違っても_広げた後のマハラノビス距離はちょうど閾値になる() {
        // 東西は予測が不確か（P⁻ = 400）、南北は確か（P⁻ = 4）。外れは両方の向きにある
        val cases = listOf(
            doubleArrayOf(70.0, 400.0, 30.0, 4.0),
            doubleArrayOf(5.0, 400.0, 60.0, 4.0),
            doubleArrayOf(-90.0, 1.0, 0.0, 900.0),
            doubleArrayOf(40.0, 9.0, -40.0, 9.0)
        )
        for ((ve, pe, vn, pn) in cases.map { it.toList() }) {
            val widened = TrackSmoother.gatedVariance(25.0, ve, pe, vn, pn)
            assertTrue("広げた分散=$widened", widened > 25.0)
            val d2 = ve * ve / (pe + widened) + vn * vn / (pn + widened)
            assertEquals("ν=($ve, $vn) P⁻=($pe, $pn)", TrackSmoother.GATE_CHI2, d2, 1e-6)
        }
    }

    @Test
    fun 前処理で除けなかった単発の跳びに経路が引っ張られにくい() {
        // 東へ 10m/s で進む車。真ん中の1点だけが北へ 60m 跳ぶ（精度は良いと申告されたまま。マルチパス）
        val (clean, _) = noisyStraightTrack(41, 10.0, 3_000L, noiseM = 4.0, accuracy = accuracyFor(4.0), seed = 21)
        val jumped = clean.mapIndexed { i, p ->
            if (i == 20) p.copy(latitude = p.latitude + 60.0 / 111_320.0) else p
        }
        val smoothed = TrackSmoother.smooth(jumped, TrackSmoother.accelerationNoiseFor(MovementMode.VEHICLE))
        val pull = (smoothed[20].latitude - originLat) * 111_320.0
        // ゲーティングがなければ、精度 6m の申告を信じて 20m 以上引っ張られる
        assertTrue("跳んだ点での北へのずれ ${pull}m", pull < 12.0)
    }

    private fun <T> assertNotNullAndGet(value: T?): T {
        assertNotNull(value)
        return value!!
    }

    @Test
    fun `日付変更線を越える直線の平滑化は通常の地域と同じ`() {
        val points = (0..20).map { i ->
            LocationEntity(
                fixTime = i * 5_000L, receivedAt = 0, savedAt = 0, latitude = originLat,
                longitude = GeoMath.normalizeLongitude(179.9998 + i * 0.00004),
                accuracy = 5f, provider = LocationEntity.PROVIDER_GPS
            )
        }
        val ordinary = points.map { it.copy(longitude = 139.0 + GeoMath.longitudeDelta(points.first().longitude, it.longitude)) }
        val noise = TrackSmoother.accelerationNoiseFor(MovementMode.WALKING)
        val smoothed = TrackSmoother.smooth(points, noise)
        val expected = TrackSmoother.smooth(ordinary, noise)
        smoothed.zip(expected).forEach { (actual, normal) ->
            assertTrue(actual.longitude in -180.0..180.0)
            val expectedLon = GeoMath.normalizeLongitude(points.first().longitude + normal.longitude - 139.0)
            assertTrue(GeoMath.distance(actual.latitude, actual.longitude, normal.latitude, expectedLon) < 0.01)
        }
    }

}
