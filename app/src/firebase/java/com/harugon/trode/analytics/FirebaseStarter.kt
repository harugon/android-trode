package com.harugon.trode.analytics

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.google.firebase.inappmessaging.FirebaseInAppMessaging
import com.google.firebase.perf.FirebasePerformance
import com.harugon.trode.diagnostics.ScrubbedThrowable

/**
 * Firebase を始める（利用状況の計測かクラッシュの送信に同意したときと、アプリ内の更新を確かめるときだけ呼ぶ）
 *
 * 2つの同意と更新の確認は別々だが、Firebase の本体は共通なので、ここで1回だけ始める。どの機能も AndroidManifest で
 * 「集めない」を初期値にしてあり、始めただけでは何も送らない。同意した側がそれぞれの機能をオンにする。
 */
internal class FirebaseStarter(private val context: Context) {

    val isStarted: Boolean get() = FirebaseApp.getApps(context).isNotEmpty()

    /**
     * @param usageAllowed 利用状況を送ることに同意しているか。していなければ、その分の機能をオフにして始める
     *   （オン・オフは Firebase が端末に覚えているので、前に同意していた・同意を聞き直している人の分が動き出さないようにする）
     * @return 始められたか（送り先の設定のないビルドでは false）
     */
    @Synchronized
    fun start(usageAllowed: Boolean): Boolean {
        if (isStarted) return true
        FirebaseApp.initializeApp(context) ?: return false
        scrubUncaught()
        // クラッシュの送信に同意していなくても、Crashlytics は落ちた記録を端末に残す。あとで同意したときに送らないよう消す
        FirebaseCrashlytics.getInstance().run { if (!isCrashlyticsCollectionEnabled) deleteUnsentReports() }
        if (!usageAllowed) {
            FirebaseAnalytics.getInstance(context).setAnalyticsCollectionEnabled(false)
            FirebasePerformance.getInstance().isPerformanceCollectionEnabled = false
            FirebaseInAppMessaging.getInstance().isAutomaticDataCollectionEnabled = false
        }
        return true
    }

    /**
     * Crashlytics へ渡る例外の文面から、座標・URL・トークンを消す
     *
     * Crashlytics には送る前に中身を直す仕組みがない。Firebase を始めると Crashlytics の処理がいちばん外側に入るので、
     * さらに外側から包む。順番は、文面を消す → Crashlytics → 端末内のクラッシュログ（CrashStore）→ システム
     */
    private fun scrubUncaught() {
        val next = Thread.getDefaultUncaughtExceptionHandler() ?: return
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            next.uncaughtException(thread, ScrubbedThrowable.of(throwable))
        }
    }
}
