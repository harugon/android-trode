package com.harugon.updater

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** PackageInstaller の結果を受け取る（14.4・14.5）。マニフェストでは exported=false。 */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_INSTALL_RESULT) return
        val manager = Updater.getOrNull() ?: return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        val sessionId = intent.getIntExtra(EXTRA_SESSION_ID, -1)
        val confirm = if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            null
        }
        val pending = goAsync()
        scope.launch {
            try {
                manager.onInstallResult(sessionId, status, message, confirm)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_INSTALL_RESULT = "com.harugon.updater.action.INSTALL_RESULT"
        const val EXTRA_SESSION_ID = "com.harugon.updater.extra.SESSION_ID"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}

/**
 * 自己更新が終わったときに OS から届く MY_PACKAGE_REPLACED を受け取る。
 * 自己更新ではインストール中にプロセスが終わるため、結果の記録と後片付けはここで行う（14.5）。
 */
class PackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val manager = Updater.getOrNull() ?: return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                manager.onPackageReplaced()
            } finally {
                pending.finish()
            }
        }
    }
}
