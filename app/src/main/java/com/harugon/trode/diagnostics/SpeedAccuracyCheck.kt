package com.harugon.trode.diagnostics

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.i18n.txt
import com.harugon.trode.timeline.GapSegment
import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.TimelineConfig
import com.harugon.trode.timeline.TimelineEngine
import com.harugon.trode.timeline.TimelineParams
import com.harugon.trode.timeline.TimelineSegment
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VisitSegment
import kotlin.math.max
import kotlin.math.min

/**
 * 1日の測位点の、速度・ベアリング・高度の精度の付き方
 *
 * @property withSpeedAccuracy 速度とその精度が両方ある点の数
 * @property untrusted 速度の精度が速度以上（0 を誤差の範囲に含む）の点の数
 * @property untrustedMoving そのうち、判定で「動いている」とみなされる速さ（滞在の端の判定の基準）以上の点の数
 * @property medianSpeedAccuracy 速度の精度の中央値（m/s。精度のある点がなければ null）
 */
data class SpeedAccuracyStats(
    val total: Int,
    val withSpeed: Int,
    val withSpeedAccuracy: Int,
    val untrusted: Int,
    val untrustedMoving: Int,
    val medianSpeedAccuracy: Double?,
    val withBearingAccuracy: Int,
    val withVerticalAccuracy: Int
)

/**
 * 比べるための区間の要約（滞在・移動・記録なしと、その時刻・移動手段）
 */
data class SegmentOutline(
    val kind: Kind,
    val start: Long,
    val end: Long,
    val mode: MovementMode? = null
) {
    enum class Kind { VISIT, TRIP, GAP }

    val durationMs: Long get() = end - start
}

/**
 * 速度を使わない条件（同じ記録で、どの条件がよいかを比べる）
 *
 * 速度の精度は、真の速さが「速度 ± 精度」に入る確率が 68% の幅。精度が速度以上でも、0 が誤差の範囲に
 * 入るというだけで、止まっていると決まるわけではない。外した速度の代わりにエンジンは位置の差から速さを求めるが、
 * 位置が大きくずれているときはそちらも誤るので、条件を変えて比べる。
 */
enum class SpeedTrustRule(@param:StringRes private val labelRes: Int, @param:StringRes private val descriptionRes: Int) {
    /** 68% の幅に 0 が入る */
    ONE_SIGMA(R.string.accuracy_speed, R.string.ignore_speeds_whose_accuracy_range_68),

    /** 約95% の幅（精度の2倍）に 0 が入る。厳しい分、ゆっくり歩く速度まで外していないかを見る */
    TWO_SIGMA(R.string.accuracy_2_speed, R.string.ignore_speeds_whose_doubled_accuracy),

    /** 68% の幅に 0 が入り、前の点からの位置の差でも動いていない */
    ONE_SIGMA_STILL_POSITION(R.string.accuracy_speed_and_position_not_moving, R.string.ignore_speeds_only_when_accuracy_speed);

    val label: String get() = txt(labelRes)
    val description: String get() = txt(descriptionRes)

    /**
     * [p] の速度を使わないか（[previous] は時刻で1つ前の点）
     */
    fun distrusts(p: LocationEntity, previous: LocationEntity?): Boolean {
        val speed = p.speed ?: return false
        val accuracy = p.speedAccuracy ?: return false
        if (speed <= 0f) return false
        return when (this) {
            ONE_SIGMA -> accuracy >= speed
            TWO_SIGMA -> accuracy * 2 >= speed
            ONE_SIGMA_STILL_POSITION -> accuracy >= speed && SpeedAccuracyCheck.positionSaysStill(previous, p)
        }
    }
}

/**
 * 今の判定で1つの移動だったものが、条件を変えた判定でどうずれたか
 *
 * @property startShiftMs 出発のずれ（正なら遅くなった）
 * @property endShiftMs 到着のずれ（正なら遅くなった）
 */
data class TripShift(
    val current: SegmentOutline,
    val variant: SegmentOutline
) {
    val startShiftMs: Long get() = variant.start - current.start
    val endShiftMs: Long get() = variant.end - current.end
    val modeChanged: Boolean get() = variant.mode != current.mode
}

/**
 * 今の判定と、条件を変えた判定の差（数で比べる）
 *
 * 区間の完全一致では、出発が10秒ずれただけでも区間が消えて現れたように見えるので、
 * 移動どうしを重なりで対応づけ、ずれ・消えた移動・増えた移動・移動手段の変化に分ける。
 * 差は「変わった」ことを示すだけで、良くなったか悪くなったかは本当の出発・到着の時刻と照らして決める。
 *
 * @property removedTrips 今の判定にだけある移動（条件を変えると消える。偽の移動だったかを確かめる）
 * @property addedTrips 条件を変えた判定にだけある移動
 * @property shifts 対応づいた移動の、出発・到着のずれと移動手段の変化
 */
