package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 移動経路の平滑化（カルマンフィルタ + RTS スムーザー）
 *
 * ================================================================================
 * 目的
 * ================================================================================
 *
 * GPSは1点ごとに数m〜数十mの誤差を持つため、そのまま線で結ぶと経路がジグザグになり、
 * 距離も水増しされる。各点の精度（accuracy）を測定誤差として扱い、
 * 「速度はなめらかに変わる」という前提（等速度モデル）で真の位置を推定する。
 *
 * - 前向きのカルマンフィルタで推定し、後ろ向きの RTS スムーザーで未来の点も使って補正する。
 *   リアルタイムではなく記録済みデータの表示用なので、両方向の情報を使える。
 * - 精度の良い点はほぼそのまま、精度の悪い点ほど前後の流れに引き寄せられる。
 * - 東西・南北を独立に推定する（短い区間では十分な近似）。
 *
 * ================================================================================
 * GPS速度（ドップラー）の利用
 * ================================================================================
 *
 * 位置だけを観測すると、曲がり角の前後で「まっすぐ進み続けた」予測と観測の差を平均してしまい、
 * 角が内側に削られる（直角の角で自転車 16m、車 13m ほど）。GPS の速度と方位は
 * 位置とは別の仕組み（ドップラー）で測られ、位置の誤差と独立で精度も良いため、
 * 速度の観測として加える。
 *
 * - 速度の観測: 速度・方位を東西・南北の速度に分けて、位置と一緒に観測する。
 * - 止まっている観測: ほぼ 0 の速度は「止まっている」観測として使い、停止中のふらつきを抑える。
 * - 曲がり角での緩和: 連続する速度の観測から加速度を見積もり、そのステップだけ
 *   「速度が変わってよい」幅（プロセスノイズ）を広げる。直線では従来どおり強く平滑化する。
 *
 * 位置の精度が悪い点（[TimelineConfig.GPS_SPEED_MAX_ACCURACY_M] 超え、屋内やネットワーク測位）の
 * 速度は使わない。速度を持たない点だけの経路は従来どおり位置のみで平滑化する。
 *
 * ================================================================================
 * 位置の観測の誤差（[measurementSigma]）
 * ================================================================================
 *
 * - Android の accuracy は「真の位置がこの半径の円に 68% の確率で入る」半径で、1軸の標準偏差ではない。
 *   2次元の正規分布では、68% の円の半径は 1軸の σ の約1.515倍なので、σ = accuracy / 1.515 とする。
 *   accuracy をそのまま σ にすると、位置の観測の分散を約2.3倍に見積もり、ドップラーの速度の観測に
 *   比べて位置を軽く見すぎる。
 * - 衛星の受信の状態（使った衛星の数・電波の強さ C/N0）が悪い点は、申告された精度より誤差が大きいこと
 *   （ビルの谷間の反射＝マルチパス）が多いので、σ を広げる（[gnssInflation]）。衛星の状態がない点
 *   （Wi-Fi・基地局の測位など）は申告どおりにする。
 *
 * ================================================================================
 * 外れた観測の扱い（イノベーションゲーティング）
 * ================================================================================
 *
 * 予測からの外れ（イノベーション）を東西・南北あわせたマハラノビス距離²で測り、χ²(自由度2) の 99.9% 点
 * （[GATE_CHI2]）を超えた観測は、超えた分だけ分散を広げてから使う（Huber 型の重み付け）。
 * 前処理（TimelineEngine.removeSpikes）で除けなかった単発の跳びに、経路が引っ張られにくくなる。
 * 捨てずに重みを下げるだけなので、本物の急な曲がりは次の観測で追いつける。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object TrackSmoother {

    /** 速度の初期分散（(m/s)²）。停止〜高速まで幅広く許容する */
    private const val INITIAL_VELOCITY_VARIANCE = 100.0

    /** 精度が不明な点に仮定する誤差（メートル） */
    private const val DEFAULT_ACCURACY_M = 30.0

    /** 精度の下限（0m の申告で過信しないようにする） */
    private const val MIN_ACCURACY_M = 3.0

    /**
     * accuracy（68% の円の半径）から 1軸の標準偏差へ直す係数
     *
     * 2次元の等方な正規分布で半径 r の円に入る確率は 1 - exp(-r²/2σ²)。これが 0.68 になる r は
     * σ × sqrt(-2 ln 0.32) ≒ 1.515σ。
     */
    const val ACCURACY_TO_SIGMA = 1.515

    /**
     * イノベーションゲートの閾値（χ²分布・自由度2の 99.9% 点）
     *
     * 誤差の見積もりが正しければ、正常な観測の 99.9% はこれ以内に入る。
     * 99% 点（9.21）では、GPS の誤差が時間的に相関する（同じ向きにしばらくずれ続ける）ときや、電車が駅で止まるときの
     * 正常な観測まで軽く扱い、シミュレーションの通勤・乗り換えで経路のずれが main（ゲーティングなし）より 0.3m ほど
     * 大きくなった。99.9% 点なら、跳びのある経路での改善はほぼ保ったまま、その悪化がなくなる。
     */
    const val GATE_CHI2 = 13.82

    /** 衛星の数がこれより少なければ σ を広げる（位置の計算に最低限要る4機 + 1） */
    const val GNSS_MIN_USED = 5

    /** 電波の強い上位4機の平均 C/N0 がこれより弱ければ σ を広げる（dB-Hz。屋外の開けた場所は 35〜50） */
    const val GNSS_WEAK_CN0_DBHZ = 25f

    /** 衛星の状態が悪いときに σ に掛ける係数（1項目あたり。2つとも悪ければ掛け合わせる） */
    const val GNSS_INFLATION = 1.5

    /** 速度の精度が不明なときに仮定する誤差（m/s） */
    private const val DEFAULT_SPEED_ACCURACY_MPS = 1.0

    /** 速度の精度の下限（m/s）。小さすぎる申告で位置の観測を無視しないようにする */
    private const val MIN_SPEED_ACCURACY_MPS = 0.3

    /** 方位の精度が不明なときに仮定する誤差（度） */
    private const val DEFAULT_BEARING_ACCURACY_DEG = 20.0

    /** これより遅い速度は「止まっている」観測として扱う（m/s）。方位はあてにならない */
    private const val STILL_SPEED_MPS = 0.5

    /** 止まっている観測に足す誤差（m/s）。ゆっくり歩いている場合も外さない幅 */
    private const val STILL_EXTRA_SIGMA_MPS = 0.5

    /**
     * 曲がり角で広げる加速度のばらつきの上限（m/s²）
     *
     * 車が交差点を曲がるときの横向きの加速度（3〜5m/s²）程度まで。
     * 速度の観測が1点だけ外れたときに、平滑化がまったく効かなくなるのを防ぐ。
     */
    private const val MAX_ADAPTIVE_ACCELERATION = 5.0

    /**
     * 加速度を見積もる時間の幅の下限（秒）
     *
     * 1秒ごとの点の間では、速度の変化が速度の誤差に埋もれて曲がり角を見落とす。前後の点まで広げて、3秒ごとの点の間と同じ幅で比べる。
     */
    private const val ADAPTIVE_MIN_SPAN_S = 2.4

    /** 幅を広げるときに、そのステップからこれより離れた点は使わない（秒） */
    private const val ADAPTIVE_MAX_REACH_S = 3.0

    /**
     * 移動手段ごとの加速度のばらつき（m/s²）
     *
     * 小さいほど「速度が急に変わらない」と仮定して強く平滑化する。
     * 大きすぎると取得間隔中の位置の不確かさが測位誤差を上回り、ほとんど補正されない。
     * 小さすぎると曲がり角を削ってしまう。
     * 直角に曲がる経路・各移動手段の取得間隔と誤差で探索し、真の経路からのずれが
     * 最小に近く、かつ距離誤差も小さい値を選んだ（例: 10秒間隔の徒歩で距離誤差 43% → 約2.5%）。
     * GPS速度がある点では、曲がり角のステップだけこの値より広げる（[smooth] を参照）。
     */
    fun accelerationNoiseFor(mode: MovementMode): Double = when (mode) {
        MovementMode.WALKING -> 0.15
        MovementMode.RUNNING -> 0.3
        MovementMode.BICYCLE -> 0.2
        MovementMode.VEHICLE -> 0.4
    }

    /**
     * 1点の速度の観測（東・北の速度と、1軸あたりの分散）
     */
    internal data class VelocityObservation(val east: Double, val north: Double, val variance: Double) {
        val sigma: Double get() = sqrt(variance)
    }

    /**
     * 点の GPS速度・方位を速度の観測にする。使えない点は null
     *
     * - 位置の精度が悪い点（屋内・ネットワーク測位）の速度は信用しない。
     * - 遅い速度、または精度の幅に 0 が入る速度は、方位があてにならないので
     *   「ほぼ止まっている（速さはこのくらいまで）」という観測にする。
     * - 速い速度で方位がない点は使わない（向きの分からない速さは線形の観測にできない）。
     */
    internal fun velocityObservation(p: LocationEntity): VelocityObservation? {
        // 端末によっては NaN・無限大・負の値が入りうる。使えない値の点は速度の観測にしない（位置だけで平滑化する）
        val speed = p.speed?.toDouble()?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
        val accuracy = p.accuracy?.toDouble()?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
        if (accuracy > TimelineConfig.GPS_SPEED_MAX_ACCURACY_M) return null

        val speedSigma = max(finiteOrNull(p.speedAccuracy) ?: DEFAULT_SPEED_ACCURACY_MPS, MIN_SPEED_ACCURACY_MPS)

        if (speed < STILL_SPEED_MPS || speedSigma >= speed) {
            // 向きは分からないが、速さはこのくらいまで
            val sigma2 = speedSigma * speedSigma + speed * speed + STILL_EXTRA_SIGMA_MPS * STILL_EXTRA_SIGMA_MPS
            return VelocityObservation(0.0, 0.0, sigma2)
        }

        val bearing = p.bearing?.toDouble()?.takeIf { it.isFinite() } ?: return null
        val bearingSigma = Math.toRadians(finiteOrNull(p.bearingAccuracy) ?: DEFAULT_BEARING_ACCURACY_DEG)
        val rad = Math.toRadians(bearing)
        // 進行方向の誤差（速さ）と横方向の誤差（速さ × 方位の誤差）を、1軸あたりの分散としてまとめる
        val crossSigma = speed * min(bearingSigma, Math.PI / 2)
        val variance = speedSigma * speedSigma + crossSigma * crossSigma
        return VelocityObservation(speed * sin(rad), speed * cos(rad), variance)
    }

    /**
     * 衛星の受信の状態から、申告された精度に掛ける係数（1.0 以上）
     *
     * 衛星の状態を持たない点（記録していない古い点）・衛星で位置を出せなかった点（gnssUsed = 0。Wi-Fi・基地局の測位）は 1.0。
     */
    internal fun gnssInflation(p: LocationEntity): Double {
        val used = p.gnssUsed
        // 0 は衛星で位置を出せなかった（Wi-Fi・基地局の位置）。C/N0 はこの位置に使っていない衛星の値なので、
        // 衛星の数・強さのどちらでも広げず、精度の申告をそのまま使う
        if (used == 0) return 1.0
        var factor = 1.0
        if (used != null && used in 1 until GNSS_MIN_USED) factor *= GNSS_INFLATION
        val cn0 = p.gnssCn0
        if (cn0 != null && cn0.isFinite() && cn0 > 0f && cn0 < GNSS_WEAK_CN0_DBHZ) factor *= GNSS_INFLATION
        return factor
    }

    /**
     * 位置の観測の 1軸あたりの標準偏差（メートル）
     *
     * accuracy（68% の円の半径）を 1軸の σ に直し（[ACCURACY_TO_SIGMA]）、衛星の状態が悪ければ広げる。
     */
    internal fun measurementSigma(p: LocationEntity): Double {
        val acc = max(finiteOrNull(p.accuracy) ?: DEFAULT_ACCURACY_M, MIN_ACCURACY_M)
        return acc / ACCURACY_TO_SIGMA * gnssInflation(p)
    }

    /** 有限で 0 以上の値（精度の申告に使う。それ以外は「不明」として null） */
    private fun finiteOrNull(value: Float?): Double? = value?.toDouble()?.takeIf { it.isFinite() && it >= 0.0 }

    /**
     * ステップごとの加速度のばらつき（m/s²）
     *
     * 前後の点の両方に速度の観測があるステップでは、速度の変化から加速度を見積もり、
     * [base] より大きければそのステップだけ広げる（曲がり角・急な加減速）。
     * 速度の観測自体の誤差で広がりすぎないよう、変化量から観測誤差の分を差し引く。
     * [result] の k 番目は k-1 → k のステップの値（0番目は使わない）。
     *
     * @param factors 1秒ごとに測った点の係数（[DenseFixes.varianceFactors]。1 より大きいところは [ADAPTIVE_MIN_SPAN_S] の幅で見積もる）
     */
    internal fun adaptiveNoise(
        times: DoubleArray,
        velocities: List<VelocityObservation?>,
        base: Double,
        factors: DoubleArray? = null
    ): DoubleArray = DoubleArray(times.size) { k ->
        if (k == 0) return@DoubleArray base
        var from = k - 1
        var to = k
        // 1秒ごとに測ったところだけ、前後の点まで広げて見積もる
        while (factors != null && factors[k] > 1.0 && times[to] - times[from] < ADAPTIVE_MIN_SPAN_S) {
            val before = if (from > 0) times[k] - times[from - 1] else Double.MAX_VALUE
            val after = if (to < times.lastIndex) times[to + 1] - times[k - 1] else Double.MAX_VALUE
            if (min(before, after) > ADAPTIVE_MAX_REACH_S) break
            if (before <= after) from-- else to++
        }
        val a = velocities[from] ?: return@DoubleArray base
        val b = velocities[to] ?: return@DoubleArray base
        val dt = max(times[to] - times[from], 0.001)
        val change = hypot(b.east - a.east, b.north - a.north)
        val noise = sqrt(a.variance + b.variance)
        val acceleration = max(change - noise, 0.0) / dt
        if (!acceleration.isFinite()) base else max(base, min(acceleration, MAX_ADAPTIVE_ACCELERATION))
    }

    /**
     * 経路を平滑化した点のリストを返す（時刻・精度などは元の点のまま、座標のみ置き換え）
     */
    fun smooth(points: List<LocationEntity>, accelerationNoise: Double): List<LocationEntity> {
        if (points.size < 3) return points

        // 最初の点を原点とした平面座標（メートル）に変換
        val originLat = points.first().latitude
        val originLon = points.first().longitude
        val metersPerDegLat = 111_320.0
        val metersPerDegLon = 111_320.0 * cos(Math.toRadians(originLat))

        val times = DoubleArray(points.size) { (points[it].fixTime - points.first().fixTime) / 1000.0 }
        // 1秒ごとに測った点は、誤差が続けて同じ向きにずれるので、1点あたりの重みを下げる。角・急カーブの模擬走行で、
        // 3秒ごとの点より経路のずれが平均 0〜1m 小さい（まっすぐな道では変わらない）
        val factors = DenseFixes.varianceFactors(points)
        val variances = DoubleArray(points.size) {
            val sigma = measurementSigma(points[it])
            sigma * sigma * (factors?.get(it) ?: 1.0)
        }
        // 経度を前の点の近くに展開する。日付変更線をまたいでも数万kmの跳びにしない。
        var previousLon = originLon
        val east = DoubleArray(points.size) {
            previousLon = GeoMath.unwrapLongitude(previousLon, points[it].longitude)
            (previousLon - originLon) * metersPerDegLon
        }
        val north = DoubleArray(points.size) { (points[it].latitude - originLat) * metersPerDegLat }

        val velocities = points.map { velocityObservation(it) }
        val noise = adaptiveNoise(times, velocities, accelerationNoise, factors)
        val velocityVariances = DoubleArray(points.size) { velocities[it]?.variance?.times(factors?.get(it) ?: 1.0) ?: Double.NaN }
        val eastVelocities = DoubleArray(points.size) { velocities[it]?.east ?: Double.NaN }
        val northVelocities = DoubleArray(points.size) { velocities[it]?.north ?: Double.NaN }

        // 東西・南北を同じ歩調で前向きに推定し、外れた観測は2軸あわせて判定する（ゲーティング）
        val eastFilter = AxisFilter(times, east, noise, eastVelocities, velocityVariances, variances[0])
        val northFilter = AxisFilter(times, north, noise, northVelocities, velocityVariances, variances[0])
        for (k in 1 until points.size) {
            eastFilter.predict(k)
            northFilter.predict(k)
            val r = gatedVariance(
                variances[k],
                eastFilter.innovation(k), eastFilter.predictedVariance(k),
                northFilter.innovation(k), northFilter.predictedVariance(k)
            )
            eastFilter.update(k, r)
            northFilter.update(k, r)
        }
        val smoothedEast = eastFilter.smooth()
        val smoothedNorth = northFilter.smooth()

        return points.mapIndexed { i, p ->
            p.copy(
                latitude = originLat + smoothedNorth[i] / metersPerDegLat,
                longitude = GeoMath.normalizeLongitude(originLon + smoothedEast[i] / metersPerDegLon)
            )
        }
    }

    /**
     * 外れた観測の分散を広げる（イノベーションゲーティング）
     *
     * 2軸のイノベーションのマハラノビス距離² d² = Σ ν²/(P⁻ + R) が [GATE_CHI2] 以下なら [variance] のまま。
     * 超えたら、広げた後の d² がちょうど閾値になるように R を広げる（大きく外れるほど軽く扱う）。
     * 2軸の予測の分散 P⁻ が違っても、閾値ちょうどになる R を2次方程式で解く。
     */
    internal fun gatedVariance(
        variance: Double,
        innovationEast: Double,
        predictedEast: Double,
        innovationNorth: Double,
        predictedNorth: Double
    ): Double {
        val d2 = innovationEast * innovationEast / (predictedEast + variance) +
                innovationNorth * innovationNorth / (predictedNorth + variance)
        if (!d2.isFinite() || d2 <= GATE_CHI2) return variance
        // 広げた分散 x で d²(x) = νe²/(Pe + x) + νn²/(Pn + x) = G となる x を解く。両辺に (Pe + x)(Pn + x) を掛けると
        //   G x² + (G (Pe + Pn) - νe² - νn²) x + G Pe Pn - νe² Pn - νn² Pe = 0
        // d²(x) は x とともに減り、x = variance で G を超え、x → ∞ で 0 になるので、根は variance より大きい方の1つだけ
        val g = GATE_CHI2
        val e2 = innovationEast * innovationEast
        val n2 = innovationNorth * innovationNorth
        val b = g * (predictedEast + predictedNorth) - e2 - n2
        val c = g * predictedEast * predictedNorth - e2 * predictedNorth - n2 * predictedEast
        val widened = (-b + sqrt(b * b - 4 * g * c)) / (2 * g)
        return if (widened.isFinite()) max(variance, widened) else variance
    }

    /**
     * 1軸の等速度モデルで前向きカルマン → 後ろ向き RTS 平滑化
     *
     * 状態 x = [位置, 速度]、共分散 P は 2x2 対称行列 (p00, p01, p11) で持つ。
     * ゲーティングはしない（2軸を合わせて判定する [smooth] が行う）。
     *
     * @param accelerationNoise ステップごとの加速度のばらつき（k 番目は k-1 → k のステップ）
     * @param velocities 速度の観測（観測がない点は NaN）
     * @param velocityVariances 速度の観測の分散（観測がない点は NaN）
     */
    internal fun smoothAxis(
        times: DoubleArray,
        measurements: DoubleArray,
        variances: DoubleArray,
        accelerationNoise: DoubleArray,
        velocities: DoubleArray? = null,
        velocityVariances: DoubleArray? = null
    ): DoubleArray {
        val filter = AxisFilter(times, measurements, accelerationNoise, velocities, velocityVariances, variances[0])
        for (k in 1 until measurements.size) {
            filter.predict(k)
            filter.update(k, variances[k])
        }
        return filter.smooth()
    }

    /**
     * 1軸の等速度モデルのカルマンフィルタ（前向き）と RTS スムーザー（後ろ向き）
     *
     * 2軸を同じ歩調で進めてゲーティングできるよう、予測 → 観測の更新を1ステップずつ呼べる形にしている。
     * 呼ぶ順は k = 1, 2, … の順に [predict] → [update]、最後に [smooth]。
     */
    private class AxisFilter(
        private val times: DoubleArray,
        private val measurements: DoubleArray,
        private val accelerationNoise: DoubleArray,
        private val velocities: DoubleArray?,
        private val velocityVariances: DoubleArray?,
        initialVariance: Double
    ) {
        private val n = measurements.size

        // 予測値（RTSで使う）
        private val predPos = DoubleArray(n)
        private val predVel = DoubleArray(n)
        private val predP00 = DoubleArray(n)
        private val predP01 = DoubleArray(n)
        private val predP11 = DoubleArray(n)

        // フィルタ値
        private val pos = DoubleArray(n)
        private val vel = DoubleArray(n)
        private val p00 = DoubleArray(n)
        private val p01 = DoubleArray(n)
        private val p11 = DoubleArray(n)

        init {
            // 初期化: 最初の観測をそのまま採用、速度は観測があればそれ、なければ不明
            val v0 = velocityAt(0)
            pos[0] = measurements[0]
            vel[0] = v0 ?: 0.0
            p00[0] = initialVariance
            p01[0] = 0.0
            p11[0] = if (v0 != null) velocityVariances!![0] else INITIAL_VELOCITY_VARIANCE
            predPos[0] = pos[0]; predVel[0] = vel[0]
            predP00[0] = p00[0]; predP01[0] = p01[0]; predP11[0] = p11[0]
        }

        private fun velocityAt(k: Int): Double? {
            val v = velocities?.get(k) ?: return null
            val r = velocityVariances?.get(k) ?: return null
            return if (v.isNaN() || r.isNaN() || r <= 0.0) null else v
        }

        /** 予測: x' = F x, P' = F P Fᵀ + Q */
        fun predict(k: Int) {
            val dt = max(times[k] - times[k - 1], 0.001)
            val q = accelerationNoise[k] * accelerationNoise[k]
            val dt2 = dt * dt
            predPos[k] = pos[k - 1] + dt * vel[k - 1]
            predVel[k] = vel[k - 1]
            predP00[k] = p00[k - 1] + 2 * dt * p01[k - 1] + dt2 * p11[k - 1] + q * dt2 * dt2 / 4
            predP01[k] = p01[k - 1] + dt * p11[k - 1] + q * dt2 * dt / 2
            predP11[k] = p11[k - 1] + q * dt2
        }

        /** 位置の観測と予測の差（[predict] の後に呼ぶ） */
        fun innovation(k: Int): Double = measurements[k] - predPos[k]

        /** 予測した位置の分散（[predict] の後に呼ぶ） */
        fun predictedVariance(k: Int): Double = predP00[k]

        /** 観測で更新する。位置の観測の分散は [variance]（ゲーティングで広げた値のこともある） */
        fun update(k: Int, variance: Double) {
            val a00 = predP00[k]
            val a01 = predP01[k]
            val a11 = predP11[k]

            // 更新1: 位置の観測（H = [1, 0]）
            val s = a00 + variance
            val k0 = a00 / s
            val k1 = a01 / s
            val innovation = measurements[k] - predPos[k]
            var x = predPos[k] + k0 * innovation
            var v = predVel[k] + k1 * innovation
            var n00 = (1 - k0) * a00
            var n01 = (1 - k0) * a01
            var n11 = a11 - k1 * a01

            // 更新2: 速度の観測（H = [0, 1]）。位置と速度の誤差は独立なので順に更新すればよい
            val vm = velocityAt(k)
            if (vm != null) {
                val sv = n11 + velocityVariances!![k]
                val g0 = n01 / sv
                val g1 = n11 / sv
                val vInnovation = vm - v
                x += g0 * vInnovation
                v += g1 * vInnovation
                val m00 = n00 - g0 * n01
                val m01 = n01 - g0 * n11
                val m11 = n11 - g1 * n11
                n00 = m00; n01 = m01; n11 = m11
            }

            pos[k] = x; vel[k] = v
            p00[k] = n00; p01[k] = n01; p11[k] = n11
        }

        /** 後ろ向き RTS: x_s[k] = x[k] + C (x_s[k+1] - x_pred[k+1]),  C = P[k] Fᵀ P_pred[k+1]⁻¹ */
        fun smooth(): DoubleArray {
            val sPos = pos.copyOf()
            val sVel = vel.copyOf()
            for (k in n - 2 downTo 0) {
                val dt = max(times[k + 1] - times[k], 0.001)
                // P[k] Fᵀ
                val m00 = p00[k] + dt * p01[k]
                val m01 = p01[k]
                val m10 = p01[k] + dt * p11[k]
                val m11 = p11[k]
                // P_pred[k+1]⁻¹
                val det = predP00[k + 1] * predP11[k + 1] - predP01[k + 1] * predP01[k + 1]
                if (det <= 1e-12) continue
                val i00 = predP11[k + 1] / det
                val i01 = -predP01[k + 1] / det
                val i11 = predP00[k + 1] / det
                // C = (P Fᵀ) P_pred⁻¹
                val c00 = m00 * i00 + m01 * i01
                val c01 = m00 * i01 + m01 * i11
                val c10 = m10 * i00 + m11 * i01
                val c11 = m10 * i01 + m11 * i11

                val dPos = sPos[k + 1] - predPos[k + 1]
                val dVel = sVel[k + 1] - predVel[k + 1]
                sPos[k] = pos[k] + c00 * dPos + c01 * dVel
                sVel[k] = vel[k] + c10 * dPos + c11 * dVel
            }
            return sPos
        }
    }
}
