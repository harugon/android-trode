package com.harugon.trode.service.health

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.i18n.txt

/**
 * 記録を止める・弱める端末の設定
 *
 * 表示順はこの定義順（記録が完全に止まるものを先に並べる）。
 *
 * @property title 警告の見出し
 * @property detail 何が起きるかと直し方
 */
enum class HealthIssue(@param:StringRes private val titleRes: Int, @param:StringRes private val detailRes: Int) {
    PERMISSION_MISSING(
        R.string.permissions_needed_for_recording_are,
        R.string.in_permissions_allow_location_and
    ),
    LOCATION_OFF(
        R.string.location_is_off,
        R.string.turn_on_location_on_your_device_nothing
    ),
    SAVE_FAILED(
        R.string.cant_save_records,
        R.string.check_the_free_space_on_your_device_and
    ),
    STORAGE_LOW(
        R.string.your_device_is_almost_out_of_space,
        R.string.when_space_runs_out_records_can_no
    ),
    BACKGROUND_LOCATION(
        R.string.location_isnt_set_to_allow_all_the_time,
        R.string.in_permissions_location_choose_allow_all
    ),
    BACKGROUND_RESTRICTED(
        R.string.battery_use_is_set_to_restricted,
        R.string.in_battery_choose_unrestricted_recording
    ),
    STANDBY_RESTRICTED(
        R.string.the_app_is_restricted_as_an_unused_app,
        R.string.in_battery_choose_unrestricted_if_you
    ),
    BATTERY_OPTIMIZATION(
        R.string.battery_optimization_is_on_for_this_app,
        R.string.exclude_this_app_from_battery
    ),
    LOCATION_POWER_SAVE(
        R.string.battery_saver_limits_location_while_the,
        R.string.movement_while_the_screen_is_off_isnt
    ),
    SAMSUNG_SLEEP(
        R.string.check_the_sleep_settings_on_your_galaxy,
        R.string.in_settings_battery_background_usage
    );

    val title: String get() = txt(titleRes)
    val detail: String get() = txt(detailRes)
}

/**
 * 端末の設定から読み取った状態（判定の入力）
 *
 * android.* に依存しない形にして、判定をJVMテストで確かめられるようにしている。
 */
data class DeviceHealthState(
    val recordingEnabled: Boolean,
    /** 記録に必要な権限（位置情報・身体活動）がそろっている（RecordingPermissions） */
    val recordingPermissionsGranted: Boolean = true,
    val locationEnabled: Boolean,
    val backgroundLocationGranted: Boolean,
    val backgroundRestricted: Boolean,
    val standbyRestricted: Boolean,
    val ignoringBatteryOptimizations: Boolean,
    /** 省電力モードにより、画面オフ中に位置情報が止まる・間引かれる */
    val locationLimitedWhenScreenOff: Boolean,
    val isSamsung: Boolean,
    /** 記録が有効なのに、しばらく位置が届いていない */
    val recordingStalled: Boolean,
    /** 記録を DB に書けない状態が続いている */
    val saveFailing: Boolean = false,
    /** 端末の空き容量（バイト） */
    val freeBytes: Long = Long.MAX_VALUE
)

/**
 * 警告を出すかどうかの判定
 *
 * - 問題がある間は、OK を押してから24時間ごとに再表示する
 * - OK を押した後に新しい問題が増えたら、24時間を待たずに表示する
 * - Galaxy のスリープ設定はアプリから確認できないため、
 *   初回と、記録が途切れたとき・他の問題があるときだけ案内する。
 *   初回の案内で「設定した」と答えた人には、記録が途切れたときだけ案内する
 * - アプリを開いていなくても気づけるよう通知も出す。通知も問題ごとに24時間に1回まで
 */
object HealthWarningPolicy {

    /** OK を押してから再表示するまでの間隔 */
    const val REMIND_INTERVAL_MS = 24 * 60 * 60 * 1000L

    /** 空き容量がこれより少なければ、保存できなくなる前に知らせる */
    const val LOW_STORAGE_BYTES = 200L * 1024 * 1024

    fun detect(state: DeviceHealthState, samsungAdviceSeen: Boolean, samsungConfirmed: Boolean = false): List<HealthIssue> {
        if (!state.recordingEnabled) return emptyList()
        val issues = buildList {
            if (!state.recordingPermissionsGranted) add(HealthIssue.PERMISSION_MISSING)
            if (!state.locationEnabled) add(HealthIssue.LOCATION_OFF)
            if (state.saveFailing) {
                add(HealthIssue.SAVE_FAILED)
            } else if (state.freeBytes < LOW_STORAGE_BYTES) {
                add(HealthIssue.STORAGE_LOW)
            }
            if (!state.backgroundLocationGranted) add(HealthIssue.BACKGROUND_LOCATION)
            if (state.backgroundRestricted) add(HealthIssue.BACKGROUND_RESTRICTED)
            if (state.standbyRestricted) add(HealthIssue.STANDBY_RESTRICTED)
            if (!state.ignoringBatteryOptimizations) add(HealthIssue.BATTERY_OPTIMIZATION)
            if (state.locationLimitedWhenScreenOff) add(HealthIssue.LOCATION_POWER_SAVE)
        }
        val adviseSamsung = state.isSamsung &&
                (state.recordingStalled || (!samsungConfirmed && (!samsungAdviceSeen || issues.isNotEmpty())))
        return if (adviseSamsung) issues + HealthIssue.SAMSUNG_SLEEP else issues
    }

    /**
     * @param lastAcknowledgedAt 最後に OK を押した時刻（未操作なら 0）
     * @param acknowledged そのとき表示していた問題
     */
    fun shouldShow(
        issues: List<HealthIssue>,
        lastAcknowledgedAt: Long,
        acknowledged: Set<HealthIssue>,
        now: Long
    ): Boolean {
        if (issues.isEmpty()) return false
        val elapsed = now - lastAcknowledgedAt
        // 端末の時計が戻された場合（elapsed < 0）も表示する
        return elapsed >= REMIND_INTERVAL_MS || elapsed < 0 || !acknowledged.containsAll(issues)
    }

    /**
     * 通知するか
     *
     * ダイアログを出す状況（OK を押していない・24時間が過ぎた・問題が増えた）で、
     * かつ同じ問題をこの24時間に通知していないとき。
     */
    fun shouldNotify(
        issues: List<HealthIssue>,
        lastAcknowledgedAt: Long,
        acknowledged: Set<HealthIssue>,
        lastNotifiedAt: Long,
        notified: Set<HealthIssue>,
        now: Long
    ): Boolean = shouldShow(issues, lastAcknowledgedAt, acknowledged, now) &&
            shouldShow(issues, lastNotifiedAt, notified, now)
}
