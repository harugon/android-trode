package com.harugon.trode.update

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.appdistribution.FirebaseAppDistribution
import com.google.firebase.appdistribution.FirebaseAppDistributionException
import com.harugon.trode.BuildConfig

/** アプリ内更新の実装を作る（このソースは google-services.json を置いたビルドだけに入る） */
object AppUpdateSinks {
    /** @param prepare 更新を確かめる前に呼ぶ（計測などを止めたまま Firebase を始める。RemoteServices.prepareForUpdates） */
    fun create(context: Context, prepare: () -> Unit): AppUpdates = FirebaseAppUpdates(context.applicationContext, prepare)
}

/**
 * Firebase App Distribution で、テスター向けの新しい配布版を確かめて入れる。
 *
 * Firebase は自動では始まらない（AndroidManifest で FirebaseInitProvider を外してある）。
 * 利用状況の同意とは別に、更新の確認のときだけ初期化する。計測は始めない。
 */
private class FirebaseAppUpdates(private val context: Context, private val prepare: () -> Unit) : AppUpdates {
    override val available: Boolean = BuildConfig.IN_APP_UPDATE

    override fun checkOnLaunch() {
        if (!available) return
        check(manual = false) {}
    }

    override fun checkNow(onResult: (UpdateCheckResult) -> Unit) {
        if (!available) return onResult(UpdateCheckResult.UNAVAILABLE)
        check(manual = true, onResult)
    }

    private fun check(manual: Boolean, onResult: (UpdateCheckResult) -> Unit) {
        prepare()
        if (FirebaseApp.getApps(context).isEmpty() && FirebaseApp.initializeApp(context) == null) {
            if (manual) onResult(UpdateCheckResult.FAILED)
            return
        }
        FirebaseAppDistribution.getInstance().updateIfNewReleaseAvailable()
            .addOnSuccessListener { release ->
                if (manual) onResult(if (release == null) UpdateCheckResult.UP_TO_DATE else UpdateCheckResult.STARTED)
            }
            .addOnFailureListener { error ->
                val code = (error as? FirebaseAppDistributionException)?.errorCode
                Log.w(TAG, "update: $code")
                if (!manual) return@addOnFailureListener
                onResult(
                    when (code) {
                        FirebaseAppDistributionException.Status.AUTHENTICATION_CANCELED,
                        FirebaseAppDistributionException.Status.INSTALLATION_CANCELED,
                        -> UpdateCheckResult.CANCELED
                        else -> UpdateCheckResult.FAILED
                    },
                )
            }
    }

    private companion object {
        const val TAG = "AppUpdates"
    }
}
