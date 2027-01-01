package com.harugon.trode.service

import kotlinx.coroutines.delay
import com.harugon.trode.lock.AppLock
import com.harugon.trode.i18n.txt
import com.harugon.trode.R
import android.content.Context
import android.util.Log
import com.harugon.trode.time.AppClock
import com.harugon.trode.widget.RouteWidget
import com.harugon.trode.widget.RouteWidgetSchedule
import com.harugon.trode.widget.StatusWidget
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * ウィジェットを描き直すかの判定（android.* に依存しない。JVM ユニットテストで確かめられる）
 *
 * - 記録の状態か日付が、前に描いたときから変わったときだけ描き直す（位置が届くたびには描かない）
 * - 自動の確認（記録中の1分ごと）では、前に描いてから [minIntervalMs] は描かない（状態が行き来しても描きすぎない）。
 *   描かなかった変化は、次の確認で描く
 * - ユーザーの操作・記録の開始と停止・死活監視からは、間隔にかかわらず描く（force）
 */
class WidgetRefreshGate(private val minIntervalMs: Long = MIN_INTERVAL_MS) {

    /**
     * 描いた内容の目印（記録の状態と日付、アプリのロックのために場所を隠したか）
     *
     * ロックをオンにした直後に描けなくても、次の確認で「変わった」と分かり、隠すまで描き直す。
     */
    data class Key(val status: RecordingStatus, val day: LocalDate, val concealed: Boolean = false)

    private var renderedKey: Key? = null
    private var renderedAt: Long = 0L

    fun shouldRender(key: Key, now: Long, force: Boolean = false): Boolean {
        if (force) return true
        if (key == renderedKey) return false
        val elapsed = now - renderedAt
        // 端末の時計が戻されたとき（elapsed < 0）は描く
        return renderedKey == null || elapsed !in 0 until minIntervalMs
    }

    fun rendered(key: Key, now: Long) {
        renderedKey = key
        renderedAt = now
    }

    companion object {
        /** 自動の確認で描き直す最短の間隔 */
        const val MIN_INTERVAL_MS = 60 * 1000L
    }
}

/**
 * 描き直すかを判定し、描けたときだけ描いたことにする（android.* に依存しない）
 *
 * 描けなかった（一時的な失敗）ときは描いたことにしないので、次の確認で同じ状態でももう一度描く。
 *
 * @param render 描き直す。描けたら true
 */
class WidgetRefreshCoordinator(
    private val gate: WidgetRefreshGate = WidgetRefreshGate(),
    private val render: suspend () -> Boolean
) {
    /** @return 描けたか（描かなくてよかったときは false） */
    suspend fun refresh(key: WidgetRefreshGate.Key, now: Long, force: Boolean): Boolean {
        if (!gate.shouldRender(key, now, force)) return false
        val rendered = render()
        if (rendered) gate.rendered(key, now)
        return rendered
    }
}

/**
 * 記録の状態が変わったことを、ホーム画面のウィジェットに伝える
 *
 * 呼ぶところ:
 * - 記録中のサービス（1分ごとに状態を確かめる。測位の遅れ・初めての位置・位置情報のオン/オフ・日付の変化）
 * - 記録の開始・停止（RecordingEvents）、アプリを閉じたとき、端末の起動、時刻・タイムゾーンの変更
 * - 死活監視（15分ごと。サービスが止まっていても日付の変化や停止を反映する予備）
 *
 * ウィジェットを置いていなければ、描く処理はすぐ終わる（StatusWidget.refresh・RouteWidget.refresh）。
 */
@Singleton
class RecordingStatusUpdater @Inject constructor(
    @ApplicationContext private val context: Context,
    private val serviceStateManager: ServiceStateManager,
    private val applicationScope: CoroutineScope,
    private val clock: AppClock,
    private val appLock: AppLock
) {
    companion object {
        private const val TAG = "RecordingStatusUpdater"

        /** ロックの設定を変えた後、描けるまで試す間隔（それでもだめなら、いつもの確認で描き直す） */
        private val LOCK_RETRY_MS = listOf(0L, 2_000L, 10_000L)
    }

    private val coordinator = WidgetRefreshCoordinator { StatusWidget.refresh(context) }

    /** 経路のウィジェット（状態が変わらなくても、移動が増えれば図が変わるので、間隔ごとに描く） */
    private val routeSchedule = RouteWidgetSchedule()
    private val mutex = Mutex()

    /**
     * 状態を確かめ、変わっていればウィジェットを描き直す（待たずに戻る）
     *
     * @param snapshot すでに確かめた状態（なければここで確かめる）
     * @param force 変わっていなくても描き直す
     */
    fun onStatusChecked(snapshot: RecordingSnapshot? = null, force: Boolean = false, reason: String) {
        applicationScope.launch { refresh(snapshot, force, reason) }
    }

    /** 変わっていなくても今すぐ描き直す（描き終わるまで待つ） */
    suspend fun refreshNow(reason: String) {
        refresh(null, force = true, reason = reason)
    }

    /** アプリのロックの設定を変えた（ホーム画面に場所や経路を残さないよう、描けるまで試す） */
    fun onLockChanged() {
        applicationScope.launch {
            for (wait in LOCK_RETRY_MS) {
                delay(wait)
                if (refresh(null, force = true, reason = txt(R.string.app_lock))) return@launch
            }
            Log.w(TAG, "ロックの設定をウィジェットに反映できませんでした。次の確認で描き直します")
        }
    }

    /** @return 描こうとしたものを、どれも描けたか */
    private suspend fun refresh(snapshot: RecordingSnapshot?, force: Boolean, reason: String): Boolean =
        mutex.withLock {
            val now = clock.millis()
            val status = (snapshot ?: serviceStateManager.currentStatus()).status
            val key = WidgetRefreshGate.Key(status, Instant.ofEpochMilli(now).atZone(clock.zone()).toLocalDate(), appLock.enabled.value)
            val statusRendered = coordinator.refresh(key, now, force)
            if (statusRendered) Log.d(TAG, "ウィジェットを更新: $reason ($status)")
            val routeDue = routeSchedule.shouldRender(key, now, force)
            val routeRendered = routeDue && RouteWidget.refresh(context)
            if (routeRendered) routeSchedule.rendered(key, now)
            (statusRendered || !force) && (routeRendered || !routeDue)
        }
}
