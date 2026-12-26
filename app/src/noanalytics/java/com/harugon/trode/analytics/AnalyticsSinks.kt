package com.harugon.trode.analytics

import android.content.Context

/**
 * 利用状況の送り先の実装を作る（計測を入れないビルド。何も送らず、同意も聞かない）
 */
object AnalyticsSinks {
    @Suppress("UNUSED_PARAMETER")
    fun create(context: Context): AnalyticsSink = NoAnalyticsSink
}

private object NoAnalyticsSink : AnalyticsSink {
    override fun start() = Unit
    override fun stop() = Unit
    override fun log(event: AnalyticsEvent) = Unit
}
