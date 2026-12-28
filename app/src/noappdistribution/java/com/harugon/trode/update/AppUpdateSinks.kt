package com.harugon.trode.update

import android.content.Context

/** アプリ内更新を入れないビルド。確認もインストールもしない。 */
object AppUpdateSinks {
    @Suppress("UNUSED_PARAMETER")
    fun create(context: Context, prepare: () -> Unit): AppUpdates = NoAppUpdates
}

private object NoAppUpdates : AppUpdates {
    override val available: Boolean = false
    override fun checkOnLaunch() = Unit
    override fun checkNow(onResult: (UpdateCheckResult) -> Unit) = onResult(UpdateCheckResult.UNAVAILABLE)
}
