package com.harugon.trode.analytics

import android.content.Context
import com.harugon.trode.BuildConfig
import com.harugon.trode.diagnostics.CrashlyticsReporter
import com.harugon.trode.diagnostics.RemoteCrashReporter

/** 外部へ送る仕組みの実装を作る（このソースは google-services.json を置いたビルドだけに入る） */
object RemoteServicesFactory {
    fun create(context: Context, flags: RemoteFlags): RemoteServices = FirebaseServices(context.applicationContext, flags)
}

private class FirebaseServices(context: Context, flags: RemoteFlags) : RemoteServices {
    private val firebase = FirebaseStarter(context)

    override val usage: AnalyticsSink = FirebaseSink(context, firebase, flags)
    override val crashes: RemoteCrashReporter = CrashlyticsReporter(firebase, isAvailable = BuildConfig.FIREBASE_AVAILABLE)

    /** 利用状況かクラッシュの送信に同意していれば、起動のときに先に始めている（ここでは何も変わらない） */
    override fun prepareForUpdates() {
        firebase.start(usageAllowed = false)
    }
}
