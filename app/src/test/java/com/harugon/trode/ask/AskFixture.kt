package com.harugon.trode.ask

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.diagnostics.PressureSampleStore
import com.harugon.trode.diagnostics.StepSampleStore
import com.harugon.trode.importer.ImportState
import com.harugon.trode.importer.TimelineImporter
import com.harugon.trode.photos.CityImageFetcher
import com.harugon.trode.time.FakeClock
import com.harugon.trode.timeline.FsqPlacesStore
import com.harugon.trode.timeline.OverpassClient
import com.harugon.trode.timeline.PlaceGeocoder
import com.harugon.trode.timeline.PlacePoiNamer
import com.harugon.trode.timeline.facilityChooser
import com.harugon.trode.timeline.placeMatching
import com.harugon.trode.timeline.wifiTrial
import com.harugon.trode.timeline.SectionKindRepository
import com.harugon.trode.timeline.TimelineMaterializer
import com.harugon.trode.timeline.TimelineRepository
import com.harugon.trode.timeline.TimelineSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** 本物の DB に1日分の記録を入れた、「履歴に聞く」の部品一式 */
class AskFixture : AutoCloseable {
    val zone: ZoneId = ZoneId.of("Asia/Tokyo")
    val clock = FakeClock.at(LocalDateTime.of(2024, 6, 10, 12, 0), zone)
    val day: LocalDate = LocalDate.of(2024, 4, 3)
    val context: Context = ApplicationProvider.getApplicationContext()
    val db: AppDatabase = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val importer: TimelineImporter
    val timeline: TimelineRepository
    val records: HistoryRecordsRepository

    init {
        val settings = TimelineSettingsStore(context, clock).apply { setPoiLookupEnabled(false) }
        val namer = PlacePoiNamer(context, db.placeDao(), settings, scope, clock, OverpassClient(clock), FsqPlacesStore(context), facilityChooser())
        val geocoder = PlaceGeocoder(context, db.placeDao(), db.eventGeocodeDao(), scope, clock)
        val pressure = PressureSampleStore(db.pressureSampleDao(), clock)
        val materializer = TimelineMaterializer(
            context, db, db.locationDao(), db.activityDao(), db.placeDao(), db.timelineSnapshotDao(), db.eventGeocodeDao(),
            db.editHistoryDao(), db.photoOverrideDao(), db.diagnosticsDao(), StepSampleStore(db.diagnosticsDao(), clock),
            pressure, geocoder, namer, settings, scope, clock, CityImageFetcher(context, clock), placeMatching(db, clock), wifiTrial(clock)
        )
        timeline = TimelineRepository(
            db.locationDao(), db.activityDao(), db.placeDao(), db.timelineSnapshotDao(), db.importedSegmentDao(), db.editHistoryDao(),
            db.diagnosticsDao(), pressure, namer, settings, materializer, clock, placeMatching(db, clock)
        )
        importer = TimelineImporter(context, materializer, db.importedSegmentDao(), db.locationDao(), db.placeDao(), db.timelineSnapshotDao(), namer, geocoder, scope, clock)
        records = HistoryRecordsRepository(
            timeline, db.placeDao(), db.noteDao(), db.tripRouteDao(), db.vehicleKindCorrectionDao(), db.importedSegmentDao(),
            SectionKindRepository(timeline, db.tripRouteDao(), db.vehicleKindCorrectionDao(), settings, clock), clock
        )
    }

    /** 自宅 0:00〜8:00 → 地下鉄 18km → 会社 9:00〜18:00 → 徒歩 1.9km → 記録なし → 自宅 20:00〜24:00 */
    suspend fun importDay() {
        fun t(time: String) = "${day}T$time:00.000+09:00"
        fun visit(from: String, to: String, place: String, type: String, at: String) =
            """{"startTime": "$from", "endTime": "$to", "visit": {"hierarchyLevel": 0, "topCandidate": {"placeId": "$place", "semanticType": "$type", "placeLocation": {"latLng": "$at"}}}}"""
        fun move(from: String, to: String, type: String, meters: Double, start: String, end: String) =
            """{"startTime": "${t(from)}", "endTime": "${t(to)}", "activity": {"start": {"latLng": "$start"}, "end": {"latLng": "$end"}, "distanceMeters": $meters, "topCandidate": {"type": "$type"}}}"""
        val home = "35.6000°, 139.6000°"
        val work = "35.6812°, 139.7671°"
        val segments = listOf(
            visit(t("00:00"), t("08:00"), "home", "INFERRED_HOME", home), move("08:00", "09:00", "IN_SUBWAY", 18000.0, home, work),
            visit(t("09:00"), t("18:00"), "work", "INFERRED_WORK", work), move("18:00", "18:30", "WALKING", 1900.0, work, "35.6830°, 139.7800°"),
            visit(t("20:00"), "${day.plusDays(1)}T00:00:00.000+09:00", "home", "INFERRED_HOME", home)
        )
        val file = File.createTempFile("Timeline", ".json", context.cacheDir)
        file.writeText("""{"semanticSegments": [${segments.joinToString(",")}]}""")
        importer.read(Uri.fromFile(file))
        withTimeout(20_000) { importer.state.first { it is ImportState.Preview } }
        importer.import(nameOffline = false)
        withTimeout(20_000) { importer.state.first { it is ImportState.Done } }
        // 自宅・職場の推定には何日もの滞在が要るので、1日分だけのここでは決めておく
        db.placeDao().getPlaces().forEach {
            db.placeDao().updateAutoCategory(it.placeId, if (it.latitude < 35.65) PlaceEntity.CATEGORY_HOME else PlaceEntity.CATEGORY_WORK)
        }
    }

    override fun close() {
        scope.cancel()
        db.close()
    }
}

/**
 * 決めた返事をする言語モデル（渡された文を覚える）
 *
 * @property pick 似た場所を選ばせたときの返事
 * @property check 選んだ場所が何の場所かを聞いたときの返事
 */
class FakeQuestionModel(
    var reply: String? = null,
    private val found: QuestionModelStatus = QuestionModelStatus.Ready,
    var pick: String? = null,
    var check: String? = null
) : QuestionModel {
    override val status = MutableStateFlow<QuestionModelStatus>(QuestionModelStatus.Unknown)
    val prompts = mutableListOf<String>()
    var prepared = 0
    var released = false

    override suspend fun prepare() {
        prepared++
        status.value = found
    }

    override suspend fun download() { status.value = QuestionModelStatus.Ready }

    override suspend fun generate(prompt: String): String? {
        if (status.value != QuestionModelStatus.Ready) return null
        prompts += prompt
        return when {
            prompt.endsWith(" =") -> check
            "探しているもの" in prompt -> pick
            else -> reply
        }
    }

    override fun release() { released = true }
}
