package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * トンネルなどで衛星が途切れた間に届く、古い位置の扱い
 *
 * 車でトンネルに入ると、基地局・Wi-Fi の位置が、新しい時刻のまま入口の近くなどに止まって届くことがある。
 * 精度を100m以内と申告することもあり、保存時の判定も外れ点の除去（行って戻る跳び）も通ってしまう。
 * 残すと、経路がトンネルの中で逆戻りするうえ、平滑化が「止まった」と見て、出口の先の正しい点まで経路をずらす。
 *
 * 速く走り続けていた点に挟まれた、GPS速度も衛星もない点のうち、前後の走りとつじつまの合わないものだけを除く。
 * 地下鉄の駅の Wi-Fi のように、前後と合う位置は残す。記録（raw_locations）は変えない。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
internal object StaleFixes {

    /** 前後の点がこれ以上の速さなら、乗り物で走っていたとみなす（m/s。約29km/h） */
    private const val MIN_SPEED_MPS = 8f

    /** 途切れた時間の上限。これより長ければ、途中で止まっていた（地下の駐車場など）かもしれないので触らない */
    private const val MAX_GAP_MS = 10 * 60 * 1000L

    /** 前後を結ぶ平均の速さが、前後の遅い方の速さのこの割合以上なら、走り続けていたとみなす */
    private const val MIN_PROGRESS_RATIO = 0.5

    /** 前後の速い方の速さの何倍を超えたら、つじつまの合わない速さとみなすか */
    private const val SPEED_RATIO = 1.3

    /** [SPEED_RATIO] を掛ける速さの下限（m/s。途切れた間に加速した分を見込む） */
    private const val MIN_REFERENCE_SPEED_MPS = 20.0

    /** この距離以内で続く点は、同じ位置が繰り返し届いたものとしてまとめて判定する（メートル） */
    private const val SAME_POSITION_M = 10.0

    /**
     * 古い位置を除く（なければ [points] をそのまま返す）
     *
     * @param points 時刻順の点
     */
    fun remove(points: List<LocationEntity>, decisions: StayDecisions? = null): List<LocationEntity> {
        if (points.none(::isUnmeasured)) return points
        val result = ArrayList<LocationEntity>(points.size)
        var i = 0
        while (i < points.size) {
            if (!isUnmeasured(points[i])) {
                result += points[i++]
                continue
            }
            var end = i
            while (end < points.size && isUnmeasured(points[end])) end++
            val before = points.getOrNull(i - 1)
            val after = points.getOrNull(end)
            val run = points.subList(i, end)
            if (before != null && after != null && isRidingThrough(before, after)) {
                for (group in samePositions(run)) {
                    if (isStale(before, group, after)) {
                        decisions?.add(
                            group.first().fixTime, group.last().fixTime,
                            "走っている途中で衛星が途切れた間の、前後と合わない位置の ${group.size}点を除いた"
                        )
                    } else {
                        result += group
                    }
                }
            } else {
                result += run
            }
            i = end
        }
        return if (result.size == points.size) points else result
    }

    /** 衛星で測っていない点か（衛星の状態を記録していない点は、分からないので含めない） */
    private fun isUnmeasured(p: LocationEntity): Boolean = p.speed == null && p.gnssUsed == 0 && !p.isImported

    /** [before] から [after] まで、乗り物で走り続けていたか */
    private fun isRidingThrough(before: LocationEntity, after: LocationEntity): Boolean {
        val slower = min(before.speed ?: return false, after.speed ?: return false)
        val gapMs = after.fixTime - before.fixTime
        if (slower < MIN_SPEED_MPS || gapMs !in 1..MAX_GAP_MS) return false
        return distance(before, after) / (gapMs / 1000.0) >= slower * MIN_PROGRESS_RATIO
    }

    /** 続けて届いた同じ位置をまとめる */
    private fun samePositions(run: List<LocationEntity>): List<List<LocationEntity>> {
        val groups = mutableListOf<MutableList<LocationEntity>>()
        for (p in run) {
            val group = groups.lastOrNull()
            if (group != null && distance(group.last(), p) <= SAME_POSITION_M) group += p else groups += mutableListOf(p)
        }
        return groups
    }

    /**
     * 同じ位置の点 [group] が、前後の走りとつじつまが合わないか
     *
     * - そこへ行く・そこから戻るのに、前後の速さをはっきり超える速さが要る
     * - 入口より後ろ、または出口より先にある（どちらも、精度の誤差を見込んでも）
     */
    private fun isStale(before: LocationEntity, group: List<LocationEntity>, after: LocationEntity): Boolean {
        val first = group.first()
        val last = group.last()
        val limit = SPEED_RATIO * maxOf(before.speed!!.toDouble(), after.speed!!.toDouble(), MIN_REFERENCE_SPEED_MPS)
        return isTooFast(before, first, limit) || isTooFast(last, after, limit) ||
                -metersAhead(before, first) > error(before, first) || metersAhead(after, last) > error(after, last)
    }

    private fun isTooFast(from: LocationEntity, to: LocationEntity, limitMps: Double): Boolean {
        // 短い間隔では誤差が大きく出るので、保存時の判定と同じく下限を設ける
        val seconds = max(to.fixTime - from.fixTime, TimelineConfig.MIN_SPEED_DT_MS) / 1000.0
        return distance(from, to) - error(from, to) > limitMps * seconds
    }

    /** [origin] の進む向きに測った、[p] までの距離（後ろなら負。向きが分からなければ 0） */
    private fun metersAhead(origin: LocationEntity, p: LocationEntity): Double {
        val bearing = Math.toRadians((origin.bearing ?: return 0.0).toDouble())
        val east = GeoMath.longitudeDelta(origin.longitude, p.longitude) * METERS_PER_DEGREE * cos(Math.toRadians(origin.latitude))
        val north = (p.latitude - origin.latitude) * METERS_PER_DEGREE
        return east * sin(bearing) + north * cos(bearing)
    }

    /** 2点の精度を合わせた誤差（メートル） */
    private fun error(a: LocationEntity, b: LocationEntity): Double =
        hypot(TimelineEngine.accuracyOf(a).toDouble(), TimelineEngine.accuracyOf(b).toDouble())

    private fun distance(a: LocationEntity, b: LocationEntity): Double =
        GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude)

    private const val METERS_PER_DEGREE = 111_320.0
}
