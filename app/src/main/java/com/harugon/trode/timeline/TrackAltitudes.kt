package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity

/**
 * 移動の点の高さ（グラフ・GPX に出す値）を選ぶ
 *
 * 海面からの高さ（[LocationEntity.mslAltitude]）を使う。GPS の楕円体からの高さ（[LocationEntity.altitude]）は、
 * 日本では海面からの高さより 30〜40m ほど大きい。
 * - 海面からの高さのない点（海面からの高さを残し始める前の点・換算できなかった点）は、同じ移動で両方の分かる点の
 *   差（ジオイドの高さ。数十 km では 1〜2m しか変わらない）の中央値を楕円体からの高さから引いて求める
 *   （移動の途中で値が 30m 以上跳ばないようにする）
 * - 移動の中に両方の分かる点が1つもなければ、楕円体からの高さをそのまま使う（これまでの記録の見え方は変えない）
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object TrackAltitudes {

    /**
     * [points] の各点の高さ（メートル。高度の分からない点は null。[points] と同じ順・同じ数）
     */
    fun of(points: List<LocationEntity>): List<Double?> {
        val separations = points.mapNotNull { p ->
            val ellipsoid = p.altitude ?: return@mapNotNull null
            p.mslAltitude?.let { ellipsoid - it }
        }
        // 両方の分かる点がない（海面からの高さを残す前の移動）: 楕円体からの高さのまま
        if (separations.isEmpty()) return points.map { it.mslAltitude ?: it.altitude }
        val separation = median(separations)
        return points.map { p -> p.mslAltitude ?: p.altitude?.let { it - separation } }
    }

    private fun median(values: List<Double>): Double {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
    }
}
