package com.harugon.trode.export

import com.harugon.trode.R
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.i18n.txt
import com.harugon.trode.timeline.GapSegment
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TrackAltitudes
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VisitSegment
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * タイムラインのエクスポート書式（GPX / CSV / JSON）
 *
 * 画面と同じ TimelineEngine の結果（滞在・移動・記録なし）をそのまま書き出す。
 * 1エントリずつ文字列を返すので、期間が長くても日ごとにストリーム出力できる。
 * JSON の中身は kotlinx.serialization（TimelineExportModels.kt）で書き、GPX と CSV は手で書く。
 * android.* に依存しないため、JVMユニットテストで書式を検証できる。
 */
object TimelineExportFormat {

    private val isoUtc: DateTimeFormatter = DateTimeFormatter.ISO_INSTANT

    private fun iso(epochMs: Long): String = isoUtc.format(Instant.ofEpochMilli(epochMs))

    private fun localDateTime(epochMs: Long, zone: ZoneId): String =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)
            .withZone(zone)
            .format(Instant.ofEpochMilli(epochMs))

    private fun localTime(epochMs: Long, zone: ZoneId): String =
        DateTimeFormatter.ofPattern("HH:mm", Locale.US).withZone(zone).format(Instant.ofEpochMilli(epochMs))

    private fun num(value: Double, digits: Int): String = String.format(Locale.US, "%.${digits}f", value)

    private fun durationLabel(ms: Long): String {
        val minutes = ms / 60_000
        return if (minutes < 60) txt(R.string.min, minutes) else txt(R.string.h_min, minutes / 60, minutes % 60)
    }

    // ============================================================
    // 書き出す範囲
    // ============================================================

    /**
     * 書き出す範囲（[start]〜[end] の時刻）の外の測位点を、移動から除く
     *
     * 画面の地図では、日をまたぐ移動の線をつなぐため、前の日・次の日の点を補って持たせていることがある
     * （TimelineEngine の tripPath・範囲クリップ）。書き出しでは、選んだ期間の外の位置を出さない。
     * 点が2つ未満になった移動は、GPX では経路を出さない（[gpxTrack]）。
     */
    fun withinRange(entry: TimelineEntry, start: Long, end: Long): TimelineEntry {
        val trip = entry.segment as? TripSegment ?: return entry
        if (trip.points.all { it.fixTime in start..end }) return entry
        return entry.copy(segment = trip.copy(points = trip.points.filter { it.fixTime in start..end }))
    }

    /** 書き出す滞在が参照する場所だけ（場所の一覧に、期間の外の場所の位置や住所を出さない） */
    fun referencedPlaces(places: List<PlaceEntity>, ids: Set<Long>): List<PlaceEntity> = places.filter { it.placeId in ids }

    /** 滞在が参照する場所の ID（参照しなければ null） */
    fun placeIdOf(entry: TimelineEntry): Long? = (entry.segment as? VisitSegment)?.let { entry.place?.placeId }

    // ============================================================
    // GPX 1.1
    // ============================================================

    fun gpxHeader(exportedAt: Long): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<gpx version=\"1.1\" creator=\"Trode\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        append("  <metadata>\n")
        append(txt(R.string.name_trode_timeline_name))
        append("    <time>").append(iso(exportedAt)).append("</time>\n")
        append("  </metadata>\n")
    }

    /**
     * 滞在を地点（wpt）として出力。GPX 1.1 では wpt は trk より前に置く必要がある。
     */
    fun gpxWaypoint(entry: TimelineEntry, zone: ZoneId): String? {
        val visit = entry.segment as? VisitSegment ?: return null
        val name = entry.place?.displayName ?: PlaceEntity.UNKNOWN_PLACE_NAME
        val desc = txt(R.string.stay_2, localTime(visit.startTime, zone), localTime(visit.endTime, zone), durationLabel(visit.durationMs)) +
                (entry.place?.address?.let { " $it" } ?: "")
        return buildString {
            append("  <wpt lat=\"").append(num(visit.latitude, 7))
                .append("\" lon=\"").append(num(visit.longitude, 7)).append("\">\n")
            append("    <time>").append(iso(visit.startTime)).append("</time>\n")
            append("    <name>").append(xml(name)).append("</name>\n")
            append("    <desc>").append(xml(desc)).append("</desc>\n")
            append("    <type>visit</type>\n")
            append("  </wpt>\n")
        }
    }

    /**
     * 移動を移動手段ごとのトラック（trk）として出力
     */
    fun gpxTrack(entry: TimelineEntry, zone: ZoneId): String? {
        val trip = entry.segment as? TripSegment ?: return null
        if (trip.points.size < 2) return null
        return buildString {
            append("  <trk>\n")
            append("    <name>").append(xml(
                txt(R.string.mode_time_range, trip.displayLabel, localTime(trip.startTime, zone), localTime(trip.endTime, zone))
            )).append("</name>\n")
            append("    <desc>").append(xml(
                txt(R.string.distance_km_average_km_h, num(trip.distanceMeters / 1000.0, 2), num(trip.averageSpeedKmh, 1))
            )).append("</desc>\n")
            append("    <type>").append(trip.mode.name.lowercase(Locale.US)).append("</type>\n")
            append("    <trkseg>\n")
            // 高さは海面からの高さ（GPX の ele は標高として読まれる。TrackAltitudes）
            val heights = TrackAltitudes.of(trip.points)
            trip.points.forEachIndexed { i, p -> append(gpxTrackPoint(p, heights[i])) }
            append("    </trkseg>\n")
            append("  </trk>\n")
        }
    }

    private fun gpxTrackPoint(p: LocationEntity, height: Double?): String = buildString {
        append("      <trkpt lat=\"").append(num(p.latitude, 7))
            .append("\" lon=\"").append(num(p.longitude, 7)).append("\">")
        height?.let { append("<ele>").append(num(it, 1)).append("</ele>") }
        append("<time>").append(iso(p.fixTime)).append("</time>")
        if (p.accuracy != null || p.speed != null) {
            append("<extensions>")
            p.accuracy?.let { append("<accuracy>").append(num(it.toDouble(), 1)).append("</accuracy>") }
            p.speed?.let { append("<speed>").append(num(it.toDouble(), 2)).append("</speed>") }
            append("</extensions>")
        }
        append("</trkpt>\n")
    }

    const val GPX_FOOTER = "</gpx>\n"

    // ============================================================
    // CSV（1行 = 1つの滞在・移動）
    // ============================================================

    /** Excel で UTF-8 として開けるよう BOM を付ける */
    const val CSV_BOM = "\uFEFF"

    val CSV_HEADER: String get() = txt(R.string.type_start_end_duration_min_travel_mode)

    fun csvRow(entry: TimelineEntry, zone: ZoneId): String {
        val s = entry.segment
        val start = localDateTime(s.startTime, zone)
        val end = localDateTime(s.endTime, zone)
        val minutes = (s.durationMs / 60_000).toString()
        val columns = when (s) {
            is VisitSegment -> listOf(
                txt(R.string.stay_3), start, end, minutes, "",
                entry.place?.displayName ?: PlaceEntity.UNKNOWN_PLACE_NAME,
                entry.place?.address ?: "",
                num(s.latitude, 7), num(s.longitude, 7), "", ""
            )
            is TripSegment -> listOf(
                txt(R.string.trip_2), start, end, minutes, s.displayLabel, "", "",
                "", "", num(s.distanceMeters, 0), num(s.averageSpeedKmh, 1)
            )
            is GapSegment -> listOf(txt(R.string.no_records), start, end, minutes, "", "", "", "", "", "", "")
        }
        return columns.joinToString(",") { csv(it) } + "\n"
    }

    // ============================================================
    // JSON（構造化された完全なタイムライン）
    // ============================================================

    private val json = Json { encodeDefaults = false }

    /**
     * 全体の外枠と場所の一覧（タイムラインの配列を開いたところまで）
     *
     * 期間が長くてもメモリに全データを載せないよう、外枠だけを手で書き、
     * 中身（場所1件・タイムライン1件）は kotlinx.serialization で1件ずつ書く。
     */
    fun jsonHeader(exportedAt: Long, rangeStart: Long, rangeEnd: Long, places: List<PlaceEntity>): String = buildString {
        append("{\n")
        append("  \"app\": \"Trode\",\n")
        append("  \"formatVersion\": 1,\n")
        append("  \"exportedAt\": ").append(json.encodeToString(String.serializer(), iso(exportedAt))).append(",\n")
        append("  \"range\": ")
            .append(json.encodeToString(ExportJsonRange.serializer(), ExportJsonRange(iso(rangeStart), iso(rangeEnd))))
            .append(",\n")
        append("  \"places\": [")
        places.forEachIndexed { i, p ->
            if (i > 0) append(",")
            append("\n    ").append(json.encodeToString(ExportJsonPlace.serializer(), jsonPlace(p)))
        }
        append("\n  ],\n")
        append("  \"timeline\": [")
    }

    /**
     * タイムライン1エントリ。2件目以降は先頭にカンマを付けるため isFirst を渡す。
     */
    fun jsonEntry(entry: TimelineEntry, isFirst: Boolean): String =
        (if (isFirst) "\n    " else ",\n    ") +
                json.encodeToString(ExportJsonItem.serializer(), jsonItem(entry))

    private fun jsonPlace(p: PlaceEntity) = ExportJsonPlace(
        id = p.placeId,
        name = p.displayName,
        userName = p.name,
        poiName = p.poiName,
        category = p.effectiveCategory,
        latitude = round(p.latitude, 7),
        longitude = round(p.longitude, 7),
        radiusMeters = Math.round(p.radiusMeters),
        address = p.address
    )

    private fun jsonItem(entry: TimelineEntry): ExportJsonItem {
        val s = entry.segment
        val start = iso(s.startTime)
        val end = iso(s.endTime)
        return when (s) {
            is VisitSegment -> ExportJsonVisit(
                start = start,
                end = end,
                placeId = entry.place?.placeId,
                placeName = entry.place?.displayName,
                latitude = round(s.latitude, 7),
                longitude = round(s.longitude, 7),
                radiusMeters = Math.round(s.radiusMeters)
            )
            is TripSegment -> ExportJsonTrip(
                start = start,
                end = end,
                mode = s.mode.name,
                modeLabel = s.displayLabel,
                inferred = s.inference?.name,
                distanceMeters = round(s.distanceMeters, 1),
                averageSpeedKmh = round(s.averageSpeedKmh, 1),
                points = s.points.map { p ->
                    ExportJsonPoint(
                        time = iso(p.fixTime),
                        latitude = round(p.latitude, 7),
                        longitude = round(p.longitude, 7),
                        accuracy = p.accuracy?.let { round(it.toDouble(), 1) },
                        speed = p.speed?.let { round(it.toDouble(), 2) }
                    )
                }
            )
            is GapSegment -> ExportJsonGap(start, end)
        }
    }

    /**
     * 小数 [digits] 桁に丸める（座標は7桁 ≒ 1cm）
     *
     * 書式 "%.7f" と同じ結果になるよう、10進の表記で四捨五入する
     * （value * 10^n を Math.round すると、ちょうど5のときに浮動小数点の誤差で切り捨てになることがある）。
     */
    private fun round(value: Double, digits: Int): Double =
        BigDecimal.valueOf(value).setScale(digits, RoundingMode.HALF_UP).toDouble()

    const val JSON_FOOTER = "\n  ]\n}\n"

    // ============================================================
    // エスケープ
    // ============================================================

    internal fun xml(text: String): String = buildString(text.length) {
        for (c in text) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(c)
            }
        }
    }

    internal fun csv(value: String): String {
        val needsQuote = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (needsQuote) "\"" + value.replace("\"", "\"\"") + "\"" else value
    }
}