data class TimelineDelta(
    val visitsBefore: Int,
    val visitsAfter: Int,
    val tripsBefore: Int,
    val tripsAfter: Int,
    val tripMsBefore: Long,
    val tripMsAfter: Long,
    val removedTrips: List<SegmentOutline>,
    val addedTrips: List<SegmentOutline>,
    val shifts: List<TripShift>
) {
    /** 判定が変わるか */
    val changed: Boolean
        get() = visitsBefore != visitsAfter || removedTrips.isNotEmpty() || addedTrips.isNotEmpty() ||
                shifts.any { it.startShiftMs != 0L || it.endShiftMs != 0L || it.modeChanged }

    /** 出発・到着がずれた移動 */
    val shifted: List<TripShift> get() = shifts.filter { it.startShiftMs != 0L || it.endShiftMs != 0L }

    /** 移動手段が変わった移動の数 */
    val modeChanges: Int get() = shifts.count { it.modeChanged }

    companion object {
        fun of(current: List<SegmentOutline>, variant: List<SegmentOutline>): TimelineDelta {
            val currentTrips = current.filter { it.kind == SegmentOutline.Kind.TRIP }.sortedBy { it.start }
            val variantTrips = variant.filter { it.kind == SegmentOutline.Kind.TRIP }.sortedBy { it.start }
            val pairs = matchTrips(currentTrips, variantTrips)
            val shifts = pairs.map { (i, j) -> TripShift(currentTrips[i], variantTrips[j]) }
            val matchedCurrent = pairs.map { it.first }.toSet()
            val used = pairs.map { it.second }.toSet()
            return TimelineDelta(
                visitsBefore = current.count { it.kind == SegmentOutline.Kind.VISIT },
                visitsAfter = variant.count { it.kind == SegmentOutline.Kind.VISIT },
                tripsBefore = currentTrips.size,
                tripsAfter = variantTrips.size,
                tripMsBefore = currentTrips.sumOf { it.durationMs },
                tripMsAfter = variantTrips.sumOf { it.durationMs },
                removedTrips = currentTrips.filterIndexed { i, _ -> i !in matchedCurrent },
                addedTrips = variantTrips.filterIndexed { i, _ -> i !in used },
                shifts = shifts
            )
        }

        /**
         * 重なる移動どうしを、対応づく数が最も多くなるように対応づける（同じ数なら重なりの合計が長い方。1つの移動は1回だけ使う）
         *
         * 1つの判定の中の移動は重ならないので、重なる組どうしが時刻の順で入れ違うことはない
         * （A が B より前で、A が Y と・B が X と重なるなら、X は Y より前）。時刻の順に並べた2つの列の
         * 対応づけ（最長共通部分列と同じ DP）で、すべての対応づけの中で最もよいものが求まる。
         * 1つずつ最も長く重なるものを取ると、後の移動の相手を先に取ってしまい、あるはずの移動を消えた・増えたと出す。
         *
         * @return 対応づいた (current の添字, variant の添字)（時刻の順）
         */
        private fun matchTrips(current: List<SegmentOutline>, variant: List<SegmentOutline>): List<Pair<Int, Int>> {
            // best[i][j]: current の先頭 i 個と variant の先頭 j 個での最もよい対応づけ
            val best = Array(current.size + 1) { Array(variant.size + 1) { Score.NONE } }
            for (i in 1..current.size) {
                for (j in 1..variant.size) {
                    var score = maxOf(best[i - 1][j], best[i][j - 1])
                    val overlap = overlapMs(current[i - 1], variant[j - 1])
                    if (overlap > 0) score = maxOf(score, best[i - 1][j - 1].withMatch(overlap))
                    best[i][j] = score
                }
            }
            val pairs = mutableListOf<Pair<Int, Int>>()
            var i = current.size
            var j = variant.size
            while (i > 0 && j > 0) {
                when (best[i][j]) {
                    best[i - 1][j] -> i--
                    best[i][j - 1] -> j--
                    else -> {
                        pairs += (i - 1) to (j - 1)
                        i--
                        j--
                    }
                }
            }
            return pairs.reversed()
        }

        /** 対応づけのよさ（対応づいた数が多い方、同じなら重なりの合計が長い方がよい） */
        private data class Score(val matches: Int, val overlapMs: Long) : Comparable<Score> {
            fun withMatch(overlap: Long) = Score(matches + 1, overlapMs + overlap)

            override fun compareTo(other: Score): Int =
                compareValuesBy(this, other, Score::matches, Score::overlapMs)

            companion object {
                val NONE = Score(0, 0)
            }
        }

        private fun overlapMs(a: SegmentOutline, b: SegmentOutline): Long = min(a.end, b.end) - max(a.start, b.start)
    }
}

