package com.harugon.trode.tracker

import com.harugon.trode.timeline.GeoMath

/**
 * 動き出し検知・降格判定の純粋ロジック
 *
 * TrackerController から android.* に依存しない判断だけを切り出し、
 * JVMユニットテストで検証できるようにしたもの。
 */
object MotionPolicy {

    /**
     * 静止中の位置サンプルが「出発の兆候」か
     *
     * - 精度の良いGPS速度が歩く速さを超えている
     * - または、滞在中心から精度を考慮しても明らかに離れている
     *
     * 精度の悪い点（Wi-Fi/基地局のぶれ）だけで誤検知しないよう、精度上限を設ける。
     */
    fun isDepartureSign(
        anchorLat: Double?,
        anchorLon: Double?,
        latitude: Double,
        longitude: Double,
        accuracy: Float?,
        speed: Float?
    ): Boolean {
        val acc = accuracy ?: return false
        if (acc > TrackingConfig.DEPARTURE_MAX_ACCURACY_M) return false

        if (speed != null && speed >= TrackingConfig.DEPARTURE_SPEED_MPS) return true

        if (anchorLat == null || anchorLon == null) return false
        val distance = GeoMath.distance(anchorLat, anchorLon, latitude, longitude)
        return distance >= maxOf(TrackingConfig.DEPARTURE_DISTANCE_M, acc * 2.0)
    }

    /**
     * 降格を適用してよいか
     *
     * 静止への降格は「時間」と「回数」の両方を要求する（信号待ち対策）。
     * それ以外の降格は従来どおりどちらか一方で適用する。
     */
    fun shouldApplyDowngrade(
        toStill: Boolean,
        pendingSinceElapsedMs: Long,
        stableCount: Int,
        nowElapsedMs: Long
    ): Boolean {
        val elapsed = nowElapsedMs - pendingSinceElapsedMs
        return if (toStill) {
            elapsed >= TrackingConfig.DOWNGRADE_TO_STILL_HOLD_MS &&
                    stableCount >= TrackingConfig.DOWNGRADE_STABLE_COUNT
        } else {
            elapsed >= TrackingConfig.DOWNGRADE_HOLD_MS ||
                    stableCount >= TrackingConfig.DOWNGRADE_STABLE_COUNT
        }
    }

    /**
     * プローブ中の位置サンプルに「動き」があるか
     *
     * 空振り判定を避けるため、出発の兆候（isDepartureSign）より小さな動きも拾う。
     * 玄関を出た直後など、まだ滞在中心から大きく離れていない段階でもプローブを続けるため。
     */
    fun isMovementDuringProbe(
        anchorLat: Double?,
        anchorLon: Double?,
        latitude: Double,
        longitude: Double,
        accuracy: Float?,
        speed: Float?
    ): Boolean {
        val acc = accuracy ?: return false
        if (acc > TrackingConfig.DEPARTURE_MAX_ACCURACY_M) return false
        if (speed != null && speed >= TrackingConfig.PROBE_MOVEMENT_SPEED_MPS) return true
        if (anchorLat == null || anchorLon == null) return false
        val distance = GeoMath.distance(anchorLat, anchorLon, latitude, longitude)
        return distance >= maxOf(TrackingConfig.PROBE_MOVEMENT_DISTANCE_M, acc * 1.5)
    }

    /**
     * 静止（または状態不明）中のプローブを続けるか・どう終えるか
     *
     * - 動きを確認できた: 続ける（期間が過ぎるまで。移動が確定すれば移動モードへ引き継ぐ）
     * - 精度の良い位置が十分に届き、動きがない: 静止を確認できた空振りとして早めに終える
     * - 精度の良い位置が足りない（未測位・精度不足）: 判断できないので、早めには終えずに続ける。
     *   ただし開始から [TrackingConfig.PROBE_DURATION_MS] で必ず終える（延長はしない。屋内で高精度の測位を続けない）
     */
    fun probeVerdict(
        probeStartedElapsedMs: Long,
        sawMovement: Boolean,
        goodFixCount: Int,
        nowElapsedMs: Long
    ): ProbeVerdict {
        if (sawMovement) return ProbeVerdict.CONTINUE
        val elapsed = nowElapsedMs - probeStartedElapsedMs
        val enoughFixes = goodFixCount >= TrackingConfig.PROBE_MIN_GOOD_FIXES
        return when {
            enoughFixes && elapsed >= TrackingConfig.PROBE_EARLY_EXIT_MS -> ProbeVerdict.STILL_CONFIRMED
            elapsed >= TrackingConfig.PROBE_DURATION_MS ->
                if (enoughFixes) ProbeVerdict.STILL_CONFIRMED else ProbeVerdict.INCONCLUSIVE
            else -> ProbeVerdict.CONTINUE
        }
    }

    /**
     * 判断不能で終わったプローブの後、モーションセンサーの反応を無視する時間
     *
     * 歩き出した直後で屋根の下にいて測位が間に合わなかっただけかもしれないので、1回目は短い待ちで再試行を許す。
     * 続けて判断不能なら（屋内で持ち歩いているなど）、空振りと同じ時間だけ待つ。
     *
     * @param streak 今回を含めて、続けて判断不能で終わった回数
     */
    fun cooldownAfterInconclusive(streak: Int): Long =
        if (streak <= TrackingConfig.PROBE_INCONCLUSIVE_RETRIES) {
            TrackingConfig.PROBE_INCONCLUSIVE_COOLDOWN_MS
        } else {
            TrackingConfig.PROBE_FALSE_ALARM_COOLDOWN_MS
        }

    /**
     * 位置の速さから集めた移動の証拠が、実際の移動として筋が通っているか
     *
     * 単発の跳び（行って戻る）では、点をたどった距離は長いのに、集め始めた位置からはほとんど離れていない。
     * 集め始めた位置からの直線距離が、精度より十分に大きく、たどった距離の一定割合以上あることを求める。
     *
     * @param netM 集め始めた位置から今の点までの直線距離
     * @param pathM 点をたどった距離の合計
     * @param accuracy 今の点の精度
     */
    fun isConsistentMovement(netM: Double, pathM: Double, accuracy: Float?): Boolean {
        val minNet = maxOf(TrackingConfig.PROMOTION_MIN_NET_DISTANCE_M, (accuracy ?: 0f) * 2.0)
        if (netM < minNet) return false
        return pathM <= 0.0 || netM >= pathM * TrackingConfig.PROMOTION_MIN_STRAIGHTNESS
    }

    /**
     * 中央値による滞在中心（外れ値に強い）
     */
    fun anchorOf(points: List<Pair<Double, Double>>): Pair<Double, Double>? {
        if (points.isEmpty()) return null
        return GeoMath.median(points.map { it.first }) to GeoMath.medianLongitude(points.map { it.second })
    }
}

/**
 * プローブの判定（MotionPolicy.probeVerdict）
 */
enum class ProbeVerdict {
    /** 続ける */
    CONTINUE,

    /** 精度の良い位置で静止を確認できた（空振り） */
    STILL_CONFIRMED,

    /** 測位が足りず判断できなかった */
    INCONCLUSIVE
}
