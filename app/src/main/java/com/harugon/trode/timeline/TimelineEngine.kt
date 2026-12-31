package com.harugon.trode.timeline

import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.ModeCorrectionEntity
import com.harugon.trode.timeline.TimelineConfig as C
import kotlin.math.max
import kotlin.math.min

/**
 * タイムラインエンジン
 *
 * ================================================================================
 * 処理フロー
 * ================================================================================
 *
 * 1. 前処理: 却下済み・低精度点の除外、同時刻重複の除去、衛星が途切れた間の古い位置（[StaleFixes]）と
 *    スパイク（行って即戻る外れ点）の除去
 * 2. 滞在検出: 精度で重み付けした重心から半径内に3分以上（設定で変えられる）とどまった区間を検出。
 *    屋内でのGPSの一時的な跳びは「はみ出し」として許容し、滞在を分断しない。
 *    半径内であれば記録の空白（Doze等）をまたいでも同じ滞在とみなす。
 * 3. 滞在の結合: 同じ場所の連続した滞在のうち、間の移動がドリフトにすぎないものを結合。
 *    ただし、気圧で階を移ったと分かり、横にも離れていれば、近くても分ける（[StayLevels]）。
 *    歩いて離れて戻ったと確かめられる時間（近所の散歩）も、滞在から移動に分ける。
 * 4. 移動の構築: 滞在と滞在の間を移動とし、20分以上の記録の空白は「記録なし」として分離。
 *    地下・トンネルで粗い測位だけが続いた空白は推定の移動とし、隣り合う乗り物の移動とは1つにまとめる。
 *    地上の乗り物では届かない速さの区間は飛行機とする（[Flights]）。
 * 5. 移動手段の分割: 区間ごとの速度分布（時間で重み付けした中央値・p85）とAR投票を組み合わせて
 *    徒歩→電車→徒歩のように移動手段ごとに分割する。
 *    端末の歩数を数えていたと確かめられれば、乗り物・自転車に挟まった歩数のない短い徒歩は隣の手段にする
 *    （ユーザーが移動手段を直した時間帯には手を付けない）。
 * 6. 範囲クリップ: 表示する日付の範囲に切り詰め、進行中の滞在・移動を判定。
 *
 * android.* に依存しない純粋関数のため、JVMユニットテストで検証できる。
 */
object TimelineEngine {

    /**
     * 判定の版（確定した日に、どの版の判定で作ったかとして保存する）
     *
     * 同じ記録・同じ設定から作るタイムラインが変わる修正（滞在・移動・移動手段・記録なしの判定）を入れたら1つ上げる。
     * 確定した日は作り直さないので、古い版で作った日を見分けられるようにしておく（作り直すのは明示的に行う）。
     * 表示だけの変更・速さの改善など、判定の結果が変わらない修正では上げない。
     *
     * 2: 気圧で分かる階の移動と横の離れ方がそろい、歩いて離れたと歩数で確かめられれば、近くの滞在でも分ける。
     *    歩いた歩数では届かない位置の跳び（行って戻る）を除く。車から徒歩・徒歩から車の境目を、歩き始め・歩き終わりに合わせる。
     *    置いてあると確かめられた Wi-Fi につながったままの間の、位置の跳びを除き、分かれた滞在をつなぐ（WifiEvidence）。
     * 3: 近くを歩いて同じ場所に戻った時間（犬の散歩など）を、滞在に含めず移動として残す（[separateWalks]）。
     * 4: 走っている途中で衛星が途切れた間（トンネルなど）に届く、前後の走りと合わない古い位置を除く（StaleFixes）。
     * 5: 同じ場所の滞在にはさまれた、精度の悪い点だけの短い滞在を、位置のずれとみなす（[dropDriftStays]）。
     * 6: 地上の乗り物では届かない速さの移動を、飛行機とみなす（[Flights]。それまでは記録なしと「車/電車」に分かれていた）。
     * 7: 岸から離れた海の上を続けて通った移動を、船とみなす（[Voyages]。それまでは速さで「自転車」や「車/電車」になっていた）。
     */
    const val VERSION = 7

    /** 範囲クリップ後に残す滞在の最小時間 */
    private const val MIN_CLIPPED_VISIT_MS = 60 * 1000L

    /**
     * タイムラインを構築する
     *
     * @param locations 位置情報（順不同、却下点を含んでよい）。日付の前後に余裕を持たせて渡すと、
     *                  日付をまたぐ滞在を正しく検出できる。
     * @param activities ARサンプル（移動手段推定の補助として使用）
     * @param rangeStart 出力範囲の開始時刻
     * @param rangeEnd 出力範囲の終了時刻
     * @param now 現在時刻（進行中判定用）
     * @param params ユーザー設定（滞在の最短時間・精度上限・平滑化）
     * @param coarseLocations 精度不足で却下された粗い測位（地下鉄などの推定の根拠に使う）
     * @param steps 端末の歩数（移動手段の判定の補助。null なら使わない）
     * @param modeCorrections ユーザーによる移動手段の修正。歩数で徒歩を隣の手段にするのは、徒歩にも隣の区間にも
     *   修正が重ならないときだけ（ModeCorrections は修正と重なる移動の全体を直すので、つないだ移動の全体に
     *   修正が広がらないようにする）
     * @param pressure 気圧（地下にいたかの補助の証拠。null なら使わない）
     * @param wifi つないだ Wi-Fi（同じ所にとどまっていたかの補助の証拠。null なら使わない）
     * @param walks 近所の散歩を滞在から分けるか（false は、答え合わせで前の版と比べるときだけ）
     * @param drift 場所ごとの位置のずれの癖（null なら使わない。今は答え合わせで試すだけ）
     * @return 時刻昇順のセグメント
     */
    fun build(
        locations: List<LocationEntity>,
        activities: List<ActivityEntity>,
        rangeStart: Long,
        rangeEnd: Long,
        now: Long,
        params: TimelineParams = TimelineParams(),
        coarseLocations: List<LocationEntity> = emptyList(),
        steps: StepEvidence? = null,
        modeCorrections: List<ModeCorrectionEntity> = emptyList(),
        pressure: PressureEvidence? = null,
        decisions: StayDecisions? = null,
        wifi: WifiEvidence? = null,
        walks: Boolean = true,
        drift: DriftProfiles? = null
    ): List<TimelineSegment> {
        val usable = usablePoints(locations, params.maxAccuracyM, now, decisions)
        val cleaned = removeOutliers(DenseFixes.thin(usable), steps, decisions)
        val held = if (wifi == null) cleaned else removeHeldJumps(cleaned, wifi, steps, decisions)
        val points = drift?.soften(held, steps, activities) ?: held
        if (points.isEmpty()) return emptyList()

        val detected = dropDriftStays(points, detectStays(points, params.stayMinDurationMs), steps, decisions)
        val merged = mergeStays(points, if (wifi == null) detected else joinHeldStays(points, detected, wifi, steps, decisions), decisions)
        val byHeight = if (pressure == null) Separation(merged) else separateByHeight(points, merged, pressure, steps, params.stayMinDurationMs, decisions)
        val separated = if (walks) separateWalks(points, byHeight, steps, wifi, params.stayMinDurationMs, decisions) else byHeight
        val stays = absorbEdgeNoise(points, separated.stays)
        val arIndex = ActivityIndex(activities)
        val coarseIndex = CoarseIndex(coarseLocations)
        val stepRule = steps?.let { SteplessWalkRule(it, modeCorrections, decisions) }
        val segments = Voyages.apply(dropTinyTrips(
            assemble(points, stays, arIndex, coarseIndex, params.smoothing, stepRule, pressure),
            separated.borders,
            decisions
        ))
        val clipped = clipToRange(segments, rangeStart, rangeEnd, now, points.last().fixTime)
        return withDensePaths(clipped, points, DenseFixes.restore(points, usable), params.smoothing)
    }

    /** 1秒ごとに測った移動の経路を、間引く前の点で描き直す（区間・手段・距離は、間引いた点で決めたまま） */
    private fun withDensePaths(
        segments: List<TimelineSegment>, judged: List<LocationEntity>, all: List<LocationEntity>, smoothing: Boolean
    ): List<TimelineSegment> {
        if (all.size == judged.size) return segments
        return segments.map { segment ->
            if (segment !is TripSegment) return@map segment
            val range = segment.startTime..segment.endTime
            if (all.count { it.fixTime in range } == judged.count { it.fixTime in range }) segment
            else segment.copy(points = tripPath(all, segment.startTime, segment.endTime, segment.mode, smoothing, segment.inference))
        }
    }

    // ============================================================
    // 1. 前処理
    // ============================================================

    internal fun preprocess(
        locations: List<LocationEntity>,
        maxAccuracyM: Float = C.MAX_ACCURACY_M,
        now: Long = Long.MAX_VALUE / 2,
        steps: StepEvidence? = null,
        decisions: StayDecisions? = null
    ): List<LocationEntity> = removeOutliers(DenseFixes.thin(usablePoints(locations, maxAccuracyM, now, decisions)), steps, decisions)

    /** 経路を描く点（[preprocess] の点の間に、1秒ごとに測った点を戻したもの） */
    internal fun pathPoints(judged: List<LocationEntity>, locations: List<LocationEntity>, maxAccuracyM: Float): List<LocationEntity> =
        DenseFixes.restore(judged, usablePoints(locations, maxAccuracyM))

    /** 判定に使える点（精度のよい採用済みの点を時刻順に並べ、同じ時刻の重複と、衛星が途切れた間の古い位置を除く） */
    private fun usablePoints(
        locations: List<LocationEntity>, maxAccuracyM: Float, now: Long = Long.MAX_VALUE / 2, decisions: StayDecisions? = null
    ): List<LocationEntity> {
        // 未来の時刻の点（端末の時計のずれ）は、記録側で採用済みでも念のため除く
        val latestAllowed = now + C.FUTURE_TOLERANCE_MS
        val usable = locations
            .filter {
                it.isAdopted && accuracyOf(it) <= maxAccuracyM && isValidCoordinate(it) &&
                        it.fixTime <= latestAllowed
            }
            .sortedBy { it.fixTime }

        // 同一時刻の重複は精度の良い方を残す
        val deduped = ArrayList<LocationEntity>(usable.size)
        for (p in usable) {
            val last = deduped.lastOrNull()
            if (last != null && last.fixTime == p.fixTime) {
                if (accuracyOf(p) < accuracyOf(last)) deduped[deduped.lastIndex] = p
            } else {
                deduped.add(p)
            }
        }
        return StaleFixes.remove(deduped, decisions)
    }

    private fun removeOutliers(points: List<LocationEntity>, steps: StepEvidence?, decisions: StayDecisions?): List<LocationEntity> {
        val plausible = removeSpikes(points)
        return if (steps == null) plausible else removeStepJumps(plausible, steps, decisions)
    }

    /**
     * 歩いているときの、歩数では届かない跳びを除く
     *
     * 高い建物の間や地下街の出入口では、衛星の電波の反射で100m以上離れた位置が1〜2分続き、元の場所に戻ることがある。
     * 精度の値は良いまま（数m）のことも、点の数が [removeSpikes] の上限を超えることも多いので、歩数で見分ける。
     *
     * A →（S1..Sk）→ C で、C が A の近くに戻っていて、行きか帰りの距離が、その間の歩数で歩ける距離をはっきり超えるときに S を除く。
     * - 歩いていたと確かめられるとき（1分あたりの歩数）だけ。乗り物の移動・座っているときは変えない
     * - GPS速度が速い移動を裏付けていれば、乗り物での往復として残す
     * - 戻ってこない跳びは、どちらの位置が正しいか分からないので残す
     */
    internal fun removeStepJumps(points: List<LocationEntity>, steps: StepEvidence, decisions: StayDecisions? = null): List<LocationEntity> {
        val result = ArrayList<LocationEntity>(points.size)
        var i = 0
        while (i < points.size) {
            result.add(points[i])
            val back = returnFromJump(points, i, steps)
            if (back != null) {
                decisions?.add(
                    points[i + 1].fixTime, points[back - 1].fixTime,
                    "歩数では届かない跳びの ${back - i - 1}点を除いた（行き ${StayDecisions.meters(dist(points[i], points[i + 1]))}・" +
                            "帰り ${StayDecisions.meters(dist(points[back - 1], points[back]))}・" +
                            "${StayDecisions.steps(steps.countedSteps(points[i].fixTime, points[back].fixTime))}）"
                )
            }
            i = back ?: (i + 1)
        }
        return result
    }

