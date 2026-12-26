package com.harugon.trode.ui.replay

import com.harugon.trode.ui.TimelineItem
import kotlin.math.roundToLong

/**
 * シネマで地図に出す滞在地点の、ある瞬間の分
 *
 * @property key 出すものが変わったら変わる値（同じなら地図に書き直さない）
 * @property visited これまでに訪れた場所（同じ場所は1つにまとめる。今いる場所は除く。今の印が重なるため）
 * @property current 今滞在している場所の名前と位置（移動中・名前がなければ null）
 */
class ReplayCinemaPlacesFrame(
    val key: Int,
    val visited: List<ReplayPlaceDot>,
    val current: ReplayPlaceLabel?
)

/** シネマの、訪れた場所の小さな点 */
data class ReplayPlaceDot(val latitude: Double, val longitude: Double)

/** シネマの、今いる場所の名前（点は今の印が兼ねるので、名前だけを出す） */
data class ReplayPlaceLabel(val latitude: Double, val longitude: Double, val name: String)

/**
 * シネマ（[ReplayViewMode.CINEMATIC]）で地図に出す滞在地点
 *
 * ふだんの地図の滞在の印（種類のアイコン・訪れた順の番号・名前）は情報を見るためのもので、鑑賞の邪魔になる。
 * シネマでは次のように絞る。
 * - 再生の時刻までに訪れた場所だけを小さな点で出す（これから行く場所は出さない）
 * - 同じ場所に何度も来ても、点は1つ（場所の ID、なければ約10mに丸めた位置でまとめる）
 * - 今いる場所は点を出さず（今の印と重なる）、名前だけを添える
 *
 * 時刻が同じ・出すものが同じなら、前と同じものを返す（地図は変わったときだけ書き直す）。
 * android.* に依存しないため、JVM ユニットテストで検証できる。
 */
class ReplayCinemaPlaces(items: List<TimelineItem>) {

    private class Stay(val start: Long, val end: Long, val latitude: Double, val longitude: Double, val group: String, val name: String?)

    private val stays: List<Stay> = items
        .filter { it.kind == TimelineItem.Kind.VISIT && it.centerLatitude != null && it.centerLongitude != null }
        .sortedBy { it.startTime }
        .map {
            val lat = it.centerLatitude!!
            val lng = it.centerLongitude!!
            Stay(it.startTime, it.endTime, lat, lng, groupOf(it.placeId, lat, lng), it.placeName?.takeIf(String::isNotBlank))
        }

    private var last: ReplayCinemaPlacesFrame? = null

    /** 時刻 [time] に出す滞在地点 */
    fun at(time: Long): ReplayCinemaPlacesFrame {
        // 始まった滞在の数と、今いる滞在
        var started = 0
        while (started < stays.size && stays[started].start <= time) started++
        // 1日の最後の滞在は、再生の最後の瞬間（終わりの時刻ちょうど）も、まだいるとみなす
        val i = started - 1
        val currentIndex = if (i >= 0 && (time < stays[i].end || (i == stays.lastIndex && time == stays[i].end))) i else -1
        val key = started * (stays.size + 1) + (currentIndex + 1)
        last?.takeIf { it.key == key }?.let { return it }
        val current = stays.getOrNull(currentIndex)
        val seen = HashSet<String>()
        current?.let { seen.add(it.group) }
        val visited = ArrayList<ReplayPlaceDot>()
        for (i in 0 until started) {
            val stay = stays[i]
            if (seen.add(stay.group)) visited.add(ReplayPlaceDot(stay.latitude, stay.longitude))
        }
        val label = current?.name?.let { ReplayPlaceLabel(current.latitude, current.longitude, it) }
        return ReplayCinemaPlacesFrame(key, visited, label).also { last = it }
    }

    companion object {
        /** 場所の ID がない滞在を同じ場所とみなす、位置の丸めの細かさ（度。約10m） */
        private const val GROUP_DEGREES = 0.0001

        private fun groupOf(placeId: Long?, latitude: Double, longitude: Double): String =
            if (placeId != null) "p$placeId"
            else "g${(latitude / GROUP_DEGREES).roundToLong()},${(longitude / GROUP_DEGREES).roundToLong()}"
    }
}
