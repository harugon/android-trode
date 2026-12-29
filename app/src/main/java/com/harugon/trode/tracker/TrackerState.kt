package com.harugon.trode.tracker

import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.timeline.GeoMath

/**
 * Single Source of Truth: 追跡状態の唯一の真実
 *
 * 設計原則:
 * - この1箇所に全ての追跡状態を集約
 * - 他のクラスに散らばったmutable stateを禁止
 * - 更新はTrackerControllerのみが行う
 * - 読み取りはスナップショットで統一
 */
data class TrackerState(
    // 現在のアクティビティタイプ
    val activityType: String = ActivityEntity.TYPE_UNKNOWN,

    // 位置取得間隔（ミリ秒）
    val intervalMs: Long = TrackingConfig.INTERVAL_UNKNOWN,

    // 位置取得優先度
    val priority: Int = TrackingConfig.PRIORITY_BALANCED,

    // 追跡中かどうか
    val isTracking: Boolean = false,

    // 現在のイベントID（位置とアクティビティの結合キー）
    val eventId: String? = null,

    // STILL開始時刻（elapsedRealtime）
    val stillStartElapsedMs: Long = 0L,

    // 最後のAR更新時刻（elapsedRealtime）
    val lastArElapsedMs: Long = 0L,

    // 最後のGPS更新時刻（elapsedRealtime）
    val lastGpsElapsedMs: Long = 0L,
    val trackingStartedMs: Long = 0L,
    val session: Long = 0L,

    // 最後に採用した位置（フィルタ用の参照点）
    val lastSavedLocationSummary: LocationSummary? = null,

    // GPS昇格の連続証拠
    val motionEvidence: MotionEvidenceState = MotionEvidenceState(),

    // 降格ゲート状態
    val downgradeGate: DowngradeGateState = DowngradeGateState(),

    // 速度推定用の前回位置スナップショット
    val lastMotionSnapshot: MotionSnapshot? = null,

    // プローブ（動き出し検知時の一時的な高頻度測位）の終了時刻（elapsedRealtime、0なら非プローブ）
    val probeUntilElapsedMs: Long = 0L,

    // プローブの開始時刻（elapsedRealtime）
    val probeStartedElapsedMs: Long = 0L,

    // プローブ中に移動の兆候があったか（なければ空振りとして早めに終了する）
    val probeSawMovement: Boolean = false,

    // プローブを始めたきっかけ（記録制御のログ用）
    val probeReason: String? = null,

    // プローブ中に届いた位置の数・そのうち精度の良い採用点の数・最も良い精度（測位できていたかの判定用）
    val probeFixCount: Int = 0,
    val probeGoodFixCount: Int = 0,
    val probeBestAccuracy: Float? = null,

    // プローブを始めた時点の位置（滞在中心がないときに動きを測る基準）
    val probeOriginLat: Double? = null,
    val probeOriginLon: Double? = null,

    // 測位不足（判断不能）で終わったプローブが続いた回数（再試行の上限に使う）
    val probeInconclusiveStreak: Int = 0,

    // この時刻まではモーションセンサーの反応でプローブを始めない（elapsedRealtime、0なら抑制なし）
    val probeCooldownUntilElapsedMs: Long = 0L,

    // 抑制している理由（記録制御のログ用）
    val probeCooldownReason: String? = null,

    // 精度の良い位置が動いていない間の、始まりの位置と時刻（行動認識が届かないときの静止の確認に使う）
    val settled: SettledFix? = null,

    // 直前にワープとして却下した点（参照点の再設定の候補）
    val pendingWarp: PendingWarp? = null,

    // 車の移動を1秒ごとに測ってよいか（Android Auto につなぎ、有線で給電し、端末が熱くない。FastFixMonitor）
    val fastFixes: Boolean = false
) {
    /**
     * プローブ中か判定
     */
    fun isProbing(nowElapsedMs: Long): Boolean = nowElapsedMs < probeUntilElapsedMs

    /**
     * 実際に LocationRequest に使う間隔・優先度（プローブ中は高頻度・高精度を優先）
     *
     * 1秒ごとの測位は、ここで間隔だけを差し替える。[intervalMs] は変えないので、間隔を延ばすときの待ち（[DowngradeGateState]）に
     * かからず、ケーブルを抜いたらすぐ3秒に戻る。車につながっているので、行動認識が自転車と見誤っている間も含める。
     */
    fun effectiveRequest(nowElapsedMs: Long): Pair<Long, Int> {
        return if (isProbing(nowElapsedMs) && intervalMs > TrackingConfig.PROBE_INTERVAL_MS) {
            TrackingConfig.PROBE_INTERVAL_MS to TrackingConfig.PRIORITY_HIGH
        } else if (fastFixes && intervalMs <= TrackingConfig.INTERVAL_VEHICLE) {
            TrackingConfig.INTERVAL_VEHICLE_FAST to priority
        } else {
            intervalMs to priority
        }
    }

    /**
     * AR更新が途絶えているか判定
     */
    fun isArStale(nowElapsedMs: Long): Boolean {
        return nowElapsedMs - lastArElapsedMs >= TrackingConfig.ACTIVITY_STALE_MS
    }

    /**
     * STILLに張り付いているか判定
     */
    fun isStuckInStill(): Boolean {
        return activityType == ActivityEntity.TYPE_STILL
    }

    /**
     * 位置の連続した動きから移動モードへ切り替えてよい状態か
     *
     * 静止に加えて、行動認識が一度も届いていない・判定できていない（UNKNOWN）ときも対象にする。
     * サービスの初期状態は UNKNOWN なので、行動認識が届かない端末・状況でも位置から移動に移れるようにする。
     */
    fun canPromoteFromGps(): Boolean {
        return activityType == ActivityEntity.TYPE_STILL || activityType == ActivityEntity.TYPE_UNKNOWN
    }

    /**
     * 昇格評価が必要か判定
     */
    fun needsMotionPromotion(nowElapsedMs: Long): Boolean {
        return isArStale(nowElapsedMs) || canPromoteFromGps()
    }

    /** モーションセンサーの反応を抑制している残り時間（ミリ秒、0なら抑制なし） */
    fun probeCooldownRemainingMs(nowElapsedMs: Long): Long =
        (probeCooldownUntilElapsedMs - nowElapsedMs).coerceAtLeast(0L)
}