    /** 点 [from] の次から歩数では届かない跳びが始まっているとき、戻ってきた点の番号（そうでなければ null） */
    private fun returnFromJump(points: List<LocationEntity>, from: Int, steps: StepEvidence): Int? {
        val a = points[from]
        val first = points.getOrNull(from + 1) ?: return null
        val outward = dist(a, first)
        if (outward < C.STEP_JUMP_MIN_DISTANCE_M) return null
        for (k in from + 2 until points.size) {
            val c = points[k]
            if (c.fixTime - a.fixTime > C.STEP_JUMP_MAX_DURATION_MS) return null
            val back = dist(points[k - 1], c)
            if (back < C.STEP_JUMP_MIN_DISTANCE_M || dist(a, c) > C.SPIKE_RETURN_RATIO * min(outward, back)) continue
            val counted = steps.countedSteps(a.fixTime, c.fixTime) ?: return null
            if (counted / ((c.fixTime - a.fixTime) / 60_000.0) < C.STEP_JUMP_MIN_CADENCE) return null
            val jumped = points.subList(from + 1, k)
            if (jumped.count { (it.speed ?: 0f) >= C.STEP_JUMP_RIDE_SPEED_MPS && accuracyOf(it) <= C.GPS_SPEED_MAX_ACCURACY_M } * 2 >= jumped.size) return null
            return k.takeIf { isBeyondSteps(a, first, steps) || isBeyondSteps(points[k - 1], c, steps) }
        }
        return null
    }

    /**
     * 置いてある Wi-Fi につながったままなのに、遠くへ跳んで戻る点を除く
     *
     * 屋内では、数百m離れた位置が何十分も続くことがあり、短い跳びの除去（[removeSpikes]・[removeStepJumps]）では残る。
     * 持ち歩くルーターでの本当の外出を消さないよう、次のすべてがそろうときだけ除く。
     * - 跳ぶ前から戻ったあとまで、同じ所の機器に切れずにつながっている
     * - 行きも帰りも、途中の点のない跳びで、その間の歩数では届かない（歩数が分からなければ、ほかの所で一度もつないだことのない機器だけ）
     * - 乗り物の速さの点が続いていない
     */
    internal fun removeHeldJumps(
        points: List<LocationEntity>, wifi: WifiEvidence, steps: StepEvidence?, decisions: StayDecisions? = null
    ): List<LocationEntity> {
        /** つながっている機器の所からの距離（つながっていなければ null） */
        fun away(p: LocationEntity): Double? = wifi.anchorAt(p.fixTime)?.let { GeoMath.distance(it.latitude, it.longitude, p.latitude, p.longitude) }
        val result = ArrayList<LocationEntity>(points.size)
        var i = 0
        while (i < points.size) {
            result.add(points[i])
            var back = i + 1
            if ((away(points[i]) ?: Double.MAX_VALUE) <= WifiEvidence.FAR_M) {
                while (back < points.size && (away(points[back]) ?: 0.0) > WifiEvidence.FAR_M) back++
            }
            if (back > i + 1 && back < points.size && isHeldJump(points, i, back, wifi, steps)) {
                decisions?.add(
                    points[i + 1].fixTime, points[back - 1].fixTime,
                    "同じ Wi-Fi につながったままなので、遠くへ跳んだ ${back - i - 1}点を除いた（${StayDecisions.meters(dist(points[i], points[i + 1]))}）"
                )
                i = back
            } else {
                i++
            }
        }
        return result
    }

    private fun isHeldJump(points: List<LocationEntity>, from: Int, back: Int, wifi: WifiEvidence, steps: StepEvidence?): Boolean {
        if (!wifi.isHeld(points[from].fixTime, points[back].fixTime)) return false
        val riding = points.subList(from + 1, back).count { (it.speed ?: 0f) >= C.STEP_JUMP_RIDE_SPEED_MPS && accuracyOf(it) <= C.GPS_SPEED_MAX_ACCURACY_M }
        if (riding >= 2) return false
        val isCertain = wifi.anchorAt(points[from].fixTime)?.isCertain == true
        fun isJump(a: LocationEntity, b: LocationEntity): Boolean {
            val counted = steps?.countedSteps(a.fixTime - C.STEP_JUMP_MARGIN_MS, b.fixTime + C.STEP_JUMP_MARGIN_MS)
            if (counted != null) return isBeyondSteps(a, b, steps)
            val error = kotlin.math.hypot(accuracyOf(a).toDouble(), accuracyOf(b).toDouble()) * C.STEP_JUMP_ERROR_RATIO
            return isCertain && dist(a, b) - error >= C.HELD_JUMP_MIN_EXCESS_M
        }
        return isJump(points[from], points[from + 1]) && isJump(points[back - 1], points[back])
    }

    /** [from] → [to] の距離が、測位の誤差を見込んでも、その間の歩数で歩ける距離をはっきり超えるか */
    private fun isBeyondSteps(from: LocationEntity, to: LocationEntity, steps: StepEvidence): Boolean {
        // 歩数はまとめて届くことがあるので、前後に少し広げて数える
        val counted = steps.countedSteps(from.fixTime - C.STEP_JUMP_MARGIN_MS, to.fixTime + C.STEP_JUMP_MARGIN_MS) ?: return false
        val error = kotlin.math.hypot(accuracyOf(from).toDouble(), accuracyOf(to).toDouble()) * C.STEP_JUMP_ERROR_RATIO
        return dist(from, to) - error - counted * C.MAX_STRIDE_M >= C.STEP_JUMP_MIN_EXCESS_M
    }

    /**
     * スパイク・バースト除去
     *
     * A →（B1..Bk）→ C で、B だけが経路から大きく外れている場合に B を外れ点として除く（k ≤ 3）。
     * - 静止に近い場面: C が A の近くに戻っており、往復の見かけ速度がありえない（従来のスパイク判定）
     * - 移動中の場面: B が A–C の線分から大きく離れ、B に入る/戻る見かけの速度が
     *   A→C の進み具合よりはるかに速い（マルチパスで2〜3点続けて跳ぶケース）
     * GPS速度が見かけの速度を裏付けていれば、本物の寄り道（Uターン等）として残す。
     */
    internal fun removeSpikes(points: List<LocationEntity>): List<LocationEntity> {
        var current = points
        repeat(3) {
            if (current.size < 3) return current
            val result = ArrayList<LocationEntity>(current.size)
            result.add(current.first())
            var removed = false
            var i = 1
            while (i < current.size - 1) {
                val anchor = result.last()
                val burstLength = (1..C.BURST_MAX_POINTS).firstOrNull { k ->
                    i + k < current.size && isBurst(anchor, current.subList(i, i + k), current[i + k])
                }
                if (burstLength != null) {
                    removed = true
                    i += burstLength
                } else {
                    result.add(current[i])
                    i++
                }
            }
            while (i < current.size) result.add(current[i++])
            if (!removed) return result
            current = result
        }
        return current
    }

    private fun isBurst(a: LocationEntity, burst: List<LocationEntity>, c: LocationEntity): Boolean {
        if (burst.size == 1 && isSpike(a, burst.first(), c)) return true

        if (c.fixTime <= a.fixTime) return false
        if (burst.last().fixTime - burst.first().fixTime > C.BURST_MAX_DURATION_MS) return false

        // 跳んだ点がすべて A–C の線分から十分離れている
        if (burst.any { offsetFromSegment(it, a, c) < C.SPIKE_MIN_DISTANCE_M }) return false

        // 跳びに入る・戻る見かけの速度が、A→C の進み具合よりはるかに速い
        val directSpeed = dist(a, c) / ((c.fixTime - a.fixTime) / 1000.0)
        val threshold = max(C.SPIKE_MIN_SPEED_MPS, C.BURST_SPEED_RATIO * directSpeed)
        val inSpeed = apparentSpeed(a, burst.first())
        val outSpeed = apparentSpeed(burst.last(), c)
        if (inSpeed <= threshold || outSpeed <= threshold) return false

        // GPS速度が見かけの速度を裏付けていれば本物の移動（Uターン等）
        val confirmedByDoppler = burst.all { p ->
            val speed = p.speed?.toDouble() ?: return@all false
            accuracyOf(p) <= C.GPS_SPEED_MAX_ACCURACY_M &&
                    kotlin.math.abs(speed - inSpeed) <= inSpeed * C.BURST_DOPPLER_TOLERANCE
        }
        return !confirmedByDoppler
    }

    private fun apparentSpeed(from: LocationEntity, to: LocationEntity): Double {
        val dtSec = (to.fixTime - from.fixTime) / 1000.0
        return if (dtSec <= 0) Double.MAX_VALUE else dist(from, to) / dtSec
    }

    /**
     * 点 p から線分 A–C までの距離（メートル、A 付近の平面近似）
     */
    internal fun offsetFromSegment(p: LocationEntity, a: LocationEntity, c: LocationEntity): Double {
        val metersPerDegLat = 111_320.0
        val metersPerDegLon = 111_320.0 * kotlin.math.cos(Math.toRadians(a.latitude))
        val cx = GeoMath.longitudeDelta(a.longitude, c.longitude) * metersPerDegLon
        val cy = (c.latitude - a.latitude) * metersPerDegLat
        val px = GeoMath.longitudeDelta(a.longitude, p.longitude) * metersPerDegLon
        val py = (p.latitude - a.latitude) * metersPerDegLat
        val lengthSq = cx * cx + cy * cy
        if (lengthSq < 1e-6) return kotlin.math.sqrt(px * px + py * py)
        val t = ((px * cx + py * cy) / lengthSq).coerceIn(0.0, 1.0)
        val dx = px - t * cx
        val dy = py - t * cy
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }

    private fun isSpike(a: LocationEntity, b: LocationEntity, c: LocationEntity): Boolean {
        val dAB = dist(a, b)
        val dBC = dist(b, c)
        if (dAB < C.SPIKE_MIN_DISTANCE_M || dBC < C.SPIKE_MIN_DISTANCE_M) return false

        val dAC = dist(a, c)
        if (dAC > C.SPIKE_RETURN_RATIO * min(dAB, dBC)) return false

        val dtSec = (c.fixTime - a.fixTime) / 1000.0
        if (dtSec <= 0) return true
        val apparentSpeed = (dAB + dBC) / dtSec
        val muchWorseAccuracy = accuracyOf(b) > 2.5f * max(accuracyOf(a), accuracyOf(c))

        return apparentSpeed > C.SPIKE_MIN_SPEED_MPS || (muchWorseAccuracy && apparentSpeed > 3.0)
    }

    // ============================================================
    // 2. 滞在検出
    // ============================================================

    /**
     * 滞在候補（points のインデックス範囲）
     *
     * @property inliers 半径内に収まった点のインデックス（重心計算に使用。両端は [startIdx]・[endIdx] より内側のことがある）
     */
    internal data class Stay(
        val startIdx: Int,
        val endIdx: Int,
        val inliers: List<Int>,
        val lat: Double,
        val lon: Double,
        val radius: Double
    )

