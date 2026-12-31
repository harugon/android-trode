package com.harugon.trode.timeline

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.i18n.txt
import kotlin.math.cos
import kotlin.math.hypot

/**
 * 地図に重ねて描く1本の実測経路。経度・緯度を交互に並べる（GeoJSON と同じ順）。
 *
 * @property startTime その経路のもとになった移動の始まり（移動の途中で経路が切れていても、移動全体の時刻）
 * @property airborne 飛行機での移動か、位置の跳びか（その場所を通ったとは言えないので「ここに来た」「通過した」に数えない）
 * @property craft 飛行機・船での移動なら、その乗り物
 * @property isModeCorrected 手段を手で直した移動か（取り込み元の種類を、名前や鉄道の判定に使わない）
 */
class MovementPath(
    val mode: MovementMode,
    val coordinates: DoubleArray,
    val startTime: Long = 0,
    val endTime: Long = 0,
    val airborne: Boolean = false,
    val craft: VehicleKind? = null,
    val isModeCorrected: Boolean = false
) {
    val size get() = coordinates.size / 2
    fun longitude(i: Int) = coordinates[2 * i]
    fun latitude(i: Int) = coordinates[2 * i + 1]

    /** 同じ移動の、点を間引いた・一部を切り出した経路 */
    fun with(coordinates: DoubleArray) = MovementPath(mode, coordinates, startTime, endTime, airborne, craft, isModeCorrected)
}

/** 期間・移動手段で選んだ経路と、その経路があった日数（線の濃さを決める）。 */
class MovementLineSet(val paths: List<MovementPath>, val days: Int) {
    val isEmpty get() = paths.isEmpty()
}

enum class HeatFilter(@param:StringRes private val labelRes: Int, private vararg val modes: MovementMode) {
    ALL(R.string.all),
    FOOT(R.string.walking_and_running, MovementMode.WALKING, MovementMode.RUNNING),
    BIKE(R.string.cycling, MovementMode.BICYCLE),
    VEHICLE(R.string.car_and_train, MovementMode.VEHICLE);

    val label: String get() = txt(labelRes)

    internal fun includes(mode: MovementMode) = modes.isEmpty() || mode in modes
}

/**
 * 移動の地図に重ねる経路を、日ごとに作る。
 *
 * 実測した経路をそのまま薄い線で重ね、何度も通った道ほど線が重なって濃く見えるようにする。
 * （点をぼかしたヒートマップにすると、交差点や乗換駅が通った回数と関係なく濃くなるため）
 */
object MovementLines {
    /** 1日分の経路を間引くときの許容誤差（地図で拡大しても形が崩れない程度） */
    private const val DAY_TOLERANCE_METERS = 5.0

    /** 測位が飛んだとみなす距離。これより離れた点の間は線でつながない */
    private const val MAX_STEP_METERS = 100_000.0


    /**
     * 車・電車の移動の両端（鉄道の乗りつぶしで使う）
     *
     * 地下鉄のように位置がほとんど取れなかった移動は、[MovementPath] にならない。乗った駅と降りた駅を考えられるよう、両端だけを残す。
     */
    class VehicleTrip(
        val startTime: Long,
        val endTime: Long,
        val meters: Double,
        val startLatitude: Double,
        val startLongitude: Double,
        val endLatitude: Double,
        val endLongitude: Double,
        val airborne: Boolean,
        /** 途中で止まった場所（TripRoutes.findStops。間引いた経路からは分からないので、ここで求めておく） */
        val stops: List<Pair<Double, Double>> = emptyList(),
        val craft: VehicleKind? = null,
        val isModeCorrected: Boolean = false
    )

    /** キャッシュには間引いた経路だけを残す。 */
    class Day internal constructor(internal val paths: List<MovementPath>, internal val vehicles: List<VehicleTrip> = emptyList()) {
        /** 点の数（キャッシュの大きさに使う） */
        val size get() = paths.sumOf { it.size }
    }

