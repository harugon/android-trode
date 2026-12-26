package com.harugon.trode.simulation

import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.service.filter.LocationFix
import com.harugon.trode.service.filter.StorageFilter
import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.tracker.TrackingConfig
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 位置情報シミュレーター
 *
 * 実際のGPS誤差の性質を再現した測位列を作り、アプリと同じ保存時の判定（StorageFilter）を通す。
 *
 * 誤差モデル:
 * - 誤差は時間的に相関する（AR(1)過程）。屋外は約30秒、屋内Wi-Fi測位は約2分、同じ方向へずれ続ける
 * - 報告される精度（accuracy）は誤差の標準偏差の約1.5倍（68%円の半径に相当）
 * - 屋内ではときどき 150〜250m 跳ぶ（Wi-Fi・GPSの誤測位）
 * - ビルの谷間では、精度は良いと報告されたまま数点続けて跳ぶ（マルチパス）
 * - 地下ではGPSが取れず、精度1〜2kmの基地局測位だけが届く（届かない長いトンネルもある）
 * - 地下鉄の駅に停車中は、駅のWi-Fiで精度の良い測位がときどき取れる
 * - 地下駐車場などの地下にいる間（[Leg.Stay] の depthM > 0）は測位が何も残らない
 * - 地上でも、省電力などで位置の取得が止まった区間（[Leg.Move] の fixes = false）は測位が何も残らない
 *
 * 記録頻度はアプリの取得制御をまねる:
 * 静止中60秒 / 動き出し直後2分間は5秒（プローブ） / 徒歩・自転車・車/電車は TrackingConfig の間隔 / 地下は粗い測位のみ60秒
 */
class GpsSimulator(seed: Int = 42) {

    data class LatLon(val lat: Double, val lon: Double)

    /** 測位環境 */
    enum class Env(
        val sigmaM: Double,
        val tauSec: Double,
        val hasDoppler: Boolean,
        val jumpProbability: Double
    ) {
        /** 屋内（Wi-Fi測位中心）。誤差が大きく長く続き、速度は取れない */
        INDOOR(14.0, 120.0, false, 0.03),
        /** 市街地の屋外 */
        URBAN(6.0, 30.0, true, 0.0),
        /** 電車の車内 */
        TRAIN(7.0, 25.0, true, 0.0)
    }

    /** 1区間の真の行動 */
    sealed class Leg {
        data class Stay(
            val name: String,
            val at: LatLon,
            val minutes: Int,
            val env: Env = Env.INDOOR,
            /** 地上からの深さ（m）。0 より大きければ地下（地下駐車場など）で、GPSは届かない */
            val depthM: Double = 0.0
        ) : Leg()
        data class Move(
            /** "WALK" / "BIKE" / "CAR" / "TRAIN" */
            val mode: String,
            val path: List<LatLon>,
            val speedMps: Double,
            val env: Env,
            /** 途中の頂点（駅など）での停車秒数 */
            val dwellSec: Int = 0,
            /** この区間の何本目の辺の途中でマルチパスの跳びを起こすか（null なら起こさない） */
            val multipathAtEdge: Int? = null,
            /** false なら、この区間は位置の取得が止まっていた（省電力など）。行動認識だけが届く */
            val fixes: Boolean = true,
            /**
             * 区間の進み具合（時間の割合 0〜1）ごとの、区間の始まりからの高さ（m。下りは負）。
             * 気圧（SensorSimulator）にだけ使う
             */
            val elevationM: ((Double) -> Double)? = null
        ) : Leg()
        /** 地下鉄・トンネル（GPSが届かない区間） */
        data class Subway(
            val path: List<LatLon>,
            val speedMps: Double,
            val dwellSec: Int = 30,
            /** 基地局測位が届くか（圏外の長いトンネルでは届かない） */
            val coarseFixes: Boolean = true,
            /** 途中の駅に停車中、駅のWi-Fiで精度の良い測位が取れる確率（駅ごと） */
            val stationFixProbability: Double = 0.0
        ) : Leg()
    }

    /** シミュレーション結果 */
    data class Result(
        val locations: List<LocationEntity>,
        val activities: List<ActivityEntity>,
        val truth: List<Pair<Long, LatLon>>,
        val truthDistanceM: Double,
        val legs: List<Pair<Leg, LongRange>>
    )

    private val random = Random(seed)
    private var noiseE = 0.0
    private var noiseN = 0.0
    private var lastNoiseTime = 0L