    internal fun detectStays(
        points: List<LocationEntity>,
        minDurationMs: Long = C.STAY_MIN_DURATION_MS
    ): List<Stay> {
        val stays = mutableListOf<Stay>()
        val n = points.size
        var i = 0

        while (i < n) {
            val first = points[i]
            val centroid = Centroid()
            centroid.add(first)
            val inliers = mutableListOf(i)
            var lastIn = i
            var j = i + 1

            while (j < n) {
                val p = points[j]
                val d = GeoMath.distance(centroid.lat, centroid.lon, p.latitude, p.longitude)
                val radius = stayRadius(accuracyOf(p).toDouble(), centroid.meanAccuracy)
                // 中心がゆっくり引きずられて滞在が伸び続けないよう、最初の点からの距離にも上限を設ける
                val withinDriftCap = dist(first, p) <= radius * C.STAY_DRIFT_CAP_FACTOR

                if (d <= radius && withinDriftCap) {
                    centroid.add(p)
                    inliers.add(j)
                    lastIn = j
                    j++
                    continue
                }

                // 半径外: 一時的な跳び（はみ出し）か、本当の出発かを見極める
                val awayMs = p.fixTime - points[lastIn].fixTime
                val plausibleDrift = d <= max(C.EXCURSION_MAX_DISTANCE_M, accuracyOf(p) * 2.0)
                if (!plausibleDrift || awayMs > C.EXCURSION_MAX_DURATION_MS) break
                j++
            }

            val duration = points[lastIn].fixTime - points[i].fixTime
            if (lastIn > i && duration >= minDurationMs) {
                val stay = trimStay(points, inliers, minDurationMs)
                if (stay != null) {
                    stays.add(stay)
                    i = stay.endIdx + 1
                    continue
                }
            }
            i++
        }
        return stays
    }

    /**
     * 滞在の両端から、確定した重心に対して半径外の点（到着・出発の途中点）を削る
     *
     * 半径内でも、精度の良いGPS速度で動いている点（[isMovingFix]）は到着・出発の途中なので削る。
     * 5秒ごとに測位すると、出発してから半径を出るまでの点が何点も滞在に入り、重心を進行方向へ引っ張って、
     * 移動の両端が70mほど短くなっていた。
     */
    private fun trimStay(points: List<LocationEntity>, inliers: List<Int>, minDurationMs: Long): Stay? {
        val first = buildStay(points, inliers)
        var from = 0
        var to = inliers.lastIndex
        while (from < to && distTo(points[inliers[from]], first) > first.radius) from++
        while (to > from && distTo(points[inliers[to]], first) > first.radius) to--
        while (from < to && isMovingFix(points[inliers[from]])) from++
        while (to > from && isMovingFix(points[inliers[to]])) to--

        val trimmed = inliers.subList(from, to + 1)
        if (trimmed.size < 2) return null
        val duration = points[trimmed.last()].fixTime - points[trimmed.first()].fixTime
        if (duration < minDurationMs) return null
        return buildStay(points, trimmed)
    }

    /** 精度の良いGPS速度（ドップラー）が、止まっているとは言えない速さか */
    private fun isMovingFix(p: LocationEntity): Boolean =
        accuracyOf(p) <= C.GPS_SPEED_MAX_ACCURACY_M && (p.speed ?: 0f) >= C.STAY_EDGE_MOVING_SPEED_MPS

    private fun buildStay(points: List<LocationEntity>, inliers: List<Int>): Stay {
        val centroid = Centroid()
        inliers.forEach { centroid.add(points[it]) }
        val distances = inliers
            .map { GeoMath.distance(centroid.lat, centroid.lon, points[it].latitude, points[it].longitude) }
            .sorted()
        val spread = GeoMath.percentile(distances, 0.8)
        val radius = max(spread, stayRadius(centroid.meanAccuracy, centroid.meanAccuracy))
            .coerceAtMost(C.STAY_RADIUS_MAX_M)
        return Stay(
            startIdx = inliers.first(),
            endIdx = inliers.last(),
            inliers = inliers.toList(),
            lat = centroid.lat,
            lon = centroid.lon,
            radius = radius
        )
    }

    /** 続く2つの滞在をつなぐ（重心の計算に使わない時間〔[joinHeldStays] で合わせた短いほう〕も、滞在に残す） */
    private fun joinStays(points: List<LocationEntity>, a: Stay, b: Stay): Stay =
        buildStay(points, a.inliers + b.inliers).copy(startIdx = a.startIdx, endIdx = b.endIdx)

    private fun stayRadius(pointAccuracy: Double, clusterAccuracy: Double): Double {
        return (max(pointAccuracy, clusterAccuracy) + C.STAY_RADIUS_ACCURACY_MARGIN_M)
            .coerceIn(C.STAY_RADIUS_MIN_M, C.STAY_RADIUS_MAX_M)
    }

    // ============================================================
    // 3. 滞在の結合
    // ============================================================

    /**
     * 屋内の測位のずれが、近くの別の滞在に見えたものを除く（前後の滞在は [mergeStays] でつながる）
     *
     * 滞在とみなす時間を短くすると、部屋にいるままずれた数分の位置も、滞在の条件を満たす。次のすべてを満たすときだけ、ずれとみなす。
     * - 短く（[C.DRIFT_STAY_MAX_MS] 未満）、前後が同じ場所の滞在で、そこから大きく離れていない
     * - 精度のよい点が1つもない（近くの店に本当に行けば、行き来か店の前で、たいてい精度のよい点が残る）
     * - 歩数で、往復できるだけ歩いたと確かめられない
     */
    internal fun dropDriftStays(
        points: List<LocationEntity>, stays: List<Stay>, steps: StepEvidence? = null, decisions: StayDecisions? = null
    ): List<Stay> {
        if (stays.size < 3) return stays
        val kept = mutableListOf(stays.first())
        for (i in 1 until stays.lastIndex) {
            val stay = stays[i]
            val prev = kept.last()
            val next = stays[i + 1]
            val from = points[stay.startIdx].fixTime
            val to = points[stay.endIdx].fixTime
            val away = GeoMath.distance(prev.lat, prev.lon, stay.lat, stay.lon)
            val drifted = to - from < C.DRIFT_STAY_MAX_MS &&
                    (prev.endIdx + 1 until next.startIdx).all { accuracyOf(points[it]) > C.GPS_SPEED_MAX_ACCURACY_M } &&
                    shouldMerge(points, prev, next) &&
                    (steps?.countedSteps(points[prev.endIdx].fixTime, points[next.startIdx].fixTime) ?: 0.0) * C.MAX_STRIDE_M < away * 2
            if (drifted) decisions?.add(from, to, "前後と同じ場所での位置のずれとみなし、滞在にしなかった（離れた距離 ${StayDecisions.meters(away)}）")
            else kept.add(stay)
        }
        kept.add(stays.last())
        return kept
    }

    internal fun mergeStays(points: List<LocationEntity>, stays: List<Stay>, decisions: StayDecisions? = null): List<Stay> {
        if (stays.size < 2) return stays
        val merged = mutableListOf(stays.first())
        for (stay in stays.drop(1)) {
            val prev = merged.last()
            val merges = shouldMerge(points, prev, stay)
            decisions?.add(
                points[prev.endIdx].fixTime, points[stay.startIdx].fixTime,
                "前後の滞在を" + (if (merges) "つないだ" else "分けたままにした") +
                        "（中心の間 ${StayDecisions.meters(GeoMath.distance(prev.lat, prev.lon, stay.lat, stay.lon))}・" +
                        "間に離れた距離 ${StayDecisions.meters(excursion(points, prev, stay))}）"
            )
            if (merges) {
                merged[merged.lastIndex] = joinStays(points, prev, stay)
            } else {
                merged.add(stay)
            }
        }
        return merged
    }

    /**
     * 置いてある Wi-Fi につながったまま、位置のずれだけで分かれた滞在をつなぐ
     *
     * 歩数を数えていて、離れた距離の半分も歩いていないときだけ（同じ Wi-Fi の届く隣の店へ歩いたのなら、分けたままにする）。
     * 中心は、ずれた側に引っ張られないよう、長いほうの滞在のものにする。
     */
    internal fun joinHeldStays(
        points: List<LocationEntity>, stays: List<Stay>, wifi: WifiEvidence, steps: StepEvidence?, decisions: StayDecisions? = null
    ): List<Stay> {
        if (stays.size < 2 || steps == null) return stays
        fun duration(stay: Stay) = points[stay.endIdx].fixTime - points[stay.startIdx].fixTime
        fun isNear(stay: Stay, anchor: WifiEvidence.Anchor) =
            GeoMath.distance(stay.lat, stay.lon, anchor.latitude, anchor.longitude) <= WifiEvidence.HELD_M
        val joined = mutableListOf(stays.first())
        for (stay in stays.drop(1)) {
            val prev = joined.last()
            val from = points[prev.endIdx].fixTime
            val to = points[stay.startIdx].fixTime
            val apart = GeoMath.distance(prev.lat, prev.lon, stay.lat, stay.lon)
            val anchor = wifi.anchorAt(from)
            val walked = steps.countedSteps(from, to)
            // 近くの滞在は、今までの決まり（shouldMerge）でつなぐ
            if (shouldMerge(points, prev, stay) || anchor == null || walked == null || walked * C.MAX_STRIDE_M >= apart / 2 ||
                !isNear(prev, anchor) || !isNear(stay, anchor) || !wifi.isHeld(from, to)
            ) {
                joined.add(stay)
                continue
            }
            decisions?.add(from, to, "同じ Wi-Fi につながったままなので、前後の滞在をつないだ（中心の間 ${StayDecisions.meters(apart)}・${StayDecisions.steps(walked)}）")
            val main = if (duration(prev) >= duration(stay)) prev else stay
            joined[joined.lastIndex] = main.copy(startIdx = prev.startIdx, endIdx = stay.endIdx)
        }
        return joined
    }

    private fun shouldMerge(points: List<LocationEntity>, a: Stay, b: Stay): Boolean {
        val centerDistance = GeoMath.distance(a.lat, a.lon, b.lat, b.lon)
        if (centerDistance > max(C.VISIT_MERGE_DISTANCE_M, max(a.radius, b.radius))) return false

        val gapMs = points[b.startIdx].fixTime - points[a.endIdx].fixTime
        if (gapMs <= C.VISIT_MERGE_MAX_GAP_MS) return true

        // 間の点がどちらの滞在からも大きく離れていなければ、ドリフトによる分断とみなす
        return excursion(points, a, b) <= C.VISIT_MERGE_MAX_EXCURSION_M
    }

    /** 滞在 [a] と [b] の間の点が、どちらからも離れた距離の最大 */
    private fun excursion(points: List<LocationEntity>, a: Stay, b: Stay): Double =
        (a.endIdx + 1 until b.startIdx).maxOfOrNull { min(distTo(points[it], a), distTo(points[it], b)) } ?: 0.0

    /**
     * 滞在と、前後の滞在とつないでよいか（階を移って離れたところでは、近くてもつながない）
     */
    private class Piece(val stay: Stay, val joinsPrevious: Boolean, val joinsNext: Boolean)

    /**
     * 階の移動で分けた結果
     *
     * @property borders 前の滞在とつないではいけない滞在の、始まりの時刻（[dropTinyTrips] で近いからとつなぎ直さないため）
     */
    internal class Separation(val stays: List<Stay>, val borders: Set<Long> = emptySet())

