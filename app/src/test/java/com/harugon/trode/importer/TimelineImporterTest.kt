package com.harugon.trode.importer

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.data.local.EventGeocodeEntity
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.timeline.Notes
import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.diagnostics.PressureSampleStore
import com.harugon.trode.diagnostics.StepSampleStore
import com.harugon.trode.time.FakeClock
import com.harugon.trode.photos.CityImageFetcher
import com.harugon.trode.timeline.FsqPlacesStore
import com.harugon.trode.timeline.GapSegment
import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.timeline.HeatFilter
import com.harugon.trode.timeline.HeatmapRepository
import com.harugon.trode.timeline.MovementLines
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.OverpassClient
import com.harugon.trode.timeline.PlaceGeocoder
import com.harugon.trode.timeline.PlacePoiNamer
import com.harugon.trode.timeline.facilityChooser
import com.harugon.trode.timeline.placeMatching
import com.harugon.trode.timeline.wifiTrial
import com.harugon.trode.timeline.PlacesPeriod
import com.harugon.trode.timeline.TimelineDay
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TimelineMaterializer
import com.harugon.trode.timeline.TimelineRepository
import com.harugon.trode.timeline.TimelineSettingsStore
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VisitSegment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** 取り込みから、表示・優先・作り直し・取り消しまでを、本物の DB で確かめる */
@RunWith(RobolectricTestRunner::class)
class TimelineImporterTest {
    private val zone = ZoneId.of("Asia/Tokyo")
    private val clock = FakeClock.at(LocalDateTime.of(2024, 6, 10, 12, 0), zone)
    private val day: LocalDate = LocalDate.of(2024, 4, 3)

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var materializer: TimelineMaterializer
    private lateinit var repository: TimelineRepository
    private lateinit var importer: TimelineImporter
    private lateinit var geocoder: PlaceGeocoder

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val settings = TimelineSettingsStore(context, clock).apply { setPoiLookupEnabled(false) }
        val namer = PlacePoiNamer(context, db.placeDao(), settings, scope, clock, OverpassClient(clock), FsqPlacesStore(context), facilityChooser())
        geocoder = PlaceGeocoder(context, db.placeDao(), db.eventGeocodeDao(), scope, clock)
        val pressure = PressureSampleStore(db.pressureSampleDao(), clock)
        materializer = TimelineMaterializer(
            context, db, db.locationDao(), db.activityDao(), db.placeDao(), db.timelineSnapshotDao(), db.eventGeocodeDao(),
            db.editHistoryDao(), db.photoOverrideDao(), db.diagnosticsDao(), StepSampleStore(db.diagnosticsDao(), clock),
            pressure, geocoder, namer, settings, scope, clock, CityImageFetcher(context, clock), placeMatching(db, clock), wifiTrial(clock)
        )
        repository = TimelineRepository(
            db.locationDao(), db.activityDao(), db.placeDao(), db.timelineSnapshotDao(), db.importedSegmentDao(), db.editHistoryDao(),
            db.diagnosticsDao(), pressure, namer, settings, materializer, clock, placeMatching(db, clock)
        )
        importer = TimelineImporter(context, materializer, db.importedSegmentDao(), db.locationDao(), db.placeDao(), db.timelineSnapshotDao(), namer, geocoder, scope, clock)
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    /** 自宅 0:00〜8:00 → 電車 → 会社 9:00〜18:00 → 徒歩 18:00〜18:30（区間のあとは記録なし）→ 自宅 20:00〜24:00 */
    private fun dayJson(date: LocalDate, work: Pair<Double, Double> = 35.6812 to 139.7671): String {
        fun t(time: String) = "${date}T$time:00.000+09:00"
        val next = "${date.plusDays(1)}T00:00:00.000+09:00"
        fun visit(from: String, to: String, place: String, type: String, p: Pair<Double, Double>) =
            """{"startTime": "$from", "endTime": "$to", "visit": {"hierarchyLevel": 0, "topCandidate": {"placeId": "$place", "semanticType": "$type", "placeLocation": {"latLng": "${p.first}°, ${p.second}°"}}}}"""
        val home = 35.6000 to 139.6000
        val points = (1..9).joinToString(",") { i ->
            val f = i / 10.0
            """{"point": "${home.first + (work.first - home.first) * f}°, ${home.second + (work.second - home.second) * f}°", "time": "${t("08:%02d".format(i * 6))}"}"""
        }
        return listOf(
            visit(t("00:00"), t("08:00"), "home", "INFERRED_HOME", home),
            """{"startTime": "${t("08:00")}", "endTime": "${t("10:00")}", "timelinePath": [$points]}""",
            """{"startTime": "${t("08:00")}", "endTime": "${t("09:00")}", "activity": {"start": {"latLng": "35.6000°, 139.6000°"}, "end": {"latLng": "${work.first}°, ${work.second}°"}, "distanceMeters": 18000.0, "topCandidate": {"type": "IN_SUBWAY"}}}""",
            visit(t("09:00"), t("18:00"), "work", "INFERRED_WORK", work),
            """{"startTime": "${t("18:00")}", "endTime": "${t("18:30")}", "activity": {"start": {"latLng": "${work.first}°, ${work.second}°"}, "end": {"latLng": "35.6830°, 139.7800°"}, "distanceMeters": 1900.0, "topCandidate": {"type": "WALKING"}}}""",
            visit(t("20:00"), next, "home", "INFERRED_HOME", home)
        ).joinToString(",")
    }

