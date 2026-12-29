package com.harugon.trode.service.health

/**
 * 記録を止める・弱める端末の設定
 *
 * 表示順はこの定義順（記録が完全に止まるものを先に並べる）。
 *
 * @property title 警告の見出し
 * @property detail 何が起きるかと直し方
 */
enum class HealthIssue(val title: String, val detail: String) {
    PERMISSION_MISSING(
        "記録に必要な権限がありません",
        "権限 →「位置情報」と「身体活動」を許可してください。許可されるまで何も記録されません。"
    ),
    LOCATION_OFF(
        "位置情報がオフです",
        "端末の位置情報をオンにしてください。オフの間は何も記録されません。"
    ),
    SAVE_FAILED(
        "記録を保存できていません",
        "端末の空き容量を確かめ、写真・動画や使わないアプリを減らしてください。空きが戻ると、待っている記録から順に保存します。" +
                "それまでに端末を再起動すると、待っている記録は失われます。"
    ),
    STORAGE_LOW(
        "端末の空き容量が残りわずかです",
        "空きがなくなると、記録を保存できなくなります。写真・動画や使わないアプリを減らしてください。"
    ),
    BACKGROUND_LOCATION(
        "位置情報が「常に許可」になっていません",
        "権限 → 位置情報 →「常に許可」を選んでください。" +
                "端末の再起動後（Galaxy の自動再起動を含む）に記録を自動で再開するために必要です。"
    ),
    BACKGROUND_RESTRICTED(
        "バッテリーの使用が「制限」されています",
        "バッテリー →「制限なし」を選んでください。制限中はバックグラウンドで記録できません。"
    ),
    STANDBY_RESTRICTED(
        "使っていないアプリとして制限されています",
        "バッテリー →「制限なし」を選んでください。アプリを開かない日が続くと、システムが記録を止めることがあります。"
    ),
    BATTERY_OPTIMIZATION(
        "バッテリー最適化の対象になっています",
        "最適化の対象から外してください。対象のままだと、しばらくすると記録が止まることがあります。"
    ),
    LOCATION_POWER_SAVE(
        "省電力モードで、画面オフ中の位置情報が制限されています",
        "画面を消している間の移動が記録されません。省電力モードをオフにするか、位置情報を制限しない設定にしてください。"
    ),
    SAMSUNG_SLEEP(
        "Galaxy のスリープ設定を確認してください",
        "設定 → バッテリー → バックグラウンド使用の制限 で、このアプリが「スリープ中のアプリ」" +
                "「ディープスリープ中のアプリ」に入っていないか確認し、「スリープしないアプリ」に追加してください。" +
                "この設定はアプリから確認できないため、記録が途切れたときにお知らせします。"
    )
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