    /**
     * 階を移って横にも離れたところで、滞在を分ける
     *
     * いちばん長くいた高さを滞在の中心とし、ほかの高さにいた間の位置がそこからはっきり離れていれば、別の場所にいたとみなして外す。
     * 外した時間は、その中でとどまっていれば別の滞在に、そうでなければ移動になる。横に離れていなければ（自宅の2階・同じ建物の
     * 別の階）分けない。気圧の値が足りない・階の移動がない・歩いて離れたと歩数で確かめられないときも変えない。
     */
    internal fun separateByHeight(
        points: List<LocationEntity>,
        stays: List<Stay>,
        pressure: PressureEvidence,
        steps: StepEvidence?,
        minDurationMs: Long,
        decisions: StayDecisions? = null
    ): Separation {
        val pieces = stays.flatMap { piecesOf(points, it, pressure, steps, minDurationMs, decisions) ?: listOf(Piece(it, joinsPrevious = true, joinsNext = true)) }
        val result = mutableListOf<Piece>()
        for (piece in pieces) {
            val previous = result.lastOrNull()
            if (previous != null && previous.joinsNext && piece.joinsPrevious && previous.stay !== piece.stay && shouldMerge(points, previous.stay, piece.stay)) {
                result[result.lastIndex] = Piece(joinStays(points, previous.stay, piece.stay), previous.joinsPrevious, piece.joinsNext)
            } else {
                result.add(piece)
            }
        }
        val borders = result.zipWithNext().filter { (a, b) -> !a.joinsNext || !b.joinsPrevious }
        return Separation(result.map { it.stay }, borders.mapTo(HashSet()) { (_, b) -> points[b.stay.startIdx].fixTime })
    }

    /** [stay] を階の移動で分けたもの（分けないなら null） */
    private fun piecesOf(
        points: List<LocationEntity>,
        stay: Stay,
        pressure: PressureEvidence,
        steps: StepEvidence?,
        minDurationMs: Long,
        decisions: StayDecisions?
    ): List<Piece>? {
        val levels = pressure.levels(points[stay.startIdx].fixTime, points[stay.endIdx].fixTime)
        if (levels.size < 2) return null
        val range = stay.startIdx..stay.endIdx
        val main = levels.maxBy { it.end - it.start }
        val center = medianPosition(range.map { points[it] }.filter { it.fixTime in main.start..main.end && accuracyOf(it) <= C.HEIGHT_MAX_ACCURACY_M }) ?: return null
        val away = levels.mapIndexed { i, level ->
            level !== main && isAway(
                points.subList(stay.startIdx, stay.endIdx + 1), level, main, center,
                walked = steps?.let { walkedBetween(it, levels, i, main) }, decisions
            )
        }
        if (away.none { it }) return null

        val pieces = mutableListOf<Piece>()
        var i = 0
        while (i < levels.size) {
            var j = i
            while (j + 1 < levels.size && away[j + 1] == away[i]) j++
            // 階を移っている途中の点は、離れていた側（移動）に入れる
            val from = if (i == 0) Long.MIN_VALUE else if (away[i]) levels[i - 1].end + 1 else levels[i].start
            val to = if (j == levels.lastIndex) Long.MAX_VALUE else if (away[i]) levels[j + 1].start - 1 else levels[j].end
            val found = if (away[i]) {
                val inside = range.filter { points[it].fixTime in from..to }
                if (inside.isEmpty()) emptyList() else {
                    val offset = inside.first()
                    val part = points.subList(offset, inside.last() + 1)
                    // 近くを歩き回っていただけの範囲は、滞在にせず移動に残す
                    val settled = detectStays(part, minDurationMs).filterNot { s -> isStroll(part[s.startIdx].fixTime, part[s.endIdx].fixTime, steps) }
                    // 離れた先でも、測位のはみ出しで割れた同じ場所の滞在はつなぐ（歩き回っていた範囲を除いてから）
                    mergeStays(part, settled)
                        .map { s -> s.copy(startIdx = s.startIdx + offset, endIdx = s.endIdx + offset, inliers = s.inliers.map { it + offset }) }
                }
            } else {
                val inside = stay.inliers.filter { points[it].fixTime in from..to }
                // 重心の計算に使わない時間（joinHeldStays で合わせた短いほう）だけの範囲なら、その点で滞在を作る
                val used = if (inside.size >= 2) inside else range.filter { (it < stay.inliers.first() || it > stay.inliers.last()) && points[it].fixTime in from..to }
                listOfNotNull(used.takeIf { it.size >= 2 }?.let { trimStay(points, it, minDurationMs) }).map { s ->
                    s.copy(
                        startIdx = if (i == 0 && stay.startIdx < stay.inliers.first() && stay.inliers.first() in inside) stay.startIdx else s.startIdx,
                        endIdx = if (j == levels.lastIndex && stay.endIdx > stay.inliers.last() && stay.inliers.last() in inside) stay.endIdx else s.endIdx
                    )
                }
            }
            found.mapTo(pieces) { Piece(it, joinsPrevious = i == 0, joinsNext = j == levels.lastIndex) }
            i = j + 1
        }
        return pieces
    }

    /** 高さ [level] にいた間、滞在の中心 [center] から横にもはっきり離れていたか（[walked] は中心との間を移ったときの歩数。分からなければ null） */
    private fun isAway(
        points: List<LocationEntity>,
        level: StayLevels.Level,
        main: StayLevels.Level,
        center: Pair<Double, Double>,
        walked: Double?,
        decisions: StayDecisions?
    ): Boolean {
        val good = points.filter { it.fixTime in level.start..level.end && accuracyOf(it) <= C.HEIGHT_MAX_ACCURACY_M }
        if (good.size < C.HEIGHT_MIN_POINTS) return false
        val distance = GeoMath.median(good.map { GeoMath.distance(center.first, center.second, it.latitude, it.longitude) })
        val apart = distance >= max(C.HEIGHT_MIN_DISTANCE_M, 2 * GeoMath.median(good.map { accuracyOf(it).toDouble() }))
        // 屋内では、精度が良いと言いながら位置だけがずれることがある。歩いて離れたと分からなければ、ずれと区別できないので分けない
        val away = apart && walked != null && walked >= C.HEIGHT_MIN_STEPS
        decisions?.add(
            level.start, level.end,
            (if (kotlin.math.abs(level.pressure - main.pressure) >= StayLevels.MIN_STEP_HPA) "別の階にいた" else "階を移って戻っていた") +
                    "（気圧 ${StayDecisions.hpa(main.pressure)} → ${StayDecisions.hpa(level.pressure)}・横に ${StayDecisions.meters(distance)}・" +
                    "${StayDecisions.steps(walked)}）ので、" + if (away) "滞在を分けた" else "近くとみて分けなかった"
        )
        return away
    }

    /**
     * 高さ [i] と滞在の中心の高さ [main] の間を移ったときの歩数（分からなければ null）
     *
     * 中心のあとに移った先なら前の高さを離れてから、中心より先にいた所なら次の高さに着くまでを、いた間も含めて数える。
     * いた間ずっとは数えていなければ、移る前後だけを見る。
     */
    private fun walkedBetween(steps: StepEvidence, levels: List<StayLevels.Level>, i: Int, main: StayLevels.Level): Double? {
        val level = levels[i]
        return if (level.start > main.start) {
            val from = levels[i - 1].end - C.HEIGHT_APPROACH_MS
            steps.countedSteps(from, level.end) ?: steps.countedSteps(from, min(level.start + C.HEIGHT_APPROACH_MS, level.end))
        } else {
            val next = levels[i + 1]
            val to = min(next.start + C.HEIGHT_APPROACH_MS, next.end)
            steps.countedSteps(level.start, to) ?: steps.countedSteps(max(level.end - C.HEIGHT_APPROACH_MS, level.start), to)
        }
    }

    /** [start]〜[end] のほとんどを歩いていたか（歩数が分からなければ false） */
    private fun isStroll(start: Long, end: Long, steps: StepEvidence?): Boolean {
        val counted = steps?.countedSteps(start, end) ?: return false
        return counted / ((end - start) / 60_000.0) >= C.STROLL_MIN_CADENCE
    }

    /**
     * 近くを歩いて同じ場所に戻った時間（犬の散歩・近所の用事）を、滞在から移動に分ける
     *
     * 離れた距離が短いと、前後の滞在は「間の点は測位のずれ」とみなして1つにつながる（[shouldMerge]）。
     * 本当に歩いていたと確かめられる時間だけを切り出し、次のどれかなら今までどおり滞在のままにする。
     * - 離れていた時間・届いた距離・精度の良い点の数が足りない
     * - 歩数を数えていたのに、歩いていない（位置のずれ・電話を置いたまま）
     * - 歩く速さの点が少ない（屋内を歩き回っている間の位置のずれ）。歩数がなければ、より多く求める
     * - 置いてあると確かめられた Wi-Fi に、つながったまま
     * - 切り出すと、前か後ろに滞在とみなせる時間が残らない
     */
    internal fun separateWalks(
        points: List<LocationEntity>,
        separation: Separation,
        steps: StepEvidence?,
        wifi: WifiEvidence?,
        minDurationMs: Long,
        decisions: StayDecisions? = null
    ): Separation {
        val borders = separation.borders.toMutableSet()
        val stays = separation.stays.flatMap { stay ->
            withoutWalks(points, stay, steps, wifi, minDurationMs, decisions).also { parts ->
                parts.drop(1).mapTo(borders) { points[it.startIdx].fixTime }
            }
        }
        return Separation(stays, borders)
    }

    /** [stay] から散歩を除いた残り（散歩がなければ [stay] だけ） */
    private fun withoutWalks(
        points: List<LocationEntity>, stay: Stay, steps: StepEvidence?, wifi: WifiEvidence?, minDurationMs: Long, decisions: StayDecisions?
    ): List<Stay> {
        val center = medianPosition(stay.inliers.map { points[it] }.filter { accuracyOf(it) <= C.HEIGHT_MAX_ACCURACY_M }) ?: return listOf(stay)
        fun away(i: Int) = GeoMath.distance(center.first, center.second, points[i].latitude, points[i].longitude)

        // 離れていた時間（途中で近くを通っても、すぐまた離れたなら1つの散歩とする）
        val outings = mutableListOf<IntRange>()
        for (i in stay.startIdx..stay.endIdx) {
            if (accuracyOf(points[i]) > C.GPS_SPEED_MAX_ACCURACY_M || away(i) <= C.WALK_AWAY_M) continue
            val last = outings.lastOrNull()
            if (last != null && points[i].fixTime - points[last.last].fixTime <= C.VISIT_MERGE_MAX_GAP_MS) {
                outings[outings.lastIndex] = last.first..i
            } else {
                outings += i..i
            }
        }
        var walks: List<IntRange> = outings.filter { isWalk(points, it, ::away, steps, wifi) }

        while (walks.isNotEmpty()) {
            val parts = (0..walks.size).map { k ->
                val from = if (k == 0) stay.startIdx else walks[k - 1].last + 1
                val to = if (k == walks.size) stay.endIdx else walks[k].first - 1
                val inside = stay.inliers.filter { it in from..to }
                if (inside.size < 2) null else trimStay(points, inside, minDurationMs)
            }
            val first = parts.first()
            val last = parts.last()
            when {
                first == null -> walks = walks.drop(1)
                last == null -> walks = walks.dropLast(1)
                else -> {
                    walks.forEach { walk ->
                        val start = points[walk.first].fixTime
                        val end = points[walk.last].fixTime
                        decisions?.add(
                            start, end,
                            "歩いて離れて戻ったので、滞在から分けた（いちばん離れた距離 ${StayDecisions.meters(walk.maxOf(::away))}・" +
                                    "${StayDecisions.steps(steps?.countedSteps(start, end))}）"
                        )
                    }
                    // 散歩と散歩の間が短ければ、滞在にせず続きの移動とする
                    return parts.filterNotNull().map {
                        it.copy(
                            startIdx = if (it === first) stay.startIdx else it.startIdx,
                            endIdx = if (it === last) stay.endIdx else it.endIdx
                        )
                    }
                }
            }
        }
        return listOf(stay)
    }