/**
 * ワープとして却下した点（参照点の再設定の候補）
 */
data class PendingWarp(
    val record: SavedRecord<LocationEntity>,
    val summary: LocationSummary
)

/**
 * 採用済み位置の軽量要約（LocationEntityの全フィールドは不要）
 */
data class LocationSummary(
    val latitude: Double,
    val longitude: Double,
    val accuracy: Float?,
    val fixTime: Long,
    val eventId: String?,
    val receivedAt: Long,
    val provider: String
) {
    companion object {
        fun from(entity: LocationEntity): LocationSummary {
            return LocationSummary(
                latitude = entity.latitude,
                longitude = entity.longitude,
                accuracy = entity.accuracy,
                fixTime = entity.fixTime,
                eventId = entity.eventId,
                receivedAt = entity.receivedAt,
                provider = entity.provider
            )
        }
    }
}

/**
 * GPS昇格の連続証拠状態
 *
 * 単発ワープでの誤昇格を防ぐ:
 * - 同一タイプの移動が連続2回観測されたときのみ昇格
 * - さらに、証拠を集め始めた位置から実際に離れていること（行って戻る跳びを除く。MotionPolicy.isConsistentMovement）
 *
 * @property originLat 証拠を集め始めた位置（最初の証拠の1つ前の点）
 * @property pathM 証拠の点をたどった距離の合計（メートル）
 */
data class MotionEvidenceState(
    val count: Int = 0,
    val lastElapsedMs: Long = 0L,
    val lastType: String? = null,
    val originLat: Double? = null,
    val originLon: Double? = null,
    val pathM: Double = 0.0
) {
    /**
     * 証拠をリセット
     */
    fun reset(): MotionEvidenceState = MotionEvidenceState()

    /**
     * 証拠を追加
     *
     * @param fromLat 直前の点（最初の証拠なら、ここを集め始めた位置にする）
     * @param stepM 直前の点からの距離
     */
    fun addEvidence(
        type: String,
        elapsedMs: Long,
        fromLat: Double? = null,
        fromLon: Double? = null,
        stepM: Double = 0.0
    ): MotionEvidenceState {
        return copy(
            count = count + 1,
            lastElapsedMs = elapsedMs,
            lastType = type,
            originLat = if (count == 0) fromLat else originLat,
            originLon = if (count == 0) fromLon else originLon,
            pathM = pathM + stepM
        )
    }

    /**
     * 昇格に必要な証拠が揃っているか
     */
    fun hasEnoughEvidence(): Boolean = count >= TrackingConfig.MOTION_EVIDENCE_REQUIRED
}

