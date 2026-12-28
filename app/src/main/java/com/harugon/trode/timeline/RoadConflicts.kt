package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import java.util.Locale
import kotlin.math.abs

/**
 * 一般道と高速道路が重なっていた1つの区間の、どちらを走ったかの手がかり（trip_routes.evidence に残す）
 *
 * @property lengthM 区間の長さ
 * @property signalStops 信号らしい停止の回数（[RoadConflicts.SIGNAL_MIN_SPEED_MPS]）
 * @property longestRunM 信号らしい停止なしで走った、いちばん長い距離
 * @property raised 前後より高いところを走っていた時間の割合（気圧の記録が足りなければ null）
 * @property isGround 一般道を走ったとみなしたか（false は決めきれなかった）
 */
data class RoadConflict(
    val lengthM: Double,
    val signalStops: Int,
    val longestRunM: Double,
    val raised: Double?,
    val isGround: Boolean
) {
    fun encode(): String = String.format(
        Locale.US, "%.0f/%d/%.0f/%s/%s",
        lengthM, signalStops, longestRunM, raised?.let { String.format(Locale.US, "%.3f", it) } ?: "-", if (isGround) "ground" else "-"
    )

    companion object {
        /** 保存した形から読む（読めなければ null） */
        fun decode(text: String): RoadConflict? {
            val values = text.split('/')
            if (values.size != 5) return null
            return RoadConflict(
                lengthM = values[0].toDoubleOrNull() ?: return null,
                signalStops = values[1].toIntOrNull() ?: return null,
                longestRunM = values[2].toDoubleOrNull() ?: return null,
                raised = values[3].toDoubleOrNull(),
                isGround = values[4] == "ground"
            )
        }
    }
}

/**
 * 重なって走る一般道と高速道路の見分け
 *
 * 国道の真上を都市高速が走るようなところでは、2本の線は数 m しか離れておらず、測位の誤差（10m ほど）より近い。
 * 一番近い線を選ぶと、下の国道を走っていても点ごとに高速道路に入れ替わり、乗っていない高速道路が経由に出る。
 *
 * そこで、近くに同じ向きの一般道と高速道路があり、上下の重なり（[RoadLevel]）が違うところを見つけ、近さでは決めずに
 * 実際の走り方で決める。測った位置は動かさない（道路に乗せない）。
 *
 * - 信号らしい停止が何度もあれば、一般道を走ったとみなす。渋滞のない高速道路では止まらない
 * - 気圧から見て、前後より高いところを長く走っていれば、一般道とは決めない（高架の高速道路かもしれない）
 * - 衛星をよく受信できているところでは、トンネルの高速道路は候補にしない
 * - どれにも当てはまらなければ、どちらの名前も出さない（乗っていない道の名前を出すより、出さない方がよい）
 *
 * 高速道路を走ったとは決めない。止まらず・高いところを走っていても、信号のない一般道の高架と見分けられないため。
 */
internal object RoadConflicts {

    /** 同じ向きに走っているとみなす、2本の道の向きの差（度）。交差する・分かれていく道を除く */
    const val MAX_ANGLE_DEG = 30.0

    /** 重なっているところの間がこれより空かなければ、ひと続きの区間とみなす（出入口・交差点で一時的に離れる） */
    const val MAX_GAP_M = 500.0

    /**
     * 信号らしい停止とみなすのに要る、その前に出ていた速さ（時速40km）
     *
     * 渋滞の列では、この速さに戻らないまま止まることを繰り返す。前の停止のあとにこの速さまで戻ってから止まったものだけを数える。
     */
    const val SIGNAL_MIN_SPEED_MPS = 40 / 3.6f

    /** 一般道とみなすのに要る、信号らしい停止の回数 */
    const val MIN_SIGNAL_STOPS = 2

    /** 気圧で高さを確かめられないときに要る回数 */
    const val MIN_SIGNAL_STOPS_WITHOUT_PRESSURE = 3

    /**
     * 信号らしい停止なしでこれより長く走っていたら、一般道とは決めない
     *
     * 高速道路に乗る前と降りた後に信号で止まると、間は高速道路でも停止が2回になる。
     * 都市高速の下の国道を走った記録では、止まらずに走ったのは長くて3km ほどだった。
     */
    const val MAX_RUN_M = 5_000.0

    /** 高いところにいたとみなす、前後との気圧の差（hPa。高さで約5m。都市高速の高架は10m 前後） */
    const val RAISED_HPA = 0.6

    /**
     * 高いところにいた時間がこの割合以上なら、一般道とは決めない
     *
     * 一般道でも立体交差・川の橋で上がる。都市高速の下の国道を走った記録では1割に届かなかった。
     */
    const val MAX_RAISED_FRACTION = 0.3

    /**
     * @property names 点ごとの道路の名前（名前がない・決めきれなければ null）
     * @property undecidedM 決めきれなかった区間の長さの合計
     * @property conflicts 重なっていた区間（通った順）
     */
    class Labels(val names: List<String?>, val undecidedM: Double, val conflicts: List<RoadConflict>)