    private fun preview(vararg dates: LocalDate, work: Pair<Double, Double> = 35.6812 to 139.7671): ImportPreview =
        previewJson(dates.joinToString(",") { dayJson(it, work) })

    private fun previewJson(segments: String): ImportPreview = runBlocking {
        val file = File.createTempFile("Timeline", ".json", context.cacheDir)
        file.writeText("""{"semanticSegments": [$segments]}""")
        importer.read(Uri.fromFile(file))
        val preview = withTimeout(20_000) { importer.state.first { it is ImportState.Preview || it is ImportState.Failed } }
        if (preview is ImportState.Failed) error(preview.message)
        (preview as ImportState.Preview).preview
    }

    private fun import(vararg dates: LocalDate, work: Pair<Double, Double> = 35.6812 to 139.7671): ImportState = runBlocking {
        preview(*dates, work = work)
        importer.import(nameOffline = false)
        withTimeout(20_000) { importer.state.first { it is ImportState.Done || it is ImportState.Failed } }
    }

    private suspend fun entries(date: LocalDate): List<TimelineEntry> = repository.buildDay(date, repository.getPlaces(), zone)

    /** [date] の[hour]時に、この端末で測った位置を1つ記録する */
    private suspend fun record(date: LocalDate, hour: Int = 12) {
        val time = date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
        db.locationDao().insert(
            LocationEntity(fixTime = time, receivedAt = time, savedAt = time, provider = "GPS", latitude = 35.0, longitude = 139.0, accuracy = 10f)
        )
    }

    @Test
    fun `取り込んだ日は、取り込み元の区間のまま表示される`() = runBlocking {
        val done = import(day) as ImportState.Done
        assertEquals(1, done.count.days)

        val segments = entries(day).map { it.segment }
        assertEquals(
            listOf("滞在", "移動", "滞在", "移動", "なし", "滞在"),
            segments.map { when (it) { is VisitSegment -> "滞在"; is TripSegment -> "移動"; is GapSegment -> "なし" } }
        )
        val train = segments[1] as TripSegment
        assertEquals(MovementMode.VEHICLE, train.mode)
        assertEquals("距離は取り込み元のもの", 18000.0, train.distanceMeters, 1e-6)
        assertTrue("経路の点がある", train.points.size >= 10)
        assertTrue("数分おきの点でも、途切れとはみなさない", train.inferredSpans.isEmpty())
        val visits = entries(day).filter { it.segment is VisitSegment }
        assertEquals("朝と夜の自宅は同じ場所", visits.first().place?.placeId, visits.last().place?.placeId)
        assertEquals(2, db.placeDao().getPlaces().size)
        assertTrue(db.placeDao().getPlaces().all { it.importedAt != null })
        assertEquals("訪問の履歴にも入る", 3, db.placeDao().getVisitsSince(0).size)
        assertEquals(day, repository.firstRecordedDate(zone))
        // 日の画面（監視）も同じ
        assertEquals(segments.map { it.startTime }, repository.observeDay(day, zone).first().map { it.segment.startTime })
        // 移動の線にも出る
        val lines = HeatmapRepository(repository, db.timelineSnapshotDao(), clock).load(PlacesPeriod.ALL) { _, _ -> }
        assertFalse(MovementLines.lines(lines, HeatFilter.VEHICLE).isEmpty)
    }

