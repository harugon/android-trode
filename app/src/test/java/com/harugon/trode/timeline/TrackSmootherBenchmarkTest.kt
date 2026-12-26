package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 経路の平滑化（TrackSmoother）の精度を、真の経路が分かる模擬の記録で測る
 *
 * 加速度ノイズ（accelerationNoiseFor）・ゲーティング・観測の誤差の見積もりを調整するときや、
 * 平滑化の方式を変えるときに、前後で同じ条件の値を比べられるようにする。
 * 結果の表は標準出力に出す（-Dsmoother.benchmark.out=ファイル でファイルにも書く）。
 *
 * 条件: 直角に3回曲がる 1.2km の経路。位置の誤差は 1軸 σ6m で30秒の相関（AR(1)）、accuracy = σ×1.515×(0.8〜1.3)。
 * ドップラーの速度は ±0.3m/s・方位 ±8°。「跳びあり」は 2% の点が 40〜70m 跳ぶ（前処理で除けなかったマルチパス）。
 * 値は [SEEDS] 回の平均。
 *
 * 判定: 平滑化後のずれ・距離の誤差が [LIMITS] を超えない（作ったときの値に 15% ほどの余裕を足したもの。
 * 調整で良くなったら下げる）。
 *
 * 平滑化後のずれが生の経路より大きい条件がある（車で跳びがないとき）。等速度モデルは直角の曲がり角を内側へ丸めるので、
 * 速く曲がるほど角でずれる。生の経路との比較は表に出すだけにし、判定には使わない（距離の誤差はどの条件でも小さくなる）。
 */
class TrackSmootherBenchmarkTest {

    private data class Case(val mode: MovementMode, val speedMps: Double, val intervalMs: Long, val outliers: Boolean, val doppler: Boolean) {
        override fun toString() =
            "${mode.name.padEnd(8)} ${if (outliers) "跳びあり" else "跳びなし"} ${if (doppler) "速度あり" else "速度なし"}"
    }

    /** 平均のずれ（m）と、距離の誤差（割合） */
    private data class Result(val rawRms: Double, val smoothedRms: Double, val distanceError: Double)

    private val lat0 = 35.0
    private val lon0 = 135.76
    private val metersPerDegLon = 111_320.0 * cos(Math.toRadians(lat0))
    private val legM = 300.0
    private val sigmaM = 6.0

    private fun Random.gaussian(): Double {
        val u1 = nextDouble().coerceAtLeast(1e-12)
        val u2 = nextDouble()
        return sqrt(-2.0 * ln(u1)) * cos(2 * Math.PI * u2)
    }

    /** 模擬の記録と、各点の真の位置（東, 北。メートル） */
    private fun track(case: Case, seed: Int): Pair<List<LocationEntity>, List<Pair<Double, Double>>> {
        val random = Random(seed)
        val count = (4 * legM / case.speedMps * 1000 / case.intervalMs).toInt()
        val rho = exp(-(case.intervalMs / 1000.0) / 30.0)
        val innovation = sqrt(1 - rho * rho) * sigmaM
        var noiseEast = 0.0
        var noiseNorth = 0.0
        val truth = mutableListOf<Pair<Double, Double>>()
        val points = (0 until count).map { i ->
            val d = case.speedMps * i * case.intervalMs / 1000.0
            val (east, north, bearing) = when {
                d < legM -> Triple(d, 0.0, 90.0)
                d < 2 * legM -> Triple(legM, d - legM, 0.0)
                d < 3 * legM -> Triple(legM + (d - 2 * legM), legM, 90.0)
                else -> Triple(2 * legM, legM - (d - 3 * legM), 180.0)
            }
            truth += east to north
            noiseEast = rho * noiseEast + innovation * random.gaussian()
            noiseNorth = rho * noiseNorth + innovation * random.gaussian()
            var e = east + noiseEast
            var n = north + noiseNorth
            if (case.outliers && random.nextDouble() < 0.02) {
                val angle = random.nextDouble() * 2 * Math.PI
                val jump = 40 + random.nextDouble() * 30
                e += jump * cos(angle)
                n += jump * sin(angle)
            }
            val accuracy = (sigmaM * TrackSmoother.ACCURACY_TO_SIGMA * (0.8 + random.nextDouble() * 0.5)).toFloat()
            val speed = (case.speedMps + random.gaussian() * 0.3).toFloat()
            val reportedBearing = ((bearing + random.gaussian() * 8 + 360) % 360).toFloat()
            LocationEntity(
                fixTime = i * case.intervalMs, receivedAt = 0, savedAt = 0,
                latitude = lat0 + n / 111_320.0, longitude = lon0 + e / metersPerDegLon,
                accuracy = accuracy,
                speed = if (case.doppler) speed else null,
                bearing = if (case.doppler) reportedBearing else null,
                speedAccuracy = if (case.doppler) 0.5f else null,
                bearingAccuracy = if (case.doppler) 8f else null,
                provider = LocationEntity.PROVIDER_GPS
            )
        }
        return points to truth
    }

