package com.harugon.trode.ui.replay

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.TimelineItem

/** リプレイのカメラのテストで使う、1日の記録 */
internal object ReplayTestData {
    const val MINUTE = 60_000L
    const val HOUR = 60 * MINUTE

    /** 緯度 0.001 度はおよそ 111m */
    const val LAT_STEP_111M = 0.001

    fun point(t: Long, lat: Double, lng: Double = 139.0) = LocationEntity(
        fixTime = t, receivedAt = t, savedAt = t,
        latitude = lat, longitude = lng, accuracy = 5f, provider = "GPS"
    )

    fun visit(start: Long, end: Long, lat: Double = 35.0, lng: Double = 139.0) = TimelineItem(
        kind = TimelineItem.Kind.VISIT, startTime = start, endTime = end,
        centerLatitude = lat, centerLongitude = lng, placeName = "場所$lat"
    )

    /** 北へまっすぐ進む移動（1分ごとに点） */
    fun tripNorth(
        start: Long,
        end: Long,
        fromLat: Double,
        toLat: Double,
        mode: MovementMode? = MovementMode.WALKING,
        vehicleKind: VehicleKind? = null,
        averageSpeedKmh: Double? = null
    ): TimelineItem {
        val count = ((end - start) / MINUTE).toInt().coerceAtLeast(1)
        val points = (0..count).map { i ->
            val f = i.toDouble() / count
            point(start + (end - start) * i / count, fromLat + (toLat - fromLat) * f)
        }
        return TimelineItem(
            kind = TimelineItem.Kind.TRIP, startTime = start, endTime = end, mode = mode,
            vehicleKind = vehicleKind, averageSpeedKmh = averageSpeedKmh, locations = points,
            distanceMeters = (averageSpeedKmh ?: 0.0) * 1_000 * (end - start) / 3_600_000
        )
    }

    fun gap(start: Long, end: Long) = TimelineItem(kind = TimelineItem.Kind.GAP, startTime = start, endTime = end)

    /** 家に1時間 → 北へ30分歩く（約2.2km）→ カフェに1時間 */
    val day: List<TimelineItem> = listOf(
        visit(0, HOUR, lat = 35.0),
        tripNorth(HOUR, HOUR + 30 * MINUTE, 35.0, 35.02),
        visit(HOUR + 30 * MINUTE, 2 * HOUR + 30 * MINUTE, lat = 35.02)
    )

    /** 縦長の電話の全画面（見出し 72dp・操作カード 180dp） */
    val phone = ReplayViewport(widthDp = 400.0, heightDp = 860.0, insets = ReplayInsets(top = 72.0, bottom = 180.0))
}
