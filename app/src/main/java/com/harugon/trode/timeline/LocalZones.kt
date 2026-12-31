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

    /**
     * [other] と国か時差が違うか
     *
     * 時差は同じ時刻 [time] で比べる。始まりと終わりの時刻で比べると、夏時間が切り替わる夜に同じ宿で寝ていただけで、別の所へ移ったことになる。
     */
    fun differsFrom(other: LocalPlace?, time: Long): Boolean =
        other != null && (country != other.country || offsetAt(time) != other.offsetAt(time))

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
 * - 国境のデータは海外の領土も本国の国にしている（グアドループはフランス、ボネール島はオランダ）。本国の空港がずっと遠ければ、
 *   近くの空港の国（地域）とタイムゾーンにする。本国のものにすると、時差が何時間もずれる。
 *
 * どちらも端末の中だけで調べる（場所を外へ送らない）。
 */
@Singleton
class LocalZones @Inject constructor(private val countries: CountryFinder) {
    private val airports get() = Airports.bundled

    /** 点のある国とタイムゾーン（海の上などで国が分からなければ null）。データを読むので、メインスレッドでは呼ばない */
    fun of(latitude: Double, longitude: Double): LocalPlace? {
        val country = countries.at(latitude, longitude) ?: return null
        val own = airports.nearestIn(country, latitude, longitude)
        if (own != null && GeoMath.distance(latitude, longitude, own.latitude, own.longitude) <= HOMELAND_M) return zoneOf(own)?.let { LocalPlace(country, it) }
        // 空港のない小さな国（バチカン・サンマリノなど）は、国を問わず近い空港のものにする
        val near = airports.near(latitude, longitude, NEIGHBOR_M)
        return if (near != null) zoneOf(near)?.let { LocalPlace(if (own == null) country else near.country, it) }
        else own?.let(::zoneOf)?.let { LocalPlace(country, it) }
    }

    /**
     * 端末のタイムゾーンの国（ふだんの国。分からなければ空）
     *
     * 端末の情報（[deviceCountry]）と空港のデータの両方を使う。プエルトリコ（空港のデータではアメリカ）・スバールバル諸島（国境のデータでは
     * ノルウェー）のように、データごとに国の分け方が違う所に住む人へ、毎日その国の名前を出さないようにするため。
     */
    fun homeCountries(zone: ZoneId): Set<String> {
        val named = airports.all.filter { it.zone == zone.id }.mapTo(HashSet()) { it.country }
        deviceCountry(zone)?.let { named += it }
        // 古い名前（US/Pacific・Asia/Calcutta など）は、同じ時差の決まりを持つタイムゾーンで探す
        return named.ifEmpty {
            val same = airports.all.map { it.zone }.distinct().filterTo(HashSet()) { id -> runCatching { ZoneId.of(id).rules == zone.rules }.getOrDefault(false) }
            airports.all.filter { it.zone in same }.mapTo(HashSet()) { it.country }
        }
    }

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
        val home = homeCountries(device)
        fun isHome(country: String?, zone: ZoneId?, time: Long) =
            (home.isEmpty() || country in home) && zone != null && LocalPlace.offsetOf(zone, time) == LocalPlace.offsetOf(device, time)
        // 近くの空港がどれも端末と同じ国・時差なら、国境のデータを読まずに済ませる（外国の空港が近い国境の町では、国境で確かめる）
        if (points.distinctBy { it.latitude to it.longitude }.all { p ->
                airports.within(p.latitude, p.longitude, BORDER_M).let { near -> near.isNotEmpty() && near.all { isHome(it.country, zoneOf(it), p.time) } }
            }) return null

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

    companion object {
        private const val NEIGHBOR_M = 300_000.0

        /** 同じ国の空港がこれより遠ければ、本国から離れた領土とみなす */
        private const val HOMELAND_M = 600_000.0

        /** この距離に外国の空港がなければ、国境の近くではないとみなす */
        private const val BORDER_M = 150_000.0

        /** 端末のタイムゾーンの国（ISO の2文字。国に属さないタイムゾーン・調べられないときは null） */
        fun deviceCountry(zone: ZoneId): String? =
            runCatching { android.icu.util.TimeZone.getRegion(zone.id) }.getOrNull()?.takeIf { it.length == 2 }

        /** 端末が知らないタイムゾーンなら null */
        private fun zoneOf(airport: Airport): ZoneId? = runCatching { ZoneId.of(airport.zone) }.getOrNull()
    }
}
