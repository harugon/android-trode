package com.harugon.updater

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import java.io.File

/**
 * PackageInstaller による上書きインストール（14章）。
 * Android 12 以降で [silent] のときは USER_ACTION_NOT_REQUIRED を指定する。
 * ただしこれだけで確認なしの更新が保証されるわけではなく、条件を満たさなければ
 * OS が STATUS_PENDING_USER_ACTION を返し、確認画面へ誘導することになる（14.3・14.4）。
 */
internal class ApkInstaller(private val context: Context) {

    /** @return PackageInstaller のセッション ID */
    fun install(file: File, info: UpdateInfo, silent: Boolean): Int {
        val installer = context.packageManager.packageInstaller
        abandonOwnSessions()
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(info.packageName)
            setSize(file.length())
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            if (Build.VERSION.SDK_INT >= 31) {
                setRequireUserAction(
                    if (silent) PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED
                    else PackageInstaller.SessionParams.USER_ACTION_REQUIRED,
                )
            }
        }
        val sessionId = installer.createSession(params)
        try {
            installer.openSession(sessionId).use { session ->
                file.inputStream().use { input ->
                    session.openWrite("base.apk", 0, file.length()).use { out ->
                        input.copyTo(out, 64 * 1024)
                        session.fsync(out)
                    }
                }
                session.commit(resultSender(sessionId))
            }
        } catch (e: Throwable) {
            runCatching { installer.abandonSession(sessionId) }
            throw e
        }
        return sessionId
    }

    /** 前回の中断などで残った自分のセッションを破棄する（同時に1件だけにする）。 */
    fun abandonOwnSessions() {
        val installer = context.packageManager.packageInstaller
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
    }

    fun sessionExists(sessionId: Int): Boolean =
        sessionId > 0 && context.packageManager.packageInstaller.getSessionInfo(sessionId) != null

    private fun resultSender(sessionId: Int): IntentSender {
        // 宛先を明示し、OS が結果を書き込めるよう可変にする（14.4）
        val intent = Intent(context, InstallResultReceiver::class.java)
            .setAction(InstallResultReceiver.ACTION_INSTALL_RESULT)
            .setPackage(context.packageName)
            .putExtra(InstallResultReceiver.EXTRA_SESSION_ID, sessionId)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        return PendingIntent.getBroadcast(context, sessionId, intent, flags).intentSender
    }
}
