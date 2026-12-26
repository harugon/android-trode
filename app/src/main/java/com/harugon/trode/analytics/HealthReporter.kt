package com.harugon.trode.analytics

import android.util.Log
import com.harugon.trode.analytics.AnalyticsEvent.HealthCheck
import com.harugon.trode.analytics.AnalyticsEvent.Reason
import com.harugon.trode.analytics.AnalyticsEvent.Target
import com.harugon.trode.data.local.DiagnosticsDao
import com.harugon.trode.data.local.LocationDao
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.diagnostics.GapReason
import com.harugon.trode.diagnostics.RecordingEventType
import com.harugon.trode.diagnostics.RecordingGap
import com.harugon.trode.diagnostics.RecordingGapRepository
import com.harugon.trode.diagnostics.RecordingGaps
import com.harugon.trode.service.ServiceStateManager
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TimelineRepository
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VisitSegment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/**
 * 1 日 1 回、前の 24 時間の記録がどのくらいうまくいったかを数えて送る（health_check）
 *
 * 時間・件数の範囲と、途切れた理由の種類だけにして渡す。位置・場所の名前・時刻は渡さない。同意がなければ数えもしない。
 */
class HealthReporter @Inject constructor(
    private val analytics: Analytics,
    private val locations: LocationDao,
    private val events: DiagnosticsDao,
    private val gaps: RecordingGapRepository,
    private val timeline: TimelineRepository,
    private val service: ServiceStateManager,
    private val clock: AppClock
) {
    suspend fun reportIfDue() {
        if (!analytics.takeDailyHealthTurn()) return
        try {
            collect().forEach(analytics::track)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 計測のためにアプリを止めない。次の日にまた数える
            Log.w("TrodeAnalytics", "health failed: ${e.javaClass.simpleName}")
        }
    }

    private suspend fun collect(): List<HealthCheck> {
        val now = clock.millis()
        val since = now - Analytics.HEALTH_WINDOW_MS
        val zone = clock.zone()
        val places = timeline.getPlaces()
        val entries = listOf(timeline.dateContaining(since, zone), timeline.today(zone)).distinct()
            .flatMap { timeline.buildDay(it, places, zone) }
            .filter { it.segment.startTime >= since }
        return listOf(recording(since, now)) + judgements(entries)
    }

    private suspend fun recording(since: Long, now: Long): HealthCheck {
        val found = gaps.observeGaps(since, now).first()
        if (found.isNotEmpty() || locations.observeFixTimesBetween(since, now).first().isNotEmpty()) return recording(found, since, now)
        if (!service.isServiceEnabled.value) return recording(null, since, now)
        // 途切れは前後の測位から見つけるので、長いあいだ1点も届いていないと「途切れなし」になる。記録がオンなら、丸ごと途切れたとみなす
        val states = listOf(RecordingEventType.RECORDING_STARTED.name, RecordingEventType.RECORDING_STOPPED.name)
        val startedAt = events.getLastEventBefore(now, states)?.takeIf { it.type == RecordingEventType.RECORDING_STARTED.name }?.time
        return silent(startedAt, since, now)
    }

    companion object {
        private const val HOUR_MS = 3_600_000L

        /** 記録していた時間と、そのうち途切れた時間（本人が止めていた時間は、どちらにも数えない） */
        internal fun recording(gaps: List<RecordingGap>?, since: Long, now: Long): HealthCheck {
            if (gaps == null) return HealthCheck(Target.RECORDING, 0, 0)
            val stopped = gaps.filter { it.reason == GapReason.STOPPED }.sumOf { it.durationMs }
            val broken = gaps.filter { it.reason.isProblem }
            val top = broken.groupBy { it.reason }.maxByOrNull { (_, list) -> list.sumOf { it.durationMs } }?.key
            return HealthCheck(
                Target.RECORDING,
                total = hours(now - since - stopped),
                failed = hours(broken.sumOf { it.durationMs }),
                reason = top?.let(::reasonOf)
            )
        }

        /** 記録がオンなのに1点も届いていない（[startedAt] は記録を始めた時刻。始めたばかりなら、まだ失敗とはみなさない） */
        internal fun silent(startedAt: Long?, since: Long, now: Long): HealthCheck {
            val from = maxOf(startedAt ?: since, since)
            if (now - from < RecordingGaps.MIN_GAP_MS) return HealthCheck(Target.RECORDING, 0, 0)
            return recording(listOf(RecordingGap(from, now, GapReason.UNKNOWN, ongoing = true)), from, now)
        }

        /** 移動手段が直された割合と、名前の付かなかった滞在の割合（いま続いているものは除く） */
        internal fun judgements(entries: List<TimelineEntry>): List<HealthCheck> {
            val trips = entries.mapNotNull { it.segment as? TripSegment }.filterNot { it.isOngoing }
            val visits = entries.filter { (it.segment as? VisitSegment)?.isOngoing == false }
            return listOf(
                HealthCheck(Target.TRIP_DETECTION, trips.size, trips.count { it.isCorrected }),
                HealthCheck(Target.PLACE_NAME, visits.size, visits.count { !hasName(it.place) })
            )
        }

        /** 住所だけの場所は、名前が付いていないとみなす */
        private fun hasName(place: PlaceEntity?): Boolean =
            place != null && (!place.name.isNullOrBlank() || !place.poiName.isNullOrBlank() ||
                PlaceEntity.categoryLabel(place.effectiveCategory) != null)

        /** 1時間に満たない分は切り上げる（30分の途切れも 1 と数える） */
        private fun hours(ms: Long): Int = if (ms <= 0) 0 else ((ms + HOUR_MS - 1) / HOUR_MS).toInt()

        private fun reasonOf(reason: GapReason): Reason? = when (reason) {
            GapReason.DEVICE_OFF -> Reason.DEVICE_OFF
            GapReason.CRASH -> Reason.CRASH
            GapReason.KILLED -> Reason.PROCESS_KILLED
            GapReason.SETTING -> Reason.SETTING
            GapReason.UNKNOWN -> Reason.UNKNOWN
            GapReason.STOPPED, GapReason.UPDATED -> null
        }
    }
}