    private fun rms(points: List<LocationEntity>, truth: List<Pair<Double, Double>>): Double = sqrt(points.indices.sumOf { i ->
        val de = (points[i].longitude - lon0) * metersPerDegLon - truth[i].first
        val dn = (points[i].latitude - lat0) * 111_320.0 - truth[i].second
        de * de + dn * dn
    } / points.size)

    private fun measure(case: Case): Result {
        var raw = 0.0
        var smoothed = 0.0
        var distanceError = 0.0
        for (seed in 1..SEEDS) {
            val (points, truth) = track(case, seed)
            val out = TrackSmoother.smooth(points, TrackSmoother.accelerationNoiseFor(case.mode))
            // 真の距離は最後の点までの道のり
            val trueLength = case.speedMps * (points.size - 1) * case.intervalMs / 1000.0
            raw += rms(points, truth)
            smoothed += rms(out, truth)
            distanceError += abs(TimelineEngine.pathLength(out) - trueLength) / trueLength
        }
        return Result(raw / SEEDS, smoothed / SEEDS, distanceError / SEEDS)
    }

    @Test
    fun 平滑化後の真の経路からのずれと距離の誤差が目安を超えない() {
        val table = StringBuilder("条件                         生のずれ  平滑化後  距離の誤差\n")
        val failures = mutableListOf<String>()
        for ((case, limit) in LIMITS) {
            val result = measure(case)
            table.append(String.format("%-28s %7.2fm %8.2fm %9.1f%%\n", case, result.rawRms, result.smoothedRms, 100 * result.distanceError))
            if (result.smoothedRms > limit.first) failures += "$case: ずれ ${"%.2f".format(result.smoothedRms)}m > ${limit.first}m"
            if (result.distanceError > limit.second) failures += "$case: 距離の誤差 ${"%.1f".format(100 * result.distanceError)}% > ${100 * limit.second}%"
        }
        println(table)
        System.getProperty("smoother.benchmark.out")?.let { java.io.File(it).writeText(table.toString()) }
        assertTrue(failures.joinToString("\n", postfix = "\n") + table, failures.isEmpty())
    }

    private companion object {
        const val SEEDS = 30

        private fun cases(mode: MovementMode, speed: Double, interval: Long) =
            listOf(false, true).flatMap { outliers -> listOf(true, false).map { doppler -> Case(mode, speed, interval, outliers, doppler) } }

        /**
         * 条件ごとの目安（平滑化後のずれ m、距離の誤差の割合）
         *
         * 作ったときの値（括弧内）に約 15% の余裕を足したもの。並びは [cases] の順（跳びなし・あり × 速度あり・なし）。
         * 「main」は、この平滑化の見直し（σ = accuracy ÷ 1.515・衛星の状態・ゲーティング）の前の値（同じ条件で測った）。
         */
        val LIMITS: List<Pair<Case, Pair<Double, Double>>> =
            (cases(MovementMode.WALKING, 1.4, 5_000L) + cases(MovementMode.BICYCLE, 5.0, 3_000L) + cases(MovementMode.VEHICLE, 10.0, 3_000L))
                .zip(
                    listOf(
                        7.6 to 0.013,  // 徒歩   (6.60m, 0.9%)  main: 6.13m, 1.1%
                        8.7 to 0.013,  //        (7.54m, 1.0%)  main: 7.38m, 1.1%
                        7.6 to 0.013,  //        (6.58m, 0.9%)  main: 6.59m, 1.1%
                        8.8 to 0.013,  //        (7.68m, 1.0%)  main: 8.27m, 1.1%
                        7.9 to 0.020,  // 自転車 (6.87m, 1.7%)  main: 6.65m, 1.8%
                        9.1 to 0.040,  //        (7.94m, 3.5%)  main: 8.36m, 4.3%
                        7.9 to 0.022,  //        (6.86m, 1.9%)  main: 7.17m, 2.1%
                        9.3 to 0.041,  //        (8.11m, 3.6%)  main: 9.05m, 4.4%
                        8.8 to 0.025,  // 車     (7.67m, 2.2%)  main: 7.91m, 2.4%
                        10.5 to 0.058, //        (9.11m, 5.0%)  main: 10.20m, 6.3%
                        9.2 to 0.028,  //        (8.04m, 2.4%)  main: 8.69m, 2.6%
                        11.3 to 0.056  //        (9.82m, 4.9%)  main: 11.04m, 6.2%
                    )
                )
    }
}