    /** 離れていた [range] の間、本当に歩いていたと確かめられるか（[away] は滞在の中心からの距離） */
    private fun isWalk(points: List<LocationEntity>, range: IntRange, away: (Int) -> Double, steps: StepEvidence?, wifi: WifiEvidence?): Boolean {
        val start = points[range.first].fixTime
        val end = points[range.last].fixTime
        if (end - start < C.WALK_MIN_DURATION_MS) return false
        val good = range.filter { accuracyOf(points[it]) <= C.GPS_SPEED_MAX_ACCURACY_M }
        if (good.size < C.WALK_MIN_POINTS || good.count { away(it) >= C.WALK_MIN_REACH_M } < C.WALK_MIN_FAR_POINTS) return false
        val counted = steps?.countedSteps(start, end)
        if (counted != null && counted / ((end - start) / 60_000.0) < C.STROLL_MIN_CADENCE) return false
        val moving = good.count { isMovingFix(points[it]) }.toDouble() / good.size
        if (moving < (if (counted != null) C.WALK_MIN_MOVING_WITH_STEPS else C.WALK_MIN_MOVING_WITHOUT_STEPS)) return false
        return wifi?.isHeld(start, end) != true
    }

    private fun medianPosition(points: List<LocationEntity>): Pair<Double, Double>? =
        if (points.isEmpty()) null else GeoMath.median(points.map { it.latitude }) to GeoMath.medianLongitude(points.map { it.longitude })

    /**
     * 先頭・末尾に取り残された少数のドリフト点を隣接する滞在に吸収する
     *
     * 末尾は「まだ戻ってくる可能性がある」はみ出し（はみ出し許容時間内）のみ吸収する。
     * これにより、滞在中にGPSが一瞬跳んだだけで「移動中」と表示されるちらつきを防ぐ。
     */
    internal fun absorbEdgeNoise(points: List<LocationEntity>, stays: List<Stay>): List<Stay> {
        if (stays.isEmpty()) return stays
        val result = stays.toMutableList()

        val first = result.first()
        if (first.startIdx in 1..2 &&
            (0 until first.startIdx).all { distTo(points[it], first) <= C.VISIT_MERGE_MAX_EXCURSION_M }
        ) {
            result[0] = first.copy(startIdx = 0)
        }

        val last = result.last()
        val lastIdx = points.lastIndex
        val trailing = lastIdx - last.endIdx
        if (trailing > 0 &&
            points[lastIdx].fixTime - points[last.endIdx].fixTime <= C.EXCURSION_MAX_DURATION_MS &&
            (last.endIdx + 1..lastIdx).all { distTo(points[it], last) <= C.EXCURSION_MAX_DISTANCE_M } &&
            !looksLikeDeparture(points.subList(last.endIdx + 1, lastIdx + 1), last)
        ) {
            result[result.lastIndex] = last.copy(endIdx = lastIdx)
        }
        return result
    }

    /**
     * 末尾のはみ出しが「本物の出発」に見えるか
     *
     * 屋内の跳びと違い、本物の出発では
     * - 精度の良い点のGPS速度が歩く速さを超えている、または
     * - 末尾に動いている点（[isMovingFix]）が続き、滞在中心から遠ざかっている、または
     * - 精度の良い点が滞在中心から単調に遠ざかり、半径の2倍を超えている
     * このときは滞在に含めず、出発直後から移動として表示する。
     *
     * 2つめは [trimStay] と判定をそろえるため。滞在の端から動いている点として外した点を、
     * 歩く速さ（[C.DEPARTURE_SPEED_MPS]）に届かないからと滞在に戻すと、ゆっくり歩く出発が表示されない。
     */
    private fun looksLikeDeparture(trailing: List<LocationEntity>, stay: Stay): Boolean {
        val accurate = trailing.filter { accuracyOf(it) <= C.DEPARTURE_MAX_ACCURACY_M }
        if (accurate.isEmpty()) return false
        if (accurate.any { (it.speed ?: 0f) >= C.DEPARTURE_SPEED_MPS }) return true

        val moving = accurate.takeLastWhile { isMovingFix(it) }
        if (moving.size >= C.DEPARTURE_MIN_MOVING_FIXES && distTo(moving.last(), stay) > distTo(moving.first(), stay)) {
            return true
        }

        if (accurate.size < 2) return false
        val distances = accurate.map { distTo(it, stay) }
        val receding = distances.zipWithNext().all { (a, b) -> b > a }
        return receding && distances.last() >= stay.radius * 2
    }

    // ============================================================
    // 4. 移動の構築
    // ============================================================

    private fun assemble(
        points: List<LocationEntity>,
        stays: List<Stay>,
        arIndex: ActivityIndex,
        coarseIndex: CoarseIndex,
        smoothing: Boolean,
        steps: SteplessWalkRule?,
        pressure: PressureEvidence?
    ): List<TimelineSegment> {
        val segments = mutableListOf<TimelineSegment>()
        val bounces = Flights.bounces(points, pressure)
        var prev: Stay? = null

        for (stay in stays) {
            val from = prev?.endIdx ?: 0
            if (stay.startIdx > from) {
                segments += buildTrips(points.subList(from, stay.startIdx + 1), arIndex, coarseIndex, smoothing, steps, pressure, bounces)
            }
            segments += VisitSegment(
                startTime = points[stay.startIdx].fixTime,
                endTime = points[stay.endIdx].fixTime,
                latitude = stay.lat,
                longitude = stay.lon,
                radiusMeters = stay.radius,
                points = points.subList(stay.startIdx, stay.endIdx + 1).toList()
            )
            prev = stay
        }

        val from = prev?.endIdx ?: 0
        if (points.lastIndex > from) {
            segments += buildTrips(points.subList(from, points.size), arIndex, coarseIndex, smoothing, steps, pressure, bounces)
        }
        return segments
    }

    /**
     * 滞在と滞在の間の移動を組み立てる
     *
     * 先に飛行機（[Flights]）を切り出し、残った前後（空港までの電車など）を [buildGroundTrips] で分ける。
     */
    private fun buildTrips(
        tripPoints: List<LocationEntity>,
        arIndex: ActivityIndex,
        coarseIndex: CoarseIndex,
        smoothing: Boolean,
        steps: SteplessWalkRule?,
        pressure: PressureEvidence?,
        bounces: List<LongRange>
    ): List<TimelineSegment> {
        val legs = Flights.legs(tripPoints, pressure, bounces)
        if (legs.isEmpty()) return buildGroundTrips(tripPoints, arIndex, coarseIndex, smoothing, steps, pressure)
        val result = mutableListOf<TimelineSegment>()
        var from = 0
        fun ground(to: Int) {
            if (to > from) result += buildGroundTrips(tripPoints.subList(from, to + 1), arIndex, coarseIndex, smoothing, steps, pressure)
        }
        for (leg in legs) {
            ground(leg.from)
            result += flight(tripPoints.subList(leg.from, leg.to + 1).toList())
            from = leg.to
        }
        ground(tripPoints.lastIndex)
        return result
    }

    /** 飛行機の移動（経路は直線に近く、点もまばらなので平滑化しない） */
    private fun flight(points: List<LocationEntity>): TripSegment {
        val speeds = points.zipWithNext { a, b -> dist(a, b) / (max(b.fixTime - a.fixTime, 1L) / 1000.0) }
        return TripSegment(
            startTime = points.first().fixTime,
            endTime = points.last().fixTime,
            mode = MovementMode.VEHICLE,
            points = points,
            distanceMeters = pathLength(points),
            medianSpeedMps = GeoMath.median(speeds),
            maxSpeedMps = speeds.max(),
            inference = TripInference.FLIGHT
        )
    }

    /**
     * 地上の移動区間を「記録なし」で分割し、それぞれを移動手段ごとに分割する
     */
    private fun buildGroundTrips(
        tripPoints: List<LocationEntity>,
        arIndex: ActivityIndex,
        coarseIndex: CoarseIndex,
        smoothing: Boolean,
        steps: SteplessWalkRule?,
        pressure: PressureEvidence?
    ): List<TimelineSegment> {
        val result = mutableListOf<TimelineSegment>()
        var part = mutableListOf(tripPoints.first())

        for (k in 1 until tripPoints.size) {
            val prev = tripPoints[k - 1]
            val curr = tripPoints[k]
            val gapMs = curr.fixTime - prev.fixTime
            // 地下鉄・トンネルなど、粗い測位だけが続いた区間は推定の移動として切り出す
            val inferred = if (gapMs >= C.INFER_MIN_GAP_MS) inferUndergroundTrip(prev, curr, coarseIndex, pressure) else null

            if (inferred != null || gapMs > C.DATA_GAP_MS) {
                result += segmentByMode(part, arIndex, smoothing, steps)
                // 証拠のない空白は推定せず、正直に「記録なし」とする
                result += inferred ?: GapSegment(prev.fixTime, curr.fixTime)
                part = mutableListOf(curr)
            } else {
                part.add(curr)
            }
        }
        result += segmentByMode(part, arIndex, smoothing, steps)
        return joinInferredVehicleTrips(result)
    }

    /**
     * 推定した移動（地下・トンネル）と、隣り合う乗り物の移動を1つにまとめる
     *
     * 駅のWi-Fiやトンネルの合間で数点だけ位置が取れると、1回の乗車が「車/電車 → 乗り物（推定） → 車/電車」の
     * ように細切れになる。間に記録なしを挟まない乗り物の区間は1つの移動とし、推定した区間は経路の中で区別する
     * （[TripSegment.inferredSpans]。地図では推定の区間だけを灰色にする）。推定の区間が半分以上を占めるときだけ、
     * 全体の表示名を推定の移動とする。
     * 乗り物の区間に挟まれた短い区間（駅での停車など）は、手段に関わらず含める。
     */
    private fun joinInferredVehicleTrips(segments: List<TimelineSegment>): List<TimelineSegment> {
        if (segments.none { it is TripSegment && it.inference != null }) return segments
        val result = mutableListOf<TimelineSegment>()
        var group = mutableListOf<TripSegment>()

        fun flush() {
            if (group.size >= 2 && group.any { it.inference != null }) result += joinTrips(group) else result += group
            group = mutableListOf()
        }

        for ((index, segment) in segments.withIndex()) {
            if (segment !is TripSegment) {
                flush()
                result += segment
                continue
            }
            val contiguous = group.lastOrNull()?.endTime == segment.startTime
            val next = segments.getOrNull(index + 1) as? TripSegment
            val isStop = segment.durationMs < C.MODE_MIN_DURATION_MS &&
                    next?.mode == MovementMode.VEHICLE && next.startTime == segment.endTime
            when {
                contiguous && (segment.mode == MovementMode.VEHICLE || isStop) -> group += segment
                segment.mode == MovementMode.VEHICLE -> { flush(); group += segment }
                else -> { flush(); result += segment }
            }
        }
        flush()
        return result
    }

    private fun joinTrips(trips: List<TripSegment>): TripSegment {
        // 境目の点は両側の移動に含まれる。実際に測った移動の方（平滑化済み）を残す
        val points = ArrayList<LocationEntity>()
        for (trip in trips) {
            for (p in trip.points) {
                val last = points.lastOrNull()
                when {
                    last == null || p.fixTime > last.fixTime -> points += p
                    p.fixTime == last.fixTime && trip.inference == null -> points[points.lastIndex] = p
                }
            }
        }
        val joined = TripSegment(
            startTime = trips.first().startTime,
            endTime = trips.last().endTime,
            mode = MovementMode.VEHICLE,
            points = points,
            distanceMeters = trips.sumOf { it.distanceMeters },
            medianSpeedMps = trips.maxBy { it.durationMs }.medianSpeedMps,
            maxSpeedMps = trips.maxOf { it.maxSpeedMps }
        )
        val inferredMs = joined.inferredSpans.sumOf { (a, b) -> b.fixTime - a.fixTime }
        return if (inferredMs * 2 >= joined.durationMs) {
            joined.copy(inference = trips.first { it.inference != null }.inference)
        } else {
            joined
        }
    }

