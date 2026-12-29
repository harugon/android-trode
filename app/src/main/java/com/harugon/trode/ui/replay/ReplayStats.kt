package com.harugon.trode.ui.replay

import com.harugon.trode.timeline.TimelineEngine
import com.harugon.trode.ui.ProfilePoint
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.TripProfiles
import java.util.IdentityHashMap

/**
 * リプレイのある瞬間の数字（操作カードに出す）
 *
 * @property speedKmh その時刻の速さ（移動中で、前後に速さの分かる点があるときだけ）
 * @property tripDoneMeters 今の移動で、ここまでに進んだ距離（移動中だけ）
 * @property tripTotalMeters 今の移動の距離（移動中だけ）
 * @property visitElapsedMs 今の滞在に着いてからの時間（滞在中だけ）
 * @property visitTotalMs 今の滞在の長さ（滞在中だけ）
 * @property visitIndex 今の滞在が、この日の何番目か（1から。同じ場所に戻っても、別の滞在として数える。滞在中だけ）
 * @property visitCount この日の滞在の数
 * @property dayDoneMeters この日、ここまでに移動した距離
 * @property dayTotalMeters この日の移動の距離の合計
 */
data class ReplayStatsFrame(
    val speedKmh: Double? = null,
    val tripDoneMeters: Double? = null,
    val tripTotalMeters: Double? = null,
    val visitElapsedMs: Long? = null,
    val visitTotalMs: Long? = null,
    val visitIndex: Int? = null,
    val visitCount: Int = 0,
    val dayDoneMeters: Double = 0.0,
    val dayTotalMeters: Double = 0.0
)

/**
 * リプレイの数字を求める（速さ・進んだ距離・滞在の時間・その日の累計）
 *
 * 毎フレーム呼ぶので、移動ごとの速さの推移と、点をたどった距離の累計は作るときに求めておく。
 * 進んだ距離は、点をたどった距離の割合を、移動の距離（タイムラインに出す距離）に掛ける。たどる距離はタイムラインと同じく
 * GPS の揺れを除いて数える（TimelineEngine.cumulativePathLength。信号待ちの揺れで、止まっているのに距離が増えないように）。
 * android.* に依存しないため、JVMユニットテストで検証できる。
 *
 * @param items 時刻順の区間（DayReplay.items）
 */
class ReplayStats(items: List<TimelineItem>) {

    private class Trip(
        val item: TimelineItem,
        /** 速さの分かる点（時刻順。[TripProfiles.MAX_GAP_MS] より空いたところで分けたもの） */
        val speeds: List<List<ProfilePoint>>,
        /** 点ごとの、最初の点から進んだ距離（タイムラインの距離と同じく GPS の揺れを除いたもの） */
        val cumulative: DoubleArray,
        /** この移動より前の移動の距離の合計 */
        val before: Double
    )

    // 区間は点の一覧を持つ data class で、ハッシュを毎フレーム求めると重いので、同じものかどうかで引く
    // （DayReplay.frameAt は、作ったときと同じ区間を返す）
    private val trips = IdentityHashMap<TimelineItem, Trip>()
    private val visits: List<TimelineItem> = items.filter { it.kind == TimelineItem.Kind.VISIT }
    private val visitIndex = IdentityHashMap<TimelineItem, Int>().apply { visits.forEachIndexed { i, v -> put(v, i + 1) } }
    private val dayTotal: Double

    init {
        var before = 0.0
        items.filter { it.kind == TimelineItem.Kind.TRIP }.forEach { item ->
            // 速さと進んだ距離は測った点から求める（線路に乗せた経路の点は、時刻を割り当てて足したものなので）
            val points = item.measuredLocations
            trips[item] = Trip(item, TripProfiles.of(points).speed, TimelineEngine.cumulativePathLength(points), before)
            before += item.distanceMeters
        }
        dayTotal = before
    }

