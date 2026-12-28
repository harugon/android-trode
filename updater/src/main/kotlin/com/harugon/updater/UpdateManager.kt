package com.harugon.updater

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.net.Uri
import android.provider.Settings
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * Android 側の更新処理の統括（12章）。
 * 同一アプリの更新処理は同時に1件だけ（[mutex]）。状態はプロセスが終わっても復旧できるよう永続化する。
 * 更新基盤が止まってもアプリの通常機能には影響させない（例外は外へ投げず状態で返す）。
 */
class UpdateManager internal constructor(
    private val app: Application,
    val config: UpdaterConfig,
) {
    private val prefs = UpdatePreferences(app)
    private val api = UpdateApiClient(config) { prefs.accessToken() }
    private val repository = UpdateRepository(app, config, api, prefs)
    private val downloader = ApkDownloader(app, api)
    private val verifier = ApkVerifier(app)
    private val installer = ApkInstaller(app)
    private val notifier = UpdateNotifier(app, config)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    @Volatile private var resumeAttempted = false

    private val _state = MutableStateFlow(UpdateState())

    /** 現在の更新状態。 */
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    val settings: Flow<UpdateSettings> = prefs.settings
    val history: Flow<List<UpdateHistoryEntry>> = prefs.history
    val lastCheckedAt: Flow<Long?> = prefs.lastCheckedAt
    /** 最後の確認で見つかった新しいバージョン（無ければ null）。 */
    val latestKnown: Flow<UpdateInfo?> = prefs.latestKnown
    val hasAccessToken: Flow<Boolean> = prefs.hasAccessToken
    val onboardingShown: Flow<Boolean> = prefs.onboardingShown

    /**
     * 自動更新が使えるか。Debug ビルド（アプリの BuildConfig.DEBUG、または debuggable な APK）では常に false（6.3）。
     */
    val isEnabled: Boolean =
        !config.isDebugBuild && (app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) == 0

    /** インストール済みのバージョン。 */
    val installedVersionCode: Long get() = repository.localInfo().versionCode

    /**
     * アプリ起動時に呼ぶ。Debug ビルドなら以前の Release ビルドが登録した定期ジョブも止める。
     * Release ビルドなら定期確認を登録し、前回の状態を復旧し、必要なら起動時確認を行う（15章）。
     */
    fun onAppStart() {
        if (!isEnabled) {
            cancelBackgroundWork()
            return
        }
        scope.launch {
            restorePersistedState()
            schedule()
            val s = prefs.settings.first()
            val last = prefs.lastCheckedAt.first() ?: 0L
            val minInterval = TimeUnit.MINUTES.toMillis(config.launchCheckMinIntervalMinutes)
            if (s.checkOnLaunch && System.currentTimeMillis() - last >= minInterval) enqueueOneTime(LAUNCH_WORK)
        }
    }

    /** 定期確認を登録する。Debug ビルドでは登録せず、既存のジョブを止める。 */
    fun schedule() {
        if (!isEnabled) {
            cancelBackgroundWork()
            return
        }
        val request = PeriodicWorkRequestBuilder<UpdateWorker>(config.checkIntervalMinutes, TimeUnit.MINUTES)
            .setConstraints(constraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(app).enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun cancelBackgroundWork() {
        val wm = WorkManager.getInstance(app)
        wm.cancelUniqueWork(PERIODIC_WORK)
        wm.cancelUniqueWork(LAUNCH_WORK)
    }

    /** 手動の更新確認（FR-012）。結果の状態を返す。 */
    suspend fun checkNow(): UpdateState {
        if (!isEnabled) return setState(UpdateState(UpdateStatus.DISABLED, message = "debug build"))
        if (!mutex.tryLock()) return _state.value
        try {
            return applyCheck(repository.check())
        } finally {
            mutex.unlock()
        }
    }

    /** 手動の更新（「今すぐ更新」）。見つかっている更新をダウンロード・検証・インストールする。 */
    suspend fun downloadAndInstall(): UpdateState {
        if (!isEnabled) return _state.value
        if (!mutex.tryLock()) return _state.value
        try {
            val info = _state.value.target ?: when (val o = repository.check()) {
                is CheckOutcome.Available -> o.info
                else -> return applyCheck(o)
            }
            return performUpdate(info, interactive = true)
        } finally {
            mutex.unlock()
        }
    }

    suspend fun updateSettings(transform: (UpdateSettings) -> UpdateSettings) {
        prefs.updateSettings(transform)
        schedule()
    }

    /** 配信サーバー がアクセストークンで限定しているときに、そのトークンを登録する。null で削除。 */
    suspend fun setAccessToken(token: String?) {
        prefs.setAccessToken(token)
    }

    suspend fun markOnboardingShown() {
        prefs.setOnboardingShown()
    }

    /** 提供元不明アプリのインストールがこのアプリに許可されているか（16章）。 */
    fun canRequestPackageInstalls(): Boolean = app.packageManager.canRequestPackageInstalls()

    /** 「提供元不明のアプリ」の設定画面を開く Intent。 */
    fun unknownSourcesSettingsIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))

    // ---- 内部処理 ----

    internal suspend fun runBackground(): BackgroundResult {
        if (!mutex.tryLock()) return BackgroundResult.DONE // 他の更新処理が動いている（TC-023）
        try {
            val outcome = repository.check()
            applyCheck(outcome)
            return when (outcome) {
                is CheckOutcome.Failed -> if (outcome.transient) BackgroundResult.RETRY else BackgroundResult.FAILED
                is CheckOutcome.Available -> {
                    val s = prefs.settings.first()
                    if (!s.autoUpdate || (s.unmeteredOnly && isMetered())) {
                        notifier.notifyAvailable(outcome.info)
                        BackgroundResult.DONE
                    } else {
                        val result = performUpdate(outcome.info, interactive = false)
                        if (result.status == UpdateStatus.ERROR && result.error == UpdateError.NETWORK) BackgroundResult.RETRY
                        else BackgroundResult.DONE
                    }
                }
                else -> BackgroundResult.DONE
            }
        } finally {
            mutex.unlock()
        }
    }

    /** mutex を持った状態で呼ぶ。 */
    private suspend fun performUpdate(info: UpdateInfo, interactive: Boolean): UpdateState {
        // ---- ダウンロード ----
        setState(UpdateState(UpdateStatus.DOWNLOADING, target = info, progress = 0f))
        val file = try {
            downloader.download(info) { p -> _state.update { it.copy(progress = p) } }
        } catch (e: InsufficientStorageException) {
            return fail(info, UpdateStatus.ERROR, UpdateError.STORAGE, "storage", record = !interactive)
        } catch (e: UpdateApiException) {
            val err = if (e.httpStatus == 401) UpdateError.UNAUTHORIZED else UpdateError.SERVER
            return fail(info, UpdateStatus.ERROR, if (e.isTransient) UpdateError.NETWORK else err, e.code, record = false)
        } catch (e: IOException) {
            return fail(info, UpdateStatus.ERROR, UpdateError.NETWORK, e.javaClass.simpleName, record = false)
        }

        // ---- 検証（13章） ----
        setState(UpdateState(UpdateStatus.VERIFYING, target = info))
        val verification = runCatching { verifier.verify(file, info) }.getOrElse { VerificationResult.Failed("exception", it.javaClass.simpleName) }
        if (verification is VerificationResult.Failed) {
            file.delete()
            return fail(info, UpdateStatus.FAILED, UpdateError.VERIFICATION, "${verification.check}: ${verification.detail}", record = true)
        }

        // ---- インストール直前の配信状態の再判定（TC-024） ----
        when (val again = repository.recheck(info)) {
            is CheckOutcome.Available -> Unit
            is CheckOutcome.Failed -> {
                file.delete()
                return fail(info, UpdateStatus.ERROR, again.error, again.message, record = false)
            }
            else -> {
                file.delete()
                return applyCheck(again)
            }
        }
        setState(UpdateState(UpdateStatus.READY_TO_INSTALL, target = info))
        return install(file, info, interactive)
    }

    private suspend fun install(file: File, info: UpdateInfo, interactive: Boolean): UpdateState {
        if (!canRequestPackageInstalls()) {
            prefs.persistInstall(PersistedInstall(UpdateStatus.PENDING_USER_ACTION, info, -1, file.absolutePath))
            if (!interactive) notifier.notifyUserAction(info, null)
            return setState(UpdateState(UpdateStatus.PENDING_USER_ACTION, target = info, error = UpdateError.PERMISSION))
        }
        val silent = prefs.settings.first().silentUpdate
        setState(UpdateState(UpdateStatus.INSTALLING, target = info))
        return try {
            val sessionId = installer.install(file, info, silent)
            prefs.persistInstall(PersistedInstall(UpdateStatus.INSTALLING, info, sessionId, file.absolutePath))
            _state.value
        } catch (e: Exception) {
            fail(info, UpdateStatus.FAILED, UpdateError.INSTALL, e.javaClass.simpleName, record = true)
        }
    }

    /** InstallResultReceiver から呼ばれる。 */
    internal suspend fun onInstallResult(sessionId: Int, status: Int, message: String?, confirm: Intent?) {
        val persisted = prefs.persistedInstall()
        val info = persisted?.target ?: _state.value.target
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                prefs.persistInstall(PersistedInstall(UpdateStatus.PENDING_USER_ACTION, info, sessionId, persisted?.apkPath))
                setState(UpdateState(UpdateStatus.PENDING_USER_ACTION, target = info))
                if (confirm != null && ForegroundTracker.isForeground) {
                    runCatching { app.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure { notifier.notifyUserAction(info, confirm) }
                } else {
                    notifier.notifyUserAction(info, confirm)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> completeSuccess(info)
            else -> {
                val keepForRetry = status == PackageInstaller.STATUS_FAILURE_ABORTED
                if (!keepForRetry) downloader.cleanup()
                prefs.persistInstall(if (keepForRetry) persisted?.copy(status = UpdateStatus.FAILED) else null)
                fail(info, UpdateStatus.FAILED, UpdateError.INSTALL, "status=$status ${message.orEmpty()}".trim(), record = true)
                if (!ForegroundTracker.isForeground && !keepForRetry) notifier.notifyFailed(info)
            }
        }
    }

    /** PackageReplacedReceiver から呼ばれる（自己更新の完了）。 */
    internal suspend fun onPackageReplaced() {
        val persisted = prefs.persistedInstall()
        val info = persisted?.target
        if (info != null && installedVersionCode >= info.versionCode) {
            completeSuccess(info)
            notifier.notifyUpdated(info.versionName)
        } else {
            downloader.cleanup()
            prefs.persistInstall(null)
        }
        schedule()
    }

    /** 確認待ちのまま前面に戻ってきたら、一度だけ確認画面を出し直す（14.4）。 */
    internal fun onActivityResumed(activity: Activity) {
        if (!isEnabled || resumeAttempted) return
        resumeAttempted = true
        scope.launch {
            val p = prefs.persistedInstall() ?: return@launch
            val info = p.target ?: return@launch
            val file = p.apkPath?.let(::File)?.takeIf { it.isFile } ?: return@launch
            if (p.status != UpdateStatus.PENDING_USER_ACTION && p.status != UpdateStatus.FAILED) return@launch
            if (!mutex.tryLock()) return@launch
            try {
                // 保存済み APK はもう一度検証してから使う
                if (verifier.verify(file, info) !is VerificationResult.Ok) {
                    file.delete()
                    prefs.persistInstall(null)
                    return@launch
                }
                if (p.status == UpdateStatus.FAILED) {
                    setState(UpdateState(UpdateStatus.READY_TO_INSTALL, target = info))
                } else if (canRequestPackageInstalls()) {
                    install(file, info, interactive = true)
                } else {
                    setState(UpdateState(UpdateStatus.PENDING_USER_ACTION, target = info, error = UpdateError.PERMISSION))
                }
            } finally {
                mutex.unlock()
            }
        }
    }

    /** 保存済みの APK で、もう一度インストールを試す（確認画面で取り消したあとなど）。 */
    suspend fun retryInstall(): UpdateState {
        if (!isEnabled || !mutex.tryLock()) return _state.value
        try {
            val p = prefs.persistedInstall()
            val info = p?.target
            val file = p?.apkPath?.let(::File)?.takeIf { it.isFile }
            if (info == null || file == null || verifier.verify(file, info) !is VerificationResult.Ok) {
                file?.delete()
                prefs.persistInstall(null)
                val found = info?.let { performUpdate(it, interactive = true) }
                return found ?: applyCheck(repository.check())
            }
            return install(file, info, interactive = true)
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun restorePersistedState() {
        val p = prefs.persistedInstall() ?: return
        val info = p.target
        when {
            info != null && installedVersionCode >= info.versionCode -> completeSuccess(info)
            p.status == UpdateStatus.INSTALLING && !installer.sessionExists(p.sessionId) -> {
                // インストール途中でプロセスが終わり、結果も届かなかった（19章）
                prefs.persistInstall(p.copy(status = UpdateStatus.FAILED))
                setState(UpdateState(UpdateStatus.FAILED, target = info, error = UpdateError.INSTALL, message = "interrupted"))
            }
            else -> setState(UpdateState(p.status, target = info))
        }
    }

    private suspend fun completeSuccess(info: UpdateInfo?) {
        downloader.cleanup()
        prefs.persistInstall(null)
        if (info != null) {
            prefs.addHistory(UpdateHistoryEntry(System.currentTimeMillis(), info.versionName, info.versionCode, UpdateStatus.SUCCESS.name))
        }
        prefs.recordCheck(System.currentTimeMillis(), null)
        setState(UpdateState(UpdateStatus.SUCCESS, target = info))
    }

    private fun applyCheck(outcome: CheckOutcome): UpdateState = when (outcome) {
        is CheckOutcome.Available -> setState(UpdateState(UpdateStatus.UPDATE_AVAILABLE, target = outcome.info))
        CheckOutcome.UpToDate -> setState(UpdateState(UpdateStatus.UP_TO_DATE))
        is CheckOutcome.NotApplicable -> setState(UpdateState(UpdateStatus.UP_TO_DATE, message = outcome.reason))
        is CheckOutcome.Failed -> setState(UpdateState(UpdateStatus.ERROR, error = outcome.error, message = outcome.message))
    }

    private suspend fun fail(info: UpdateInfo?, status: UpdateStatus, error: UpdateError, message: String?, record: Boolean): UpdateState {
        if (record && info != null) {
            prefs.addHistory(UpdateHistoryEntry(System.currentTimeMillis(), info.versionName, info.versionCode, status.name, message))
        }
        return setState(UpdateState(status, target = info, error = error, message = message))
    }

    private fun setState(s: UpdateState): UpdateState {
        _state.value = s
        return s
    }

    private fun isMetered(): Boolean =
        app.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: true

    private fun constraints(): Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .setRequiresBatteryNotLow(true)
        .setRequiresStorageNotLow(true)
        .build()

    private fun enqueueOneTime(name: String) {
        val request = OneTimeWorkRequestBuilder<UpdateWorker>()
            .setConstraints(constraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, request)
    }

    private companion object {
        const val PERIODIC_WORK = "harugon-updater-periodic"
        const val LAUNCH_WORK = "harugon-updater-launch"
    }

}
