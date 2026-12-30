package com.harugon.trode.ui

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.onboarding.OnboardingStore
import com.harugon.trode.onboarding.SetupState
import com.harugon.trode.onboarding.SetupStep
import com.harugon.trode.region.RegionAdvisor
import com.harugon.trode.region.RegionPack
import com.harugon.trode.region.RegionPacks
import com.harugon.trode.region.RegionSuggestion
import com.harugon.trode.service.ServiceStateManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 初回の案内の ViewModel（端末の設定の状態を読み、手順を進める）
 */
@HiltViewModel
class OnboardingViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: OnboardingStore,
    private val serviceStateManager: ServiceStateManager,
    private val advisor: RegionAdvisor,
    private val packs: RegionPacks
) : ViewModel() {

    /** 勧める施設データ（まだ調べていない・勧めるものがなければ null。答えたあとも、手順の中では残す） */
    private val _region = MutableStateFlow<RegionSuggestion?>(null)
    val region: StateFlow<RegionSuggestion?> = _region.asStateFlow()

    /** 施設データを入れると選んだか */
    private var regionAccepted = false

    private val _state = MutableStateFlow(read())
    val state: StateFlow<SetupState> = _state.asStateFlow()

    private val _step = MutableStateFlow(SetupStep.WELCOME)
    val step: StateFlow<SetupStep> = _step.asStateFlow()

    /** 設定画面から戻ったときなどに読み直す */
    fun refresh() {
        _state.value = read()
        // 位置情報を許可すると、いる国が分かるようになる。施設データの手順を出してからは変えない
        if (_step.value >= SetupStep.REGION || regionAccepted) return
        viewModelScope.launch {
            val found = advisor.suggest(advisor.lastKnownPosition())
            if (_step.value >= SetupStep.REGION) return@launch
            _region.value = found
            _state.value = read()
        }
    }

    val isMetered: Boolean get() = packs.isMetered

    /** 施設データを入れる（裏で受け取るので、待たずに先へ進める） */
    fun acceptRegion(chosen: Collection<RegionPack>, allowMetered: Boolean) {
        _region.value?.let { advisor.accept(it, chosen, allowMetered) }
        regionAccepted = true
        refresh()
    }

    fun declineRegion() {
        _region.value?.let(advisor::answered)
    }

    fun goTo(step: SetupStep) {
        _step.value = step
    }

    /** 次の手順へ（済んだ手順は飛ばす。最後なら null） */
    fun next(): SetupStep? {
        refresh()
        val next = _state.value.next(_step.value)
        if (next != null) _step.value = next
        return next
    }

    val locationWarning = serviceStateManager.locationWarning

    fun startRecording(): Boolean {
        val started = serviceStateManager.startService()
        refresh()
        return started
    }

    /** 端末ごとの省電力の設定を「設定した」と答えた */
    fun confirmMaker() {
        store.makerConfirmed = true
        refresh()
    }

    fun finish() {
        store.setDone(true)
    }

    fun batteryIntent(): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))

    fun appDetailsIntent(): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))

    /** 端末の設定の最初の画面（Galaxy のスリープの設定を直接開く、公開された方法はない） */
    fun settingsIntent(): Intent = Intent(Settings.ACTION_SETTINGS)

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun read(): SetupState {
        val power = context.getSystemService(PowerManager::class.java)
        val activity = context.getSystemService(ActivityManager::class.java)
        return SetupState(
            locationGranted = granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION),
            activityGranted = granted(Manifest.permission.ACTIVITY_RECOGNITION),
            notificationsGranted = granted(Manifest.permission.POST_NOTIFICATIONS),
            backgroundGranted = granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
            ignoringBatteryOptimizations = power?.isIgnoringBatteryOptimizations(context.packageName) ?: true,
            backgroundRestricted = activity?.isBackgroundRestricted ?: false,
            isSamsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true),
            makerConfirmed = store.makerConfirmed,
            recording = serviceStateManager.isServiceEnabled.value,
            regionSuggested = _region.value != null,
            regionAccepted = regionAccepted
        )
    }
}
