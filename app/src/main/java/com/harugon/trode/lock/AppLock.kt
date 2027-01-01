package com.harugon.trode.lock

import android.app.KeyguardManager
import android.content.Context
import com.harugon.trode.time.AppClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * アプリのロック（開くときに、指紋・顔か端末の画面ロックで本人かを確かめる）
 *
 * 端末のロックを外して人に渡したときなどに、画面から記録を見られないようにする。初めはオフ。
 * - 鍵をかけるのは画面だけ。記録は止めず、記録やバックアップの暗号化もしない
 * - 端末の画面ロックでも開けるので、指紋が読めなくても閉め出されない
 * - 端末に画面ロックがなければ確かめようがないので、ロックしない（外すには端末の画面ロックの解除が要る）
 * - 設定は端末ごとに決める（バックアップには入れない）
 */
@Singleton
class AppLock @Inject constructor(
    @ApplicationContext private val context: Context,
    private val clock: AppClock
) {

    companion object {
        private const val PREFS_NAME = "app_lock"
        private const val KEY_ENABLED = "enabled"

        /** 離れてからこの時間までは、戻っても確かめ直さない（写真選び・地図アプリとの行き来で毎回求めない） */
        const val GRACE_MS = 5 * 60 * 1000L
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, false))

    /** ロックを使うか */
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _locked = MutableStateFlow(_enabled.value)

    /** 今、画面をロックしているか（アプリが終了した後に開いたときは、時間にかかわらずロックから始める） */
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    /** 画面を離れた時刻（端末を起動してからの時間。時計を変えても猶予が延びない）。離れていなければ null */
    private var leftAt: Long? = null

    /** 端末に画面ロックがあるか（なければロックを使えない） */
    fun isDeviceSecure(): Boolean = context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    /** 本人と確かめた後に呼ぶ */
    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        _enabled.value = enabled
        if (!enabled) _locked.value = false
    }

    /** 画面が見えるようになった */
    fun onEnter() {
        val left = leftAt
        leftAt = null
        when {
            !_enabled.value || !isDeviceSecure() -> _locked.value = false
            left != null && clock.elapsedRealtime() - left >= GRACE_MS -> _locked.value = true
        }
    }

    /** 画面が見えなくなった */
    fun onLeave() {
        leftAt = clock.elapsedRealtime()
    }

    fun unlock() {
        _locked.value = false
    }
}
