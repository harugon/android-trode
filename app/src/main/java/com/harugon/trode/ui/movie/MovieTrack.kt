package com.harugon.trode.ui.movie

import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.timeline.MovementPath
import com.harugon.trode.timeline.MovementMode
import java.time.Instant
import java.time.ZoneId
import kotlin.math.*

internal const val SIZE = 720

internal data class MovieArea(val name: String, val region: String)
internal data class MovieLeg(val date: String, val mode: MovementMode, val area: MovieArea?)

/** 緯度を、世界の上端 0・下端 1 の Web Mercator の位置にする */
private fun mercatorY(lat: Double) = (1 - asinh(tan(Math.toRadians(lat.coerceIn(-85.05, 85.05)))) / PI) / 2

private fun mercatorLatitude(y: Double) = Math.toDegrees(atan(sinh(PI * (1 - 2 * y))))

/** 動画の画面のうち、世界の上下の端の内側に入る部分（動画の画素。[latitude] はその中心） */
internal class MapSlice(val top: Int, val height: Int, val latitude: Double)

// Web Mercator, north up, 512 logical pixels per tile at pixel ratio 1.
internal class MovieTrack private constructor(
    val lines: FloatArray, val ends: DoubleArray, val legs: List<MovieLeg>,
    val format: MovieFormat, val regions: Map<String, Int>,
    val latitude: Double, val longitude: Double, val zoom: Double, range: MovieRange
) {
    /** カメラが寄ってよい倍率（1 なら寄らない） */
    val maxCamera: Float = 2.0.pow(range.maxZoom(latitude) - zoom).coerceAtLeast(1.0).toFloat()

    val dates get() = legs.map { it.date }
    val days = legs.mapTo(mutableSetOf()) { it.date }.size
    fun segment(meters: Double): Int {
        val index = ends.binarySearch(meters)
        return (if (index >= 0) index else index.inv()).coerceAtMost(ends.lastIndex)
    }


    /**
     * 地図を描く範囲。東西に長い旅を縦長の動画にすると、画面が世界の上下の外まで広がる。MapLibre は世界の外を
     * 見せないようにカメラを動かすので、そのまま頼むと地図と軌跡がずれる。世界の内側だけを頼む。
     */
    fun mapSlice(): MapSlice {
        val world = 512 * 1.5 * 2.0.pow(zoom)
        val start = mercatorY(latitude) * world - format.videoHeight / 2.0
        val top = ceil(max(0.0, -start)).toInt()
        val bottom = floor(min(format.videoHeight.toDouble(), world - start)).toInt()
        if (top == 0 && bottom == format.videoHeight) return MapSlice(0, bottom, latitude)
        return MapSlice(top, bottom - top, mercatorLatitude((start + (top + bottom) / 2.0) / world))
    }

    companion object {
        fun build(paths: List<MovementPath>, zone: ZoneId,
                  format: MovieFormat = MovieFormat.SQUARE,
                  range: MovieRange = MovieRange.ROUTE,
                  locate: (Double, Double) -> MovieArea? = { _, _ -> null }): MovieTrack? {
            val sorted = paths.sortedBy { it.startTime }
            val count = sorted.sumOf { (it.size - 1).coerceAtLeast(0) }
            val ends = DoubleArray(count)
            val legs = ArrayList<MovieLeg>(count)
            val regions = mutableMapOf<String, MutableSet<String>>()
            val width = format.width
            val height = format.height
            val lines = FloatArray(count * 4)
            var west = 1.0
            var east = 0.0
            var north = 1.0
            var south = 0.0
            fun x(lon: Double) = (lon + 180) / 360
            for (path in sorted) for (i in 0 until path.size) {
                val u = x(path.longitude(i))
                val v = mercatorY(path.latitude(i))
                west = min(west, u)
                east = max(east, u)
                north = min(north, v)
                south = max(south, v)
            }
            // 半周を超えたときだけ共通の経度計算で日付変更線の両側を含む最短の範囲を探す。
            if (east - west > 0.5) {
                val span = GeoMath.longitudeSpan(buildList {
                    for (path in sorted) for (i in 0 until path.size) add(path.longitude(i))
                })
                west = x(span.start)
                east = x(span.endInclusive)
            }
            val center = (west + east) * 180 - 180
            fun offsetX(lon: Double) = GeoMath.longitudeDelta(center, lon) / 360
            val cy = (north + south) / 2
            val zoom = log2(min(0.74 * width / (east - west), (height - 248.0) / (south - north)) / 512).coerceIn(0.0, min(16.0, range.maxZoom(mercatorLatitude(cy))))
            val scale = 512 * 2.0.pow(zoom)
            var meters = 0.0
            var nextLookup = 0.0
            val interval = max(250.0, count / 4.0)
            for (path in sorted) {
                var leg: MovieLeg? = null
                val date = Instant.ofEpochMilli(path.startTime).atZone(zone).toLocalDate().toString()
                for (i in 1 until path.size) {
                    val step = GeoMath.distance(path.latitude(i-1), path.longitude(i-1), path.latitude(i), path.longitude(i))
                    if (step <= 0 || !step.isFinite()) continue
                    if (leg == null || meters >= nextLookup) {
                        val area = if (path.airborne) null else locate(path.latitude(i-1), path.longitude(i-1))
                        if (area != null) regions.getOrPut(area.region) { mutableSetOf() }.add(date)
                        leg = MovieLeg(date, path.mode, area)
                        nextLookup = meters + interval
                    }
                    val offset = legs.size * 4
                    for (j in 0..1) {
                        lines[offset + j*2] = (width/2 + offsetX(path.longitude(i-1+j)) * scale).toFloat()
                        lines[offset + j*2+1] = (height/2 + (mercatorY(path.latitude(i-1+j)) - cy) * scale).toFloat()
                    }
                    meters += step
                    ends[legs.size] = meters
                    legs.add(leg)
                }
            }
            if (legs.isEmpty()) return null
            return MovieTrack(lines, ends.copyOf(legs.size), legs, format, regions.mapValues { it.value.size },
                mercatorLatitude(cy), GeoMath.normalizeLongitude(center), zoom, range)
        }
    }
}
