package com.harugon.trode.timeline

import java.util.Random

/** 鉄道のテストで使う、線路に沿った移動（位置の揺れを足す） */
internal object RailFixtures {
    /** 読み込みに時間がかかるので、テストの間で使い回す */
    val network: RailNetwork by lazy { RailNetwork.load() }

    /** 乗る区間 */
    class Ride(val line: String, val operator: String, val from: String, val to: String)

    fun line(name: String, operator: String): Int =
        network.lines.single { it.name == name && it.operator == operator }.id

    fun station(line: Int, name: String): Int = network.edgesOf(line)
        .flatMap { listOf(network.startOf(it), network.endOf(it)) }.first { network.stationName(it) == name }

    /** 乗った駅間（路線の長さに数えるもの） */
    fun edges(ride: Ride): Set<Int> {
        val line = line(ride.line, ride.operator)
        return checkNotNull(network.route(station(line, ride.from), station(line, ride.to), 2_000_000.0, line)).edges.filter { it >= 0 }.flatMap { network.counted(line, it).asIterable() }.toSet()
    }

    /** [ride] の線路に沿った点（経度・緯度） */
    private fun points(ride: Ride, random: Random): List<Pair<Double, Double>> {
        val line = line(ride.line, ride.operator)
        val route = checkNotNull(network.route(station(line, ride.from), station(line, ride.to), 2_000_000.0, line))
        return route.edges.flatMapIndexed { i, edge ->
            if (edge < 0) return@flatMapIndexed emptyList()
            val shape = network.shape(edge).toList().chunked(2) { it[0] to it[1] }
            val forward = if (network.startOf(edge) == route.nodes[i]) shape else shape.asReversed()
            // 線路の曲がり角だけでは粗いので、間を埋める
            forward.zipWithNext().flatMap { (a, b) ->
                val steps = (GeoMath.distance(a.second, a.first, b.second, b.first) / 60).toInt().coerceAtLeast(1)
                (0 until steps).map { s -> a.first + (b.first - a.first) * s / steps to a.second + (b.second - a.second) * s / steps }
            } + forward.last()
        }.map { (lon, lat) -> lon + random.nextGaussian() * 6 / 91_000 to lat + random.nextGaussian() * 6 / 111_000 }
    }

    /**
     * 1日分の移動
     *
     * @param trips 移動ごとの始まりの時刻と、乗る区間（続けて乗るもの）
     * @param hidden 両端しか位置が取れていない（地下鉄）
     */
    fun day(vararg trips: Pair<Long, List<Ride>>, kmh: Double = 45.0, hidden: Boolean = false): MovementLines.Day {
        val paths = mutableListOf<MovementPath>()
        val vehicles = trips.map { (start, rides) ->
            val points = rides.flatMap { points(it, Random(7)) }
            val meters = points.zipWithNext { a, b -> GeoMath.distance(a.second, a.first, b.second, b.first) }.sum()
            val end = start + (meters / 1_000 / kmh * 3_600_000).toLong()
            if (!hidden) paths += MovementPath(MovementMode.VEHICLE, points.flatMap { listOf(it.first, it.second) }.toDoubleArray(), start, end)
            MovementLines.VehicleTrip(start, end, meters, points.first().second, points.first().first, points.last().second, points.last().first, airborne = false)
        }
        return MovementLines.Day(paths, vehicles)
    }

    fun matches(day: MovementLines.Day, kinds: VehicleKinds = VehicleKinds(emptyList(), emptyList(), emptyList())): List<RailTripMatch> =
        RailTripMatch.of(day, RailMatcher(network), kinds, java.time.ZoneId.of("Asia/Tokyo"))
}
