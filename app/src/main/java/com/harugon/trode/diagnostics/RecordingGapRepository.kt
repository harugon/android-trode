package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.DiagnosticsDao
import com.harugon.trode.data.local.LocationDao
import com.harugon.trode.service.ServiceStateManager
import com.harugon.trode.time.AppClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 1日の記録の途切れ（理由つき）を読む
 */
@Singleton
class RecordingGapRepository @Inject constructor(
    private val locationDao: LocationDao,
    private val diagnosticsDao: DiagnosticsDao,
    private val serviceStateManager: ServiceStateManager,
    private val clock: AppClock
) {
    companion object {
        /** 0時をまたぐ途切れを見つけるため、前日のこの時間分の測位も読む */
        private const val LOOKBACK_MS = 12 * 60 * 60 * 1000L
    }

    fun observeGaps(dayStart: Long, dayEnd: Long): Flow<List<RecordingGap>> =
        combine(
            locationDao.observeFixTimesBetween(dayStart - LOOKBACK_MS, dayEnd),
            diagnosticsDao.observeEventsBetween(dayStart - LOOKBACK_MS, dayEnd),
            serviceStateManager.isServiceEnabled
        ) { fixes, events, enabledNow ->
            val stateTypes = listOf(RecordingEventType.RECORDING_STARTED.name, RecordingEventType.RECORDING_STOPPED.name)
            val before = diagnosticsDao.getLastEventBefore(dayStart - LOOKBACK_MS, stateTypes)
            // 電池まわりの状態・スリープは変わったときにしか残さないので、読む範囲より前の最後のものも足す
            val powerBefore = listOf(RecordingEventType.POWER_STATE, RecordingEventType.DEVICE_IDLE).mapNotNull {
                diagnosticsDao.getLastEventBefore(dayStart - LOOKBACK_MS, listOf(it.name))
            }
            RecordingGaps.find(
                fixTimes = fixes,
                events = powerBefore + events,
                rangeStart = dayStart,
                rangeEnd = dayEnd,
                now = clock.millis(),
                enabledAtStart = before?.let { it.type == RecordingEventType.RECORDING_STARTED.name },
                recordingEnabledNow = enabledNow
            )
        }.flowOn(Dispatchers.Default)
}
