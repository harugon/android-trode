package com.harugon.trode.service.filter

import android.location.Location
import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.i18n.txt
import com.harugon.trode.timeline.GeoMath
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max

/**
 * 保存フィルター（StorageFilter）
 *
 * ================================================================================
 * 設計思想: データを残す（AR非依存・ゲート方式）
 * ================================================================================
 *
 * 保存フィルターの目的は、後から活用できるデータを可能な限り残すこと。
 * 一度捨てたデータは二度と取り戻せないため、以下の方針で設計:
 *
 * 1. AR非依存: activityTypeに依存した閾値切り替えを行わない
 *    - ARの誤判定でデータが失われるリスクを排除
 *    - 物理的な妥当性のみで判断
 *
 * 2. ゲート方式: スコア制ではなく「致命的でなければ通す」
 *    - 精度が閾値内か
 *    - ワープ（物理的に不可能な移動）でないか
 *    - 閾値チューニングが直感的で可読性が高い
 *
 * 3. ワープ判定は計算速度（距離/時間）で行う
 *    - GPS速度（ドップラー）は判定の主軸にしない（端末・環境差が大きい）
 *    - ただし計算速度が上限を超えたとき、精度の良いGPS速度が計算速度と一致すれば
 *      新幹線・航空機などの実際の高速移動として採用する（isFastMovementConfirmed）
 *
 * 4. 情報としての問題記録: FilterIssue型で詳細を保持（判定には使わない）
 *
 * 時刻の逆転・未来の時刻（timestampProblem）と参照点の再設定（isConsistentPair）は、
 * 参照点を持つ TrackerController がこのクラスの関数を使って判定する。
 *
 * ================================================================================
 * 使用例
 * ================================================================================
 *
 * ```kotlin
 * val result = storageFilter.validateLocation(location, previousLocation = lastAdopted)
 *
 * // 採用・却下に関わらず全件保存し、isAdopted / rejectReason で採用を区別する
 * locationDao.insert(entity.copy(isAdopted = result.isAdopted, rejectReason = result.rejectReason?.name))
 * ```
 *
 * 表示・エクスポートでの外れ点除去や滞在・移動の判定は TimelineEngine が担当する。
 */
@Singleton
class StorageFilter @Inject constructor() {

    /**
     * 位置情報の品質を検証し、保存すべきかどうかを判定
     *
     * ゲート方式: 致命的な問題（精度不足・ワープ）がなければ採用。
     *
     * @param location 検証するAndroid Location
     * @param previousLocation 直前に採用した位置情報（null可）
     * @return 判定結果
     */
    fun validateLocation(
        location: Location,
        previousLocation: LocationEntity?
    ): StorageFilterResult = validate(LocationFix.from(location), previousLocation)

    /**
     * 判定本体（android.* に依存しないため、JVMのテスト・シミュレーターからも同じ判定を使える）
     */
    fun validate(fix: LocationFix, previousLocation: LocationEntity?): StorageFilterResult {
        val issues = mutableListOf<FilterIssue>()

        // 計算された速度・距離・時間を保持
        var calculatedSpeed: Double? = null
        var distanceFromPrev: Double? = null
        var timeSincePrev: Long? = null

        // 拒否理由（nullなら保存OK）
        var rejectReason: RejectReason? = null

        // ================================================================================
        // Gate 1: GPS精度チェック
        // ================================================================================
        // accuracy == null は「不明」として通過させる（保存では緩めに）
        // ただし閾値を超えたら拒否
        if (fix.accuracy != null) {
            val accuracy = fix.accuracy.toDouble()
            if (accuracy > FilterConstants.STORAGE_ACCURACY_THRESHOLD) {
                issues.add(
                    FilterIssue(
                        type = FilterIssueType.POOR_ACCURACY,
                        actualValue = accuracy,
                        thresholdValue = FilterConstants.STORAGE_ACCURACY_THRESHOLD.toDouble(),
                        unit = "m"
                    )
                )
                rejectReason = RejectReason.POOR_ACCURACY
            }
        }

        // ================================================================================
        // Gate 2: 高度の妥当性チェック（警告レベル、拒否しない）
        // ================================================================================
        if (fix.altitude != null) {
            val altitude = fix.altitude
            if (altitude < -500 || altitude > 10000) {
                issues.add(
                    FilterIssue(
                        type = FilterIssueType.INVALID_ALTITUDE,
                        actualValue = altitude,
                        thresholdValue = if (altitude < -500) -500.0 else 10000.0,
                        unit = "m"
                    )
                )
                // 高度異常は警告のみ、拒否しない（GPS高度は誤差が大きいため）
            }
        }

        // ================================================================================
        // Gate 3: ワープ判定（物理的に不可能な移動）
        // ================================================================================
        if (previousLocation != null && rejectReason == null) {
            val movementResult = checkMovement(
                fix = fix,
                previousLocation = previousLocation,
                issues = issues
            )

            calculatedSpeed = movementResult.speed
            distanceFromPrev = movementResult.distance
            timeSincePrev = movementResult.timeDiff

            if (movementResult.isWarp) {
                rejectReason = RejectReason.WARP
            }
        }

        // ================================================================================
        // 結果の作成
        // ================================================================================
        return StorageFilterResult(
            issues = issues,
            isAdopted = rejectReason == null,
            calculatedSpeedMps = calculatedSpeed,
            distanceFromPrevMeters = distanceFromPrev,
            timeSincePrevMs = timeSincePrev,
            rejectReason = rejectReason
        )
    }

