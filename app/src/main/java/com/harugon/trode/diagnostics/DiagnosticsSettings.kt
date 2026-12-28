package com.harugon.trode.diagnostics

import android.content.Context
import com.harugon.trode.time.AppClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 診断の設定（外部へのクラッシュ送信・記録の途切れの診断に同意したか）
 *
 * 初期値はどちらも「送らない」。同意したときだけ RemoteCrashReporter を始める。
 * 記録の途切れの診断は、クラッシュの送信をオンにしているときだけ選べる（クラッシュの送信をオフにすると一緒にオフになる）。
 *
 * 記録の途切れの診断の同意には「世代」を付ける。オン・オフを切り替えるたびに世代が変わり、
 * 送信の途中で同意を解除・再同意しても、古い世代の送信は送らずにやめる（[whileConsented]）。
 * 同意の切り替えと、送信・送信済みの位置の更新は同じロックの中で行う。
 */
@Singleton
class DiagnosticsSettings @Inject constructor(
    @ApplicationContext private val context: Context,
    private val remote: RemoteCrashReporter,
    private val clock: AppClock
) {
    companion object {
        const val PREFS_NAME = "diagnostics_settings"
        private const val KEY_REMOTE_ENABLED = "crashlytics_reports"
        private const val KEY_RECORDING_DIAGNOSTICS = "crashlytics_recording_diagnostics"
        private const val KEY_GAPS_CONSENTED_AT = "crashlytics_gaps_consented_at"
        private const val KEY_GAPS_SENT_UNTIL = "crashlytics_gaps_sent_until"

        /** 前の送り先（Sentry）への同意。送り先が変わったので引き継がず、消して初期値（送らない）に戻す */
        private val OLD_KEYS = listOf(
            "remote_crash_reports", "remote_recording_diagnostics", "remote_gaps_consented_at", "remote_gaps_sent_until"
        )
    }

    /**
     * 記録の途切れの診断の同意（1つの世代）
     *
     * @property generation 同意の世代（切り替えるたびに変わる）
     * @property consentedAt 同意した時刻（これより前に始まった途切れは送らない）
     * @property sentUntil ここまでに終わった途切れは送った
     */
    data class GapConsent(val generation: Long, val consentedAt: Long, val sentUntil: Long)

    private val lock = Any()

    /** 記録の途切れの診断の同意の世代（このプロセスの中で切り替えるたびに増える） */
    private var generation = 0L

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).also { prefs ->
        if (OLD_KEYS.any(prefs::contains)) prefs.edit().apply { OLD_KEYS.forEach(::remove) }.apply()
    }

    private val _remoteEnabled = MutableStateFlow(prefs.getBoolean(KEY_REMOTE_ENABLED, false))
    val remoteEnabled: StateFlow<Boolean> = _remoteEnabled.asStateFlow()

    private val _recordingDiagnostics = MutableStateFlow(
        _remoteEnabled.value && prefs.getBoolean(KEY_RECORDING_DIAGNOSTICS, false)
    )

    /** 記録の途切れの診断も送るか（クラッシュの送信がオンのときだけ true になる） */
    val recordingDiagnostics: StateFlow<Boolean> = _recordingDiagnostics.asStateFlow()

    /** 今の記録の途切れの診断の同意（同意していなければ null） */
    fun gapConsent(): GapConsent? = synchronized(lock) {
        if (!_recordingDiagnostics.value) return null
        val consentedAt = prefs.getLong(KEY_GAPS_CONSENTED_AT, Long.MAX_VALUE)
        GapConsent(generation, consentedAt, maxOf(consentedAt, prefs.getLong(KEY_GAPS_SENT_UNTIL, consentedAt)))
    }

    /**
     * [consent] の世代のまま同意が続いていれば [block] を実行する（同意の切り替えとは同時に行わない）
     *
     * 同意を解除した・解除して再同意したなら実行せずに null を返す。
     */
    fun <T> whileConsented(consent: GapConsent, block: () -> T): T? = synchronized(lock) {
        if (!_recordingDiagnostics.value || generation != consent.generation) null else block()
    }

    /**
     * [end] までに終わった途切れを送ったことを残す（[consent] の世代のまま同意が続いているときだけ。巻き戻さない）
     */
    fun markGapsSent(consent: GapConsent, end: Long): Boolean = whileConsented(consent) {
        if (end > prefs.getLong(KEY_GAPS_SENT_UNTIL, Long.MIN_VALUE)) prefs.edit().putLong(KEY_GAPS_SENT_UNTIL, end).apply()
        true
    } ?: false

    /** 外部への送信がこのビルドで使えるか */
    val remoteAvailable: Boolean get() = remote.isAvailable

    val remoteServiceName: String get() = remote.serviceName

    /** 起動時に、同意していれば送信を始める（していなければ、送信の仕組みが前のオンを覚えていても止める） */
    fun applyOnStart() {
        remote.setRecordingDiagnostics(_recordingDiagnostics.value)
        remote.setEnabled(context, _remoteEnabled.value)
    }

    fun setRemoteEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_REMOTE_ENABLED, enabled).apply()
        _remoteEnabled.value = enabled
        if (!enabled) setRecordingDiagnostics(false)
        remote.setEnabled(context, enabled)
    }

    /** 記録の途切れの診断を送る・やめる（クラッシュの送信がオフなら、オンにはできない） */
    fun setRecordingDiagnostics(enabled: Boolean) = synchronized(lock) {
        val value = enabled && _remoteEnabled.value
        val changed = value != _recordingDiagnostics.value
        val editor = prefs.edit().putBoolean(KEY_RECORDING_DIAGNOSTICS, value)
        if (value && changed) {
            // 新しく同意した: この時刻より前に始まった途切れは送らない
            val now = clock.millis()
            editor.putLong(KEY_GAPS_CONSENTED_AT, now).putLong(KEY_GAPS_SENT_UNTIL, now)
        }
        editor.apply()
        if (changed) generation++
        _recordingDiagnostics.value = value
        remote.setRecordingDiagnostics(value)
    }
}