    @Test
    fun `この端末の記録がある日・まだ終わっていない日は取り込まない`() = runBlocking {
        val recorded = day.plusDays(1)
        record(recorded)
        val today = LocalDate.of(2024, 6, 10)
        val file = File.createTempFile("Timeline", ".json", context.cacheDir)
        file.writeText("""{"semanticSegments": [${listOf(day, recorded, today).joinToString(",") { dayJson(it) }}]}""")
        importer.read(Uri.fromFile(file))
        val preview = (withTimeout(20_000) { importer.state.first { it is ImportState.Preview } } as ImportState.Preview).preview
        assertEquals(3, preview.days)
        assertEquals(1, preview.recordedDays)
        assertEquals(1, preview.pendingDays)
        assertEquals(1, preview.importableDays)
        importer.import(nameOffline = false)
        val done = withTimeout(20_000) { importer.state.first { it is ImportState.Done } } as ImportState.Done
        assertEquals(1, done.count.days)
        assertEquals(1, done.count.recordedDays)
        val range = TimelineDay.of(recorded, zone)
        assertTrue(db.importedSegmentDao().getBetween(range.start, range.end).none { it.startTime >= range.start })
        assertEquals("端末の位置だけ", 1, db.locationDao().getAllLocationsBetween(range.start, range.end).size)
    }

    @Test
    fun `もう一度取り込むと置き換わり、場所と直した滞在は残る`() = runBlocking {
        import(day)
        val work = entries(day).first { it.segment is VisitSegment && it.segment.startTime == day.atTime(9, 0).atZone(zone).toInstant().toEpochMilli() }
        repository.renamePlace(work.place!!.placeId, "会社", PlaceEntity.CATEGORY_NONE)
        // 取り込み元が会社の位置を200mほど直した
        import(day, work = 35.6830 to 139.7671)
        val again = entries(day).filter { it.segment is VisitSegment }
        assertEquals("同じ場所の ID なので、同じ場所のまま", work.place!!.placeId, again[1].place?.placeId)
        assertEquals("会社", again[1].place?.name)
        assertEquals(3, again.size)
        assertEquals(5, db.importedSegmentDao().getBetween(0, Long.MAX_VALUE / 2).size)
        assertEquals(2, db.placeDao().getPlaces().size)
    }

    @Test
    fun `日をまたぐ滞在は両日の区間が残り、取り込み直しても重複しない`() = runBlocking {
        val next = day.plusDays(1)
        val midnight = next.atStartOfDay(zone).toInstant().toEpochMilli()
        val hour = 60 * 60 * 1000L
        // TimelineDay.end は翌日0時の1ms前。境目で両日の区間が重ならない。
        val expected = listOf(midnight - hour to midnight - 1, midnight to midnight + hour)
        val json = """
            {"startTime": "${day}T23:00:00.000+09:00", "endTime": "${next}T01:00:00.000+09:00",
             "visit": {"hierarchyLevel": 0, "topCandidate": {"placeId": "overnight", "semanticType": "INFERRED_HOME",
             "placeLocation": {"latLng": "35.6000°, 139.6000°"}}}}
        """.trimIndent()

        repeat(2) {
            assertEquals(2, previewJson(json).importableDays)
            importer.import(nameOffline = false)
            val done = withTimeout(20_000) { importer.state.first { it is ImportState.Done || it is ImportState.Failed } }
            assertTrue("$done", done is ImportState.Done)
            assertEquals(2, (done as ImportState.Done).count.days)

            // 保存済みの表示だけでなく、作り直しの元になる実際の区間を確かめる。
            val stored = db.importedSegmentDao().getBetween(0, Long.MAX_VALUE / 2)
            assertEquals(expected, stored.map { it.startTime to it.endTime })
            assertTrue(stored.all { it.isVisit })
            assertNotNull(stored.first().placeId)
            assertEquals(1, stored.map { it.placeId }.distinct().size)
            assertEquals(2, db.importedSegmentDao().observeSummary().first()?.visits)

            materializer.rebuildFinalizedDays()
            for ((date, range) in listOf(day to expected[0], next to expected[1])) {
                assertTrue(materializer.materialize(date, zone))
                val visit = entries(date).map { it.segment }.filterIsInstance<VisitSegment>().single()
                assertEquals(range, visit.startTime to visit.endTime)
            }
        }
    }

