package com.harugon.trode.update

/** アプリ内更新の結果。起動時の確認では、更新がなければ何も出さない。 */
enum class UpdateCheckResult {
    UNAVAILABLE,
    UP_TO_DATE,
    STARTED,
    CANCELED,
    FAILED,
}

/**
 * アプリ内更新の窓口。実装はビルドで選ぶ（google-services.json がなければ何もしない）。
 */
interface AppUpdates {
    val available: Boolean

    /** 起動時の確認。更新がなければ画面は出さない。 */
    fun checkOnLaunch()

    /** 設定からの確認。結果を呼び出し側に返す。 */
    fun checkNow(onResult: (UpdateCheckResult) -> Unit)
}
