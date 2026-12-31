package com.harugon.trode.timeline

import com.harugon.trode.R
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.i18n.txt
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.cos
import kotlin.math.hypot

/** 「ここにいつ来た」で調べる円 */
data class HereArea(val latitude: Double, val longitude: Double, val radiusMeters: Double)

/** 円の中での滞在 */
data class HereStay(val start: Long, val end: Long, val place: PlaceEntity) {
    val durationMs: Long get() = end - start
}

/**
 * 円の中を通った移動
 *
 * @property start 移動全体の始まり（円に入った時刻ではない）
 * @property paths 移動の経路（位置の途切れで分かれていれば複数）
 */
data class HerePass(val start: Long, val end: Long, val mode: MovementMode, val paths: List<MovementPath>, val craft: VehicleKind? = null)

/**
 * 円の中に来た1日
 *
 * @property stays 滞在（長い順。なければ、通り過ぎただけの日）
 * @property passes 通過した移動（滞在した日は空。来た・帰ったときの移動を「通過」と並べない）
 */
data class HereDay(val date: LocalDate, val stays: List<HereStay>, val passes: List<HerePass> = emptyList()) {
    val isStay: Boolean get() = stays.isNotEmpty()
    val stayMs: Long get() = stays.sumOf { it.durationMs }

    /** 滞在した場所（長くいた順） */
    val places: List<PlaceEntity>
        get() = stays.groupBy { it.place.placeId }.values.sortedByDescending { list -> list.sumOf { it.durationMs } }.map { it.first().place }
}