    @Test
    fun `滞在を直して作り直しても、取り込んだ区間から組み立てる`() = runBlocking {
        import(day)
        val trip = entries(day).first { it.segment is TripSegment }.segment
        repository.correctMode(trip.startTime, trip.endTime, MovementMode.BICYCLE)
        materializer.catchUp(maxDays = 100)
        val segments = entries(day).map { it.segment }
        assertEquals(6, segments.size)
        assertEquals(MovementMode.BICYCLE, (segments[1] as TripSegment).mode)
        // 取り込んだ範囲の一部だけを消すと、残りの区間は残る
        val from = day.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val to = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        repository.deleteRecords(from, to)
        val kept = db.importedSegmentDao().getBetween(from, to).filter { it.startTime < to && it.endTime > from }
        assertTrue(kept.isEmpty())
        assertEquals("会社の滞在が2つに分かれる", 6, db.importedSegmentDao().getBetween(0, Long.MAX_VALUE / 2).size)
    }

    /** 取り込みの途中（はじめのまとまりを書き終え、次のまとまりを書く前）に [delete] を行う */
    private fun importAndDelete(vararg dates: LocalDate, delete: suspend () -> Unit): ImportState = runBlocking {
        preview(*dates)
        var deleted = false
        // 進み具合を書き換えた、その場で呼ばれる（続きのまとまりは、削除が終わるまで始まらない）
        val watcher = scope.launch(Dispatchers.Unconfined) {
            importer.state.collect {
                if (it is ImportState.Importing && it.progress > 0f && !deleted) {
                    deleted = true
                    runBlocking { delete() }
                }
            }
        }
        importer.import(nameOffline = false)
        val result = withTimeout(20_000) { importer.state.first { it is ImportState.Done || it is ImportState.Failed } }
        watcher.cancel()
        assertTrue("取り込みの途中で削除した", deleted)
        result
    }

    @Test
    fun `取り込みの途中で記録をすべて削除したら、続きを取り込まない`() = runBlocking {
        // 45日離れた2日（別々のまとまりで書き込む）
        val result = importAndDelete(day, day.plusDays(45)) { repository.deleteAllRecords() }
        assertTrue("$result", result is ImportState.Failed && "削除" in result.message)
        assertTrue(db.importedSegmentDao().getBetween(0, Long.MAX_VALUE / 2).isEmpty())
        assertTrue(db.locationDao().getAllLocationsBetween(0, Long.MAX_VALUE).isEmpty())
        assertTrue(db.placeDao().getPlaces().isEmpty())
        assertTrue(db.placeDao().getVisitsSince(0).isEmpty())
        assertTrue(db.timelineSnapshotDao().getDaysByLocalDate(Long.MIN_VALUE, Long.MAX_VALUE).isEmpty())

        // 削除したあとに、もう一度取り込める
        importer.dismiss()
        assertEquals(2, (import(day, day.plusDays(45)) as ImportState.Done).count.days)
    }

