package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.data.local.CarLinkEntity
import com.harugon.trode.timeline.CarLinks
import com.harugon.trode.timeline.TimelineDay
import java.time.LocalDate

/**
 * 車か電車かの手がかりが届いているか（1日分）
 *
 * @property links Android Auto につながった回数（短い切断はつないで数える）
 * @property linkedMs つながっていた時間の合計
 * @property vehicle 行動認識が「乗り物」とした回数
 * @property road 行動認識に「道路の乗り物」が付いていた回数（公式の説明にない種類。届かない端末では 0）
 * @property rail 行動認識に「鉄道」が付いていた回数（同上）
 */
data class VehicleSignals(
    val date: LocalDate,
    val links: Int,
    val linkedMs: Long,
    val vehicle: Int,
    val road: Int,
    val rail: Int,
    val failed: Boolean = false
) {
    companion object {
        /** 読み込みに失敗したとき */
        fun failed(date: LocalDate) = VehicleSignals(date, 0, 0, 0, 0, 0, failed = true)

        fun of(date: LocalDate, day: TimelineDay, activities: List<ActivityEntity>, links: List<CarLinkEntity>): VehicleSignals {
            val spans = CarLinks(links).spans
            fun having(detail: String) = activities.count { it.top3Json?.contains("\"$detail\"") == true }
            return VehicleSignals(
                date = date,
                links = spans.size,
                linkedMs = spans.sumOf { (minOf(it.last, day.end) - maxOf(it.first, day.start)).coerceAtLeast(0) },
                vehicle = activities.count { it.mostType == ActivityEntity.TYPE_IN_VEHICLE },
                road = having(ActivityEntity.DETAIL_ROAD_VEHICLE),
                rail = having(ActivityEntity.DETAIL_RAIL_VEHICLE)
            )
        }
    }
}
