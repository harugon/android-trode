package com.harugon.trode

import com.harugon.trode.ui.screens.AppLockGate
import com.harugon.trode.ui.screens.AppLockScreen
import com.harugon.trode.lock.AppLock
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.analytics.Analytics
import com.harugon.trode.analytics.HealthReporter
import com.harugon.trode.analytics.LocalAnalytics
import com.harugon.trode.backup.PendingRestore
import com.harugon.trode.data.local.DatabaseGate
import com.harugon.trode.backup.RestartActivity
import com.harugon.trode.i18n.txt
import com.harugon.trode.map.MapSettingsStore
import com.harugon.trode.onboarding.OnboardingStore
import com.harugon.trode.region.RegionAdvisor
import com.harugon.trode.region.RegionPacks
import com.harugon.trode.region.RegionSuggestion
import com.harugon.trode.service.RecordingStatusUpdater
import com.harugon.trode.service.ServiceStateManager
import com.harugon.trode.service.health.HealthIssue
import com.harugon.trode.service.health.LocationAccuracyChecker
import com.harugon.trode.service.health.RecordingHealthMonitor
import com.harugon.trode.time.AppClock
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.time.today
import com.harugon.trode.ui.TimelineRequests
import com.harugon.trode.ui.TimelineTarget
import com.harugon.trode.ui.components.LocalMapSettings
import com.harugon.trode.ui.components.RecordingHealthDialog
import com.harugon.trode.ui.components.RegionSuggestionDialog
import com.harugon.trode.ui.navigation.AppDestination
import com.harugon.trode.ui.navigation.AppLinks
import com.harugon.trode.ui.navigation.AppNavigation
import com.harugon.trode.ui.screens.AnalyticsConsentScreen
import com.harugon.trode.ui.screens.NewerDatabaseScreen
import com.harugon.trode.ui.screens.OnboardingScreen
import com.harugon.trode.ui.screens.RestoreRecoveryScreen
import com.harugon.trode.ui.theme.AppearanceStore
import com.harugon.trode.ui.theme.TrodeTheme
import com.harugon.trode.ui.theme.ThemeMode
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    companion object {
        private const val TAG = "MainActivity"
    }

    @Inject
    lateinit var serviceStateManager: ServiceStateManager

    @Inject
    lateinit var recordingHealthMonitor: RecordingHealthMonitor

    @Inject
    lateinit var locationAccuracyChecker: LocationAccuracyChecker

    @Inject
    lateinit var mapSettingsStore: MapSettingsStore

    @Inject
    lateinit var onboardingStore: OnboardingStore

    @Inject
    lateinit var appearanceStore: AppearanceStore

    @Inject
    lateinit var recordingStatusUpdater: RecordingStatusUpdater

    @Inject
    lateinit var timelineRequests: TimelineRequests

    @Inject
    lateinit var clock: AppClock

    @Inject
    lateinit var analytics: Analytics

    @Inject
    lateinit var healthReporter: HealthReporter

    @Inject
    lateinit var regionAdvisor: RegionAdvisor

    @Inject
    lateinit var regionPacks: RegionPacks

    @Inject
    lateinit var appLock: AppLock

    /** 画面を出す（画面が今の時刻・タイムゾーンを読む時計を渡す） */
    private fun setAppContent(content: @Composable () -> Unit) = setContent {
        CompositionLocalProvider(LocalAppClock provides clock, LocalAnalytics provides analytics::track, content = content)
    }

    /**
     * 通知・ウィジェットから開くよう頼まれた画面（開いたら null に戻す）
     *
     * 画面を回転したなどで作り直したときは、もう開いた後なので受け取り直さない（savedInstanceState がある）。
     */
    private var pendingDestination by mutableStateOf<AppDestination?>(null)

    /**
     * 表示中の端末設定の警告（空なら非表示）
     *
     * バッテリー最適化・省電力・Galaxy のスリープなど、記録を止める設定はアプリから変更できない。
     * まとめて警告し、OK を押したら1日1回までに抑える（RecordingHealthMonitor）。
     */
    private var healthIssues by mutableStateOf<List<HealthIssue>>(emptyList())

    /** 勧める地域データ（なければ null）。答えたものはもう勧めない（RegionAdvisor） */
    private var regionSuggestion by mutableStateOf<RegionSuggestion?>(null)

    /**
     * 「Google 位置情報の精度」をオンにする Google の標準ダイアログ
     *
     * オフだと高精度を頼んでも GPS だけになり、屋内や動き出し直後に位置が届きにくい。
     * 端末の設定なのでアプリからは変えられず、Google のダイアログでオンにしてもらう。
     * オンにしなかったら、しばらく勧めない（LocationAccuracyPromptPolicy）。
     */
    private val locationAccuracyPrompt = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        locationAccuracyPromptShowing = false
        locationAccuracyChecker.onPromptResult(turnedOn = result.resultCode == Activity.RESULT_OK)
    }

    /** 「Google 位置情報の精度」を確かめている・ダイアログを出している間は、もう一度確かめない */
    private var locationAccuracyCheck: Job? = null
    private var locationAccuracyPromptShowing = false

    /**
     * 本当の DB を開けず、理由の画面だけを出している（記録の DB を使う画面・処理を動かさない）
     *
     * 復元に失敗して元のデータに戻しきれなかった・端末の DB がこのアプリより新しい版（[DatabaseGate.Block]）
     */
    private var recoveryMode = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        when (val block = DatabaseGate.block(this)) {
            null -> Unit
            DatabaseGate.Block.RestoreIncomplete -> {
                recoveryMode = true
                showRestoreRecovery()
                return
            }
            is DatabaseGate.Block.NewerThanApp -> {
                recoveryMode = true
                showNewerDatabase(block)
                return
            }
        }

        if (savedInstanceState == null) openRequested(AppLinks.destinationOf(intent))

        // アプリ起動時にサービス状態を確認・復旧
        serviceStateManager.onAppStart()

        // すでに記録している（この案内より前から使っている）なら、初回の案内は出さない（設定から開ける）
        if (!onboardingStore.done.value && serviceStateManager.isServiceEnabled.value) onboardingStore.setDone(true)

        // ロックを使うなら、アプリの切り替え画面にも中身を出さない（スクリーンショットは撮れるまま）
        lifecycleScope.launch { appLock.enabled.collect { setRecentsScreenshotEnabled(!it) } }

        setAppContent {
            val appearance by appearanceStore.appearance.collectAsStateWithLifecycle()
            val dark = when (appearance.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            TrodeTheme(darkTheme = dark, dynamicColor = appearance.dynamicColor) {
                val locked by appLock.locked.collectAsStateWithLifecycle()
                AppLockGate(locked, lockScreen = { AppLockScreen(onUnlock = ::onUnlocked) }) {
                    // 何よりも先に、利用状況を送ってよいかを聞く（前から使っている人にも一度だけ）
                    val analyticsConsent by analytics.consent.collectAsStateWithLifecycle()
                    if (analytics.shouldAsk(analyticsConsent)) {
                        AnalyticsConsentScreen(onAnswer = analytics::answer)
                        return@AppLockGate
                    }

                    val onboardingDone by onboardingStore.done.collectAsStateWithLifecycle()
                    if (!onboardingDone) {
                        // 初回は、記録を途切れさせないための設定を順番に案内する
                        OnboardingScreen(
                            onFinish = { healthIssues = recordingHealthMonitor.warningsToShow(showing = false) },
                            firstRun = true
                        )
                        return@AppLockGate
                    }

                    // 地図のスタイルは、メインの地図・移動のカードの地図のどこでも同じものを使う
                    val mapSettings by mapSettingsStore.settings.collectAsStateWithLifecycle()
                    CompositionLocalProvider(LocalMapSettings provides mapSettings.copy(dark = dark && appearance.darkMap)) {
                        // Bottom Navigationを含むメインナビゲーション
                        AppNavigation(
                            destination = pendingDestination,
                            onDestinationOpened = { pendingDestination = null }
                        )
                    }

                    if (healthIssues.isNotEmpty()) {
                        RecordingHealthDialog(
                            issues = healthIssues,
                            onOpenSettings = ::openSettings,
                            onAcknowledge = {
                                recordingHealthMonitor.acknowledge(healthIssues)
                                healthIssues = emptyList()
                            }
                        )
                    } else {
                        regionSuggestion?.let { suggestion ->
                            RegionSuggestionDialog(
                                suggestion = suggestion,
                                metered = regionPacks.isMetered,
                                onAccept = { chosen, allowMetered ->
                                    regionAdvisor.accept(suggestion, chosen, allowMetered)
                                    regionSuggestion = null
                                },
                                onDecline = {
                                    regionAdvisor.answered(suggestion)
                                    regionSuggestion = null
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (!recoveryMode) appLock.onEnter()
    }

    override fun onStop() {
        super.onStop()
        if (!recoveryMode) appLock.onLeave()
    }

    /** ロックを外した（ロックの画面に重ねないよう待たせていた案内を、ここで出す） */
    private fun onUnlocked() {
        appLock.unlock()
        if (onboardingStore.done.value && healthIssues.isEmpty()) checkPrompts()
    }

    /** 開いている間に通知・ウィジェットから開かれた（SINGLE_TOP なので作り直さず、ここで画面を切り替える） */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (recoveryMode) return
        openRequested(AppLinks.destinationOf(intent))
    }

    /** 通知・ウィジェットから頼まれた画面を開く（タイムラインなら、前に見ていた日ではなく今日を出す） */
    private fun openRequested(destination: AppDestination?) {
        destination ?: return
        destination.dateToShow(clock.today())?.let { timelineRequests.open(TimelineTarget(it)) }
        pendingDestination = destination
    }

    override fun onResume() {
        super.onResume()
        if (recoveryMode) return
        recordingHealthMonitor.isAppVisible = true
        // 1日1回、前の24時間の記録の途切れなどを（範囲だけ）送る。同意がなければ何もしない
        lifecycleScope.launch(Dispatchers.Default) { healthReporter.reportIfDue() }
        // 設定画面から戻ったときも再確認し、直した項目を消す（初回の案内の間は案内の中で伝える）
        if (onboardingStore.done.value) {
            healthIssues = recordingHealthMonitor.warningsToShow(showing = healthIssues.isNotEmpty())
            // 記録を止める設定の警告を出している間は重ねない（次に開いたときに確かめる）
            if (healthIssues.isEmpty() && !appLock.locked.value) checkPrompts()
        }
    }

    /** 地域データを勧めるか、「Google 位置情報の精度」を確かめる（1度に出すのは1つだけ） */
    private fun checkPrompts() {
        lifecycleScope.launch {
            if (regionSuggestion == null) regionSuggestion = regionAdvisor.suggest()
            if (regionSuggestion == null) checkLocationAccuracy()
        }
    }

    /** 「Google 位置情報の精度」がオフなら、オンにする Google のダイアログを出す */
    private fun checkLocationAccuracy() {
        if (locationAccuracyPromptShowing || locationAccuracyCheck?.isActive == true) return
        locationAccuracyCheck = lifecycleScope.launch {
            val prompt = locationAccuracyChecker.promptToShow() ?: return@launch
            // 確かめている間に、アプリを閉じた・記録を止める設定の警告を出した
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || healthIssues.isNotEmpty()) return@launch
            locationAccuracyPromptShowing = true
            locationAccuracyPrompt.launch(IntentSenderRequest.Builder(prompt).build())
        }
    }

    override fun onPause() {
        super.onPause()
        if (recoveryMode) return
        recordingHealthMonitor.isAppVisible = false
        // アプリを閉じたら、ホーム画面のウィジェットを今の状態にする（アプリで記録の設定を変えたかもしれない）
        recordingStatusUpdater.onStatusChecked(force = true, reason = txt(R.string.closed_the_app))
    }

    /** 元のデータに戻す画面（戻せたらアプリを再起動して、元のデータで起動し直す） */
    private fun showRestoreRecovery() {
        setAppContent {
            val appearance by appearanceStore.appearance.collectAsStateWithLifecycle()
            val dark = when (appearance.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            TrodeTheme(darkTheme = dark, dynamicColor = appearance.dynamicColor) {
                var retrying by remember { mutableStateOf(false) }
                var failedAgain by remember { mutableStateOf(false) }
                RestoreRecoveryScreen(
                    retrying = retrying,
                    failedAgain = failedAgain,
                    onRetry = {
                        retrying = true
                        lifecycleScope.launch {
                            val restored = withContext(Dispatchers.IO) { PendingRestore.retryRecovery(applicationContext) }
                            if (restored) {
                                RestartActivity.restart(applicationContext)
                            } else {
                                retrying = false
                                failedAgain = true
                            }
                        }
                    }
                )
            }
        }
    }

    /** 端末の DB がこのアプリより新しい版のとき（古い版を上書きで入れた）。新しい版を入れるよう案内する */
    private fun showNewerDatabase(block: DatabaseGate.Block.NewerThanApp) {
        setAppContent {
            val appearance by appearanceStore.appearance.collectAsStateWithLifecycle()
            val dark = when (appearance.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            TrodeTheme(darkTheme = dark, dynamicColor = appearance.dynamicColor) {
                NewerDatabaseScreen(
                    storedVersion = block.storedVersion,
                    appVersion = block.appVersion,
                    appVersionName = BuildConfig.VERSION_NAME
                )
            }
        }
    }

    private fun openSettings(issue: HealthIssue) {
        try {
            startActivity(recordingHealthMonitor.settingsIntent(issue))
        } catch (e: ActivityNotFoundException) {
            // 一部の端末では個別の設定画面がない → アプリ情報の画面を開く
            Log.w(TAG, "設定画面を開けませんでした: ${issue.name}", e)
            startActivity(recordingHealthMonitor.fallbackIntent())
        }
    }
}
