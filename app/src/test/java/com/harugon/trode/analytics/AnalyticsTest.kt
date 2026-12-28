package com.harugon.trode.analytics

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.analytics.AnalyticsEvent.Feature
import com.harugon.trode.analytics.AnalyticsEvent.FeatureUse
import com.harugon.trode.analytics.AnalyticsEvent.HealthCheck
import com.harugon.trode.analytics.AnalyticsEvent.Method
import com.harugon.trode.analytics.AnalyticsEvent.Reason
import com.harugon.trode.analytics.AnalyticsEvent.Screen
import com.harugon.trode.analytics.AnalyticsEvent.ScreenView
import com.harugon.trode.analytics.AnalyticsEvent.SetupStep
import com.harugon.trode.analytics.AnalyticsEvent.Step
import com.harugon.trode.analytics.AnalyticsEvent.StepResult
import com.harugon.trode.analytics.AnalyticsEvent.Target
import com.harugon.trode.analytics.AnalyticsEvent.UseResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 同意がなければ何も送らないこと、送る値が決まった語だけであること */
@RunWith(RobolectricTestRunner::class)
class AnalyticsTest {
    private class FakeSink(private val broken: Boolean = false) : AnalyticsSink {
        val calls = mutableListOf<String>()
        override fun start() { calls += "start"; if (broken) error("broken") }
        override fun stop() { calls += "stop"; if (broken) error("broken") }
        override fun log(event: AnalyticsEvent) { calls += event.name; if (broken) error("broken") }
    }

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val event = ScreenView(Screen.TIMELINE)
    private val hour = 3_600_000L
    private var time = 1_800_000_000_000L

    private fun analytics(sink: AnalyticsSink, available: Boolean = true) = Analytics(context, sink, available, now = { time })