    fun run(startTime: Long, legs: List<Leg>): Result {
        val locations = mutableListOf<LocationEntity>()
        val activities = mutableListOf<ActivityEntity>()
        val truth = mutableListOf<Pair<Long, LatLon>>()
        val legRanges = mutableListOf<Pair<Leg, LongRange>>()
        var lastAdopted: LocationEntity? = null
        var truthDistance = 0.0
        var t = startTime

        fun record(time: Long, at: LatLon, env: Env, trueSpeed: Double, arType: String, forced: Pair<Double, Double>? = null, forcedAcc: Float? = null) {
            truth += time to at
            val (de, dn, acc) = noise(time, env, forced, forcedAcc)
            val metersPerDegLon = 111_320.0 * cos(Math.toRadians(at.lat))
            val fix = LocationFix(
                time = time,
                latitude = at.lat + dn / 111_320.0,
                longitude = at.lon + de / metersPerDegLon,
                accuracy = acc,
                speed = if (env.hasDoppler) (trueSpeed + gaussian() * 0.3).coerceAtLeast(0.0).toFloat() else null
            )
            locations += adopt(fix, lastAdopted)?.also { if (it.isAdopted) lastAdopted = it } ?: return
            if (random.nextDouble() < 0.5) activities += arSample(time, arType)
        }

        for (leg in legs) {
            val legStart = t
            when (leg) {
                is Leg.Stay -> {
                    val end = t + leg.minutes * 60_000L
                    while (t < end) {
                        if (leg.depthM > 0) {
                            // 地下: 測位は残らない（行動認識だけ）
                            truth += t to leg.at
                            if (random.nextDouble() < 0.5) activities += arSample(t, ActivityEntity.TYPE_STILL)
                        } else {
                            record(t, leg.at, leg.env, 0.0, ActivityEntity.TYPE_STILL)
                        }
                        t += 60_000L
                    }
                }
                is Leg.Move -> {
                    val departure = t
                    val (arType, baseInterval) = when (leg.mode) {
                        "TRAIN", "CAR" -> ActivityEntity.TYPE_IN_VEHICLE to TrackingConfig.INTERVAL_VEHICLE
                        "BIKE" -> ActivityEntity.TYPE_ON_BICYCLE to TrackingConfig.INTERVAL_BICYCLE
                        else -> ActivityEntity.TYPE_WALKING to TrackingConfig.INTERVAL_WALKING
                    }
                    var multipathLeft = 0
                    walkPath(leg.path, leg.speedMps, leg.dwellSec, t) { time, at, edge, moving ->
                        if (!leg.fixes) {
                            // 位置の取得が止まっている: 真の位置と行動認識（1分ごと）だけ
                            truth += time to at
                            if ((time - departure) % 60_000L == 0L && random.nextDouble() < 0.5) activities += arSample(time, arType)
                            return@walkPath
                        }
                        // 動き出し直後はプローブで5秒間隔、その後は通常の間隔
                        val interval = if (time - departure < 120_000L) 5_000L else baseInterval
                        if ((time - departure) % interval != 0L) return@walkPath
                        if (leg.multipathAtEdge == edge && multipathLeft == 0 && multipathDone.add(leg)) multipathLeft = 3
                        if (multipathLeft > 0) {
                            multipathLeft--
                            // 進行方向に対して横へ250m、精度は「良い」と報告される
                            record(time, at, leg.env, if (moving) leg.speedMps else 0.0, arType, forced = 0.0 to 250.0, forcedAcc = 12f)
                        } else {
                            record(time, at, leg.env, if (moving) leg.speedMps else 0.0, arType)
                        }
                    }.also { (endTime, distance) -> t = endTime; truthDistance += distance }
                }
                is Leg.Subway -> {
                    // 駅ごとに、停車中に駅のWi-Fiが届くかを決める
                    // （確率 0 のときは乱数を引かず、既存のシナリオの結果を変えない）
                    val stationFix = (0 until leg.path.size - 2).map {
                        leg.stationFixProbability > 0 && random.nextDouble() < leg.stationFixProbability
                    }
                    walkPath(leg.path, leg.speedMps, leg.dwellSec, t) { time, at, edge, moving ->
                        truth += time to at
                        if (!moving && stationFix[edge] && (time - t) % 10_000L == 0L) {
                            // 駅のWi-Fi測位: 精度 30〜60m（保存時の判定で採用される）
                            val metersPerDegLon = 111_320.0 * cos(Math.toRadians(at.lat))
                            val fix = LocationFix(
                                time = time,
                                latitude = at.lat + gaussian() * 20.0 / 111_320.0,
                                longitude = at.lon + gaussian() * 20.0 / metersPerDegLon,
                                accuracy = (30 + random.nextDouble() * 30).toFloat()
                            )
                            adopt(fix, lastAdopted)?.let { locations += it; if (it.isAdopted) lastAdopted = it }
                            return@walkPath
                        }
                        if ((time - t) % 60_000L != 0L) return@walkPath
                        if (!leg.coarseFixes) {
                            if (random.nextDouble() < 0.5) activities += arSample(time, ActivityEntity.TYPE_IN_VEHICLE)
                            return@walkPath
                        }
                        // 地下: GPSなし。基地局測位（誤差 数百m〜1km、精度1〜2km）だけが届く
                        val metersPerDegLon = 111_320.0 * cos(Math.toRadians(at.lat))
                        val fix = LocationFix(
                            time = time,
                            latitude = at.lat + gaussian() * 500.0 / 111_320.0,
                            longitude = at.lon + gaussian() * 500.0 / metersPerDegLon,
                            accuracy = (1000 + random.nextDouble() * 1000).toFloat()
                        )
                        adopt(fix, lastAdopted)?.let { locations += it }
                        if (random.nextDouble() < 0.5) activities += arSample(time, ActivityEntity.TYPE_IN_VEHICLE)
                    }.also { (endTime, distance) -> t = endTime; truthDistance += distance }
                }
            }
            legRanges += leg to (legStart until t)
        }
        return Result(locations, activities, truth, truthDistance, legRanges)
    }