    @Test
    fun `取り込みの途中で一部の期間を削除しても、続きを取り込まず、削除しなかった日は残る`() = runBlocking {
        val erased = TimelineDay.of(day, zone)
        val result = importAndDelete(day, day.plusDays(1), day.plusDays(45)) { repository.deleteRecords(erased.start, erased.end + 1) }
        assertTrue("$result", result is ImportState.Failed)
        assertTrue(entries(day).none { it.segment is VisitSegment })
        assertEquals(3, entries(day.plusDays(1)).count { it.segment is VisitSegment })
        assertTrue(entries(day.plusDays(45)).none { it.segment is VisitSegment })
    }

    @Test
    fun `タイムゾーンが変わっても、確かめる画面の日数は実際に取り込む日数と同じ`() = runBlocking {
        import(day)
        record(day.plusDays(1), hour = 5)
        importer.dismiss()
        // ニューヨークの日の区切りで数えると、東京の4月3日は2日・3日に分かれ、4日の朝の記録も3日に入ってしまう
        clock.zoneId = ZoneId.of("America/New_York")
        val preview = preview(day)
        assertEquals(listOf(1, 0, 0, 1), listOf(preview.days, preview.recordedDays, preview.pendingDays, preview.importableDays))
        assertEquals(day to day, preview.first to preview.last)
        importer.import(nameOffline = false)
        val done = withTimeout(20_000) { importer.state.first { it is ImportState.Done } } as ImportState.Done
        assertEquals(preview.importableDays, done.count.days)
        assertEquals(preview.recordedDays, done.count.recordedDays)
    }

    @Test
    fun `取り消すと、取り込んだ分だけが消える`() = runBlocking {
        val recorded = day.plusDays(1)
        record(recorded)
        import(day, day.plusDays(2))
        val named = entries(day).first { it.segment is VisitSegment }.place!!
        repository.renamePlace(named.placeId, "昔の家", PlaceEntity.CATEGORY_NONE)
        assertEquals(2, db.importedSegmentDao().observeSummary().first()?.days)

        importer.dismiss()
        importer.removeAll()
        val removed = withTimeout(20_000) { importer.state.first { it is ImportState.Removed } } as ImportState.Removed
        assertEquals(2, removed.days)
        assertNull(db.importedSegmentDao().observeSummary().first())
        assertEquals("端末で測った位置は残る", 1, db.locationDao().getAllLocationsBetween(0, Long.MAX_VALUE).size)
        assertEquals("名前を付けた場所だけ残る", listOf("昔の家"), db.placeDao().getPlaces().map { it.name })
        assertTrue(db.placeDao().getVisitsSince(0).isEmpty())
        assertEquals("最初の記録は、この端末の記録に戻る", recorded, repository.firstRecordedDate(zone))
        assertTrue(entries(day.plusDays(2)).none { it.segment is VisitSegment })
    }

    @Test
    fun `取り込みを消しても書いたメモは残り、取り込み直すと同じ滞在に付く`() = runBlocking {
        import(day)
        val work = entries(day).filter { it.segment is VisitSegment }[1]
        val range = TimelineDay.of(day, zone)
        db.noteDao().save(
            NoteEntity(
                target = NoteEntity.VISIT, localDate = day.toEpochDay(), startTime = work.segment.startTime, endTime = work.segment.endTime,
                placeId = work.place!!.placeId, label = "会社", text = "初出勤", createdAt = 1, updatedAt = 1
            )
        )
        suspend fun attached() = Notes.attach(
            db.noteDao().observeDay(day.toEpochDay(), range.start, range.end).first(),
            entries(day).map {
                Notes.Segment(if (it.segment is VisitSegment) NoteEntity.VISIT else NoteEntity.TRIP, it.segment.startTime, it.segment.endTime, it.place?.placeId)
            }
        )
        importer.dismiss()
        importer.removeAll()
        withTimeout(20_000) { importer.state.first { it is ImportState.Removed } }
        assertEquals("初出勤", attached().loose.single().text)

        importer.dismiss()
        import(day)
        assertEquals("初出勤", attached().attached.values.single().single().text)
    }