    /**
     * 記録の空白を地下鉄・トンネルの移動として推定する
     *
     * 条件:
     * - 空白の前後が十分離れており（1km以上）、平均速度が乗り物として妥当
     * - 空白の間に、前後を結ぶ線の近くの粗い測位（基地局・駅Wi-Fi）が複数ある
     *   = 端末は動作しており、GPSだけが取れなかった（電源断・記録停止ではない）
     * - または、空白の間の気圧が前後の地上より高い（[PressureEvidence.suggestsUnderground]。地下にいた）。
     *   気圧は記録中にだけ残すので、端末が記録を続けていた証拠にもなる。粗い測位すら届かない
     *   深い地下鉄・長いトンネルでも推定できる
     *
     * 経路は分からないため前後を直線で結び、距離も直線距離（実際の下限）とする。
     */
    internal fun inferUndergroundTrip(
        before: LocationEntity,
        after: LocationEntity,
        coarseIndex: CoarseIndex,
        pressure: PressureEvidence? = null
    ): TripSegment? {
        val gapMs = after.fixTime - before.fixTime
        if (gapMs <= 0 || gapMs > C.INFER_MAX_GAP_MS) return null

        val distance = dist(before, after)
        if (distance < C.INFER_MIN_DISTANCE_M) return null

        val speed = distance / (gapMs / 1000.0)
        if (speed < C.INFER_MIN_SPEED_MPS || speed > C.INFER_MAX_SPEED_MPS) return null

        val evidence = coarseIndex.between(before.fixTime, after.fixTime).count { p ->
            offsetFromSegment(p, before, after) <= accuracyOf(p) + C.INFER_CORRIDOR_MARGIN_M
        }
        if (evidence < C.INFER_MIN_COARSE_POINTS &&
            pressure?.suggestsUnderground(before.fixTime, after.fixTime) != true
        ) return null

        return TripSegment(
            startTime = before.fixTime,
            endTime = after.fixTime,
            mode = MovementMode.VEHICLE,
            points = listOf(before, after),
            distanceMeters = distance,
            medianSpeedMps = speed,
            maxSpeedMps = speed,
            inference = TripInference.UNDERGROUND
        )
    }

    /**
     * 滞在の境目にできた極小の移動（20m未満または30秒未満）を隣の滞在に吸収する
     *
     * 滞在と滞在に挟まれた切れ端は前の滞在に含め、2つの滞在の中心が近ければ1つにまとめる。
     * 末尾の移動は「今まさに出発した」可能性があるため、距離だけで判断する
     * （車の発進直後のように、短時間でも十分な距離があれば残す）。
     */
    internal fun dropTinyTrips(
        segments: List<TimelineSegment>,
        borders: Set<Long> = emptySet(),
        decisions: StayDecisions? = null
    ): List<TimelineSegment> {
        val result = mutableListOf<TimelineSegment>()
        // 先頭の切れ端を捨てたとき、次の滞在をその開始時刻から始める
        var pendingStart: Long? = null

        for ((index, segment) in segments.withIndex()) {
            val previous = result.lastOrNull()
            val next = segments.getOrNull(index + 1)

            if (segment is TripSegment && isTinyTrip(segment, isLast = next == null)) {
                // 移動の終了時刻は次の区間の開始時刻と一致するので、前の滞在をそこまで延ばせば隙間はできない
                if (previous is VisitSegment) {
                    result[result.lastIndex] = previous.copy(endTime = segment.endTime)
                    continue
                }
                if (previous == null && next is VisitSegment) {
                    pendingStart = segment.startTime
                    continue
                }
            }

            if (segment is VisitSegment) {
                val visit = pendingStart?.let { segment.copy(startTime = it) } ?: segment
                pendingStart = null
                // 切れ端を吸収した結果、同じ場所の滞在が連続したらまとめる
                if (previous is VisitSegment && segment.startTime !in borders && isSamePlace(previous, visit)) {
                    decisions?.add(previous.endTime, visit.startTime, "間の移動がごく短いので、前後の滞在をつないだ")
                    result[result.lastIndex] = mergeVisits(previous, visit)
                } else {
                    result.add(visit)
                }
                continue
            }

            result.add(segment)
        }
        return result
    }

    private fun isTinyTrip(trip: TripSegment, isLast: Boolean): Boolean =
        trip.distanceMeters < C.MIN_TRIP_DISTANCE_M ||
                (!isLast && trip.durationMs < C.MIN_TRIP_DURATION_MS)

