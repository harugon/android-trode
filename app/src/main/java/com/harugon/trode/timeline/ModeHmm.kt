package com.harugon.trode.timeline

import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * 移動手段の分割を隠れマルコフモデル（HMM）とビタビ法で決める
 *
 * ================================================================================
 * 考え方
 * ================================================================================
 *
 * ステップ（点と点の間）ごとに決めた暫定の手段（[TimelineEngine.classify]）は、細かく揺れることがある。
 * 短い区間を1つずつ隣へ吸収すると、「徒歩・乗り物・徒歩・乗り物…」と揺れる場面では、
 * どこを残すかが吸収の順番で決まり、全体として筋の通らない分け方になる。
 *
 * ここでは、手段の切り替えに罰点（[switchPenalty]）を付け、各ステップの証拠（暫定の手段・歩数）との
 * 食い違いと合わせた合計が最も小さい手段の並びを、ビタビ法で1日分まとめて求める。
 *
 * - 隠れた状態: 移動手段（歩行・走行・自転車・車/電車）
 * - 観測: ステップごとの暫定の手段（前後1分の速度分布 + AR。[TimelineEngine.classify] の結果）と、
 *   歩数を数えていたと確かめられる時間帯なら1分あたりの歩数（歩いている証拠としてだけ使う。[cadenceLogLikelihood]）
 * - 証拠の重み: ステップの長さ（分）。点の多い時間帯に判定が偏らないよう、点の数ではなく時間で数える
 *
 * 暫定の手段の当たる確率を [LABEL_MATCH_PROB] とすると、食い違う証拠は1分あたり
 * ln(0.8 / (0.2/3)) ≒ 2.5 の罰点になる。切り替えの罰点をその [TimelineConfig.MODE_MIN_DURATION_MS] / 2 分に
 * すると、前後と違う手段が残るには、その手段の証拠が約2分続く必要がある（切り替えは入るときと出るときの2回）。
 * 「2分未満は残さない」という長さの目安を、証拠の強さに応じた形で表したもの。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object ModeHmm {

    /** 暫定の手段（[TimelineEngine.classify]）が本当の手段と一致する確率 */
    const val LABEL_MATCH_PROB = 0.8

    /** 1分あたりの歩数がこれ以上なら「歩いている」証拠（実際の徒歩は中央値 83歩/分・下位10% で 59歩/分。TimelineConfig） */
    const val CADENCE_WALKING_MIN = 60.0

    /** ステップの重みの上限（分）。記録の空いた長いステップ1つで判定が決まらないようにする */
    const val MAX_STEP_WEIGHT_MIN = 5.0

    /**
     * 裏付けのない空白のステップの重みの上限（分）
     *
     * 位置の取れなかった空白（電車の走り出し・地下など）の速度は、前後の点を結んだ直線の速さで、実際の速さの下限でしかない。
     * 空白の間の AR もその手段を示していなければ、暫定の手段は当て推量なので、切り替え1回の罰点（[switchPenalty]）に
     * 届かない重みにする。前後の手段を覆さず、空白だけの移動では手段を決める手がかりとして残る。
     */
    const val UNSUPPORTED_GAP_WEIGHT_MIN = 0.5

    /**
     * 歩数の証拠の尤度（歩いているときの、歩行・走行・自転車 / 車・電車）
     *
     * 歩数は補助の証拠なので、暫定の手段（1分あたり約2.5）より弱くする（1分あたり ln(0.6/0.2) ≒ 1.1）。
     */
    private const val CADENCE_AGREE_PROB = 0.6
    private const val CADENCE_DISAGREE_PROB = 0.2

    private val MODES = MovementMode.entries

    /** 暫定の手段が一致したときの 1分あたりの対数尤度 */
    private val LOG_MATCH = ln(LABEL_MATCH_PROB)

    /** 暫定の手段が食い違ったときの 1分あたりの対数尤度（外れは残りの手段に等しく割り振る） */
    private val LOG_MISMATCH = ln((1 - LABEL_MATCH_PROB) / (MODES.size - 1))

    /**
     * 手段の切り替え1回の罰点
     *
     * 食い違う証拠が [TimelineConfig.MODE_MIN_DURATION_MS] 続いたときの罰点の半分（入る・出るの2回で、ちょうど釣り合う）。
     */
    val switchPenalty: Double = (LOG_MATCH - LOG_MISMATCH) * (TimelineConfig.MODE_MIN_DURATION_MS / 60_000.0) / 2

    /**
     * 前後と違う手段の区間が残るのに要る証拠（対数尤度の差）
     *
     * 前後と違う手段は、入るときと出るときの2回切り替えるので、その2回分の罰点を上回る証拠が要る。
     * ビタビ法は区間の端（切り替えが1回）ではその半分の証拠で区間を残すので、後処理（TimelineEngine.mergeShortRuns）で
     * 短い区間を吸収するかをこれで決め、端でも中でも同じ強さの証拠を求める。
     */
    val minRunEvidence: Double get() = 2 * switchPenalty

    /**
     * ステップ [from]〜[to]（[observations] の添字。両端を含む）が、手段 [other] より手段 [mode] である証拠（対数尤度の差）
     */
    fun evidence(observations: List<Observation>, from: Int, to: Int, mode: MovementMode, other: MovementMode): Double {
        var sum = 0.0
        for (k in from..to) sum += emission(observations[k], mode) - emission(observations[k], other)
        return sum
    }

    /**
     * 1ステップの観測
     *
     * @property durationMs ステップの長さ（ミリ秒）
     * @property label 暫定の手段
     * @property stepsPerMinute 1分あたりの歩数（数えていたと確かめられなければ null）
     * @property maxWeightMin 重みの上限（分）。裏付けのない空白のステップは [UNSUPPORTED_GAP_WEIGHT_MIN]
     */
    data class Observation(
        val durationMs: Long,
        val label: MovementMode,
        val stepsPerMinute: Double? = null,
        val maxWeightMin: Double = MAX_STEP_WEIGHT_MIN
    )

    /**
     * 最も筋の通る手段の並びを求める（ビタビ法）
     *
     * @return [observations] と同じ長さの手段の並び
     */
    fun decode(observations: List<Observation>): List<MovementMode> {
        val n = observations.size
        if (n == 0) return emptyList()
        val s = MODES.size

        // score[i] は、ステップ k をその手段で終える並びの最大の対数尤度
        var score = DoubleArray(s) { emission(observations[0], MODES[it]) }
        val back = Array(n) { IntArray(s) }

        for (k in 1 until n) {
            val next = DoubleArray(s)
            for (j in 0 until s) {
                var best = Double.NEGATIVE_INFINITY
                var bestFrom = j
                for (i in 0 until s) {
                    val candidate = score[i] - if (i == j) 0.0 else switchPenalty
                    // 同点なら同じ手段を続ける（余計な切り替えを作らない）
                    if (candidate > best || (candidate == best && i == j)) {
                        best = candidate
                        bestFrom = i
                    }
                }
                next[j] = best + emission(observations[k], MODES[j])
                back[k][j] = bestFrom
            }
            score = next
        }

        var state = score.indices.maxByOrNull { score[it] } ?: 0
        val path = IntArray(n)
        for (k in n - 1 downTo 0) {
            path[k] = state
            state = back[k][state]
        }
        return path.map { MODES[it] }
    }

    /** ステップの観測が手段 [mode] から出る対数尤度（ステップの長さで重みを付ける） */
    internal fun emission(observation: Observation, mode: MovementMode): Double {
        val weight = min(max(observation.durationMs, 0L) / 60_000.0, observation.maxWeightMin)
        val label = if (observation.label == mode) LOG_MATCH else LOG_MISMATCH
        return weight * (label + cadenceLogLikelihood(observation.stepsPerMinute, mode))
    }

    /**
     * 1分あたりの歩数の対数尤度（手段どうしの差だけが意味を持つ）
     *
     * 歩いている（[CADENCE_WALKING_MIN] 以上）ときだけ、車/電車より歩行・走行を尤もらしくする。それ以外・分からないときは差を付けない。
     * 自転車はペダルの動きも歩数に数える（1台の端末で中央値 48歩/分。TimelineConfig.STEPLESS_WALK_MAX_STEPS_PER_MIN）ので、
     * 歩数で自転車と徒歩は見分けず、自転車には歩行と同じ値を返す（差を付けない）。
     *
     * 「ほとんど歩いていない」ことを乗り物の証拠にはしない。歩数のない徒歩を隣の乗り物の一部にするのは
     * TimelineEngine.absorbSteplessWalks が、徒歩と隣の区間にユーザーの修正が重ならないことを確かめてから行う
     * （修正は重なる移動の全体を直すので、ここで先につなぐと、直した手段がつないだ移動の全体に広がる）。
     * ここで使うのは、徒歩を乗り物から分けて残す向きの証拠だけにする。
     */
    internal fun cadenceLogLikelihood(stepsPerMinute: Double?, mode: MovementMode): Double {
        val cadence = stepsPerMinute?.takeIf { it.isFinite() && it >= 0.0 } ?: return 0.0
        if (cadence < CADENCE_WALKING_MIN) return 0.0
        return ln(if (mode == MovementMode.VEHICLE) CADENCE_DISAGREE_PROB else CADENCE_AGREE_PROB)
    }
}
