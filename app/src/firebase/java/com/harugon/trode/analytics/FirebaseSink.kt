package com.harugon.trode.analytics

import android.content.Context
import android.os.Bundle
import android.util.Log
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.analytics.FirebaseAnalytics.ConsentStatus
import com.google.firebase.analytics.FirebaseAnalytics.ConsentType
import com.google.firebase.inappmessaging.FirebaseInAppMessaging
import com.google.firebase.installations.FirebaseInstallations
import com.google.firebase.perf.FirebasePerformance
import com.google.firebase.remoteconfig.FirebaseRemoteConfig

/**
 * Firebase へ送る（アナリティクス・Performance Monitoring）・Firebase から受け取る（Remote Config・In-App Messaging）
 *
 * Firebase は自動では始まらない（AndroidManifest で FirebaseInitProvider を外し、収集の初期値も無効にしてある）。
 * [Analytics] が同意を確かめてから [start] を呼んだときに、初めて送り始める。
 * 広告に関わるもの（広告 ID・広告向けの利用・パーソナライズ）は、同意があっても常に断る。
 */
internal class FirebaseSink(
    context: Context,
    private val firebase: FirebaseStarter,
    private val flags: RemoteFlags
) : AnalyticsSink {
    private val appContext = context.applicationContext

    override fun start() {
        if (!firebase.start(usageAllowed = true)) return
        FirebaseAnalytics.getInstance(appContext).run {
            setConsent(consent(ConsentStatus.GRANTED))
            setAnalyticsCollectionEnabled(true)
        }
        // どれかが動かなくても、ほかは続ける
        each(
            { FirebasePerformance.getInstance().isPerformanceCollectionEnabled = true },
            { NetworkTimer.backend = ::httpMetric },
            {
                FirebaseInAppMessaging.getInstance().run {
                    isAutomaticDataCollectionEnabled = true
                    setMessagesSuppressed(false)
                }
            },
            ::fetchFlags
        )
    }

    override fun stop() {
        if (!firebase.isStarted) return
        NetworkTimer.backend = null
        flags.reset()
        each(
            {
                FirebaseAnalytics.getInstance(appContext).run {
                    setAnalyticsCollectionEnabled(false)
                    setConsent(consent(ConsentStatus.DENIED))
                    // 端末に残っている未送信の分と、このアプリ用の ID を消す
                    resetAnalyticsData()
                }
            },
            { FirebasePerformance.getInstance().isPerformanceCollectionEnabled = false },
            {
                FirebaseInAppMessaging.getInstance().run {
                    isAutomaticDataCollectionEnabled = false
                    setMessagesSuppressed(true)
                }
            },
            { FirebaseRemoteConfig.getInstance().reset() },
            // 受け取りに使った ID も消す（クラッシュの送信がオンなら、新しい ID で作り直される）
            { FirebaseInstallations.getInstance().delete() }
        )
    }

    override fun log(event: AnalyticsEvent) {
        if (!firebase.isStarted) return
        val bundle = Bundle().apply { event.params.forEach { (k, v) -> putString(k, v) } }
        FirebaseAnalytics.getInstance(appContext).logEvent(event.name, bundle)
    }

    private fun fetchFlags() {
        val config = FirebaseRemoteConfig.getInstance()
        config.setDefaultsAsync(RemoteFlags.DEFAULTS)
        // 取れなくても（圏外など）、前に受け取った値を使う
        config.fetchAndActivate().addOnCompleteListener {
            // 待っている間に同意をやめていたら使わない
            if (NetworkTimer.backend != null) flags.update(config::getBoolean)
        }
    }

    private fun httpMetric(origin: String, method: String): NetworkTimer.Call {
        val metric = FirebasePerformance.getInstance().newHttpMetric(origin, method)
        metric.start()
        return object : NetworkTimer.Call {
            override fun responseCode(code: Int) = metric.setHttpResponseCode(code)
            override fun stop() = metric.stop()
        }
    }

    private fun each(vararg steps: () -> Unit) = steps.forEach { step ->
        try {
            step()
        } catch (e: Exception) {
            Log.w("TrodeAnalytics", "firebase step failed: ${e.javaClass.simpleName}")
        }
    }

    private fun consent(analyticsStorage: ConsentStatus) = mapOf(
        ConsentType.ANALYTICS_STORAGE to analyticsStorage,
        ConsentType.AD_STORAGE to ConsentStatus.DENIED,
        ConsentType.AD_USER_DATA to ConsentStatus.DENIED,
        ConsentType.AD_PERSONALIZATION to ConsentStatus.DENIED,
    )
}