    private val multipathDone = mutableSetOf<Leg>()

    /**
     * 経路を一定速度で進み、1秒ごとにコールバックする
     *
     * @return 終了時刻と経路長
     */
    private fun walkPath(
        path: List<LatLon>,
        speedMps: Double,
        dwellSec: Int,
        startTime: Long,
        onSecond: (time: Long, at: LatLon, edge: Int, moving: Boolean) -> Unit
    ): Pair<Long, Double> {
        var t = startTime
        var total = 0.0
        for (edge in 0 until path.size - 1) {
            val a = path[edge]
            val b = path[edge + 1]
            val length = GeoMath.distance(a.lat, a.lon, b.lat, b.lon)
            val seconds = (length / speedMps).toInt().coerceAtLeast(1)
            for (s in 0 until seconds) {
                val f = s.toDouble() / seconds
                onSecond(t, LatLon(a.lat + (b.lat - a.lat) * f, a.lon + (b.lon - a.lon) * f), edge, true)
                t += 1000L
            }
            total += length
            if (edge < path.size - 2) {
                repeat(dwellSec) { onSecond(t, b, edge, false); t += 1000L }
            }
        }
        return t to total
    }

    /**
     * 相関のある誤差（AR(1)）と報告精度、屋内の跳び
     */
    private fun noise(time: Long, env: Env, forced: Pair<Double, Double>?, forcedAcc: Float?): Triple<Double, Double, Float> {
        val dt = if (lastNoiseTime == 0L) 1e9 else (time - lastNoiseTime) / 1000.0
        lastNoiseTime = time
        val rho = exp(-dt / env.tauSec)
        val k = sqrt(1 - rho * rho) * env.sigmaM
        noiseE = rho * noiseE + k * gaussian()
        noiseN = rho * noiseN + k * gaussian()
        var acc = (env.sigmaM * 1.5 * (0.8 + random.nextDouble() * 0.5)).toFloat()
        var e = noiseE
        var n = noiseN

        if (forced != null) {
            e += forced.first
            n += forced.second
            acc = forcedAcc ?: acc
        } else if (random.nextDouble() < env.jumpProbability) {
            // 屋内の誤測位: 150〜250m の跳び（精度も悪くなる）
            val angle = random.nextDouble() * 2 * PI
            val d = 150 + random.nextDouble() * 100
            e += d * cos(angle)
            n += d * sin(angle)
            acc = (40 + random.nextDouble() * 30).toFloat()
        }
        return Triple(e, n, acc)
    }

    /**
     * アプリと同じ保存時の判定を通し、生データとして保存される LocationEntity を作る
     */
    private fun adopt(fix: LocationFix, lastAdopted: LocationEntity?): LocationEntity? {
        var result = filter.validate(fix, lastAdopted)
        StorageFilter.timestampProblem(fix.time, lastAdopted?.fixTime, fix.time)?.let {
            result = result.copy(isAdopted = false, rejectReason = it)
        }
        return LocationEntity(
            fixTime = fix.time,
            receivedAt = fix.time,
            savedAt = fix.time,
            latitude = fix.latitude,
            longitude = fix.longitude,
            accuracy = fix.accuracy,
            speed = fix.speed,
            provider = LocationEntity.PROVIDER_FUSED,
            isAdopted = result.isAdopted,
            rejectReason = result.rejectReason?.name
        )
    }

    private val filter = StorageFilter()

    private fun arSample(time: Long, type: String) = ActivityEntity(
        eventId = "sim",
        detectedAt = time,
        receivedAt = time,
        savedAt = time,
        mostType = type,
        mostConfidence = 70 + random.nextInt(25),
        source = ActivityEntity.SOURCE_AR_UPDATES
    )

    private fun gaussian(): Double {
        val u1 = random.nextDouble().coerceAtLeast(1e-12)
        return sqrt(-2.0 * ln(u1)) * cos(2 * PI * random.nextDouble())
    }
}