    /** 区間 [item] の中の時刻 [time] の数字 */
    fun at(item: TimelineItem, time: Long): ReplayStatsFrame {
        val trip = trips[item]
        return when {
            trip != null -> {
                val done = tripDone(trip, time)
                ReplayStatsFrame(
                    speedKmh = speedAt(trip, time),
                    tripDoneMeters = done,
                    tripTotalMeters = item.distanceMeters,
                    visitCount = visits.size,
                    dayDoneMeters = trip.before + done,
                    dayTotalMeters = dayTotal
                )
            }
            item.kind == TimelineItem.Kind.VISIT -> ReplayStatsFrame(
                visitElapsedMs = (time - item.startTime).coerceIn(0L, item.endTime - item.startTime),
                visitTotalMs = item.endTime - item.startTime,
                visitIndex = visitIndex[item],
                visitCount = visits.size,
                dayDoneMeters = doneBefore(item.startTime),
                dayTotalMeters = dayTotal
            )
            else -> ReplayStatsFrame(visitCount = visits.size, dayDoneMeters = doneBefore(item.startTime), dayTotalMeters = dayTotal)
        }
    }

    /** 時刻 [time] より前に終わった移動の距離の合計 */
    private fun doneBefore(time: Long): Double =
        trips.values.filter { it.item.endTime <= time }.sumOf { it.item.distanceMeters }

    /**
     * 今の移動で進んだ距離（区間の始めから [time] までに進んだ割合 × 移動の距離）
     *
     * 割合は区間の始め・終わりの時刻で測る。点は区間の外にもあることがある（0時をまたぐ移動で、
     * 日付の外の点も持つ）ので、点の端ではなく区間の端を 0 と 1 にする（再生し終えたら移動の距離に届く）。
     * 進んだ距離が測れない（点が足りない・動いていない）ときは時間の割合にする。
     */
    private fun tripDone(trip: Trip, time: Long): Double {
        val item = trip.item
        if (time <= item.startTime) return 0.0
        if (time >= item.endTime) return item.distanceMeters
        val start = walkedAt(trip, item.startTime)
        val end = walkedAt(trip, item.endTime)
        val f = if (start != null && end != null && end - start > 0.0) {
            ((walkedAt(trip, time) ?: start) - start) / (end - start)
        } else {
            (time - item.startTime).toDouble() / (item.endTime - item.startTime)
        }
        return item.distanceMeters * f.coerceIn(0.0, 1.0)
    }

    /** [time] までに点をたどって進んだ距離（点の間は時刻の割合で補う。点が2つ未満なら null） */
    private fun walkedAt(trip: Trip, time: Long): Double? {
        val points = trip.item.measuredLocations
        if (points.size < 2) return null
        if (time <= points.first().fixTime) return 0.0
        if (time >= points.last().fixTime) return trip.cumulative.last()
        val next = ReplayCameraPolicy.indexAfter(points, time)
        val a = points[next - 1]
        val b = points[next]
        val f = if (b.fixTime == a.fixTime) 0.0 else (time - a.fixTime).toDouble() / (b.fixTime - a.fixTime)
        return trip.cumulative[next - 1] + (trip.cumulative[next] - trip.cumulative[next - 1]) * f
    }

    /** 時刻 [time] の速さ（前後の速さの分かる点の間を直線で補う。点が長く空いた間・範囲の外は null） */
    private fun speedAt(trip: Trip, time: Long): Double? {
        val segment = trip.speeds.firstOrNull { it.isNotEmpty() && time >= it.first().time && time <= it.last().time }
            ?: return null
        if (segment.size == 1) return segment[0].value
        var low = 0
        var high = segment.lastIndex
        while (high - low > 1) {
            val mid = (low + high) ushr 1
            if (segment[mid].time <= time) low = mid else high = mid
        }
        val a = segment[low]
        val b = segment[high]
        val f = if (b.time == a.time) 0.0 else ((time - a.time).toDouble() / (b.time - a.time)).coerceIn(0.0, 1.0)
        return a.value + (b.value - a.value) * f
    }
}
