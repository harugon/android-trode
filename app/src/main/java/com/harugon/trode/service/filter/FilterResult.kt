package com.harugon.trode.service.filter

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.i18n.txt

/**
 * 保存時の判定（StorageFilter）の結果
 *
 * 問題は種類（FilterIssueType）と数値（FilterIssue）で持ち、raw_locations.issuesJson に記録する。
 * 採用・却下は rejectReason だけで決まり、FilterIssue は判定に使わない（後から原因を調べるための情報）。
 */

// ============================================================
// 問題の種類（列挙型）
// ============================================================

/**
 * 保存時の判定で検出される問題の種類
 *
 * 名前は raw_locations.issuesJson に保存されるため、既存の値は消さない・変えない。
 */
enum class FilterIssueType(
    @param:StringRes private val descriptionRes: Int  // 人間可読な説明
) {
    /** GPS精度が閾値を超えている */
    POOR_ACCURACY(R.string.low_gps_accuracy),

    /** 計算速度が物理的上限を超えている（ワープ） */
    SPEED_WARP(R.string.sudden_jump),

    /** 計算速度が通常上限を超えている */
    SPEED_TOO_FAST(R.string.too_fast),

    /** 急激な加速度（現在は判定していない。過去の記録の issuesJson に残っている値） */
    EXCESSIVE_ACCELERATION(R.string.sudden_acceleration),

    /** 高度が妥当な範囲外 */
    INVALID_ALTITUDE(R.string.abnormal_altitude),

    /** 時間差が短すぎて速度計算が不安定 */
    TIME_TOO_SHORT(R.string.interval_too_short),

    /** 前回位置との時間差が大きすぎる（ギャップ） */
    TIME_GAP(R.string.time_gap),

    /** GPS速度（ドップラー）が計算速度と一致したため、高速でも実際の移動と判断 */
    FAST_MOVEMENT_CONFIRMED(R.string.fast_movement_confirmed_by_gps_speed),

    /** 参照点が誤りだったとみなし、直前に却下した点を基準に採用し直した */
    REANCHORED(R.string.reference_point_reset);

    val description: String get() = txt(descriptionRes)
}

/**
 * 検出された個別の問題
 *
 * @property type 問題の種類
 * @property actualValue 実測値
 * @property thresholdValue 閾値
 * @property unit 単位（m, m/s, s など）
 */
data class FilterIssue(
    val type: FilterIssueType,
    val actualValue: Double,
    val thresholdValue: Double,
    val unit: String = ""
)

// ============================================================
// 保存時の判定の結果
// ============================================================

/**
 * 保存時の判定の結果
 *
 * 位置は採用・却下に関わらずすべて raw_locations に保存し、isAdopted（列 shouldSave）で採用を区別する。
 *
 * @property issues 検出された問題のリスト（情報として記録）
 * @property isAdopted 採用するか（rejectReason == null）
 * @property calculatedSpeedMps 計算された速度（m/s）、計算不可の場合はnull
 * @property distanceFromPrevMeters 前の点からの距離（m）、前の点がない場合はnull
 * @property timeSincePrevMs 前の点からの経過時間（ms）、前の点がない場合はnull
 * @property rejectReason 却下した理由、nullなら採用
 */
data class StorageFilterResult(
    val issues: List<FilterIssue>,
    val isAdopted: Boolean,
    val calculatedSpeedMps: Double? = null,
    val distanceFromPrevMeters: Double? = null,
    val timeSincePrevMs: Long? = null,
    val rejectReason: RejectReason? = null
)