/**
 * 地図で選んだ円の中に、いつ来たかを調べる
 *
 * 滞在は訪問の記録から、通り過ぎた日は移動の経路が円を横切るかから調べる。円の大きさは 100m〜2km なので、
 * 円の中心の緯度で経度を縮めた平面で距離を測る。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object VisitsHere {
    private const val METERS_PER_DEGREE = 111_195.0

    /**
     * 円の中に滞在した日（新しい順）
     *
     * 訪問ごとの中心は測位の揺れで少しずれるので、場所の中心が円に入っていれば、その場所の訪問はすべて数える。
     */
    fun stays(visits: List<VisitEntity>, places: List<PlaceEntity>, area: HereArea, zone: ZoneId): List<HereDay> {
        val byId = places.associateBy { it.placeId }
        val inside = HashMap<Long, Boolean>()
        return visits.mapNotNull { visit ->
            val place = byId[visit.placeId] ?: return@mapNotNull null
            val near = inside.getOrPut(place.placeId) { area.contains(place.latitude, place.longitude) } ||
                    area.contains(visit.latitude, visit.longitude)
            if (near && visit.endTime > visit.startTime) HereStay(visit.startTime, visit.endTime, place) else null
        }.groupBy { dateOf(it.start, zone) }
            .map { (date, stays) -> HereDay(date, stays.sortedByDescending { it.durationMs }) }
            .sortedByDescending { it.date }
    }

    /** 円の中を通った移動（上空を通っただけの飛行機は除く） */
    fun passes(days: List<MovementLines.Day>, area: HereArea): List<HerePass> =
        days.asSequence().flatMap { it.paths }.filter { !it.airborne }
            .groupBy { it.startTime }
            .values
            .filter { paths -> paths.any { crosses(it, area) } }
            .map { paths -> HerePass(paths.first().startTime, paths.first().endTime, paths.first().mode, paths, paths.first().craft) }

    /** 滞在した日に、通り過ぎただけの日を足す（新しい順） */
    fun merge(stays: List<HereDay>, passes: List<HerePass>, zone: ZoneId): List<HereDay> {
        val stayed = stays.mapTo(HashSet()) { it.date }
        val passed = passes.groupBy { dateOf(it.start, zone) }.filterKeys { it !in stayed }
            .map { (date, list) -> HereDay(date, emptyList(), list.sortedBy { it.start }) }
        return (stays + passed).sortedByDescending { it.date }
    }

    /**
     * 円のあたりを表す名前（例: 鎌倉駅のまわり）
     *
     * 円の中の、名前のある場所のうち中心にいちばん近いもの。なければ、いちばん近い場所の住所の市区町村を使う。
     */
    fun label(places: List<PlaceEntity>, area: HereArea): String? {
        val near = places.map { it to distance(area, it.latitude, it.longitude) }
            .filter { it.second <= area.radiusMeters }.sortedBy { it.second }.map { it.first }
        val named = near.firstOrNull { it.name != null || it.poiName != null || PlaceEntity.categoryLabel(it.effectiveCategory) != null }
        return named?.let { txt(R.string.around, it.displayName) } ?: near.firstNotNullOfOrNull { it.addressShort }?.let { txt(R.string.near, it) }
    }

    /**
     * 経路のうち、円のまわり（中心から半径の [factor] 倍の四角）を通る部分だけを取り出す
     *
     * 長い移動の全体を地図に渡さず、見えている範囲の線だけを描くため。四角に入って出るたびに分かれる。
     */
    fun around(path: MovementPath, area: HereArea, factor: Double = 12.0): List<MovementPath> {
        val height = area.radiusMeters * factor / METERS_PER_DEGREE
        val width = height / cos(Math.toRadians(area.latitude)).coerceAtLeast(0.01)
        fun outside(a: Int, b: Int): Boolean {
            val x1 = GeoMath.longitudeDelta(area.longitude, path.longitude(a))
            val x2 = x1 + GeoMath.longitudeDelta(path.longitude(a), path.longitude(b))
            val y1 = path.latitude(a) - area.latitude
            val y2 = path.latitude(b) - area.latitude
            return (x1 > width && x2 > width) || (x1 < -width && x2 < -width) || (y1 > height && y2 > height) || (y1 < -height && y2 < -height)
        }
        val result = mutableListOf<MovementPath>()
        var from = -1
        fun flush(to: Int) {
            if (from >= 0) {
                val first = from
                result += MovementPath(
                    path.mode, DoubleArray((to - first + 1) * 2) { i -> if (i % 2 == 0) path.longitude(first + i / 2) else path.latitude(first + i / 2) },
                    path.startTime, path.endTime, path.airborne, path.craft
                )
            }
            from = -1
        }
        for (i in 1 until path.size) {
            if (outside(i - 1, i)) flush(i - 1) else if (from < 0) from = i - 1
        }
        flush(path.size - 1)
        return result
    }

    internal fun crosses(path: MovementPath, area: HereArea): Boolean {
        val scale = METERS_PER_DEGREE * cos(Math.toRadians(area.latitude)).coerceAtLeast(0.01)
        fun x(i: Int) = GeoMath.longitudeDelta(area.longitude, path.longitude(i)) * scale
        fun y(i: Int) = (path.latitude(i) - area.latitude) * METERS_PER_DEGREE
        if (path.size == 0) return false
        var ax = x(0)
        var ay = y(0)
        if (hypot(ax, ay) <= area.radiusMeters) return true
        for (i in 1 until path.size) {
            val bx = ax + GeoMath.longitudeDelta(path.longitude(i - 1), path.longitude(i)) * scale
            val by = y(i)
            // 円から見て両端が同じ側に離れていれば、調べるまでもない（ほとんどの線はここで終わる）
            val r = area.radiusMeters
            if (!((ax > r && bx > r) || (ax < -r && bx < -r) || (ay > r && by > r) || (ay < -r && by < -r))) {
                val dx = bx - ax
                val dy = by - ay
                val length = dx * dx + dy * dy
                val t = if (length == 0.0) 0.0 else (-(ax * dx + ay * dy) / length).coerceIn(0.0, 1.0)
                if (hypot(ax + dx * t, ay + dy * t) <= r) return true
            }
            ax = x(i)
            ay = by
        }
        return false
    }

    private fun HereArea.contains(latitude: Double, longitude: Double) = distance(this, latitude, longitude) <= radiusMeters

    private fun distance(area: HereArea, latitude: Double, longitude: Double) =
        GeoMath.distance(area.latitude, area.longitude, latitude, longitude)

    private fun dateOf(time: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
}