/**
 * 保存時の判定（採用・却下の理由）ごとの、速度の精度の付き方
 *
 * タイムラインは採用した点だけで作るので、却下した点に速度の精度が役立つかは判定の比べとは別に見る。
 *
 * @property reason 却下の理由（RejectReason の名前。採用した点は null）
 * @property trustedMoving 精度の幅に 0 が入らない、動いている速さの速度を持つ点の数（速度が動きを裏付ける）
 * @property untrustedMoving 精度の幅に 0 が入る、動いている速さの速度を持つ点の数
 */
data class RawSpeedGroup(
    val reason: String?,
    val count: Int,
    val withSpeedAccuracy: Int,
    val trustedMoving: Int,
    val untrustedMoving: Int
)

/**
 * 却下した点も含めた、速度の精度の分析
 *
 * @property fastConfirmed GPS の速度が速い移動を裏付けたとして、ワープとせずに採用した点の数
 * @property fastConfirmedUntrusted そのうち、裏付けた速度の精度の幅に 0 が入る点の数（精度を見ればワープとしていたかもしれない）
 */
data class RawSpeedAnalysis(
    val groups: List<RawSpeedGroup>,
    val fastConfirmed: Int,
    val fastConfirmedUntrusted: Int
)

/**
 * 今の判定と、条件を変えて速度を外した判定の比べ
 *
 * どれも今の判定の設定でエンジンを動かし直したもので、保存した判定・ユーザーの修正は含まない。
 */
data class SpeedAccuracyComparison(
    val stats: SpeedAccuracyStats,
    val current: List<SegmentOutline>,
    val variants: Map<SpeedTrustRule, TimelineDelta>
)

/**
 * 1日分の速度の精度の診断（判定の比べと、却下した点も含めた分析）
 */
data class SpeedAccuracyReport(
    val comparison: SpeedAccuracyComparison,
    val raw: RawSpeedAnalysis
)

