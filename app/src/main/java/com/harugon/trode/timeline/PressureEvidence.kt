package com.harugon.trode.timeline

import com.harugon.trode.data.local.PressureSampleEntity
import com.harugon.trode.diagnostics.PressureSampleStore
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 判定の補助に使う、気圧センサーの手がかり（地下に入っていたか）
 *
 * 地下鉄のホームや線路は地上より 10〜40m ほど低く、気圧はその分（約 1.2〜4.8hPa）高くなる。
 * 位置が取れない空白の間、前後の地上の気圧より高い値が続いていれば、端末は地下にいたとみなせる。
 *
 * - 気圧は端末ごとに数 hPa ずれ、天気でもゆっくり変わる。そこで値そのものではなく、空白の直前・直後の値を
 *   時刻で結んだ線（天気の変化も含む）からの上がり方を見る。
 * - 端末のずれが変わらないよう、空白の前後と途中の値が同じ登録（sessionId）のものであることを求める。
 * - 気圧は補助の証拠で、これだけで移動を作らない。前後が離れていて速さが乗り物として妥当なこと
 *   （TimelineEngine.inferUndergroundTrip の条件）は今までどおり求める。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 *
 * @param samples 気圧の値（順不同。判定する範囲の少し前から少し後までを渡す）
 */
class PressureEvidence(samples: List<PressureSampleEntity>) {

    private val sorted = samples
        .filter { it.pressure.isFinite() && it.pressure > 0f }
        .sortedWith(compareBy({ it.time }, { it.sampleId }))

    /**
     * [start]〜[end]（位置が取れなかった空白）の間に、前後の地上の気圧からどれだけ上がっていたか（hPa）
     *
     * 前後の地上の気圧は、空白の前・後 [BASELINE_MAX_AGE_MS] の値の中央値にする。空白の端の値1つにすると、
     * 階段を下りている間も位置が取れていた（駅の入口・地下の通路の Wi-Fi）ときに、下りきった後の値を地上とみなし、
     * 地下にいたことを見落とす。途中の値は、その線からの上がり方の中央値を取る。
     *
     * 気圧は変わっている間ほど多く残す（PressureSampleThrottle。変わらなければ5分ごと）ので、値の数で中央値を取ると、
     * 階段・エスカレーターなど変わっている短い時間に偏る。どの中央値も、各値が表す時間を重みにする（[weigh]）。
     *
     * 前後の値・途中の値が足りない、登録が途中で変わった、または空白の間の気圧が途切れていた
     * （値が表す時間が空白の [MIN_COVERAGE] 未満）なら null（分からない）。
     */
    fun riseDuring(start: Long, end: Long): Double? = rise(start, end)?.median

    /**
     * 空白の間の気圧の上がり方
     *
     * @property median 上がり方の中央値（hPa。[riseDuring]）
     * @property slope 上がり方が途中の高さ（[SLOPE_BAND]。上位10%の値に対する割合）にあった時間の割合。
     *   階段で一気に変わる地下鉄はほぼ 0、ゆっくり上がる・下がる山の形は約 0.27
     */
    internal data class Rise(val median: Double, val slope: Double)

    internal fun rise(start: Long, end: Long): Rise? {
        val rises = departures(start, end, EDGE_MARGIN_MS) ?: return null
        val median = weightedMedian(rises) ?: return null
        val high = weightedQuantile(rises, 0.9) ?: return null
        val slope = if (high > 0.0) {
            rises.filter { (it.first / high) in SLOPE_BAND }.sumOf { it.second } / rises.sumOf { it.second }
        } else 1.0
        return Rise(median, slope)
    }

    /**
     * [start]〜[end] のうち、前後にいた高さより気圧が [minHpa] 以上低かった（高いところにいた）時間の割合
     *
     * 高架の道路を走り続けたか（RoadConflicts）を見るのに使う。区間の端も含めて数える。
     * 分からない条件は [riseDuring] と同じ（null）。
     */
    fun raisedFraction(start: Long, end: Long, minHpa: Double): Double? {
        val rises = departures(start, end, marginMs = 0) ?: return null
        return rises.filter { it.first <= -minHpa }.sumOf { it.second } / rises.sumOf { it.second }
    }

