package com.harugon.trode.diagnostics

import android.content.Context

/**
 * 外部へのクラッシュ送信の実装を作る（trode.sentry=false のビルド。何も送らない）
 */
object RemoteCrashReporters {
    fun create(): RemoteCrashReporter = NoRemoteCrashReporter
}

private object NoRemoteCrashReporter : RemoteCrashReporter {
    override val isAvailable: Boolean = false
    override val serviceName: String = ""
    override fun setEnabled(context: Context, enabled: Boolean) = Unit
}
