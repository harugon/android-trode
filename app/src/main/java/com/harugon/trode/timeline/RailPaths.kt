package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import java.util.Locale

/**
 * 線路に乗せた経路（RailPathMatcher の結果）の保存と、表示する点への当てはめ
 *
 * 保存は trip_routes.path（文字列）。1行が1点で「時刻,緯度,経度,種類」（種類は 1 が測った点、0 が線路の曲がり目に足した点）、
 * ひと続きの間は空行で区切る。緯度・経度は小数6桁（約0.1m）。
 */
object RailPaths {

    fun encode(runs: List<List<RailPathPoint>>): String = runs.joinToString("\n\n") { run ->
        run.joinToString("\n") { p ->
            String.format(Locale.US, "%d,%.6f,%.6f,%d", p.time, p.latitude, p.longitude, if (p.isRecorded) 1 else 0)
        }
    }

    /** 保存した文字列を読む（読めない行があれば、壊れているとみなして null） */
    fun decode(text: String): List<List<RailPathPoint>>? {
        if (text.isBlank()) return null
        val runs = text.split("\n\n").map { block ->
            block.lines().filter { it.isNotBlank() }.map { line ->
                val fields = line.split(',')
                if (fields.size != 4) return null
                RailPathPoint(
                    time = fields[0].toLongOrNull() ?: return null,
                    latitude = fields[1].toDoubleOrNull() ?: return null,
                    longitude = fields[2].toDoubleOrNull() ?: return null,
                    isRecorded = fields[3] == "1"
                )
            }
        }.filter { it.isNotEmpty() }
        return runs.ifEmpty { null }
    }

    /**
     * 移動の点 [points]（時刻順）のうち、線路に乗せたひと続きの時刻の範囲にある点を、線路に乗せた点で置き換える
     *
     * 測った点は、同じ時刻の点の位置だけを線路の上に移す（精度・速度・高さなどはそのまま）。
     * 線路の曲がり目に足した点は、直前の点の値を引き継いで位置と時刻だけを変える。
     * タイムラインを組み直して移動の境目がずれても崩れないよう、移動の時刻の範囲の外の点は使わない。
     *
     * @return 置き換えた点（置き換える範囲がなければ [points] のまま）
     */
    fun apply(points: List<LocationEntity>, runs: List<List<RailPathPoint>>): List<LocationEntity> {
        if (points.isEmpty()) return points
        val first = points.first().fixTime
        val last = points.last().fixTime
        val ranges = runs.mapNotNull { run ->
            val inside = run.filter { it.time in first..last }
            if (inside.size < 2) null else inside
        }
        if (ranges.isEmpty()) return points
        val byTime = points.associateBy { it.fixTime }
        val out = ArrayList<LocationEntity>(points.size + ranges.sumOf { it.size })
        var next = 0
        for (run in ranges.sortedBy { it.first().time }) {
            val start = run.first().time
            val end = run.last().time
            // ひと続きより前の点はそのまま
            while (next < points.size && points[next].fixTime < start) out += points[next++]
            var previous = out.lastOrNull() ?: points[next.coerceAtMost(points.lastIndex)]
            for (p in run) {
                val recorded = if (p.isRecorded) byTime[p.time] else null
                out += recorded?.copy(latitude = p.latitude, longitude = p.longitude)
                    ?: previous.copy(rawId = 0, latitude = p.latitude, longitude = p.longitude, fixTime = p.time)
                previous = recorded ?: previous
            }
            // ひと続きの範囲の点は置き換え済み
            while (next < points.size && points[next].fixTime <= end) next++
        }
        while (next < points.size) out += points[next++]
        return out
    }
}
