package com.harugon.trode.onboarding

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 初回の案内の手順
 *
 * 記録を安定して続けるのに要る設定を、1つずつ説明しながら許可してもらう。
 * label は見出し、required は記録に欠かせないもの（ほかは勧めるだけで、飛ばしてもよい）。
 */
enum class SetupStep(val label: String, val required: Boolean) {
    WELCOME("はじめに", false),
    LOCATION("位置情報と身体活動", true),
    NOTIFICATIONS("通知", false),
    BACKGROUND("位置情報を「常に許可」", false),
    BATTERY("バッテリーの制限をなくす", false),
    MAKER("端末ごとの省電力の設定", false),
    START("記録を始める", false)
}

/**
 * 端末の設定の今の状態（初回の案内でどこまで済んだか）
 */
data class SetupState(
    val locationGranted: Boolean = false,
    val activityGranted: Boolean = false,
    val notificationsGranted: Boolean = false,
    val backgroundGranted: Boolean = false,
    val ignoringBatteryOptimizations: Boolean = false,
    val backgroundRestricted: Boolean = false,
    val isSamsung: Boolean = false,
    val recording: Boolean = false
) {
    /** その手順が済んでいるか（WELCOME・MAKER は確かめられないので、見たら済み） */
    fun isDone(step: SetupStep): Boolean = when (step) {
        SetupStep.WELCOME, SetupStep.MAKER -> false
        SetupStep.LOCATION -> locationGranted && activityGranted
        SetupStep.NOTIFICATIONS -> notificationsGranted
        SetupStep.BACKGROUND -> backgroundGranted
        SetupStep.BATTERY -> ignoringBatteryOptimizations && !backgroundRestricted
        SetupStep.START -> recording
    }

    /** 案内する手順（Galaxy 以外では端末ごとの設定を出さない） */
    val steps: List<SetupStep>
        get() = SetupStep.entries.filter { it != SetupStep.MAKER || isSamsung }

    /** 次に案内する手順（[current] より後で、まだ済んでいないもの） */
    fun next(current: SetupStep): SetupStep? =
        steps.dropWhile { it != current }.drop(1).firstOrNull { !isDone(it) }
}

/**
 * 初回の案内を終えたか（端末ごと。バックアップには入れない）
 */
@Singleton
class OnboardingStore @Inject constructor(
    @ApplicationContext context: Context
) {
    companion object {
        private const val PREFS_NAME = "onboarding"
        private const val KEY_DONE = "done"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _done = MutableStateFlow(prefs.getBoolean(KEY_DONE, false))
    val done: StateFlow<Boolean> = _done.asStateFlow()

    fun setDone(done: Boolean) {
        prefs.edit().putBoolean(KEY_DONE, done).apply()
        _done.value = done
    }
}
