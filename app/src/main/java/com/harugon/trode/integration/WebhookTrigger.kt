package com.harugon.trode.integration

import android.content.Context
import android.util.Log
import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.timeline.TimelineSettingsStore
import com.harugon.trode.tracker.TrackerController
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 到着・出発をきっかけに Webhook を送る
 *
 * 定期送信（最短15分）だけだと「今どこにいる？」への答えが古くなるため、
 * 記録側が静止に入った・動き出したときに、少し待ってから1回送る（「1日1回」の頻度では送らない）。
 * - 静止に入った: 滞在とみなす時間が経てば滞在として確定するので、その後に送る
 * - 動き出した: 直前の滞在の終わりと移動の始まりが記録されてから送る
 */
@Singleton
class WebhookTrigger @Inject constructor(
    @ApplicationContext private val context: Context,
    private val trackerController: TrackerController,
    private val settingsStore: WebhookSettingsStore,
    private val timelineSettingsStore: TimelineSettingsStore,
    private val applicationScope: CoroutineScope
) {
    companion object {
        private const val TAG = "WebhookTrigger"

        /** 滞在とみなす時間に足す余裕 */
        private const val ARRIVAL_MARGIN_MS = 2 * 60 * 1000L

        /** 動き出してから送るまでの時間 */
        private const val DEPARTURE_DELAY_MS = 3 * 60 * 1000L
    }

    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        applicationScope.launch {
            trackerController.state
                .map { it.activityType == ActivityEntity.TYPE_STILL }
                .distinctUntilChanged()
                .drop(1) // 起動直後の状態は変化ではない
                .collect { isStill ->
                    val config = settingsStore.config.value
                    if (!config.isReady || !config.frequency.live) return@collect
                    val delayMs = if (isStill) {
                        timelineSettingsStore.params.value.stayMinDurationMs + ARRIVAL_MARGIN_MS
                    } else {
                        DEPARTURE_DELAY_MS
                    }
                    Log.d(TAG, "${if (isStill) "到着" else "出発"}: ${delayMs / 60_000}分後に送信")
                    WebhookWorker.scheduleOnce(context, delayMs)
                }
        }
    }
}
