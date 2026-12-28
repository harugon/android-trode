package com.harugon.trode.analytics

import android.content.Context
import com.harugon.trode.diagnostics.RemoteCrashReporter

/** 外部へ送る仕組みの実装を作る（Firebase を入れないビルド。何も送らず、同意も聞かない） */
object RemoteServicesFactory {
    @Suppress("UNUSED_PARAMETER")
    fun create(context: Context, flags: RemoteFlags): RemoteServices = NoRemoteServices
}

private object NoRemoteServices : RemoteServices {
    override val usage: AnalyticsSink = object : AnalyticsSink {
        override fun start() = Unit
        override fun stop() = Unit
        override fun log(event: AnalyticsEvent) = Unit
    }
    override val crashes: RemoteCrashReporter = object : RemoteCrashReporter {
        override val isAvailable: Boolean = false
        override val serviceName: String = ""
        override fun setEnabled(context: Context, enabled: Boolean) = Unit
    }

    override fun prepareForUpdates() = Unit
}