    @Test
    fun `取り込んだだけの場所の座標は、住所や施設名の検索へ送らない`() = runBlocking {
        import(day)
        val places = db.placeDao().getPlaces()
        assertTrue(places.none { PlacePoiNamer.needsLookup(it, clock.now + 10 * 86_400_000L, 0) })
        assertTrue("住所を調べた印がない", places.all { it.geocodeAttemptedAt == null })
        // 頼んだときに調べる対象には入る（自宅・職場と分かった場所は除く）
        assertTrue(db.placeDao().getUnnamedImportedPlaces().all { it.effectiveCategory == PlaceEntity.CATEGORY_NONE })
    }

    @Test
    fun `取り込んだ場所は、場所を開いても種別を直しても、頼むまで住所検索へ送らない`() = runBlocking {
        import(day)
        val home = db.placeDao().getPlaces().first { GeoMath.distance(it.latitude, it.longitude, 35.6000, 139.6000) < 50 }
        val work = db.placeDao().getPlaces().first { it.placeId != home.placeId }
        // 会社の近くには、記録中に調べた住所がある（通信しないので、頼まれなくても使う）
        db.eventGeocodeDao().upsert(
            EventGeocodeEntity(
                eventId = "e", fixTime = 0, latitude = 35.6812, longitude = 139.7671, prefecture = "東京都", city = "千代田区", town = "丸の内",
                geocodeProvider = EventGeocodeEntity.PROVIDER_ANDROID_GEOCODER, generatedAt = 0
            )
        )
        // 場所の詳細を開いたとき・名前を直したときと同じ呼び出し
        geocoder.ensureAddresses(listOf(home, work), PlaceGeocoder.ON_DEMAND_RETRY_INTERVAL_MS)
        repository.renamePlace(home.placeId, null, PlaceEntity.CATEGORY_NONE)
        // 取り込んだ滞在の滞在先を「新しい場所」に直しても、まだ取り込んだだけの場所として扱う
        val stay = entries(day).first { it.segment is VisitSegment }.segment
        val created = repository.createPlaceAt(35.6005, 139.6005, stayStart = stay.startTime)
        assertNotNull(created.importedAt)
        assertNull("この端末の滞在から作る場所は、ふつうの場所", repository.createPlaceAt(35.9, 139.9, stayStart = clock.now).importedAt)
        // 裏の問い合わせがあれば、終わるまで待ってから確かめる
        withTimeout(60_000) { scope.coroutineContext.job.children.forEach { it.join() } }
        assertNotNull("記録中に調べた住所は使う", db.placeDao().getPlace(work.placeId)?.address)
        assertNull("取り込んだ場所は問い合わせない", db.placeDao().getPlace(home.placeId)?.geocodeAttemptedAt)
        assertNull("新しく作った場所も問い合わせない", db.placeDao().getPlace(created.placeId)?.geocodeAttemptedAt)

        // 「住所を調べる」を押したときだけ問い合わせる
        geocoder.lookUpAddress(home)
        assertNotNull(db.placeDao().getPlace(home.placeId)?.geocodeAttemptedAt)
    }

    @Test
    fun `取り込んだ場所にこの端末でも訪れたら、ふつうの場所として扱う`() = runBlocking {
        import(day)
        val work = db.placeDao().getPlaces().first { GeoMath.distance(it.latitude, it.longitude, 35.6812, 139.7671) < 50 }
        val visited = LocalDate.of(2024, 6, 5)
        val start = visited.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        for (i in 0..180) {
            val time = start + i * 60_000L
            db.locationDao().insert(
                LocationEntity(fixTime = time, receivedAt = time, savedAt = time, provider = "GPS", latitude = 35.6812, longitude = 139.7671, accuracy = 10f)
            )
        }
        materializer.catchUp(maxDays = 100)
        assertNull(db.placeDao().getPlace(work.placeId)?.importedAt)
        assertNotNull(db.placeDao().getPlaces().first { it.placeId != work.placeId }.importedAt)
    }

    @Test
    fun `過去の日を取り込んでも、送信の対象になる「変わった日」にはしない`() = runBlocking {
        import(day)
        assertTrue(db.timelineSnapshotDao().getRevisedSince(0).isEmpty())
        assertTrue(db.timelineSnapshotDao().getDaysWithPlacesChangedSince(0).isEmpty())
    }
}
