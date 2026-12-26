package com.harugon.trode.diagnostics

import android.util.Log
import com.harugon.trode.data.local.DiagnosticsDao
import com.harugon.trode.data.local.RecordingEventEntity
import com.harugon.trode.time.AppClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 記録の途切れを外部へ送る（記録の途切れの診断に同意したときだけ）
 *
 * 死活監視（15分ごと）のたびに、前回送ったところより後に終わった途切れを探して送る。
 * - 直した方がよい理由の途切れ（記録を止めていた・アプリの更新は送らない）
 * - 今も続いている途切れは、終わってから送る
 * - 同意した時刻より前に始まった途切れは送らない
 *
 * 同意の扱い:
 * - 読み出しの途中で同意を解除・再同意したら、古い同意のまま送らない（同意の世代を送る直前に確かめる。
 *   確かめることと送ることは、同意の切り替えと同時には行わない）
 * - 送信の仕組みが受け付けた途切れまでしか「送った」にしない（Sentry が動いていなければ次の見回りで送る）
 *
 * 送るのは理由・補足・長さ・途切れの始まりの電池まわりの状態・前後の記録の出来事。位置・時刻の詳しい範囲は送らない。
 */
@Singleton
class GapReporter internal constructor(
    private val settings: DiagnosticsSettings,
    private val remote: RemoteCrashReporter,
    private val clock: AppClock,
    private val findGaps: suspend (start: Long, end: Long) -> List<RecordingGap>,
    private val eventsAround: suspend (gap: RecordingGap) -> List<RecordingEventEntity>
) {
    @Inject
    constructor(
        gaps: RecordingGapRepository,
        diagnosticsDao: DiagnosticsDao,
        settings: DiagnosticsSettings,
        remote: RemoteCrashReporter,
        clock: AppClock
    ) : this(
        settings, remote, clock,
        findGaps = { start, end -> gaps.observeGaps(start, end).first() },
        eventsAround = { gap ->
            val from = gap.start - RemoteDiagnostics.EVENTS_BEFORE_GAP_MS
            // 電池まわりの状態・スリープは変わったときにしか残さないので、読む範囲より前の最後のものも足す
            val before = STATE_TYPES.mapNotNull { diagnosticsDao.getLastEventBefore(from, listOf(it)) }
            before + diagnosticsDao.getEventsBetween(from, gap.end)
        }
    )

    companion object {
        private const val TAG = "GapReporter"

        /** さかのぼって探す長さの上限（見回りが長く止まっていたとき） */
        const val LOOKBACK_MS = 3L * 24 * 60 * 60 * 1000

        private val STATE_TYPES = listOf(RecordingEventType.POWER_STATE.name, RecordingEventType.DEVICE_IDLE.name)
    }

    /** 見回りが重なっても、同じ途切れを二重に送らない */
    private val sending = Mutex()

    /** @return 送った途切れの数 */
    suspend fun sendNewGaps(): Int = sending.withLock {
        val consent = settings.gapConsent() ?: return 0
        if (!remote.isAvailable) return 0
        try {
            val now = clock.millis()
            if (consent.consentedAt >= now) return 0
            // 同意した時刻ちょうどに始まった途切れも、範囲の始まりで切れたものと見分けられるよう、1ms 前から読む
            val queryStart = maxOf(consent.consentedAt - 1, now - LOOKBACK_MS)
            val toSend = RemoteDiagnostics.gapsToSend(findGaps(queryStart, now), queryStart, consent.consentedAt, consent.sentUntil)
            var sent = 0
            for (gap in toSend) {
                val report = RemoteDiagnostics.gapReport(gap, eventsAround(gap))
                // 同意が続いていることを確かめてから送る。同意が変わった・受け付けられなかったら、ここでやめて次の見回りに回す
                val accepted = settings.whileConsented(consent) { remote.reportGap(report) } ?: false
                if (!accepted || !settings.markGapsSent(consent, gap.end)) break
                sent++
            }
            if (sent > 0) Log.d(TAG, "記録の途切れを ${sent}件送った")
            sent
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w(TAG, "記録の途切れを送れませんでした: ${e.message}")
            0
        }
    }
}