/**
 * 速度の精度（Location.speedAccuracyMetersPerSecond）を判定に使う価値があるかを確かめる
 *
 * 判定エンジンは GPS の速度を、滞在の端・出発の検知・外れ点の除去・移動手段の推定に使っているが、
 * その速度を信じてよいかは見ていない。屋内で位置がずれると偽の速度が出ることがあるので、
 * 条件（[SpeedTrustRule]）ごとに速度を外した判定を今の判定と並べ、差を数で出す。判定そのものは変えない。
 * 差が良い方向かは、本当の出発・到着の時刻と照らして実機で確かめる。
 *
 * 速度の精度がない点（Wi-Fi・基地局の測位、対応していない端末）は、どの条件でも今までどおり速度を使う。
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object SpeedAccuracyCheck {

    /** 位置の差で「動いていない」とみなす速さ（判定で「動いている」とみなす速さ未満） */
    private val STILL_POSITION_SPEED_MPS = TimelineConfig.STAY_EDGE_MOVING_SPEED_MPS.toDouble()

    /** 位置の差で速さを求める間隔の範囲（短いと誤差が大きく、長いと途中の動きを見落とす） */
    private const val POSITION_MIN_DT_MS = 3_000L
    private const val POSITION_MAX_DT_MS = 2 * 60_000L

    /** 統計・保存時の判定の分析で「精度の悪い速度」とする条件 */
    private val STATS_RULE = SpeedTrustRule.ONE_SIGMA

    /** 速度があり、その精度の幅（68%）に 0 が入る点 */
    fun isUntrusted(p: LocationEntity): Boolean = STATS_RULE.distrusts(p, null)

    /**
     * 前の点からの位置の差でも動いていないか（間隔が短すぎる・長すぎる・前の点がないときは、位置では分からないので false）
     */
    fun positionSaysStill(previous: LocationEntity?, p: LocationEntity): Boolean {
        previous ?: return false
        val dt = p.fixTime - previous.fixTime
        if (dt !in POSITION_MIN_DT_MS..POSITION_MAX_DT_MS) return false
        val distance = GeoMath.distance(previous.latitude, previous.longitude, p.latitude, p.longitude)
        return distance / (dt / 1000.0) < STILL_POSITION_SPEED_MPS
    }

    /** [rule] で信じない点の速度を外す（エンジンは速度がなければ位置の差から速さを求める） */
    fun withoutDistrustedSpeeds(points: List<LocationEntity>, rule: SpeedTrustRule = STATS_RULE): List<LocationEntity> {
        val sorted = points.sortedBy { it.fixTime }
        return sorted.mapIndexed { i, p -> if (rule.distrusts(p, sorted.getOrNull(i - 1))) p.copy(speed = null) else p }
    }

    fun stats(points: List<LocationEntity>): SpeedAccuracyStats {
        val accuracies = points.filter { it.speed != null }.mapNotNull { it.speedAccuracy?.toDouble() }.sorted()
        val untrusted = points.filter(::isUntrusted)
        return SpeedAccuracyStats(
            total = points.size,
            withSpeed = points.count { it.speed != null },
            withSpeedAccuracy = accuracies.size,
            untrusted = untrusted.size,
            untrustedMoving = untrusted.count { isMovingSpeed(it) },
            medianSpeedAccuracy = accuracies.takeIf { it.isNotEmpty() }?.let { it[it.size / 2] },
            withBearingAccuracy = points.count { it.bearingAccuracy != null },
            withVerticalAccuracy = points.count { it.verticalAccuracy != null }
        )
    }

    /**
     * [rangeStart]〜[rangeEnd] の日を、今のまま・条件ごとに速度を外して、の判定で比べる
     *
     * 引数は TimelineEngine.build と同じ（前日・翌日の分も含めた採用済みの点と、粗い測位）。
     */
    fun compare(
        locations: List<LocationEntity>,
        activities: List<ActivityEntity>,
        rangeStart: Long,
        rangeEnd: Long,
        now: Long,
        params: TimelineParams,
        coarseLocations: List<LocationEntity> = emptyList(),
        rules: List<SpeedTrustRule> = SpeedTrustRule.entries
    ): SpeedAccuracyComparison {
        fun build(points: List<LocationEntity>, coarse: List<LocationEntity>) =
            TimelineEngine.build(points, activities, rangeStart, rangeEnd, now, params, coarse).map(::outline)
        val current = build(locations, coarseLocations)
        return SpeedAccuracyComparison(
            stats = stats(locations.filter { it.fixTime in rangeStart..rangeEnd }),
            current = current,
            variants = rules.associateWith { rule ->
                TimelineDelta.of(current, build(withoutDistrustedSpeeds(locations, rule), withoutDistrustedSpeeds(coarseLocations, rule)))
            }
        )
    }

    /**
     * 却下した点も含めた [points]（その日の全ての測位点）を、保存時の判定ごとに分ける
     */
    fun rawAnalysis(points: List<LocationEntity>): RawSpeedAnalysis {
        val groups = points.groupBy { if (it.isAdopted) null else it.rejectReason ?: "UNKNOWN" }
            .map { (reason, group) ->
                RawSpeedGroup(
                    reason = reason,
                    count = group.size,
                    withSpeedAccuracy = group.count { it.speed != null && it.speedAccuracy != null },
                    trustedMoving = group.count { it.speedAccuracy != null && isMovingSpeed(it) && !isUntrusted(it) },
                    untrustedMoving = group.count { isMovingSpeed(it) && isUntrusted(it) }
                )
            }
            .sortedWith(compareBy({ it.reason != null }, { it.reason }))
        val fastConfirmed = points.filter { it.isAdopted && it.issuesJson?.contains(FAST_MOVEMENT_CONFIRMED) == true }
        return RawSpeedAnalysis(groups, fastConfirmed.size, fastConfirmed.count(::isUntrusted))
    }

    /** 保存時の判定で「GPS の速度が速い移動を裏付けた」印（FilterIssueType の名前） */
    private const val FAST_MOVEMENT_CONFIRMED = "FAST_MOVEMENT_CONFIRMED"

    private fun isMovingSpeed(p: LocationEntity): Boolean = (p.speed ?: 0f) >= TimelineConfig.STAY_EDGE_MOVING_SPEED_MPS

    internal fun outline(segment: TimelineSegment): SegmentOutline = when (segment) {
        is VisitSegment -> SegmentOutline(SegmentOutline.Kind.VISIT, segment.startTime, segment.endTime)
        is TripSegment -> SegmentOutline(SegmentOutline.Kind.TRIP, segment.startTime, segment.endTime, segment.mode)
        is GapSegment -> SegmentOutline(SegmentOutline.Kind.GAP, segment.startTime, segment.endTime)
    }
}