    @Before
    fun setUp() {
        context.getSharedPreferences(Analytics.PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun 答えるまでは送り先を初期化もしない() {
        val sink = FakeSink()
        val a = analytics(sink)
        a.startIfAllowed()
        a.track(event)
        assertTrue(a.shouldAsk(a.consent.value))
        assertFalse(a.takeDailyHealthTurn())
        assertEquals(emptyList<String>(), sink.calls)
    }

    @Test
    fun 断ったら次の起動でも何も送らず聞き直さない() {
        val sink = FakeSink()
        analytics(sink).answer(false)
        val next = analytics(sink)
        next.startIfAllowed()
        next.track(event)
        assertFalse(next.shouldAsk(next.consent.value))
        assertEquals(emptyList<String>(), sink.calls)
    }

    @Test
    fun 同意してから送り同意前のことは送らない() {
        val sink = FakeSink()
        val a = analytics(sink)
        a.track(event)
        a.answer(true)
        a.track(event)
        assertEquals(listOf("start", "screen_view"), sink.calls)
        // 次の起動では聞かずに始める
        val later = FakeSink()
        val next = analytics(later)
        next.startIfAllowed()
        assertFalse(next.shouldAsk(next.consent.value))
        assertEquals(listOf("start"), later.calls)
    }

    @Test
    fun やめるとすぐ止まり次の起動でも始めない() {
        val sink = FakeSink()
        val a = analytics(sink)
        a.answer(true)
        a.answer(false)
        a.track(event)
        assertEquals(listOf("start", "stop"), sink.calls)
        val later = FakeSink()
        analytics(later).startIfAllowed()
        assertEquals(emptyList<String>(), later.calls)
    }

    @Test
    fun 送り先の設定がなければ聞かないし送らない() {
        val sink = FakeSink()
        val a = analytics(sink, available = false)
        assertFalse(a.shouldAsk(a.consent.value))
        a.answer(true)
        a.track(event)
        assertEquals(emptyList<String>(), sink.calls)
    }

    @Test
    fun 説明の版が違えば聞き直す() {
        analytics(FakeSink()).answer(true)
        context.getSharedPreferences(Analytics.PREFS, Context.MODE_PRIVATE).edit().putInt("version", Analytics.VERSION - 1).commit()
        val sink = FakeSink()
        val a = analytics(sink)
        a.startIfAllowed()
        assertTrue(a.shouldAsk(a.consent.value))
        assertEquals(emptyList<String>(), sink.calls)
    }

    @Test
    fun 送り先が壊れていてもアプリを止めない() {
        val a = analytics(FakeSink(broken = true))
        a.answer(true)
        a.track(event)
        a.answer(false)
        assertEquals(AnalyticsConsent.DENIED, a.consent.value)
    }

    @Test
    fun 一日のまとめは同意から24時間たってから一日一回() {
        val a = analytics(FakeSink())
        a.answer(true)
        time += 23 * hour
        assertFalse(a.takeDailyHealthTurn())
        time += hour
        assertTrue(a.takeDailyHealthTurn())
        assertFalse(a.takeDailyHealthTurn())
        time += 24 * hour
        assertTrue(a.takeDailyHealthTurn())
        // 時計が戻っても、ずっと送れないままにならない
        time -= 100 * 24 * hour
        a.answer(true)
        assertFalse(a.takeDailyHealthTurn())
        time += 24 * hour
        assertTrue(a.takeDailyHealthTurn())
    }

    @Test
    fun 送る値は決まった語と範囲だけ() {
        val events = buildList {
            Screen.entries.forEach { add(ScreenView(it)) }
            Step.entries.forEach { s -> StepResult.entries.forEach { add(SetupStep(s, it)) } }
            Feature.entries.forEach { f -> UseResult.entries.forEach { r -> Method.entries.forEach { add(FeatureUse(f, r, it)) } } }
            Target.entries.forEach { t -> Reason.entries.forEach { add(HealthCheck(t, 12_345, 678, it)) } }
        }
        val names = setOf("screen_view", "setup_step", "feature_use", "health_check")
        val keys = setOf("screen_name", "step", "result", "feature", "method", "target", "count_range", "failed_range", "reason")
        events.forEach { e ->
            assertTrue(e.name in names)
            assertTrue(keys.containsAll(e.params.keys))
            e.params.values.forEach { assertTrue(it, it.matches(Regex("[a-z0-9_]{1,40}"))) }
        }
        val h = HealthCheck(Target.TRIP_DETECTION, total = 12, failed = 3).params
        assertEquals("10_49", h["count_range"])
        assertEquals("1_9", h["failed_range"])
        assertEquals("some_failed", h["result"])
        assertEquals("not_used", HealthCheck(Target.PLACE_NAME, 0, 0).params["result"])
        assertEquals("mostly_failed", HealthCheck(Target.PLACE_NAME, 4, 2).params["result"])
    }

    @Test
    fun Firebaseは自動で始まらず広告の権限もない() {
        val pm = context.packageManager
        val provider = ComponentName(context, "com.google.firebase.provider.FirebaseInitProvider")
        assertNull(runCatching { pm.getProviderInfo(provider, PackageManager.ComponentInfoFlags.of(0)) }.getOrNull())
        val meta = pm.getApplicationInfo(context.packageName, PackageManager.ApplicationInfoFlags.of(PackageManager.GET_META_DATA.toLong())).metaData
        listOf(
            "firebase_analytics_collection_enabled",
            "firebase_crashlytics_collection_enabled",
            "firebase_performance_collection_enabled",
            "firebase_inapp_messaging_auto_data_collection_enabled",
            "google_analytics_adid_collection_enabled",
            "google_analytics_automatic_screen_reporting_enabled",
            "google_analytics_default_allow_analytics_storage",
            "google_analytics_default_allow_ad_storage",
            "google_analytics_default_allow_ad_user_data",
            "google_analytics_default_allow_ad_personalization_signals",
        ).forEach { key -> assertFalse(key, meta.getBoolean(key, true)) }
        val permissions = pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())).requestedPermissions.orEmpty()
        assertTrue(permissions.none { it.contains("AD_ID") || it.contains("ADSERVICES") || it.contains("INSTALL_REFERRER") })
    }
}
