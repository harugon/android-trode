package com.harugon.updater

import kotlinx.serialization.Serializable

/** 更新状態（12.3）。 */
@Serializable
enum class UpdateStatus {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    DISABLED,
    ERROR,
    UPDATE_AVAILABLE,
    DOWNLOADING,
    VERIFYING,
    READY_TO_INSTALL,
    INSTALLING,
    PENDING_USER_ACTION,
    FAILED,
    SUCCESS,
    ;

    /** 処理中（別の更新処理を始めてはいけない）状態か。 */
    val isBusy: Boolean get() = this == CHECKING || this == DOWNLOADING || this == VERIFYING || this == INSTALLING
}

/** 失敗の種類。UI の文言や再試行の判断に使う。 */
@Serializable
enum class UpdateError {
    NETWORK,
    SERVER,
    UNAUTHORIZED,
    STORAGE,
    VERIFICATION,
    INSTALL,
    PERMISSION,
    UNKNOWN,
}

@Serializable
data class UpdateState(
    val status: UpdateStatus = UpdateStatus.IDLE,
    val target: UpdateInfo? = null,
    /** ダウンロードの進み具合（0〜1）。不明なら null。 */
    val progress: Float? = null,
    val error: UpdateError? = null,
    /** 開発者向けの短い説明。ユーザー向けの文言はアプリ側で [error] から作る。 */
    val message: String? = null,
)