    /**
     * [start]〜[end] の気圧の、前後の気圧を時刻で結んだ線からの上がり方（hPa）と、それが続いた時間（ミリ秒）
     *
     * 足りなければ null（条件は [riseDuring]）。
     *
     * @param marginMs 両端のこの長さは含めない
     */
    private fun departures(start: Long, end: Long, marginMs: Long): List<Pair<Double, Double>>? {
        if (end <= start) return null
        val inside = sorted.filter { it.time > start + marginMs && it.time < end - marginMs }
        if (inside.size < MIN_INSIDE_SAMPLES) return null
        val session = inside.first().sessionId
        if (inside.any { it.sessionId != session }) return null
        // 空白のすぐ前・すぐ後の値が別の登録なら、途中で端末のずれが変わりうるので使わない
        val nearestBefore = sorted.lastOrNull { it.time <= start && it.time >= start - BASELINE_MAX_AGE_MS } ?: return null
        val nearestAfter = sorted.firstOrNull { it.time >= end && it.time <= end + BASELINE_MAX_AGE_MS } ?: return null
        if (nearestBefore.sessionId != session || nearestAfter.sessionId != session) return null

        val beforeWindow = sorted.filter { it.sessionId == session && it.time in start - BASELINE_MAX_AGE_MS..start }
        val afterWindow = sorted.filter { it.sessionId == session && it.time in end..end + BASELINE_MAX_AGE_MS }
        val beforeLevel = baseline(beforeWindow, start - BASELINE_MAX_AGE_MS, start) ?: return null
        val afterLevel = baseline(afterWindow, end, end + BASELINE_MAX_AGE_MS) ?: return null

        // 前後の地上の気圧を時刻で結んだ線（天気によるゆっくりした変化を含む）からの上がり方
        val from = start + marginMs
        val to = end - marginMs
        val span = (end - start).toDouble()
        val rises = weigh(inside, from, to) { p ->
            p.pressure - (beforeLevel + (afterLevel - beforeLevel) * (p.time - start) / span)
        }
        // 気圧が途切れていた（端末が眠ってセンサーが値を届けなかったなど）時間は、地下にいたかどうか分からない
        return rises.takeIf { r -> r.sumOf { it.second } >= MIN_COVERAGE * (to - from) }
    }

    /**
     * 空白の前・後の地上の気圧（[from]〜[to] の時間で重み付けした中央値）
     *
     * 値が表す時間が [BASELINE_MIN_COVERAGE] 未満（記録を始めた直後・端末が眠っていたなど）なら、
     * 1〜2点の値だけで地上の気圧を決めることになるので null（分からない）。
     */
    private fun baseline(window: List<PressureSampleEntity>, from: Long, to: Long): Double? {
        val weighted = weigh(window, from, to) { it.pressure.toDouble() }
        if (weighted.sumOf { it.second } < BASELINE_MIN_COVERAGE * (to - from)) return null
        return weightedMedian(weighted)
    }

    /**
     * [from]〜[to] の間の値に、それぞれが表す時間を重みとして付ける
     *
     * 各値は前後の値との中間まで続いたとみなす（値は時刻で結んで読む前提で残している）。ただし、気圧は変わらなくても
     * 5分ごとに残すので、1つの値が表すのは前後 [SAMPLE_REACH_MS] まで。それより離れた値の間は、気圧が途切れていた時間として
     * どの値にも数えない。
     */
    private fun weigh(
        samples: List<PressureSampleEntity>,
        from: Long,
        to: Long,
        value: (PressureSampleEntity) -> Double
    ): List<Pair<Double, Double>> = samples.mapIndexed { i, p ->
        var left = max(from, p.time - SAMPLE_REACH_MS).toDouble()
        var right = min(to, p.time + SAMPLE_REACH_MS).toDouble()
        if (i > 0) left = max(left, (samples[i - 1].time + p.time) / 2.0)
        if (i < samples.lastIndex) right = min(right, (p.time + samples[i + 1].time) / 2.0)
        value(p) to max(right - left, 0.0)
    }

    /**
     * [start]〜[end] の滞在でいた高さ（前後にいた高さとの気圧の差の中央値。hPa。上にいるほど小さい）
     *
     * 天気や端末のずれで値そのものは日ごとに違うので、同じ店の別の日と比べられるよう、前後 [BASELINE_MAX_AGE_MS] の気圧からの差にする。
     * まだ続いている滞在などで片方しか分からなければ、分かるほうだけを使う。前と後で高さが違う（別の階から来た・坂を越えた）ときと、
     * [MAX_HEIGHT_MS] より長い滞在は、天気の変化と見分けられないので null。
     */
    fun heightDuring(start: Long, end: Long): Double? {
        if (end - start > MAX_HEIGHT_MS) return null
        val inside = sorted.filter { it.time > start + EDGE_MARGIN_MS && it.time < end - EDGE_MARGIN_MS }
        val session = inside.map { it.sessionId }.distinct().singleOrNull() ?: return null
        fun outside(from: Long, to: Long) = baseline(sorted.filter { it.sessionId == session && it.time in from..to }, from, to)
        val before = outside(start - BASELINE_MAX_AGE_MS, start)
        val after = outside(end, end + BASELINE_MAX_AGE_MS)
        if (before != null && after != null && abs(before - after) >= StayLevels.MIN_STEP_HPA) return null
        val from = before ?: after ?: return null
        val to = after ?: from
        val span = (end - start).toDouble()
        val left = start + EDGE_MARGIN_MS
        val right = end - EDGE_MARGIN_MS
        val differences = weigh(inside, left, right) { it.pressure - (from + (to - from) * (it.time - start) / span) }
        if (differences.sumOf { it.second } < MIN_COVERAGE * (right - left)) return null
        return weightedMedian(differences)
    }

