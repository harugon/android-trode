package com.harugon.trode.timeline

import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 場所の国とタイムゾーン
 *
 * @property country ISO 3166-1 の2文字の符号（分からなければ null）
 */
data class LocalPlace(val country: String?, val zone: ZoneId) {
    /** [time] の UTC からの時差（秒） */
    fun offsetAt(time: Long): Int = offsetOf(zone, time)

    companion object {
        fun offsetOf(zone: ZoneId, time: Long): Int = zone.rules.getOffset(Instant.ofEpochMilli(time)).totalSeconds
    }
}

/** 1つの区間の始まりと終わりの、国とタイムゾーン（分からなければ null） */
data class LocalSpan(val start: LocalPlace?, val end: LocalPlace?)

/**
 * 滞在・移動した場所の、国と現地のタイムゾーンを求める
 *
 * - 国は、同梱した国境（[CountryMap]）で調べる。
 * - タイムゾーンは、同じ国でいちばん近い空港のもの（[Airports]）にする。国の中で時差があっても（アメリカ・オーストラリアなど）合い、
 *   過去の記録にも使える。タイムゾーンの境目のすぐ近くでは、隣と取り違えることがある。
 *
 * どちらも端末の中だけで調べる（場所を外へ送らない）。
 */
@Singleton
class LocalZones @Inject constructor(private val countries: CountryFinder) {
    private val airports get() = Airports.bundled

    /** 点のある国とタイムゾーン（海の上などで国が分からなければ null）。データを読むので、メインスレッドでは呼ばない */
    fun of(latitude: Double, longitude: Double): LocalPlace? {
        val country = countries.at(latitude, longitude) ?: return null
        // 空港のない小さな国（バチカン・モナコなど）は、国を問わず近い空港のものにする
        val airport = airports.nearestIn(country, latitude, longitude) ?: airports.near(latitude, longitude, NEIGHBOR_M) ?: return null
        return zoneOf(airport)?.let { LocalPlace(country, it) }
    }

    /** タイムゾーンのある国（端末のタイムゾーンから、比べる元の国を決める。1つに決まらなければ null） */
    fun countryOf(zone: ZoneId): String? = airports.all.filter { it.zone == zone.id }.map { it.country }.distinct().singleOrNull()

    /**
     * 1日分の区間 [entries] ごとの、国とタイムゾーン（区間と同じ順）
     *
     * 端末と同じ国・同じ時差の所だけにいた日は null（ふだんの日は、国境のデータを読まずに済ませる）。
     *
     * @param device 端末の今のタイムゾーン
     */
    fun ofDay(entries: List<TimelineEntry>, device: ZoneId): List<LocalSpan>? {
        val ends = entries.map(::endsOf)
        val points = ends.flatMap { listOfNotNull(it.first, it.second) }
        if (points.isEmpty()) return null
        val home = countryOf(device)
        fun isHome(country: String?, zone: ZoneId?, time: Long) =
            country == home && zone != null && LocalPlace.offsetOf(zone, time) == LocalPlace.offsetOf(device, time)
        if (home != null && points.all { p -> airports.nearest(p.latitude, p.longitude).let { isHome(it.country, zoneOf(it), p.time) } }) return null

        val known = HashMap<Pair<Double, Double>, LocalPlace?>()
        fun place(p: Point?) = p?.let { known.getOrPut(it.latitude to it.longitude) { of(it.latitude, it.longitude) } }
        val spans = ends.map { (a, b) -> LocalSpan(place(a), place(b)) }.toMutableList()
        // 分からない端（日付で切った飛行中・海の上）は、同じ区間のもう片方に合わせる。区間ごと分からなければ、前後の区間に合わせる
        spans.replaceAll { LocalSpan(it.start ?: it.end, it.end ?: it.start) }
        for (i in spans.indices) if (spans[i].start == null) {
            val before = spans.getOrNull(i - 1)?.end
            val after = spans.drop(i + 1).firstNotNullOfOrNull { it.start }
            spans[i] = LocalSpan(before ?: after, after ?: before)
        }
        val same = entries.indices.all { i ->
            val segment = entries[i].segment
            listOf(spans[i].start to segment.startTime, spans[i].end to segment.endTime)
                .all { (place, time) -> place == null || isHome(place.country, place.zone, time) }
        }
        return if (same) null else spans
    }

    private class Point(val latitude: Double, val longitude: Double, val time: Long)

    /** 区間の両端にいた所（日付で切った端で、位置が分からなければ null） */
    private fun endsOf(entry: TimelineEntry): Pair<Point?, Point?> = when (val s = entry.segment) {
        is VisitSegment -> {
            val latitude = s.latitude.takeUnless { it.isNaN() } ?: entry.place?.latitude
            val longitude = s.longitude.takeUnless { it.isNaN() } ?: entry.place?.longitude
            if (latitude == null || longitude == null) null to null
            else Point(latitude, longitude, s.startTime) to Point(latitude, longitude, s.endTime)
        }
        is TripSegment -> {
            // 日付で切った移動は、日の外の点も持つことがある（飛行機は、離陸前・着陸後の点）。その日の端にいた所ではない
            val first = s.points.firstOrNull()?.takeIf { it.fixTime >= s.startTime }
            val last = s.points.lastOrNull()?.takeIf { it.fixTime <= s.endTime }
            first?.let { Point(it.latitude, it.longitude, s.startTime) } to last?.let { Point(it.latitude, it.longitude, s.endTime) }
        }
        is GapSegment -> null to null
    }

    private companion object {
        const val NEIGHBOR_M = 300_000.0

        /** 端末が知らないタイムゾーンなら null */
        fun zoneOf(airport: Airport): ZoneId? = runCatching { ZoneId.of(airport.zone) }.getOrNull()
    }
}
