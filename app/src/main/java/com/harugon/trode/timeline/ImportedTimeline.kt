package com.harugon.trode.timeline

import com.harugon.trode.data.local.ImportedSegmentEntity
import com.harugon.trode.data.local.LocationEntity

/**
 * 取り込んだ日のタイムラインを、取り込んだ区間（imported_segments）から組み立てる
 *
 * Google の経路は数分おきのまばらな点で、滞在の間は点がほとんどない。この端末の記録のための判定（TimelineEngine）に
 * かけると、滞在が消えたり1日が記録なしになったりするので、区間の境目・移動手段・距離は取り込んだものをそのまま使う。
 * 滞在の修正・移動手段の修正は、この結果の上に、この端末の記録と同じように重ねる。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object ImportedTimeline {

    /**
     * 取り込んだ日を保存するときの判定の設定
     *
     * 今の設定（精度の悪い点を捨てる・平滑化）は使わない。取り込んだ点は精度が分からず、まばらなので、
     * 捨てると経路が欠け、平滑化すると道から外れる。
     */
    val PARAMS = TimelineParams(maxAccuracyM = 100f, smoothing = false)

    /** 取り込んだ滞在の広がり（取り込み元は場所の点しか持たないので、決めた大きさにする） */
    private const val VISIT_RADIUS_M = 50.0

    /**
     * 1日分を組み立てる
     *
     * @param segments その日に重なる、取り込んだ区間
     * @param locations その日の前後の余裕を含めた位置（取り込んだ点だけを使う）
     */
    fun build(
        segments: List<ImportedSegmentEntity>,
        locations: List<LocationEntity>,
        rangeStart: Long,
        rangeEnd: Long
    ): List<TimelineSegment> {
        val points = points(locations)
        val result = mutableListOf<TimelineSegment>()
        for (segment in segments.sortedBy { it.startTime }) {
            val start = maxOf(segment.startTime, rangeStart, result.lastOrNull()?.endTime ?: Long.MIN_VALUE)
            val end = minOf(segment.endTime, rangeEnd)
            if (end <= start) continue
            val built = if (segment.isVisit) visit(segment, points, start, end) else trip(segment, points, start, end, rangeStart, rangeEnd)
            built ?: continue
            result.lastOrNull()?.let { last ->
                if (start - last.endTime >= TimelineConfig.DATA_GAP_MS) result += GapSegment(last.endTime, start)
            }
            result += built
        }
        return result
    }

    /** [start]〜[end] の滞在（[isVisit]）か移動の元になった、取り込んだ区間（いちばん長く重なるもの。なければ null） */
    fun source(segments: List<ImportedSegmentEntity>, start: Long, end: Long, isVisit: Boolean): ImportedSegmentEntity? =
        segments.filter { it.startTime < end && it.endTime > start && it.isVisit == isVisit }
            .maxByOrNull { minOf(it.endTime, end) - maxOf(it.startTime, start) }

    /**
     * 移動に、取り込み元の乗り物を添える（[TripSegment.importedKind]）
     *
     * 保存した判定には乗り物がないので、読むたびに添える（前に取り込んだ日にも、取り込み直さずに効く）。
     */
    internal fun withKinds(entries: List<TimelineEntry>, segments: SpanIndex<ImportedSegmentEntity>): List<TimelineEntry> =
        entries.map { entry ->
            val trip = (entry.segment as? TripSegment)?.takeIf { it.mode == MovementMode.VEHICLE } ?: return@map entry
            val source = source(segments.near(trip.startTime, trip.endTime), trip.startTime, trip.endTime, isVisit = false)
            val kind = ImportedTripTypes.of(source?.sourceType)?.vehicleKind ?: return@map entry
            entry.copy(segment = trip.copy(importedKind = kind))
        }

    /** 取り込んだ点（時刻順・同じ時刻は1つ）。測位の跳びの除去や平滑化はしない */
    fun points(locations: List<LocationEntity>): List<LocationEntity> =
        locations.filter { it.isImported && it.isAdopted }.sortedBy { it.fixTime }.distinctBy { it.fixTime }

    /**
     * 移動の経路
     *
     * 日の境目で切った移動は、境目の外の点を1つ足して、地図の線が途中で終わらないようにする
     * （この端末の記録の経路と同じく、統計・書き出しでは日に入る部分だけを使う）。
     */
    fun path(points: List<LocationEntity>, start: Long, end: Long, rangeStart: Long, rangeEnd: Long): List<LocationEntity> {
        val first = points.indexOfFirst { it.fixTime >= start }.let { if (it < 0) points.size else it }
        val last = points.indexOfLast { it.fixTime <= end }
        val from = if (start <= rangeStart && first > 0 && points.getOrNull(first)?.fixTime != start) first - 1 else first
        val to = if (end >= rangeEnd && last < points.lastIndex && points.getOrNull(last)?.fixTime != end) last + 1 else last
        return if (from > to) emptyList() else points.subList(from, to + 1).toList()
    }

    private fun visit(segment: ImportedSegmentEntity, points: List<LocationEntity>, start: Long, end: Long): VisitSegment? =
        VisitSegment(
            startTime = start,
            endTime = end,
            latitude = segment.latitude ?: return null,
            longitude = segment.longitude ?: return null,
            radiusMeters = VISIT_RADIUS_M,
            points = points.filter { it.fixTime in start..end },
            placeId = segment.placeId
        )

    private fun trip(
        segment: ImportedSegmentEntity,
        points: List<LocationEntity>,
        start: Long,
        end: Long,
        rangeStart: Long,
        rangeEnd: Long
    ): TripSegment {
        val path = path(points, start, end, rangeStart, rangeEnd)
        val fraction = (end - start).toDouble() / maxOf(1L, segment.endTime - segment.startTime)
        val distance = segment.distanceMeters?.let { it * fraction }
            ?: path.zipWithNext().sumOf { (a, b) -> GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude) }
        // まばらな点からは途中の速さが分からないので、平均の速さだけを持つ
        val speed = distance / ((end - start) / 1000.0)
        return TripSegment(
            startTime = start,
            endTime = end,
            mode = segment.mode?.let { name -> MovementMode.entries.firstOrNull { it.name == name } }
                ?: ImportedTripTypes.modeOf(segment.sourceType, segment.distanceMeters, segment.endTime - segment.startTime),
            points = path,
            distanceMeters = distance,
            medianSpeedMps = speed,
            maxSpeedMps = speed
        )
    }
}

/** この端末で測った点だけ（取り込んだ点を除く。TimelineEngine の判定に使う） */
fun List<LocationEntity>.recorded(): List<LocationEntity> = if (any { it.isImported }) filterNot { it.isImported } else this
