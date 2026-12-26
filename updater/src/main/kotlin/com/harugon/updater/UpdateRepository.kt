package com.harugon.updater

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.IOException

/** 更新確認の結果。 */
internal sealed interface CheckOutcome {
    data class Available(val info: UpdateInfo) : CheckOutcome
    data object UpToDate : CheckOutcome
    data class NotApplicable(val reason: String) : CheckOutcome
    data class Failed(val error: UpdateError, val transient: Boolean, val message: String?) : CheckOutcome
}

/** 更新情報の取得と記録。 */
internal class UpdateRepository(
    private val context: Context,
    private val config: UpdaterConfig,
    private val api: UpdateApiClient,
    private val prefs: UpdatePreferences,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun localInfo(): LocalAppInfo {
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        val pi = if (Build.VERSION.SDK_INT >= 33) pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        else pm.getPackageInfo(context.packageName, 0)
        @Suppress("DEPRECATION")
        val code = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
        return LocalAppInfo(context.packageName, code, Build.VERSION.SDK_INT)
    }

    suspend fun check(): CheckOutcome {
        val local = localInfo()
        val outcome = try {
            val res = api.check()
            when (val d = UpdateChecker.decide(local, res, config.apiBase, config.appId)) {
                is CheckDecision.Available -> CheckOutcome.Available(d.info)
                CheckDecision.UpToDate -> CheckOutcome.UpToDate
                is CheckDecision.NotApplicable -> CheckOutcome.NotApplicable(d.reason)
                is CheckDecision.Invalid -> CheckOutcome.Failed(UpdateError.SERVER, transient = false, message = d.reason)
            }
        } catch (e: UpdateApiException) {
            when {
                e.httpStatus == 401 -> CheckOutcome.Failed(UpdateError.UNAUTHORIZED, false, e.code)
                else -> CheckOutcome.Failed(UpdateError.SERVER, e.isTransient, e.code)
            }
        } catch (e: IOException) {
            CheckOutcome.Failed(UpdateError.NETWORK, transient = true, message = e.javaClass.simpleName)
        } catch (e: kotlinx.serialization.SerializationException) {
            CheckOutcome.Failed(UpdateError.SERVER, transient = false, message = "bad response")
        }
        when (outcome) {
            is CheckOutcome.Available -> prefs.recordCheck(clock(), outcome.info)
            CheckOutcome.UpToDate, is CheckOutcome.NotApplicable -> prefs.recordCheck(clock(), null)
            is CheckOutcome.Failed -> Unit
        }
        return outcome
    }

    /**
     * インストール直前の再判定。
     * 同じバージョン・同じ APK がまだ配信対象であることを確かめる。
     */
    suspend fun recheck(info: UpdateInfo): CheckOutcome = when (val o = check()) {
        is CheckOutcome.Available ->
            if (o.info.versionCode == info.versionCode && o.info.sha256 == info.sha256) o
            else CheckOutcome.NotApplicable("RELEASE_CHANGED")
        else -> o
    }
}
