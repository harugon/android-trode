package com.harugon.trode.ui.movie

import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.timeline.MovementPath
import java.time.Instant
import java.time.ZoneId
import kotlin.math.*

internal const val SIZE = 720

// Web Mercator, north up, 512 logical pixels per tile at pixel ratio 1.
internal class MovieTrack private constructor(
    val lines: FloatArray, val ends: DoubleArray, val dates: List<String>,
    val latitude: Double, val longitude: Double, val zoom: Double
) {
    fun segment(meters: Double): Int {
        val index = ends.binarySearch(meters)
        return (if (index >= 0) index else index.inv()).coerceAtMost(ends.lastIndex)
    }

    companion object {
        fun build(paths: List<MovementPath>, zone: ZoneId): MovieTrack? {
            val sorted = paths.sortedBy { it.startTime }
            val count = sorted.sumOf { (it.size - 1).coerceAtLeast(0) }
            val ends = DoubleArray(count)
            val dates = ArrayList<String>(count)
            val lines = FloatArray(count * 4)
            var west = 1.0
            var east = 0.0
            var pacificWest = 1.5
            var pacificEast = 0.5
            var north = 1.0
            var south = 0.0
            fun x(lon: Double) = (lon + 180) / 360
            fun y(lat: Double) = (1 - asinh(tan(Math.toRadians(lat.coerceIn(-85.05, 85.05)))) / PI) / 2
            for (path in sorted) for (i in 0 until path.size) {
                val u = x(path.longitude(i))
                val v = y(path.latitude(i))
                west = min(west, u)
                east = max(east, u)
                val pacific = if (u < 0.5) u + 1.0 else u
                pacificWest = min(pacificWest, pacific)
                pacificEast = max(pacificEast, pacific)
                north = min(north, v)
                south = max(south, v)
            }
            // 日付変更線の両側に分割された経路を、隣り合う地図タイル上に描く。
            // 半周を超える広域表示では本初子午線をまたぐ線を分断しないよう通常の範囲を使う。
            val pacificView = east - west > 0.5 && pacificEast - pacificWest <= 0.5
            if (pacificView) {
                west = pacificWest
                east = pacificEast
            }
            fun tileX(lon: Double) = x(lon) + if (pacificView && lon < 0) 1.0 else 0.0
            val cx = (west + east) / 2
            val cy = (north + south) / 2
            val zoom = log2(0.74 * SIZE / (512 * max(east - west, south - north))).coerceIn(0.0, 16.0)
            val scale = 512 * 2.0.pow(zoom)
            var meters = 0.0
            for (path in sorted) {
                val date = Instant.ofEpochMilli(path.startTime).atZone(zone).toLocalDate().toString()
                for (i in 1 until path.size) {
                    val step = GeoMath.distance(path.latitude(i-1), path.longitude(i-1), path.latitude(i), path.longitude(i))
                    if (step <= 0 || !step.isFinite()) continue
                    val offset = dates.size * 4
                    for (j in 0..1) {
                        lines[offset + j*2] = (SIZE/2 + (tileX(path.longitude(i-1+j)) - cx) * scale).toFloat()
                        lines[offset + j*2+1] = (SIZE/2 + (y(path.latitude(i-1+j)) - cy) * scale).toFloat()
                    }
                    meters += step
                    ends[dates.size] = meters
                    dates.add(date)
                }
            }
            if (dates.isEmpty()) return null
            return MovieTrack(lines, ends.copyOf(dates.size), dates,
                Math.toDegrees(atan(sinh(PI * (1 - 2 * cy)))), (cx % 1.0) * 360 - 180, zoom)
        }
    }
}
