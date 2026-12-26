package com.harugon.trode.analytics

import android.content.Context
import android.os.Bundle
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.analytics.FirebaseAnalytics.ConsentStatus
import com.google.firebase.analytics.FirebaseAnalytics.ConsentType

/**
 * 利用状況の送り先の実装を作る（このソースは google-services.json を置いたビルドだけに入る）
 */
object AnalyticsSinks {
    fun create(context: Context): AnalyticsSink = FirebaseSink(context)
}

/**
 * Google アナリティクス（Firebase）へ送る。
 *
 * Firebase は自動では始まらない（AndroidManifest で FirebaseInitProvider を外し、収集の初期値も無効にしてある）。
 * [Analytics] が同意を確かめてから [start] を呼んだときに、初めて初期化する。
 * 広告に関わるもの（広告 ID・広告向けの利用・パーソナライズ）は、同意があっても常に断る。
 */
private class FirebaseSink(context: Context) : AnalyticsSink {
    private val appContext = context.applicationContext

    private fun analytics(): FirebaseAnalytics? {
        if (FirebaseApp.getApps(appContext).isEmpty()) FirebaseApp.initializeApp(appContext) ?: return null
        return FirebaseAnalytics.getInstance(appContext)
    }

    override fun start() {
        val fa = analytics() ?: return
        fa.setConsent(consent(ConsentStatus.GRANTED))
        fa.setAnalyticsCollectionEnabled(true)
    }

    override fun stop() {
        if (FirebaseApp.getApps(appContext).isEmpty()) return
        val fa = FirebaseAnalytics.getInstance(appContext)
        fa.setAnalyticsCollectionEnabled(false)
        fa.setConsent(consent(ConsentStatus.DENIED))
        // 端末に残っている未送信の分と、このアプリ用の ID を消す
        fa.resetAnalyticsData()
    }

    override fun log(event: AnalyticsEvent) {
        val bundle = Bundle().apply { event.params.forEach { (k, v) -> putString(k, v) } }
        analytics()?.logEvent(event.name, bundle)
    }

    private fun consent(analyticsStorage: ConsentStatus) = mapOf(
        ConsentType.ANALYTICS_STORAGE to analyticsStorage,
        ConsentType.AD_STORAGE to ConsentStatus.DENIED,
        ConsentType.AD_USER_DATA to ConsentStatus.DENIED,
        ConsentType.AD_PERSONALIZATION to ConsentStatus.DENIED,
    )
}
