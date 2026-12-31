package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.TimelineDayEntity
import com.harugon.trode.data.local.TimelineItemEntity

/**
 * 確定した日のタイムライン（スナップショット）と、エンジンの出力との相互変換
 *
 * 保存するのは「判定」（区間の境目・滞在先の場所・移動手段・距離）だけで、経路の形は保存しない。
 * 読むときは生の位置から経路を描き直す（TimelineEngine.tripPath）。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object TimelineSnapshot {

    /** 1日分のタイムラインを保存する形にする */
    fun toItems(dayStart: Long, entries: List<TimelineEntry>): List<TimelineItemEntity> = entries.map { entry ->
        when (val s = entry.segment) {
            is VisitSegment -> TimelineItemEntity(
                dayStart = dayStart,
                kind = TimelineItemEntity.KIND_VISIT,
                startTime = s.startTime,
                endTime = s.endTime,
                placeId = entry.place?.placeId,
                latitude = s.latitude,
                longitude = s.longitude,
                radiusMeters = s.radiusMeters
            )
            is TripSegment -> TimelineItemEntity(
                dayStart = dayStart,
                kind = TimelineItemEntity.KIND_TRIP,
                startTime = s.startTime,
                endTime = s.endTime,
                mode = s.mode.name,
                inference = s.inference?.name,
                distanceMeters = s.distanceMeters,
                medianSpeedMps = s.medianSpeedMps,
                maxSpeedMps = s.maxSpeedMps
            )
            is GapSegment -> TimelineItemEntity(
                dayStart = dayStart,
                kind = TimelineItemEntity.KIND_GAP,
                startTime = s.startTime,
                endTime = s.endTime
            )
        }
    }

    /** 作ったときの判定の設定（経路を描き直すときも同じ設定を使う） */
    fun paramsOf(day: TimelineDayEntity): TimelineParams =
        TimelineParams(day.stayMinDurationMs, day.maxAccuracyM, day.smoothing)

    /**
     * 保存した区間をタイムラインに戻す
     *
     * @param locations その日の前後の余裕を含めた採用済みの位置（経路の描き直しに使う）
     * @param places 場所の一覧（滞在先は保存した placeId で引く。名前は最新のものになる）
     */
    fun render(
        items: List<TimelineItemEntity>,
        locations: List<LocationEntity>,
        params: TimelineParams,
        places: Map<Long, PlaceEntity>
    ): List<TimelineEntry> {
        val rangeStart = items.minOfOrNull { it.startTime } ?: return emptyList()
        val rangeEnd = items.maxOf { it.endTime }
        // 取り込んだ日の経路は、取り込んだ点をそのまま結ぶ（1日の中で、この端末の点とは混ざらない）
        val imported = locations.any { it.isImported && it.fixTime in rangeStart..rangeEnd }
        val points = if (imported) ImportedTimeline.points(locations) else TimelineEngine.preprocess(locations.recorded(), params.maxAccuracyM)
        val path = if (imported) points else TimelineEngine.pathPoints(points, locations.recorded(), params.maxAccuracyM)
        return items.sortedBy { it.startTime }.mapNotNull { item ->
            when (item.kind) {
                TimelineItemEntity.KIND_VISIT -> TimelineEntry(
                    VisitSegment(
                        startTime = item.startTime,
                        endTime = item.endTime,
                        latitude = item.latitude ?: return@mapNotNull null,
                        longitude = item.longitude ?: return@mapNotNull null,
                        radiusMeters = item.radiusMeters ?: 0.0,
                        points = points.filter { it.fixTime in item.startTime..item.endTime }
                    ),
                    item.placeId?.let { places[it] }
                )
                TimelineItemEntity.KIND_TRIP -> {
                    val mode = item.mode?.let { runCatching { MovementMode.valueOf(it) }.getOrNull() }
                        ?: return@mapNotNull null
                    val inference = item.inference?.let { runCatching { TripInference.valueOf(it) }.getOrNull() }
                    TimelineEntry(
                        TripSegment(
                            startTime = item.startTime,
                            endTime = item.endTime,
                            mode = mode,
                            points = when {
                                imported -> ImportedTimeline.path(points, item.startTime, item.endTime, rangeStart, rangeEnd)
                                else -> TimelineEngine.tripPath(path, item.startTime, item.endTime, mode, params.smoothing, inference)
                            },
                            distanceMeters = item.distanceMeters ?: 0.0,
                            medianSpeedMps = item.medianSpeedMps ?: 0.0,
                            maxSpeedMps = item.maxSpeedMps ?: 0.0,
                            inference = inference
                        )
                    )
                }
                TimelineItemEntity.KIND_GAP -> TimelineEntry(GapSegment(item.startTime, item.endTime))
                else -> null
            }
        }
    }

    /**
     * 中身が同じかを比べるための文字列（itemId を除く）
     *
     * 作り直した日の判定が変わったときだけ、Webhook の送り直しの対象にする。
     */
    fun signature(items: List<TimelineItemEntity>): String =
        items.sortedBy { it.startTime }.joinToString("\n") { it.copy(itemId = 0).toString() }
}