    fun day(entries: List<TimelineEntry>): Day {
        val paths = mutableListOf<MovementPath>()
        val vehicles = mutableListOf<VehicleTrip>()
        for (entry in entries) {
            val trip = entry.segment as? TripSegment ?: continue
            // 飛行機かどうかは、タイムライン・統計と同じ値で決める。速さだけでは決めない（リニアを除かないため）
            val airborne = trip.craft == VehicleKind.PLANE ||
                trip.correctedKind == null && Flights.isJump(trip.averageSpeedKmh, trip.distanceMeters)
            if (trip.mode == MovementMode.VEHICLE && trip.points.size >= 2 && valid(trip.points.first()) && valid(trip.points.last())) {
                val a = trip.points.first()
                val b = trip.points.last()
                vehicles += VehicleTrip(trip.startTime, trip.endTime, trip.distanceMeters, a.latitude, a.longitude, b.latitude, b.longitude, airborne, TripRoutes.findStops(trip.points), trip.craft, trip.isCorrected)
            }
            // 地下と地上の移動をまとめた経路では、空白の前後の実測部分だけを残す。
            if (trip.inference == TripInference.UNDERGROUND && trip.inferredSpans.isEmpty()) continue
            var run = mutableListOf<DoubleArray>()
            fun flush() {
                if (run.size >= 2) {
                    // 日付変更線で両側に境界点を補い、描ける線は捨てない。
                    for (part in GeoMath.splitAtDateline(run.map { it[1] to it[0] })) {
                        val kept = simplify(part.map { doubleArrayOf(it.second, it.first) }, DAY_TOLERANCE_METERS)
                        paths += MovementPath(
                            trip.mode, DoubleArray(kept.size * 2) { kept[it / 2][it % 2] }, trip.startTime, trip.endTime, airborne, trip.craft, trip.isCorrected
                        )
                    }
                }
                run = mutableListOf()
            }
            for (i in 1 until trip.points.size) {
                val a = trip.points[i - 1]
                val b = trip.points[i]
                if (isPositionGap(a, b) || b.fixTime <= a.fixTime || !valid(a) || !valid(b)) { flush(); continue }
                // 日付の境目を描くために補った前日・翌日の点は、その日に入る部分だけを使う。
                val start = maxOf(a.fixTime, trip.startTime)
                val end = minOf(b.fixTime, trip.endTime)
                if (end <= start) { flush(); continue }
                val distance = GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude)
                if (!distance.isFinite() || distance > MAX_STEP_METERS) { flush(); continue }
                val from = at(a, b, start)
                val to = at(a, b, end)
                val last = run.lastOrNull()
                if (last == null || last[0] != from[0] || last[1] != from[1]) {
                    if (last != null) flush()
                    run += from
                }
                run += to
            }
            flush()
        }
        return Day(paths, vehicles)
    }

    /**
     * 期間の日から、手段で選んだ経路を集める。点が [limit] を超えるときは、許容誤差を広げて間引き直す
     * （広域を見る地図では、細かい曲がりは見えないので形はほとんど変わらない）。
     */
    fun lines(days: List<Day>, filter: HeatFilter, limit: Int = 200_000): MovementLineSet {
        require(limit >= 2)
        var count = 0
        val chosen = mutableListOf<MovementPath>()
        for (day in days) {
            val paths = day.paths.filter { filter.includes(it.mode) }
            if (paths.isNotEmpty()) { count++; chosen += paths }
        }
        var paths: List<MovementPath> = chosen
        var tolerance = DAY_TOLERANCE_METERS * 2
        while (paths.sumOf { it.size } > limit && tolerance <= 5_000) {
            paths = chosen.map { path ->
                val points = List(path.size) { doubleArrayOf(path.longitude(it), path.latitude(it)) }
                val kept = simplify(points, tolerance)
                path.with(DoubleArray(kept.size * 2) { kept[it / 2][it % 2] })
            }
            tolerance *= 2
        }
        // それでも多すぎるときは、新しい日から順に入るだけ描く（日は新しい順に並んでいる）。
        var total = 0
        val fitted = paths.takeWhile { total += it.size; total <= limit }
        return MovementLineSet(fitted, count)
    }

    private fun valid(p: LocationEntity) = p.isAdopted && p.latitude in -90.0..90.0 && p.longitude in -180.0..180.0

    private fun at(a: LocationEntity, b: LocationEntity, time: Long): DoubleArray {
        // 端はそのままの値を使う（計算の誤差で、続く区間の始点と食い違わないように）
        if (time == a.fixTime) return doubleArrayOf(a.longitude, a.latitude)
        if (time == b.fixTime) return doubleArrayOf(b.longitude, b.latitude)
        val t = (time - a.fixTime).toDouble() / (b.fixTime - a.fixTime)
        return doubleArrayOf(GeoMath.interpolateLongitude(a.longitude, b.longitude, t), a.latitude + (b.latitude - a.latitude) * t)
    }

    /** Douglas-Peucker。経度・緯度を、その線の緯度で近似したメートルに直して比べる。 */
    internal fun simplify(points: List<DoubleArray>, toleranceMeters: Double): List<DoubleArray> {
        if (points.size <= 2) return points
        val metersPerDegree = 111_195.0
        val xScale = metersPerDegree * cos(Math.toRadians(points[0][1])).coerceAtLeast(0.01)
        val keep = BooleanArray(points.size).also { it[0] = true; it[points.size - 1] = true }
        val stack = ArrayDeque<IntArray>().apply { add(intArrayOf(0, points.size - 1)) }
        while (stack.isNotEmpty()) {
            val (first, last) = stack.removeLast()
            val ax = points[first][0] * xScale; val ay = points[first][1] * metersPerDegree
            val bx = points[last][0] * xScale; val by = points[last][1] * metersPerDegree
            val dx = bx - ax; val dy = by - ay
            val length = dx * dx + dy * dy
            var farthest = -1
            var max = toleranceMeters
            for (i in first + 1 until last) {
                val px = points[i][0] * xScale; val py = points[i][1] * metersPerDegree
                val t = if (length == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / length).coerceIn(0.0, 1.0)
                val d = hypot(px - (ax + dx * t), py - (ay + dy * t))
                if (d > max) { max = d; farthest = i }
            }
            if (farthest > 0) {
                keep[farthest] = true
                stack += intArrayOf(first, farthest)
                stack += intArrayOf(farthest, last)
            }
        }
        return points.filterIndexed { i, _ -> keep[i] }
    }
}