/**
 * 降格ゲート状態
 *
 * 降格は慎重に（適用の判定は MotionPolicy.shouldApplyDowngrade）:
 * - 静止への降格: 2分以上 かつ 同一候補が3回以上
 * - それ以外の降格: 60秒安定 または 同一候補が3回以上
 */
data class DowngradeGateState(
    val pendingInterval: Long? = null,
    val pendingSinceElapsedMs: Long = 0L,
    val pendingStableCount: Int = 0,
    val pendingEventId: String? = null
) {
    /**
     * 降格待ちをリセット
     */
    fun reset(): DowngradeGateState = DowngradeGateState()

    /**
     * 新しい降格候補を設定
     */
    fun setPending(
        interval: Long,
        elapsedMs: Long,
        eventId: String?
    ): DowngradeGateState {
        return copy(
            pendingInterval = interval,
            pendingSinceElapsedMs = elapsedMs,
            pendingStableCount = 1,
            pendingEventId = eventId
        )
    }

    /**
     * 同一候補のカウントを増加
     */
    fun incrementCount(): DowngradeGateState {
        return copy(pendingStableCount = pendingStableCount + 1)
    }
}

/**
 * 速度推定用の位置スナップショット
 */
data class MotionSnapshot(
    val latitude: Double,
    val longitude: Double,
    val speed: Float?,
    val hasSpeed: Boolean,
    val receivedElapsedMs: Long,
    /** 測位時刻（elapsedRealtime基準）。まとめて届いた点でも正しい時間差を出すために使う */
    val fixElapsedMs: Long = receivedElapsedMs
) {
    companion object {
        fun from(location: android.location.Location, receivedElapsedMs: Long): MotionSnapshot {
            return MotionSnapshot(
                latitude = location.latitude,
                longitude = location.longitude,
                speed = if (location.hasSpeed()) location.speed else null,
                hasSpeed = location.hasSpeed() && location.speed > 0f,
                receivedElapsedMs = receivedElapsedMs,
                fixElapsedMs = if (location.elapsedRealtimeNanos > 0) {
                    location.elapsedRealtimeNanos / 1_000_000
                } else {
                    receivedElapsedMs
                }
            )
        }
    }

    /**
     * 別の位置との距離を計算（メートル）
     */
    fun distanceTo(other: MotionSnapshot): Float =
        GeoMath.distance(latitude, longitude, other.latitude, other.longitude).toFloat()
}

/**
 * 精度の良い位置が、出発の兆候（MotionPolicy.isDepartureSign）なしにとどまっている間
 *
 * @property sinceElapsedMs とどまり始めた時刻
 * @property lastElapsedMs 最後に精度の良い位置で確かめた時刻
 */
data class SettledFix(val latitude: Double, val longitude: Double, val accuracy: Float, val sinceElapsedMs: Long, val lastElapsedMs: Long) {

    /** [nowElapsedMs] まで [ms] 以上とどまっていると、位置で確かめられているか */
    fun lasted(ms: Long, nowElapsedMs: Long): Boolean =
        nowElapsedMs - sinceElapsedMs >= ms && nowElapsedMs - lastElapsedMs <= TrackingConfig.SETTLED_MAX_GAP_MS

    companion object {
        /** 採用した位置が1つ届いた後の状態（精度の粗い位置では変えない） */
        fun next(previous: SettledFix?, latitude: Double, longitude: Double, accuracy: Float?, speed: Float?, nowElapsedMs: Long): SettledFix? {
            if (accuracy == null || accuracy > TrackingConfig.DEPARTURE_MAX_ACCURACY_M) return previous
            val moved = previous == null || nowElapsedMs - previous.lastElapsedMs > TrackingConfig.SETTLED_MAX_GAP_MS ||
                    MotionPolicy.isDepartureSign(previous.latitude, previous.longitude, latitude, longitude, accuracy, speed)
            return if (moved) SettledFix(latitude, longitude, accuracy, nowElapsedMs, nowElapsedMs) else previous.copy(lastElapsedMs = nowElapsedMs)
        }
    }
}