    /**
     * [start]〜[end] の間に、前後の地上よりどれだけ気圧が下がっていたか（hPa。飛行機の客室を見分ける。分からなければ null）
     *
     * 客室は高さ 2000m ほどの気圧（地上より 150〜250hPa 低い）に保たれる。端末ごとのずれ（数 hPa）や天気の変化よりずっと大きいので、
     * 登録が途中で変わっていても比べられる。空港の高さは両端で違うことがあるので、低い方の気圧（高い空港）と比べる。
     */
    fun dropDuring(start: Long, end: Long): Double? {
        val inside = sorted.filter { it.time in start..end }.map { it.pressure.toDouble() }
        if (inside.size < MIN_CABIN_SAMPLES) return null
        val before = sorted.lastOrNull { it.time <= start && it.time >= start - CABIN_BASELINE_MS } ?: return null
        val after = sorted.firstOrNull { it.time >= end && it.time <= end + CABIN_BASELINE_MS } ?: return null
        // 上昇・下降の間も含むので、低い方から4分の1の値を見る（1つだけの外れ値には左右されない）
        return minOf(before.pressure, after.pressure) - GeoMath.percentile(inside.sorted(), 0.25)
    }

    /** [start]〜[end] にいた高さの区切り（[StayLevels]。登録が途中で変わったら、端末のずれが変わりうるので空） */
    internal fun levels(start: Long, end: Long): List<StayLevels.Level> {
        val inside = sorted.filter { it.time in start..end }
        if (inside.map { it.sessionId }.distinct().size != 1) return emptyList()
        return StayLevels.split(inside.map { it.time to it.pressure.toDouble() })
    }

    /**
     * [start]〜[end] の間、地下にいたとみなせるか
     *
     * - 上がり方の中央値が [UNDERGROUND_MIN_RISE_HPA] 以上
     * - 上がり方が途中の高さ（地上と地下の間）にあった時間が [SLOPE_MAX_FRACTION] 以下（階段で一気に変わる形）
     *
     * 地下鉄は、階段・エスカレーターの1〜2分で地上から地下へ変わり、その後は駅の間で深さが変わっても、
     * いちばん浅いところでも地上よりは十分低い（15m〜35m を行き来すれば、上がり方は深いところの4割より下がらない）。
     * 位置が取れない間に谷へ下りて上った（山間部の道。地上の移動）なら、気圧はゆっくり上がってゆっくり下がる
     * （山の形）ので、谷の深さによらず、途中の高さを通る時間が長い（約27%）。谷底へ下りて、低いまま位置が
     * 戻ったときも、前後を結んだ線からの上がり方は一様に減っていくので同じ。位置が取れなくなってから地上を
     * しばらく歩いて地下へ下りたときは、地上の時間は上がり方がほぼ 0 なので、途中の高さには数えない。
     * 谷底に急に下りて、しばらく同じ高さを進んでから急に上ったとき（台地の形の谷）は見分けられない。
     */
    fun suggestsUnderground(start: Long, end: Long): Boolean {
        val rise = rise(start, end) ?: return false
        return rise.median >= UNDERGROUND_MIN_RISE_HPA && rise.slope <= SLOPE_MAX_FRACTION
    }

