package com.harugon.trode.timeline

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.TimelineDayEntity
import com.harugon.trode.data.local.TimelineItemEntity
import com.harugon.trode.data.local.TripRouteEntity
import com.harugon.trode.diagnostics.JudgementRepository
import com.harugon.trode.diagnostics.PressureSampleStore
import com.harugon.trode.diagnostics.QualityRepository
import com.harugon.trode.diagnostics.RecordingGapRepository
import com.harugon.trode.diagnostics.StepIntervalRepository
import com.harugon.trode.service.ServiceStateManager
import com.harugon.trode.tracker.TrackerStateStore
import com.harugon.trode.diagnostics.StepSampleStore
import com.harugon.trode.photos.CityImageFetcher
import com.harugon.trode.time.FakeClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** 本物の DB に、2026-12-06〜11 の通勤（自宅 〜8:00 → 乗り物 10km → 会社 8:20〜）を確定した日として入れたもの */
class CommuteFixture(useWifi: Boolean = false) : AutoCloseable {
    val zone: ZoneId = ZoneId.of("Asia/Tokyo")
    val clock = FakeClock.at(LocalDateTime.of(2026, 12, 14, 12, 0), zone)
    val context: Context = ApplicationProvider.getApplicationContext()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db: AppDatabase = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    val settings = TimelineSettingsStore(context, clock).apply { setPoiLookupEnabled(false); setRouteLookupEnabled(true) }
    val wifi = wifiTrial(clock)
    val materializer: TimelineMaterializer
    val timeline: TimelineRepository
    val sections: SectionKindRepository

    init {
        com.harugon.trode.tracker.WifiTrialSettings(context).setEnabled(useWifi)
        val namer = PlacePoiNamer(context, db.placeDao(), settings, scope, clock, OverpassClient(clock), FsqPlacesStore(context), facilityChooser())
        val pressure = PressureSampleStore(db.pressureSampleDao(), clock)
        materializer = TimelineMaterializer(
            context, db, db.locationDao(), db.activityDao(), db.placeDao(), db.timelineSnapshotDao(), db.eventGeocodeDao(),
            db.editHistoryDao(), db.photoOverrideDao(), db.diagnosticsDao(), StepSampleStore(db.diagnosticsDao(), clock),
            pressure, PlaceGeocoder(context, db.placeDao(), db.eventGeocodeDao(), scope, clock), namer, settings, scope, clock, CityImageFetcher(context, clock), placeMatching(db, clock, wifi), wifi
        )
        timeline = TimelineRepository(
            db.locationDao(), db.activityDao(), db.placeDao(), db.timelineSnapshotDao(), db.importedSegmentDao(), db.editHistoryDao(),
            db.diagnosticsDao(), pressure, namer, settings, materializer, clock, placeMatching(db, clock, wifi)
        )
        sections = SectionKindRepository(timeline, db.tripRouteDao(), db.vehicleKindCorrectionDao(), settings, clock)
        runBlocking {
            for (id in 1L..2L) db.placeDao().insertPlace(
                PlaceEntity(placeId = id, latitude = 35.0 + id / 10.0, longitude = 139.0, radiusMeters = 50.0, createdAt = 0, updatedAt = 0)
            )
            for (d in 6..11) saveCommute(date(d))
        }
    }

    val rails = RailRepository(db.tripRouteDao(), db.vehicleKindCorrectionDao(), db.importedSegmentDao(), db.railDecisionDao(), clock)

    val quality = QualityRepository(
        timeline, db.locationDao(),
        RecordingGapRepository(db.locationDao(), db.diagnosticsDao(), ServiceStateManager(context, TrackerStateStore(context), clock), clock),
        StepIntervalRepository(db.diagnosticsDao()), db.vehicleKindCorrectionDao(), db.confirmationDao(),
        JudgementRepository(db.placeDao(), db.tripRouteDao(), db.vehicleKindCorrectionDao(), db.importedSegmentDao(), sections, rails, settings, clock, placeMatching(db, clock, wifi), facilityChooser())
    )

    override fun close() {
        scope.cancel()
        db.close()
    }

    fun date(day: Int) = LocalDate.of(2026, 12, day)

    /** [day] 日の朝の移動の始まり */
    fun morning(day: Int) = at(date(day), 8)

    fun at(date: LocalDate, hour: Int, minute: Int = 0) = date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    suspend fun saveCommute(date: LocalDate) {
        val day = TimelineDay.of(date, zone)
        fun visit(start: Long, end: Long, place: Long) = TimelineItemEntity(
            dayStart = day.start, kind = TimelineItemEntity.KIND_VISIT, startTime = start, endTime = end,
            placeId = place, latitude = 35.0 + place / 10.0, longitude = 139.0, radiusMeters = 50.0
        )
        db.timelineSnapshotDao().replaceDay(
            TimelineDayEntity(day.start, day.end, date.toEpochDay(), zone.id, builtAt = 0, stayMinDurationMs = 300_000, maxAccuracyM = 50f, smoothing = true),
            listOf(
                visit(day.start, at(date, 8), 1),
                TimelineItemEntity(
                    dayStart = day.start, kind = TimelineItemEntity.KIND_TRIP, startTime = at(date, 8), endTime = at(date, 8, 20),
                    mode = MovementMode.VEHICLE.name, distanceMeters = 10_000.0, medianSpeedMps = 10.0, maxSpeedMps = 20.0
                ),
                visit(at(date, 8, 20), day.end, 2)
            )
        )
    }

    /** [day] 日の朝の移動を地図で調べた結果 */
    fun route(day: Int, kind: VehicleKind?) =
        TripRouteEntity(startTime = at(date(day), 8), endTime = at(date(day), 8, 20), kind = kind?.name, names = "東海道線", checkedAt = 0, path = "x")
}