    private class Near(val way: RouteWay, val at: TripRoutes.Closest)

    /**
     * 点ごとに、走った道路の名前を求める
     *
     * 重なっていないところは、一番近い道路（[TripRoutes.NEAR_M] 以内）の名前にする。
     *
     * @param points 移動のすべての点（止まったところ・走った距離を調べる）
     * @param pressure 移動とその前後の気圧（なければ null）
     */
    fun label(samples: List<RouteSample>, roads: List<RouteWay>, points: List<LocationEntity>, pressure: PressureEvidence?): Labels {
        val near = samples.map { sample ->
            roads.filterNot { sample.openSky && it.isMotorway && it.level.tunnel }
                .map { Near(it, TripRoutes.closest(sample.position, it.geometry)) }
                .filter { it.at.meters <= TripRoutes.NEAR_M }
                .sortedBy { it.at.meters }
        }
        val names = near.mapTo(mutableListOf()) { ways -> ways.firstOrNull()?.let { TripRoutes.roadLabel(it.way) } }
        val sections = sections(samples, near.map(::isConflict))
        if (sections.isEmpty()) return Labels(names, 0.0, emptyList())

        val stops = TripRoutes.stopsOf(points)
        val conflicts = sections.map { section ->
            val conflict = judge(section.sumOf { samples[it].weightM }, samples[section.first].time, samples[section.last].time, points, stops, pressure)
            for (i in section) {
                names[i] = if (conflict.isGround) near[i].firstOrNull { !it.way.isMotorway }?.let { TripRoutes.roadLabel(it.way) } else null
            }
            conflict
        }
        return Labels(names, conflicts.filterNot { it.isGround }.sumOf { it.lengthM }, conflicts)
    }

    /**
     * 衛星をよく受信できている点か（トンネルの中ではない）
     *
     * 目安は位置の補正（[TrackSmoother.gnssInflation]）と同じ。衛星の状態を残していない点は分からないので false。
     */
    fun isOpenSky(point: LocationEntity): Boolean {
        val used = point.gnssUsed ?: return false
        val cn0 = point.gnssCn0 ?: return false
        return used >= TrackSmoother.GNSS_MIN_USED && cn0 >= TrackSmoother.GNSS_WEAK_CN0_DBHZ
    }

    /** 同じ向きの一般道と高速道路が、上下に重なっているか */
    private fun isConflict(near: List<Near>): Boolean {
        val (motorways, grounds) = near.partition { it.way.isMotorway }
        return motorways.any { m -> grounds.any { g -> m.way.level != g.way.level && isParallel(m.at.direction, g.at.direction) } }
    }

    private fun isParallel(a: Double?, b: Double?): Boolean {
        if (a == null || b == null) return false
        val difference = abs(a - b)
        return minOf(difference, 180.0 - difference) <= MAX_ANGLE_DEG
    }

    /** 重なっている点を、間が [MAX_GAP_M] 以内ならつないだ区間（位置が途切れたところでは分ける） */
    private fun sections(samples: List<RouteSample>, isConflict: List<Boolean>): List<IntRange> {
        val sections = mutableListOf<IntRange>()
        var gap = 0.0
        for (i in samples.indices) {
            if (!isConflict[i]) {
                gap += samples[i].weightM
                continue
            }
            val last = sections.lastOrNull()
            if (last != null && gap <= MAX_GAP_M && samples[last.last].part == samples[i].part) {
                sections[sections.lastIndex] = last.first..i
            } else {
                sections += i..i
            }
            gap = 0.0
        }
        return sections
    }

    /** 重なっていた区間（時刻 [start]〜[end]）で、一般道を走ったとみなせるか */
    private fun judge(
        lengthM: Double,
        start: Long,
        end: Long,
        points: List<LocationEntity>,
        stops: List<TripRoutes.Stop>,
        pressure: PressureEvidence?
    ): RoadConflict {
        val inside = points.filter { it.fixTime in start..end && (it.accuracy ?: 0f) <= TripRoutes.MAX_ACCURACY_M }
        val signals = mutableListOf<TripRoutes.Stop>()
        var resumed = start
        for (stop in stops.filter { it.start in start..end }) {
            if (inside.any { it.fixTime in resumed..stop.start && (it.speed ?: 0f) >= SIGNAL_MIN_SPEED_MPS }) signals += stop
            resumed = stop.end
        }
        var run = 0.0
        var longest = 0.0
        for ((a, b) in inside.zipWithNext()) {
            run = if (signals.any { b.fixTime in it.start..it.end }) 0.0
            else run + GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude)
            longest = maxOf(longest, run)
        }
        val raised = pressure?.raisedFraction(start, end, RAISED_HPA)
        val needed = if (raised == null) MIN_SIGNAL_STOPS_WITHOUT_PRESSURE else MIN_SIGNAL_STOPS
        return RoadConflict(
            lengthM = lengthM,
            signalStops = signals.size,
            longestRunM = longest,
            raised = raised,
            isGround = signals.size >= needed && longest <= MAX_RUN_M && (raised ?: 0.0) < MAX_RAISED_FRACTION
        )
    }
}
