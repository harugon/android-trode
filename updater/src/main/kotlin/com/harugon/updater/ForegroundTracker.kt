package com.harugon.updater

import android.app.Activity
import android.app.Application
import android.os.Bundle
import java.lang.ref.WeakReference

/** アプリが前面にあるかを数える（確認画面を直接開くか、通知にするかの判断に使う）。 */
internal object ForegroundTracker : Application.ActivityLifecycleCallbacks {
    @Volatile private var started = 0
    @Volatile private var resumed: WeakReference<Activity>? = null
    @Volatile private var registered = false

    val isForeground: Boolean get() = started > 0
    val resumedActivity: Activity? get() = resumed?.get()

    @Synchronized
    fun register(app: Application) {
        if (registered) return
        registered = true
        app.registerActivityLifecycleCallbacks(this)
    }

    override fun onActivityStarted(activity: Activity) {
        started++
    }

    override fun onActivityStopped(activity: Activity) {
        started = (started - 1).coerceAtLeast(0)
    }

    override fun onActivityResumed(activity: Activity) {
        resumed = WeakReference(activity)
        Updater.getOrNull()?.onActivityResumed(activity)
    }

    override fun onActivityPaused(activity: Activity) {
        if (resumed?.get() === activity) resumed = null
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