    /**
     * 移動の整合性をチェック
     *
     * 計算速度（距離/時間）で判定し、GPS速度は上限を超えたときの裏付けにだけ使う。
     *
     * 3秒未満の間隔では、時間を3秒とみなして速度を測る（誤差の増幅を防ぎつつ、跳び判定は続ける）。
     * 自転車・車は3秒ごとに測位するが、届く間隔は前後して3秒を切ることがある。
     * 3秒未満で判定をやめると、その点が跳んでいても採用され、次の判定の基準になってしまう。
     * 3秒とみなすと速さは実際以下に見積もられるので、3秒以上の間隔で跳びとしない動きを跳びとすることはない。
     */
    private fun checkMovement(
        fix: LocationFix,
        previousLocation: LocationEntity,
        issues: MutableList<FilterIssue>
    ): MovementCheckResult {
        val timeDiff = fix.time - previousLocation.fixTime

        // 時間ギャップを情報として記録
        if (timeDiff >= FilterConstants.TIME_GAP_THRESHOLD) {
            issues.add(
                FilterIssue(
                    type = FilterIssueType.TIME_GAP,
                    actualValue = timeDiff.toDouble() / 1000.0,
                    thresholdValue = FilterConstants.TIME_GAP_THRESHOLD.toDouble() / 1000.0,
                    unit = "s"
                )
            )
        }

        // 3秒未満は情報として記録し、速度は3秒とみなして測る（誤差の増幅を防ぐ）
        if (timeDiff < FilterConstants.MIN_TIME_FOR_SPEED_CALC) {
            issues.add(
                FilterIssue(
                    type = FilterIssueType.TIME_TOO_SHORT,
                    actualValue = timeDiff.toDouble(),
                    thresholdValue = FilterConstants.MIN_TIME_FOR_SPEED_CALC.toDouble(),
                    unit = "ms"
                )
            )
        }

        // 距離を計算
        val distance = GeoMath.distance(
            previousLocation.latitude, previousLocation.longitude,
            fix.latitude, fix.longitude
        )

        // 計算速度 = 距離 / 時間（3秒未満は3秒とみなす）
        val calculatedSpeed = distance / (max(timeDiff, FilterConstants.MIN_TIME_FOR_SPEED_CALC) / 1000.0)

        // ワープ判定（物理的に不可能な速度）
        // ただしGPS速度が計算速度を裏付けていれば、実際の高速移動（新幹線・航空機）とみなす
        val confirmedFast = calculatedSpeed > FilterConstants.ABSOLUTE_MAX_SPEED &&
                isFastMovementConfirmed(
                    calculatedSpeedMps = calculatedSpeed,
                    gpsSpeedMps = fix.speed,
                    accuracy = fix.accuracy
                )
        val isWarp = calculatedSpeed > FilterConstants.ABSOLUTE_MAX_SPEED && !confirmedFast

        if (confirmedFast) {
            issues.add(
                FilterIssue(
                    type = FilterIssueType.FAST_MOVEMENT_CONFIRMED,
                    actualValue = calculatedSpeed,
                    thresholdValue = FilterConstants.ABSOLUTE_MAX_SPEED.toDouble(),
                    unit = "m/s"
                )
            )
        } else if (isWarp) {
            issues.add(
                FilterIssue(
                    type = FilterIssueType.SPEED_WARP,
                    actualValue = calculatedSpeed,
                    thresholdValue = FilterConstants.ABSOLUTE_MAX_SPEED.toDouble(),
                    unit = "m/s"
                )
            )
        } else if (calculatedSpeed > FilterConstants.NORMAL_MAX_SPEED) {
            // 通常上限超過は警告のみ（高速道路などで起こりうる）
            issues.add(
                FilterIssue(
                    type = FilterIssueType.SPEED_TOO_FAST,
                    actualValue = calculatedSpeed,
                    thresholdValue = FilterConstants.NORMAL_MAX_SPEED.toDouble(),
                    unit = "m/s"
                )
            )
        }

        return MovementCheckResult(
            isWarp = isWarp,
            speed = calculatedSpeed,
            distance = distance,
            timeDiff = timeDiff
        )
    }

