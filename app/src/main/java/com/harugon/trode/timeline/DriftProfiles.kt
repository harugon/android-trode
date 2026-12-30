package com.harugon.trode.timeline

import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.data.local.LocationEntity
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos

/**
 * 場所ごとの、位置のずれの癖
 *
 * 屋内の測位は、建物の形や窓の向きのせいで、いつも同じ方向へ同じくらいずれることが多い。そのうえ、精度の値は良いまま届く。
 * ほかの日の滞在から「この場所では、どの方向へどれくらいずれるか」を覚え、その方向の点の精度を、ずれの分だけ悪く見積もる。
 * 位置は動かさず、点も捨てない。記録も変えない（判定のために渡す写しの精度だけを変える）。
 *
 * 本当に出かけた・歩いた点までずれとみなさないよう、
 * - 覚えるときは、歩いていた時間と動いている速さの点を外し、2回以上の滞在で同じ方向へずれたものだけを使う
 * - 使うときは、歩数か行動認識で動いていたと分かる点には使わない
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
class DriftProfiles internal constructor(internal val places: List<Place>) {

    /** @property reach 8方向（北から時計回り）ごとの、ずれの届く距離（メートル。覚えていない方向は null） */
    internal class Place(val latitude: Double, val longitude: Double, val reach: List<Double?>)

    /**
     * 1回の滞在で見えたずれ
     *
     * @property offsets 方向（0〜7）と、中心からの距離（メートル）
     */
    class Sample(val placeId: Long, val start: Long, val latitude: Double, val longitude: Double, internal val offsets: List<Pair<Int, Double>>)

    /** 癖の範囲に入る点の精度を、ずれの分まで広げたもの（[points] は時刻の順） */
    fun soften(points: List<LocationEntity>, steps: StepEvidence?, activities: List<ActivityEntity>): List<LocationEntity> {
        if (places.isEmpty()) return points
        val movedAt = activities.filter { MovementMode.fromActivityType(it.mostType) != null }.map { it.detectedAt }.sorted().toLongArray()
        return points.map { p ->
            val reach = reachAt(p) ?: return@map p
            if (reach <= (p.accuracy ?: Float.MAX_VALUE) || isMoving(p, steps) || hasNear(movedAt, p.fixTime)) p else p.copy(accuracy = reach.toFloat())
        }
    }

    /** 点 [p] がずれの癖の範囲に入るなら、その方向のずれの届く距離 */
    private fun reachAt(p: LocationEntity): Double? = places.mapNotNull { place ->
        val distance = GeoMath.distance(place.latitude, place.longitude, p.latitude, p.longitude)
        val reach = if (distance < MIN_OFFSET_M || distance > MAX_OFFSET_M) null else place.reach[directionOf(place.latitude, place.longitude, p)]
        if (reach != null && distance <= reach * REACH_MARGIN) distance to reach else null
    }.minByOrNull { it.first }?.second

    companion object {
        /** これより近い点は、ふつうの測位の揺れとみなす（メートル） */
        const val MIN_OFFSET_M = 30.0

        /** これより遠い点は、ずれではなく別の場所の記録とみなす（メートル） */
        const val MAX_OFFSET_M = 300.0

        /** 1つの方向のずれを癖とみなすのに要る、点の数と滞在の数 */
        const val MIN_POINTS = 8
        const val MIN_STAYS = 2

        /** 覚えた距離より、このくらいまで遠い点も癖の範囲とみなす */
        private const val REACH_MARGIN = 1.25

        /** 点の前後で、動いていたかを見る時間 */
        private const val AROUND_MS = 60_000L
        private const val DIRECTIONS = 8

        /** 滞在 [placeId] の間の [points] から、ずれた点だけを拾う */
        fun sample(
            placeId: Long, start: Long, latitude: Double, longitude: Double, points: List<LocationEntity>, steps: StepEvidence?
        ): Sample = Sample(
            placeId, start, latitude, longitude,
            points.mapNotNull { p ->
                val distance = GeoMath.distance(latitude, longitude, p.latitude, p.longitude)
                if (distance < MIN_OFFSET_M || distance > MAX_OFFSET_M || isMoving(p, steps)) null
                else directionOf(latitude, longitude, p) to distance
            }
        )

        /** [samples] から癖を覚える（どの場所にも癖がなければ null） */
        fun learn(samples: List<Sample>): DriftProfiles? {
            val places = samples.groupBy { it.placeId }.values.mapNotNull { stays ->
                val reach = (0 until DIRECTIONS).map { direction ->
                    val seen = stays.map { stay -> stay.offsets.filter { it.first == direction }.map { it.second } }.filter { it.isNotEmpty() }
                    val distances = seen.flatten().sorted()
                    if (seen.size < MIN_STAYS || distances.size < MIN_POINTS) null else GeoMath.percentile(distances, 0.8)
                }
                if (reach.all { it == null }) null
                else Place(GeoMath.median(stays.map { it.latitude }), GeoMath.medianLongitude(stays.map { it.longitude }), reach)
            }
            return if (places.isEmpty()) null else DriftProfiles(places)
        }

        /** その点のころ動いていたか（歩数を数えていれば歩数で、数えていなければ点の速さで決める） */
        private fun isMoving(p: LocationEntity, steps: StepEvidence?): Boolean {
            val counted = steps?.countedSteps(p.fixTime - AROUND_MS, p.fixTime + AROUND_MS)
            if (counted != null) return counted / (2 * AROUND_MS / 60_000.0) >= TimelineConfig.STEP_JUMP_MIN_CADENCE
            return (p.speed ?: 0f) >= TimelineConfig.STAY_EDGE_MOVING_SPEED_MPS
        }

        private fun hasNear(sorted: LongArray, time: Long): Boolean {
            val found = sorted.binarySearch(time)
            if (found >= 0) return true
            val next = -found - 1
            return next < sorted.size && sorted[next] - time <= AROUND_MS || next > 0 && time - sorted[next - 1] <= AROUND_MS
        }

        private fun directionOf(latitude: Double, longitude: Double, p: LocationEntity): Int {
            val east = GeoMath.longitudeDelta(longitude, p.longitude) * cos(Math.toRadians(latitude))
            val turn = atan2(east, p.latitude - latitude) / (2 * PI)
            return Math.floorMod(Math.round(turn * DIRECTIONS).toInt(), DIRECTIONS)
        }
    }
}
