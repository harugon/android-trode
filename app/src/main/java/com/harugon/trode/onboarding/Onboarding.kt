package com.harugon.trode.onboarding

import android.content.Context
import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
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
enum class SetupStep(@param:StringRes private val labelRes: Int, val required: Boolean) {
    WELCOME(R.string.welcome, false),
    LOCATION(R.string.location_and_physical_activity, true),
    NOTIFICATIONS(R.string.notifications, false),
    BACKGROUND(R.string.allow_location_all_the_time, false),
    BATTERY(R.string.remove_battery_restrictions, false),
    MAKER(R.string.power_saving_settings_for_your_device, false),
    REGION(R.string.venue_data, false),
    START(R.string.start_recording, false);

    val label: String get() = txt(labelRes)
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
    /** 端末ごとの省電力の設定を「設定した」と答えたか（アプリからは確かめられないので、本人の答えを使う） */
    val makerConfirmed: Boolean = false,
    val recording: Boolean = false,
    /** 施設データを勧めるか（いる国が分からない・もう入っているときは勧めない） */
    val regionSuggested: Boolean = false,
    /** 施設データを入れると選んだか */
    val regionAccepted: Boolean = false
) {
    /** その手順が済んでいるか（MAKER は確かめられないので、「設定した」と答えたら済み） */
    fun isDone(step: SetupStep): Boolean = when (step) {
        SetupStep.WELCOME -> false
        SetupStep.MAKER -> makerConfirmed
        SetupStep.LOCATION -> locationGranted && activityGranted
        SetupStep.NOTIFICATIONS -> notificationsGranted
        SetupStep.BACKGROUND -> backgroundGranted
        SetupStep.BATTERY -> ignoringBatteryOptimizations && !backgroundRestricted
        SetupStep.REGION -> regionAccepted
        SetupStep.START -> recording
    }

    /** 案内する手順（Galaxy 以外では端末ごとの設定を、勧めるものがなければ施設データを出さない） */
    val steps: List<SetupStep>
        get() = SetupStep.entries.filter { (it != SetupStep.MAKER || isSamsung) && (it != SetupStep.REGION || regionSuggested) }

    /**
     * 次に案内する手順（[current] より後で、まだ済んでいないもの）
     *
     * MAKER は答えたあとも飛ばさない（設定が本当に効いているかは分からないので、開き直したときに手順を見直せるようにする）
     */
    fun next(current: SetupStep): SetupStep? =
        steps.dropWhile { it != current }.drop(1).firstOrNull { it == SetupStep.MAKER || !isDone(it) }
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
        private const val KEY_MAKER_CONFIRMED = "maker_confirmed"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _done = MutableStateFlow(prefs.getBoolean(KEY_DONE, false))
    val done: StateFlow<Boolean> = _done.asStateFlow()

    /** 端末ごとの省電力の設定（Galaxy のスリープ）を「設定した」と答えたか */
    var makerConfirmed: Boolean
        get() = prefs.getBoolean(KEY_MAKER_CONFIRMED, false)
        set(value) = prefs.edit().putBoolean(KEY_MAKER_CONFIRMED, value).apply()

    fun setDone(done: Boolean) {
        prefs.edit().putBoolean(KEY_DONE, done).apply()
        _done.value = done
    }
}