    companion object {
        /**
         * 時刻の問題を判定する
         *
         * - 未来の時刻: 参照点になると以降の点の時間差がマイナスになり、ワープ判定が効かなくなる
         * - 直前の採用点以前の時刻: 古いキャッシュの再配信。参照点を過去に戻してしまう
         *
         * 直前の採用点そのものが未来の時刻なら、その参照点は信用せず逆転判定に使わない（自己修復）。
         *
         * @return 問題があれば却下理由、なければ null
         */
        fun timestampProblem(fixTime: Long, lastAdoptedFixTime: Long?, now: Long): RejectReason? {
            if (fixTime > now + FilterConstants.FUTURE_TOLERANCE_MS) return RejectReason.FUTURE_TIMESTAMP
            val reference = lastAdoptedFixTime?.takeIf { it <= now + FilterConstants.FUTURE_TOLERANCE_MS }
            if (reference != null && fixTime <= reference) return RejectReason.OUT_OF_ORDER
            return null
        }

        /**
         * 参照点として使ってよいか（未来の時刻の参照点は使わない）
         */
        fun isUsableReference(referenceFixTime: Long, now: Long): Boolean =
            referenceFixTime <= now + FilterConstants.FUTURE_TOLERANCE_MS

        /**
         * 計算速度がGPS速度（ドップラー）で裏付けられているか
         *
         * ワープ（測位の跳び）は位置だけが飛ぶため、GPS速度は低いまま。
         * 実際の高速移動なら、精度の良いGPS速度が計算速度とほぼ一致する。
         */
        fun isFastMovementConfirmed(calculatedSpeedMps: Double, gpsSpeedMps: Float?, accuracy: Float?): Boolean {
            if (gpsSpeedMps == null || accuracy == null) return false
            if (accuracy > FilterConstants.SPEED_CONFIRM_MAX_ACCURACY) return false
            if (calculatedSpeedMps > FilterConstants.CONFIRMED_MAX_SPEED) return false
            val tolerance = maxOf(5.0, calculatedSpeedMps * FilterConstants.SPEED_CONFIRM_TOLERANCE_RATIO)
            return kotlin.math.abs(gpsSpeedMps - calculatedSpeedMps) <= tolerance
        }

        /**
         * 直前に却下した点と今回の点が互いに整合しているか（参照点の再設定に使う）
         *
         * 2点が物理的にありうる速度で繋がるなら、「参照点（最後に採用した点）の方が誤り」か
         * 「記録の空白中に実際に遠くへ移動した」とみなせる。
         */
        fun isConsistentPair(distanceMeters: Double, timeDiffMs: Long): Boolean {
            if (timeDiffMs < FilterConstants.MIN_TIME_FOR_SPEED_CALC) return distanceMeters < 100.0
            val speed = distanceMeters / (timeDiffMs / 1000.0)
            return speed <= FilterConstants.ABSOLUTE_MAX_SPEED
        }
    }

    /**
     * 移動チェックの結果
     */
    private data class MovementCheckResult(
        val isWarp: Boolean,
        val speed: Double?,
        val distance: Double?,
        val timeDiff: Long
    )
}

/**
 * 判定に必要な位置の値だけを持つ型（android.location.Location に依存しない）
 */
data class LocationFix(
    val time: Long,
    val latitude: Double,
    val longitude: Double,
    val accuracy: Float? = null,
    val altitude: Double? = null,
    val speed: Float? = null
) {
    companion object {
        fun from(location: Location) = LocationFix(
            time = location.time,
            latitude = location.latitude,
            longitude = location.longitude,
            accuracy = if (location.hasAccuracy()) location.accuracy else null,
            altitude = if (location.hasAltitude()) location.altitude else null,
            speed = if (location.hasSpeed()) location.speed else null
        )
    }
}

/**
 * 拒否理由
 */
enum class RejectReason(@param:StringRes private val descriptionRes: Int) {
    POOR_ACCURACY(R.string.gps_accuracy_is_over_the_limit),
    WARP(R.string.physically_impossible_movement_jump),
    OUT_OF_ORDER(R.string.older_than_the_last_accepted_point_an),
    FUTURE_TIMESTAMP(R.string.later_than_the_current_time_the_device);

    val description: String get() = txt(descriptionRes)
}
