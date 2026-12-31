package com.harugon.trode.ui

import androidx.lifecycle.SavedStateHandle
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.diagnostics.PressureSampleStore
import com.harugon.trode.diagnostics.RecordingGapRepository
import com.harugon.trode.diagnostics.StepIntervalRepository
import com.harugon.trode.map.ReplayPreferencesStore
import com.harugon.trode.photos.DevicePhotos
import com.harugon.trode.photos.PhotoSettingsStore
import com.harugon.trode.photos.PlaceImageFetcher
import com.harugon.trode.service.ServiceStateManager
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.CommuteFixture
import com.harugon.trode.timeline.NoteRepository
import com.harugon.trode.timeline.OverpassClient
import com.harugon.trode.timeline.OverpassResponse
import com.harugon.trode.timeline.RailRepository
import com.harugon.trode.timeline.TripRouteNamer
import com.harugon.trode.timeline.CountryFinder
import com.harugon.trode.timeline.LocalZones
import com.harugon.trode.tracker.TrackerStateStore
import com.harugon.trode.tracker.WifiTrialSettings

/** 本物のサーバーへは送らない地図の窓口（送ろうとすると、受け付けられなかったことになる） */
private fun offlineOverpass(clock: AppClock) =
    OverpassClient(clock, OverpassClient.ENDPOINTS) { _, _ -> OverpassResponse.Rejected("テストからは送らない") }

/** [day] 日のタイムラインを開いた ViewModel */
fun CommuteFixture.mainViewModel(day: Int): MainViewModel = mainViewModel(SavedStateHandle(mapOf("timeline_epoch_day" to date(day).toEpochDay())))

/** 前に見ていた画面 [saved] と、通知などからの依頼 [requests] で始める ViewModel */
fun CommuteFixture.mainViewModel(saved: SavedStateHandle, requests: TimelineRequests = TimelineRequests()): MainViewModel {
    val service = ServiceStateManager(context, TrackerStateStore(context), clock)
    val photos = PhotoSettingsStore(context)
    return MainViewModel(
        service, timeline, settings, requests, saved,
        RecordingGapRepository(db.locationDao(), db.diagnosticsDao(), service, clock), quality, StepIntervalRepository(db.diagnosticsDao()),
        DevicePhotos(context, db.photoOverrideDao(), photos), photos,
        TripRouteNamer(context, db.tripRouteDao(), settings, scope, clock, offlineOverpass(clock), db.vehicleKindCorrectionDao(), PressureSampleStore(db.pressureSampleDao(), clock)),
        sections, clock, ReplayPreferencesStore(context), NoteRepository(db.noteDao(), materializer), PlaceImageFetcher(db.placeDao(), clock),
        RailRepository(db.tripRouteDao(), db.vehicleKindCorrectionDao(), db.importedSegmentDao(), db.railDecisionDao(), clock), WifiTrialSettings(context),
        PressureSampleStore(db.pressureSampleDao(), clock), LocalZones(CountryFinder())
    )
}

/** [day] 日の位置の記録（編集した日は記録から計算し直すので、保存してある通勤の日と同じ動きを入れる） */
suspend fun CommuteFixture.recordTrack(day: Int) {
    val start = at(date(day), 0)
    val leave = 8 * 60
    for (minute in (0 until leave step 5) + (leave..leave + 20) + (leave + 25..25 * 60 step 5)) {
        val time = start + minute * 60_000L
        val latitude = 35.1 + (minute - leave).coerceIn(0, 20) * 0.005
        db.locationDao().insert(
            LocationEntity(fixTime = time, receivedAt = time, savedAt = time, latitude = latitude, longitude = 139.0, accuracy = 10f, provider = "fused", isAdopted = true)
        )
    }
}
