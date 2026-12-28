package com.harugon.trode.analytics

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 利用状況を送ってよいかの答え */
enum class AnalyticsConsent { UNANSWERED, GRANTED, DENIED }

/** 送り先。同意があるときだけ [Analytics] が呼ぶ */
interface AnalyticsSink {
    /** 送る仕組みを始める */
    fun start()

    /** 送る仕組みを止めて、端末に残した ID と未送信の分を消す */
    fun stop()

    fun log(event: AnalyticsEvent)
}

/**
 * 利用状況の計測（任意）。最初の画面で同意した人からだけ送る。
 *
 * - 答えるまで・断ったあと・やめたあとは、送り先に何も渡さず、集めもしない（アプリ内の更新の確認で Firebase の本体だけが始まることはある）。その間のことを貯めておいて、あとで送ることもない
 * - 答えは設定でいつでも変えられ、やめるとすぐ止まる
 * - 計測の不具合でアプリを止めない（例外はここで受け止める）
 *
 * @param isAvailable このビルドに送り先の設定があるか。なければ、聞かないし送らない
 */
class Analytics(
    context: Context,
    private val sink: AnalyticsSink,
    val isAvailable: Boolean,
    private val now: () -> Long,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _consent = MutableStateFlow(readConsent())
    val consent: StateFlow<AnalyticsConsent> = _consent.asStateFlow()

    private var running = false

    /** 同意した時刻（同意していなければ null） */
    val grantedAt: Long?
        get() = prefs.getLong(KEY_ANSWERED_AT, 0L).takeIf { it > 0 && _consent.value == AnalyticsConsent.GRANTED }

    /** 最初の画面で聞くか */
    fun shouldAsk(consent: AnalyticsConsent): Boolean = isAvailable && consent == AnalyticsConsent.UNANSWERED

    /** アプリの起動時に呼ぶ。前に同意していれば始める */
    @Synchronized
    fun startIfAllowed() {
        if (!isAvailable || running || _consent.value != AnalyticsConsent.GRANTED) return
        running = guarded("start") { sink.start() }
    }

    /** 最初の画面・設定での答え */
    @Synchronized
    fun answer(granted: Boolean) {
        val value = if (granted) AnalyticsConsent.GRANTED else AnalyticsConsent.DENIED
        // 書き終えてから進む（やめた直後にアプリが落ちても、次の起動で送り始めない）
        prefs.edit().putString(KEY_CONSENT, value.name).putInt(KEY_VERSION, VERSION).putLong(KEY_ANSWERED_AT, now()).commit()
        _consent.value = value
        if (granted) {
            startIfAllowed()
        } else if (running) {
            running = false
            guarded("stop") { sink.stop() }
        }
    }

    @Synchronized
    fun track(event: AnalyticsEvent) {
        if (!running) return
        guarded("log") { sink.log(event) }
    }

    /**
     * 前の 24 時間のまとめ（health_check）を送る時間か。true を返したら、送ったものとして時刻を控える。
     * 同意する前のことは数えないので、同意してから 24 時間たつまでは送らない
     */
    @Synchronized
    fun takeDailyHealthTurn(): Boolean {
        if (!running) return false
        val t = now()
        val last = maxOf(grantedAt ?: return false, prefs.getLong(KEY_HEALTH_AT, 0L))
        // 端末の時計が戻されていたら、今の時刻から数え直す
        if (last > t) {
            prefs.edit().putLong(KEY_HEALTH_AT, t).commit()
            return false
        }
        if (t - last < HEALTH_WINDOW_MS) return false
        prefs.edit().putLong(KEY_HEALTH_AT, t).commit()
        return true
    }

    private fun readConsent(): AnalyticsConsent {
        // 送る項目が増えたら VERSION を上げて、聞き直す
        if (prefs.getInt(KEY_VERSION, 0) != VERSION) return AnalyticsConsent.UNANSWERED
        val name = prefs.getString(KEY_CONSENT, null)
        return AnalyticsConsent.entries.firstOrNull { it.name == name } ?: AnalyticsConsent.UNANSWERED
    }

    private inline fun guarded(what: String, block: () -> Unit): Boolean = try {
        block()
        true
    } catch (e: Exception) {
        Log.w(TAG, "$what failed: ${e.javaClass.simpleName}")
        false
    }

    companion object {
        private const val TAG = "TrodeAnalytics"
        const val PREFS = "analytics_consent"
        private const val KEY_CONSENT = "consent"
        private const val KEY_VERSION = "version"
        private const val KEY_ANSWERED_AT = "answered_at"
        private const val KEY_HEALTH_AT = "health_at"

        /** health_check でまとめる長さ */
        const val HEALTH_WINDOW_MS = 24 * 3_600_000L

        /** 同意の画面で説明している内容の版 */
        const val VERSION = 1
    }
}
