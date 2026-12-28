package com.harugon.updater

import android.app.Application
import android.content.Context

/**
 * updater の入口。Application.onCreate で一度だけ初期化する。
 *
 * ```kotlin
 * val updater = Updater.initialize(this, UpdaterConfig(baseUrl = ..., appId = "trode", isDebugBuild = BuildConfig.DEBUG))
 * updater.onAppStart()
 * ```
 */
object Updater {
    @Volatile private var instance: UpdateManager? = null

    @Synchronized
    fun initialize(context: Context, config: UpdaterConfig): UpdateManager {
        instance?.let { return it }
        val app = context.applicationContext as Application
        val manager = UpdateManager(app, config)
        instance = manager
        ForegroundTracker.register(app)
        return manager
    }

    fun get(): UpdateManager = checkNotNull(instance) { "Updater.initialize() has not been called" }

    fun getOrNull(): UpdateManager? = instance
}