    private fun isSamePlace(a: VisitSegment, b: VisitSegment): Boolean =
        GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude) <=
                max(C.VISIT_MERGE_DISTANCE_M, max(a.radiusMeters, b.radiusMeters))

    private fun mergeVisits(a: VisitSegment, b: VisitSegment): VisitSegment {
        val centroid = Centroid()
        (a.points + b.points).forEach { centroid.add(it) }
        return VisitSegment(
            startTime = a.startTime,
            endTime = b.endTime,
            latitude = centroid.lat,
            longitude = centroid.lon,
            radiusMeters = max(a.radiusMeters, b.radiusMeters),
            points = a.points + b.points
        )
    }

    // ============================================================
    // 5. 移動手段の分割
    // ============================================================

    /** 区間 [fromStep, toStep]（ステップ k は点 k-1 → k の移動） */
    private data class ModeRun(val fromStep: Int, val toStep: Int, val mode: MovementMode)

    private fun segmentByMode(
        part: List<LocationEntity>,
        arIndex: ActivityIndex,
        smoothing: Boolean,
        steps: SteplessWalkRule?
    ): List<TripSegment> {
        if (part.size < 2 || part.last().fixTime <= part.first().fixTime) return emptyList()

        val speeds = stepSpeeds(part)
        val stepCount = part.size - 1

        // 長く空いたステップは、空いた時間に応じて速度の分布で重くする。駅のWi-Fiで停車中だけ細かく取れ、
        // 駅の間は数分空くような場面で、点の多い停車中へ判定が偏らないようにする
        fun distribution(from: Int, to: Int) = (from..to).map {
            speeds[it] to max(part[it].fixTime - part[it - 1].fixTime, C.MODE_STEP_MIN_WEIGHT_MS).toDouble()
        }

        // ステップごとの暫定ラベル（前後1分の速度分布 + 前後90秒のAR）
        var lo = 1
        var hi = 1
        val observations = (1..stepCount).map { k ->
            val t = part[k].fixTime
            while (part[lo].fixTime < t - C.MODE_WINDOW_MS) lo++
            while (hi < stepCount && part[hi + 1].fixTime <= t + C.MODE_WINDOW_MS) hi++
            val window = distribution(lo, hi)
            val arVotes = arVotesForStep(arIndex, part[k - 1].fixTime, t)
            val label = classify(
                medianSpeed = GeoMath.weightedPercentile(window, 0.5),
                p85Speed = GeoMath.weightedPercentile(window, 0.85),
                arVotes = arVotes
            )
            ModeHmm.Observation(
                durationMs = t - part[k - 1].fixTime,
                label = label,
                maxWeightMin = if (isPositionGap(part[k - 1], part[k]) && !gapSupports(label, part[k - 1], part[k], arVotes)) {
                    ModeHmm.UNSUPPORTED_GAP_WEIGHT_MIN
                } else {
                    ModeHmm.MAX_STEP_WEIGHT_MIN
                },
                // ユーザーが手段を直した時間帯では歩数を使わない（absorbSteplessWalks と同じ理由。修正は重なる移動の
                // 全体を直すので、歩数でつないだ移動の全体に修正が広がらないようにする）
                stepsPerMinute = steps
                    ?.takeUnless { it.isCorrected(t - C.MODE_WINDOW_MS, t + C.MODE_WINDOW_MS) }
                    ?.let { cadence(it.steps, t - C.MODE_WINDOW_MS, t + C.MODE_WINDOW_MS) }
            )
        }

        // 切り替えに罰点を付けて、ステップごとの証拠と最も食い違わない手段の並びを求める（ModeHmm）
        val labels = ModeHmm.decode(observations)

        var runs = mutableListOf<ModeRun>()
        for (k in 1..stepCount) {
            val mode = labels[k - 1]
            val last = runs.lastOrNull()
            if (last != null && last.mode == mode) {
                runs[runs.lastIndex] = last.copy(toStep = k)
            } else {
                runs.add(ModeRun(k, k, mode))
            }
        }

        // ビタビ法が区間の端に残した短い区間（切り替えが1回で済むので、中の区間の半分の証拠で残る）は隣へ吸収する。
        // 前後と違う手段として残るだけの証拠（ModeHmm.minRunEvidence。歩数で確かめた短い徒歩など）がある区間は残す
        // （ステップ k は observations[k - 1]）
        runs = mergeShortRuns(part, runs) { short, into ->
            ModeHmm.evidence(observations, short.fromStep - 1, short.toStep - 1, short.mode, into.mode) >= ModeHmm.minRunEvidence
        }

        // 手段は ModeHmm の結果をそのまま使う。区間全体の速度・ARで判定し直すと、歩数と切り替えの
        // 罰点を考えずに HMM の結果を覆すことになる（各ステップの暫定の手段に、速度・ARはもう入っている）
        var finalRuns = runs
        if (steps != null) finalRuns = alignToSteps(part, absorbSteplessWalks(part, finalRuns, steps), steps)

        return finalRuns.map { run ->
            val rawPoints = part.subList(run.fromStep - 1, run.toStep + 1).toList()
            // 経路のジグザグ（GPS誤差）を平滑化。距離も平滑化後の経路で測る
            val runPoints = if (smoothing) smoothPath(rawPoints, run.mode) else rawPoints
            val runSpeeds = (run.fromStep..run.toStep).map { speeds[it] }
            TripSegment(
                startTime = runPoints.first().fixTime,
                endTime = runPoints.last().fixTime,
                mode = run.mode,
                points = runPoints,
                distanceMeters = pathLength(runPoints),
                medianSpeedMps = GeoMath.median(runSpeeds),
                maxSpeedMps = runSpeeds.maxOrNull() ?: 0.0
            )
        }
    }

    /**
     * ステップ（[from] → [to]）の暫定の手段を決める AR の得票
     *
     * ふつうは [to] の前後 [TimelineConfig.MODE_AR_WINDOW_MS] を見る。ステップがそれより長い（地下鉄の駅の間など、
     * 位置が取れなかった時間をまたぐ）ときは、そのステップの間だけを見る。前後の窓で見ると、ステップの間の AR
     * （地下鉄なら乗り物）より、窓に入る直後の徒歩の AR が多くなり、乗り物と分からないため。
     */
    private fun arVotesForStep(arIndex: ActivityIndex, from: Long, to: Long): Map<MovementMode, Double> =
        if (to - from > C.MODE_AR_WINDOW_MS) arIndex.votes(from, to)
        else arIndex.votes(to - C.MODE_AR_WINDOW_MS, to + C.MODE_AR_WINDOW_MS)

    /**
     * 位置の取れなかった空白のステップ（[from] → [to]）で、暫定の手段 [label] に裏付けがあるか
     *
     * 空白の速度は前後の点を結んだ直線の速さで、実際の速さの下限でしかない（走り出した電車で最初の点が取れるまでの
     * 十数分が、平均すると自転車の速さになる）。下限でも自転車ではありえない速さなら乗り物で確か。それ以外は、
     * 空白の間の AR が同じ手段を示しているときだけ確かとする（地下鉄の駅の間なら乗り物の AR が続く）。
     */
    private fun gapSupports(label: MovementMode, from: LocationEntity, to: LocationEntity, arVotes: Map<MovementMode, Double>): Boolean {
        val speed = dist(from, to) / ((to.fixTime - from.fixTime) / 1000.0)
        if (label == MovementMode.VEHICLE && speed >= C.VEHICLE_P85_MIN_MPS) return true
        return dominantArMode(arVotes) == label
    }

    /** AR の得票で十分に多い手段（[TimelineConfig.AR_DOMINANCE_RATIO] 以上。なければ null） */
    private fun dominantArMode(arVotes: Map<MovementMode, Double>): MovementMode? {
        val total = arVotes.values.sum()
        return arVotes.maxByOrNull { it.value }
            ?.takeIf { total > 0 && it.value / total >= C.AR_DOMINANCE_RATIO }
            ?.key
    }

    /**
     * [start]〜[end] の1分あたりの歩数（数えていたと確かめられなければ null）
     */
    private fun cadence(steps: StepEvidence, start: Long, end: Long): Double? {
        val counted = steps.countedSteps(start, end) ?: return null
        return counted / ((end - start) / 60_000.0)
    }

    /**
     * 歩数のない短い徒歩か（長さが [TimelineConfig.STEPLESS_WALK_MAX_DURATION_MS] 以下で、
     * 1分あたりの歩数が [TimelineConfig.STEPLESS_WALK_MAX_STEPS_PER_MIN] 未満）
     *
     * @param countedSteps その時間帯に数えた歩数（数えていたと確かめられたもの。StepEvidence.countedSteps）
     */
    internal fun isSteplessWalk(durationMs: Long, countedSteps: Double): Boolean {
        if (durationMs <= 0 || durationMs > C.STEPLESS_WALK_MAX_DURATION_MS) return false
        return countedSteps / (durationMs / 60_000.0) < C.STEPLESS_WALK_MAX_STEPS_PER_MIN
    }

    /**
     * 乗り物・自転車の区間に挟まった（または続く）短い徒歩のうち、歩数がほぼ 0 のものを隣の手段にする
     *
     * 停車中・信号待ち・降りる直前のゆっくりした動きは、速度だけでは徒歩に見えることがある。
     * 端末の歩数を数えていたと確かめられ、その間ほとんど歩いていなければ、歩いた移動ではない。
     * 隣に乗り物・自転車の区間がなければ（滞在の間の徒歩など）変えない。歩数を数えていたか分からない時間帯も変えない。
     * 隣が両方とも乗り物・自転車なら、長い方の手段にする。
     *
     * 徒歩か隣の区間に、ユーザーが移動手段を直した時間帯が重なれば変えない。ModeCorrections は修正と十分に
     * 重なる移動の全体を直すので、つないだあとに当てはめると、4分だけ直した徒歩が前後の車ごと直したことになる
     * （隣の区間を直したときも同じく、つないだ徒歩まで直したことになる）。
     */
    private fun absorbSteplessWalks(
        part: List<LocationEntity>,
        runs: List<ModeRun>,
        rule: SteplessWalkRule
    ): MutableList<ModeRun> {
        fun startOf(run: ModeRun) = part[run.fromStep - 1].fixTime
        fun endOf(run: ModeRun) = part[run.toStep].fixTime
        fun durationOf(run: ModeRun) = endOf(run) - startOf(run)
        fun isRide(run: ModeRun?) = run?.mode == MovementMode.VEHICLE || run?.mode == MovementMode.BICYCLE
        fun isCorrected(run: ModeRun) = rule.isCorrected(startOf(run), endOf(run))

        val relabeled = runs.mapIndexed { i, run ->
            if (run.mode != MovementMode.WALKING || durationOf(run) > C.STEPLESS_WALK_MAX_DURATION_MS) return@mapIndexed run
            val adjacent = listOfNotNull(runs.getOrNull(i - 1), runs.getOrNull(i + 1))
            val neighbor = adjacent
                .filter { isRide(it) }
                .maxByOrNull { durationOf(it) }
                ?: return@mapIndexed run
            if (isCorrected(run) || adjacent.any { isCorrected(it) }) return@mapIndexed run
            val counted = rule.steps.countedSteps(startOf(run), endOf(run)) ?: return@mapIndexed run
            if (isSteplessWalk(durationOf(run), counted)) run.copy(mode = neighbor.mode) else run
        }

        val merged = mutableListOf<ModeRun>()
        for (run in relabeled) {
            val last = merged.lastOrNull()
            if (last != null && last.mode == run.mode) {
                merged[merged.lastIndex] = last.copy(toStep = run.toStep)
            } else {
                merged.add(run)
            }
        }
        return merged
    }

    /**
     * 乗り物・自転車と徒歩の境目を、歩き始め・歩き終わりに合わせる
     *
     * 手段は前後1分の速度と AR で決めるので、車を止めてから降りるまで（または乗ってから走り出すまで）の止まっている時間が
     * 徒歩に入ることがある。徒歩の端のうち、歩数がほぼ 0 の時間を隣の乗り物に移す。
     *
     * 歩数を数えていたと確かめられないとき、歩かない時間が短い・長すぎるとき、ユーザーが手段を直した時間帯が重なるときは変えない。
     */
    private fun alignToSteps(part: List<LocationEntity>, runs: List<ModeRun>, rule: SteplessWalkRule): MutableList<ModeRun> {
        val result = runs.toMutableList()
        fun isRide(run: ModeRun) = run.mode == MovementMode.VEHICLE || run.mode == MovementMode.BICYCLE
        fun isStill(from: Int, to: Int): Boolean {
            val duration = part[to].fixTime - part[from].fixTime
            return duration <= C.STEPLESS_WALK_MAX_DURATION_MS &&
                    (rule.steps.countedSteps(part[from].fixTime, part[to].fixTime) ?: Double.MAX_VALUE) < C.STEP_EDGE_MAX_STEPS
        }
        for (i in 0 until result.lastIndex) {
            val before = result[i]
            val after = result[i + 1]
            val border = before.toStep
            // 境目から歩かない時間が上限より長く続くなら、途中の半端な時刻で切らずに、そのままにする
            fun edge(steps: IntProgression, still: (Int) -> Boolean): Int? {
                val found = steps.takeWhile(still)
                val next = steps.elementAtOrNull(found.size)
                if (next != null && found.isNotEmpty() && kotlin.math.abs(part[next].fixTime - part[border].fixTime) > C.STEPLESS_WALK_MAX_DURATION_MS) return null
                return found.lastOrNull()
            }
            // 徒歩の側に1ステップは残す
            val moved = when {
                isRide(before) && after.mode == MovementMode.WALKING ->
                    edge(border + 1 until after.toStep) { isStill(border, it) }
                before.mode == MovementMode.WALKING && isRide(after) ->
                    edge(border - 1 downTo before.fromStep) { isStill(it, border) }
                else -> null
            } ?: continue
            if (kotlin.math.abs(part[moved].fixTime - part[border].fixTime) < C.STEP_EDGE_MIN_DURATION_MS) continue
            if (rule.isCorrected(part[before.fromStep - 1].fixTime, part[after.toStep].fixTime)) continue
            rule.decisions?.add(
                min(part[moved].fixTime, part[border].fixTime), max(part[moved].fixTime, part[border].fixTime),
                "歩いていないので、徒歩ではなく隣の乗り物に入れた"
            )
            result[i] = before.copy(toStep = moved)
            result[i + 1] = after.copy(fromStep = moved + 1)
        }
        return result
    }

    /**
     * 歩数で徒歩を見直すときの手がかり（歩数と、手を付けない時間帯）
     *
     * @property corrections ユーザーによる移動手段の修正（重なる区間は見直さない）
     */
    private class SteplessWalkRule(
        val steps: StepEvidence,
        private val corrections: List<ModeCorrectionEntity>,
        val decisions: StayDecisions?
    ) {
        /** [start]〜[end] に、ユーザーが直した時間帯が重なるか（端が接するだけなら重ならない） */
        fun isCorrected(start: Long, end: Long): Boolean =
            corrections.any { it.startTime < end && it.endTime > start }
    }

    /**
     * 短すぎる区間（信号待ち・一瞬の誤判定）を隣接区間へ吸収する（短い順。長い方の隣へ）
     *
     * @param keep 短い区間を、吸収する先の区間と比べて残すか（前後と違う手段として残るだけの証拠があるなど）
     */
    private fun mergeShortRuns(
        part: List<LocationEntity>,
        input: List<ModeRun>,
        keep: (short: ModeRun, into: ModeRun) -> Boolean = { _, _ -> false }
    ): MutableList<ModeRun> {
        val runs = input.toMutableList()
        fun durationOf(run: ModeRun) = part[run.toStep].fixTime - part[run.fromStep - 1].fixTime
        fun targetOf(index: Int): Int {
            val left = runs.getOrNull(index - 1)
            val right = runs.getOrNull(index + 1)
            return when {
                left == null -> index + 1
                right == null -> index - 1
                durationOf(left) >= durationOf(right) -> index - 1
                else -> index + 1
            }
        }

        while (runs.size > 1) {
            val shortest = runs.indices
                .filter { durationOf(runs[it]) < C.MODE_MIN_DURATION_MS && !keep(runs[it], runs[targetOf(it)]) }
                .minByOrNull { durationOf(runs[it]) }
                ?: break

            val target = targetOf(shortest)
            val keep = runs[target]
            val absorbed = runs[shortest]
            runs[target] = keep.copy(
                fromStep = min(keep.fromStep, absorbed.fromStep),
                toStep = max(keep.toStep, absorbed.toStep)
            )
            runs.removeAt(shortest)

            // 吸収の結果、同じ手段が隣接したらまとめる
            var i = 1
            while (i < runs.size) {
                if (runs[i - 1].mode == runs[i].mode) {
                    runs[i - 1] = runs[i - 1].copy(toStep = runs[i].toStep)
                    runs.removeAt(i)
                } else {
                    i++
                }
            }
        }
        return runs
    }

    /**
     * ステップ速度（index 1..size-1、index 0 は未使用）
     *
     * 精度の良い点のGPS速度（ドップラー）を優先し、なければ距離/時間で算出する。
     * ただし長く空いたステップ（地下鉄の駅の間など）では、終点の瞬間の速度は間の移動を表さないので、距離/時間を使う。
     *
     * 距離/時間は、[C.SPEED_BASELINE_MS] 以上前の点（なければ区間の最初の点）から測る。
     * 5秒ごとの点の間で測ると、測位の誤差（数m〜十数m）がそのまま数m/sの速度になり、徒歩が自転車・乗り物に見える。
     * 点の間隔がこれ以上ある記録では直前の点になり、点の間で測るのと同じになる。
     */
    private fun stepSpeeds(part: List<LocationEntity>): DoubleArray {
        val speeds = DoubleArray(part.size)
        var lastValid = 0.0
        var base = 0
        for (k in 1 until part.size) {
            val prev = part[k - 1]
            val curr = part[k]
            val gpsSpeed = curr.speed
                ?.takeIf { it >= 0f && accuracyOf(curr) <= C.GPS_SPEED_MAX_ACCURACY_M }
                ?.toDouble()
            val dt = curr.fixTime - prev.fixTime
            while (base + 1 < k && curr.fixTime - part[base + 1].fixTime >= C.SPEED_BASELINE_MS) base++
            val from = part[base]
            val baseDt = curr.fixTime - from.fixTime
            val computed = if (baseDt >= C.MIN_SPEED_DT_MS) dist(from, curr) / (baseDt / 1000.0) else null
            val v = (if (dt > C.GPS_SPEED_MAX_STEP_MS) computed else gpsSpeed ?: computed) ?: lastValid
            speeds[k] = v
            lastValid = v
        }
        return speeds
    }

    /**
     * 速度分布とAR投票から移動手段を推定する
     *
     * - 自転車ではありえない上位速度 → 乗り物（ARより優先）
     * - ARが十分な得票で、速度と矛盾しない → ARを採用
     * - それ以外 → 速度のみで判定
     */
    internal fun classify(
        medianSpeed: Double,
        p85Speed: Double,
        arVotes: Map<MovementMode, Double>
    ): MovementMode {
        if (p85Speed >= C.VEHICLE_P85_MIN_MPS) return MovementMode.VEHICLE

        when (dominantArMode(arVotes)) {
            MovementMode.VEHICLE ->
                if (medianSpeed >= 0.8 || p85Speed >= 3.0) return MovementMode.VEHICLE
            MovementMode.BICYCLE ->
                if (medianSpeed >= 2.0 && p85Speed < C.VEHICLE_P85_MIN_MPS) return MovementMode.BICYCLE
            MovementMode.RUNNING ->
                if (medianSpeed in C.RUN_MEDIAN_MIN_MPS..C.RUN_MEDIAN_MAX_MPS) return MovementMode.RUNNING
            MovementMode.WALKING ->
                if (medianSpeed <= C.WALK_MEDIAN_MAX_MPS && p85Speed <= C.WALK_P85_MAX_MPS + 1.0) {
                    return MovementMode.WALKING
                }
            null -> {}
        }

        return when {
            medianSpeed <= C.WALK_MEDIAN_MAX_MPS && p85Speed <= C.WALK_P85_MAX_MPS -> MovementMode.WALKING
            medianSpeed <= C.BIKE_MEDIAN_MAX_MPS && p85Speed <= C.BIKE_P85_MAX_MPS -> MovementMode.BICYCLE
            else -> MovementMode.VEHICLE
        }
    }

    /**
     * 経路を平滑化する（位置が取れなかった空白では区切り、空白をまたいでは平滑化しない）
     *
     * 空白（[isPositionGap]）の両側の点は直線で結んだまま残す（[TripSegment.inferredSpans]）。
     * 数分先の点まで等速度モデルでつなぐと、空白の前後の経路が歪むため。
     */
    internal fun smoothPath(points: List<LocationEntity>, mode: MovementMode): List<LocationEntity> {
        val noise = TrackSmoother.accelerationNoiseFor(mode)
        return splitAtPositionGaps(points).flatMap { TrackSmoother.smooth(it, noise) }
    }

    /**
     * GPSの揺れを除いた経路長
     *
     * 直前の採用点（アンカー）から max(15m, 精度) 以上離れたときだけ距離を加算する。
     * 信号待ち中の揺れで距離が水増しされるのを防ぐ。
     * アンカーからの直線距離で加算するため、直進中の距離は失われない。
     */
    internal fun pathLength(points: List<LocationEntity>): Double = cumulativePathLength(points).lastOrNull() ?: 0.0

    /**
     * 点ごとの、最初の点から [pathLength] と同じ数え方で進んだ距離（リプレイで進んだ距離を出す）
     *
     * アンカーから離れた点で、アンカーからの距離をまとめて足す（その点より前の、揺れているだけの点では増えない）。
     * 点が2つ未満なら、点の数だけ 0 を並べる。
     */
    internal fun cumulativePathLength(points: List<LocationEntity>): DoubleArray {
        val result = DoubleArray(points.size)
        if (points.size < 2) return result
        var total = 0.0
        var anchor = points.first()
        for (k in 1 until points.size) {
            val p = points[k]
            val d = dist(anchor, p)
            val threshold = max(C.DISTANCE_JITTER_MIN_M, min(accuracyOf(anchor), accuracyOf(p)).toDouble())
            if (d >= threshold || k == points.lastIndex) {
                total += d
                anchor = p
            }
            result[k] = total
        }
        return result
    }

    // ============================================================
    // 確定した日の経路の描き直し（TimelineSnapshot）
    // ============================================================

    /**
     * 保存した移動の経路を、生の位置から描き直す
     *
     * 確定した日は判定（区間・手段・距離）だけを保存し、経路の形は保存しない。
     * 前処理済みの点（[preprocess] の結果）から区間内の点を取り出し、作ったときと同じように平滑化する。
     *
     * 推定した区間（地下鉄・トンネルなど）は、途中で取れた点（駅のWi-Fiなど）があればそこを通り、
     * なければ前後の点を直線で結ぶ（[smoothPath] が空白をまたいで平滑化しないため、作ったときと同じ形になる）。
     *
     * @param points 前処理済みの点（時刻順）。日付の前後の余裕を含めて渡す
     */
    internal fun tripPath(
        points: List<LocationEntity>,
        startTime: Long,
        endTime: Long,
        mode: MovementMode,
        smoothing: Boolean,
        inference: TripInference? = null
    ): List<LocationEntity> {
        val inRange = points.filter { it.fixTime in startTime..endTime }
        if (inference == TripInference.FLIGHT) return flightPath(points, startTime, endTime)
        if (inference == TripInference.SHIP) return flightPath(points, startTime, endTime).let { if (smoothing) smoothPath(it, mode) else it }
        // 区間内の点が足りなければ、前後の点で補って線にする（日付で切った短い移動など）。
        // 0時をまたぐ推定の移動（23:55〜翌0:10 の地下鉄など）は、片方の端点が日付の外にある
        val path = if (inRange.size >= 2) {
            inRange
        } else {
            listOfNotNull(points.lastOrNull { it.fixTime < startTime }) + inRange +
                    listOfNotNull(points.firstOrNull { it.fixTime > endTime })
        }
        return if (smoothing) smoothPath(path, mode) else path
    }

    /**
     * 飛行機・船の経路（日付で切った端では、その外側の点まで結ぶ）
     *
     * 飛んでいる間・沖にいる間は何時間も位置がないので、日の中の点だけにすると、どこから来てどこへ行ったのかが分からなくなる。
     */
    private fun flightPath(points: List<LocationEntity>, startTime: Long, endTime: Long): List<LocationEntity> {
        val inRange = points.filter { it.fixTime in startTime..endTime }
        val before = points.lastOrNull { it.fixTime < startTime }.takeIf { inRange.firstOrNull()?.fixTime != startTime }
        val after = points.firstOrNull { it.fixTime > endTime }.takeIf { inRange.lastOrNull()?.fixTime != endTime }
        return listOfNotNull(before) + inRange + listOfNotNull(after)
    }

    // ============================================================
    // 6. 範囲クリップ
    // ============================================================

    /** 同じ経路の累積距離を日の両端で引き算する。元の測位点や記録なし区間は変更しない。 */
    internal fun distanceInRange(trip: TripSegment, start: Long, endInclusive: Long): Double {
        if (start <= trip.startTime && endInclusive >= trip.endTime) return trip.distanceMeters
        val points = trip.points
        val cumulative = cumulativePathLength(points)
        val length = cumulative.lastOrNull() ?: 0.0
        fun at(time: Long): Double {
            if (time <= trip.startTime) return 0.0
            if (time >= trip.endTime) return trip.distanceMeters
            if (length <= 0.0) return trip.distanceMeters * (time - trip.startTime) / trip.durationMs
            val i = points.indexOfFirst { it.fixTime >= time }
            if (i < 0) return trip.distanceMeters
            if (i == 0) return 0.0
            val a = points[i - 1].fixTime
            val fraction = (time - a).toDouble() / (points[i].fixTime - a)
            // 手段の結合などで元の合計と経路長が違っても、日ごとの和を元の合計に保つ。
            return (cumulative[i - 1] + fraction * (cumulative[i] - cumulative[i - 1])) / length * trip.distanceMeters
        }
        val end = if (endInclusive >= trip.endTime) trip.endTime else endInclusive + 1
        return (at(end) - at(start)).coerceAtLeast(0.0)
    }

    private fun clipToRange(
        segments: List<TimelineSegment>,
        rangeStart: Long,
        rangeEnd: Long,
        now: Long,
        lastDataTime: Long
    ): List<TimelineSegment> {
        val isLive = now - lastDataTime <= C.ONGOING_THRESHOLD_MS && now in rangeStart..rangeEnd + C.ONGOING_THRESHOLD_MS
        val lastIndex = segments.lastIndex

        return segments.mapIndexedNotNull { index, segment ->
            val ongoing = isLive && index == lastIndex
            val end = if (ongoing && segment is VisitSegment) max(segment.endTime, min(now, rangeEnd)) else segment.endTime
            if (end < rangeStart || segment.startTime > rangeEnd) return@mapIndexedNotNull null

            val start = max(segment.startTime, rangeStart)
            val clippedEnd = min(end, rangeEnd)

            when (segment) {
                is VisitSegment -> {
                    // 日付境界ちょうどで終わる滞在の切れ端（1分未満）は表示しない
                    if (!ongoing && clippedEnd - start < MIN_CLIPPED_VISIT_MS) return@mapIndexedNotNull null
                    segment.copy(
                        startTime = start,
                        endTime = clippedEnd,
                        isOngoing = ongoing
                    )
                }
                is TripSegment -> {
                    val inRange = segment.points.filter { it.fixTime in rangeStart..rangeEnd }
                    val clippedPoints = when {
                        segment.inference == TripInference.FLIGHT || segment.inference == TripInference.SHIP -> flightPath(segment.points, start, clippedEnd)
                        inRange.size >= 2 -> inRange
                        else -> segment.points
                    }
                    if (start >= clippedEnd && !ongoing) return@mapIndexedNotNull null
                    segment.copy(
                        startTime = start,
                        endTime = clippedEnd,
                        points = clippedPoints,
                        distanceMeters = distanceInRange(segment, rangeStart, rangeEnd),
                        isOngoing = ongoing
                    )
                }
                is GapSegment -> GapSegment(start, clippedEnd).takeIf { it.endTime > it.startTime }
            }
        }
    }

    // ============================================================
    // ヘルパー
    // ============================================================

    internal fun accuracyOf(p: LocationEntity): Float = p.accuracy ?: C.ASSUMED_ACCURACY_M

    private fun isValidCoordinate(p: LocationEntity): Boolean =
        p.latitude in -90.0..90.0 && p.longitude in -180.0..180.0 &&
                !(p.latitude == 0.0 && p.longitude == 0.0)

    private fun dist(a: LocationEntity, b: LocationEntity): Double =
        GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude)

    private fun distTo(p: LocationEntity, stay: Stay): Double =
        GeoMath.distance(stay.lat, stay.lon, p.latitude, p.longitude)

    /**
     * 精度で重み付けした逐次重心（重み = 1/精度²）
     */
    private class Centroid {
        private var sumW = 0.0
        private var sumLat = 0.0
        private var sumLon = 0.0
        private var originLon = 0.0
        private var sumAcc = 0.0
        private var count = 0

        fun add(p: LocationEntity) {
            val acc = max(accuracyOf(p).toDouble(), 5.0)
            val w = 1.0 / (acc * acc)
            sumW += w
            sumLat += p.latitude * w
            if (count == 0) originLon = p.longitude
            sumLon += GeoMath.unwrapLongitude(originLon, p.longitude) * w
            sumAcc += acc
            count++
        }

        val lat: Double get() = sumLat / sumW
        val lon: Double get() = GeoMath.normalizeLongitude(sumLon / sumW)
        val meanAccuracy: Double get() = if (count > 0) sumAcc / count else C.ASSUMED_ACCURACY_M.toDouble()
    }

    /**
     * 時間範囲で粗い測位（地下鉄推定の根拠）を引くためのインデックス
     */
    internal class CoarseIndex(locations: List<LocationEntity>) {
        private val sorted = locations
            .filter { it.accuracy != null && it.accuracy <= C.COARSE_MAX_ACCURACY_M && isValidCoordinate(it) }
            .sortedBy { it.fixTime }

        fun between(from: Long, to: Long): List<LocationEntity> =
            sorted.filter { it.fixTime > from && it.fixTime < to }
    }

    /**
     * 時間範囲でARサンプルを引くためのインデックス
     */
    private class ActivityIndex(activities: List<ActivityEntity>) {
        private val sorted = activities.sortedBy { it.detectedAt }
        private val times = LongArray(sorted.size) { sorted[it].detectedAt }

        fun votes(from: Long, to: Long): Map<MovementMode, Double> {
            if (sorted.isEmpty()) return emptyMap()
            var idx = times.binarySearch(from).let { if (it < 0) -it - 1 else it }
            // binarySearch は同値のどれかを返すので、先頭まで戻す
            while (idx > 0 && times[idx - 1] >= from) idx--
            val votes = mutableMapOf<MovementMode, Double>()
            while (idx < sorted.size && times[idx] <= to) {
                val sample = sorted[idx]
                MovementMode.fromActivityType(sample.mostType)?.let { mode ->
                    votes[mode] = (votes[mode] ?: 0.0) + sample.mostConfidence
                }
                idx++
            }
            return votes
        }
    }
}