    companion object {
        /** 客室の気圧を見るのに要る値の数と、前後の地上の気圧を探す時間 */
        private const val MIN_CABIN_SAMPLES = 3
        private const val CABIN_BASELINE_MS = 30 * 60 * 1000L

        /**
         * 地下にいたとみなす気圧の上がり方（hPa）
         *
         * 0.8hPa は高さで約 6.7m。浅い地下鉄のホーム（10m 前後）でも届き、歩道橋・高架の駅の階段（数 m）では
         * 届かない値にした。高架から地上へ降りただけ（前後の値で打ち消される）では上がらない。
         */
        const val UNDERGROUND_MIN_RISE_HPA = 0.8

        /**
         * 空白の前後の地上の気圧を決める時間（気圧は変わらなければ5分ごとに残すので、少なくとも1つは入る）
         */
        const val BASELINE_MAX_AGE_MS = 10 * 60 * 1000L

        /** 高さを求める滞在の長さの上限（これより長いと、天気による変化が混ざる） */
        const val MAX_HEIGHT_MS = 4 * 60 * 60 * 1000L

        /** 空白の端の近く（階段・エスカレーターを上り下りしている間）は途中の値に含めない */
        const val EDGE_MARGIN_MS = 60 * 1000L

        /**
         * 1つの値が表す時間（前後それぞれ）の上限
         *
         * 気圧は変わらなくても5分ごと（PressureSampleThrottle の DEFAULT_MAX_INTERVAL_MS）に残すので、記録している間は
         * 値と値は5分ほどしか離れない。少し余裕を見て、6分より離れた値の間は途切れていたとみなす。
         */
        const val SAMPLE_REACH_MS = 3 * 60 * 1000L

        /**
         * 途中の高さとみなす、上がり方の上位10%の値に対する割合
         *
         * 0.1 より下は地上（気圧のばらつき・天気の変化の残り）、0.4 より上は地下（深さの変わる地下鉄の浅いところ）とみなす。
         */
        val SLOPE_BAND = 0.1..<0.4

        /**
         * 階段で一気に変わる形とみなす、途中の高さにあった時間の割合の上限
         *
         * 一様に上がって下がる山の形は約 0.27。地下鉄でも、短い空白（5分ほど）で階段・エスカレーターに2分かかると 0.1 ほどになる。
         */
        const val SLOPE_MAX_FRACTION = 0.15

        /** 空白の間（端を除く）のうち、気圧の値で表せていなければならない割合 */
        const val MIN_COVERAGE = 0.8

        /**
         * 空白の前・後の10分のうち、気圧の値で表せていなければならない割合
         *
         * 気圧は変わらなくても5分ごとに残すので、記録していれば10分はほぼ埋まる。半分あれば、
         * 前後どちらかの値が1つ欠けても地上の気圧は分かる。
         */
        const val BASELINE_MIN_COVERAGE = 0.5

        /**
         * 重みを付けた中央値（値を小さい順に並べて重みを積み、ちょうど半分になる値。半分の境目に当たったら前後の平均）
         *
         * GeoMath.weightedPercentile は位置を「p ×（重みの合計 − 平均の重み）」に置く（値が少ないほど低い側に寄る）ので、
         * ここでは使わない。地下にいた時間が長くても、値が2つだと地上の値を選んでしまう。
         *
         * @return 重みの合計が 0 なら null
         */
        internal fun weightedMedian(values: List<Pair<Double, Double>>): Double? = weightedQuantile(values, 0.5)

        /**
         * 重みを付けた分位点（値を小さい順に並べて重みを積み、重みの合計の [q] 倍になる値。境目に当たったら前後の平均）
         */
        internal fun weightedQuantile(values: List<Pair<Double, Double>>, q: Double): Double? {
            val sorted = values.filter { it.second > 0.0 && it.first.isFinite() }.sortedBy { it.first }
            val total = sorted.sumOf { it.second }
            if (sorted.isEmpty() || total <= 0.0) return null
            val half = total * q
            val tolerance = total * 1e-9
            var cumulative = 0.0
            for (i in sorted.indices) {
                cumulative += sorted[i].second
                if (abs(cumulative - half) <= tolerance && i < sorted.lastIndex) return (sorted[i].first + sorted[i + 1].first) / 2
                if (cumulative > half) return sorted[i].first
            }
            return sorted.last().first
        }

        /** 途中の値として最低限要る数 */
        const val MIN_INSIDE_SAMPLES = 2

        /** 値が1つもなければ null（気圧センサーがない・記録していない） */
        fun of(samples: List<PressureSampleEntity>): PressureEvidence? =
            if (samples.isEmpty()) null else PressureEvidence(samples)

        /** [start]〜[end] の判定に使う気圧を読む（空白の前後の値も要るので、前後に [BASELINE_MAX_AGE_MS] 広げて読む） */
        suspend fun load(store: PressureSampleStore, start: Long, end: Long): PressureEvidence? =
            of(store.getBetween(start - BASELINE_MAX_AGE_MS, end + BASELINE_MAX_AGE_MS))
    }
}
