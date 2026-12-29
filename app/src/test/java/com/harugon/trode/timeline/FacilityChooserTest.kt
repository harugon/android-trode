package com.harugon.trode.timeline

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.ExternalPlaceRef
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.TimelineDayEntity
import com.harugon.trode.data.local.TimelineItemEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.diagnostics.QualityKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** 自動の施設名を付けるか、決めずに住所で表示するか */
@RunWith(RobolectricTestRunner::class)
class FacilityChooserTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val stores = mutableListOf<FsqPlacesStore>()

    @After
    fun tearDown() = runBlocking { stores.forEach { it.delete() } }

    private fun facility(name: String, meters: Double, type: String = "fsq:dining_and_drinking/cafe") =
        PoiCandidate(name = name, type = type, latitude = 35.0, longitude = 139.0, distanceM = meters)

    /** 付けた名前（決めなければ null） */
    private fun named(vararg facilities: PoiCandidate, crowded: Boolean = false): String? = runBlocking {
        (FacilityChooser.choose(facilities.toList()) { crowded } as? FacilityChoice.Named)?.facility?.name
    }

    @Test
    fun `近くに1軒だけ、またはほかがはっきり遠ければ名前を付ける`() {
        assertEquals("カフェ見本", named(facility("カフェ見本", 30.0)))
        assertEquals("カフェ見本", named(facility("カフェ見本", 10.0), facility("書店見本", 31.0)))
    }

    @Test
    fun `似た距離に別の施設があれば決めない`() {
        assertNull(named(facility("カフェ見本", 8.0), facility("書店見本", 12.0)))
        assertNull(named(facility("カフェ見本", 10.0), facility("書店見本", 29.0)))
        assertNull("離れたところどうしは、距離の差が同じでも見分けにくい", named(facility("カフェ見本", 30.0), facility("書店見本", 40.0)))
        assertNull("別の支店は別の施設", named(facility("見本カフェ 駅前店", 8.0), facility("見本カフェ 本町店", 12.0)))
        assertNull("一番近くではない施設が並んでいても、近いほうと比べる", named(facility("カフェ見本", 8.0), facility("カフェ見本 本店", 9.0), facility("書店見本", 12.0)))
    }

    @Test
    fun `同じ施設が別の名前で2つ入っていても、競っているとはみなさない`() {
        assertEquals("見本カフェ", named(facility("見本カフェ", 8.0), facility("見本カフェ　駅前店", 12.0)))
        assertEquals("ＡＢＣ-Mart", named(facility("ＡＢＣ-Mart", 8.0), facility("abc mart 見本店", 9.0)))
        assertEquals("名前が同じなら、種類が違っても付く名前は同じ", "見本モール", named(facility("見本モール", 8.0, "fsq:retail"), facility("見本 モール", 9.0, "fsq:unknown")))
    }

    @Test
    fun `名前の一部が同じだけの別の施設とは、競っているとみなす`() {
        val market = facility("見本スーパー", 8.0, "fsq:retail/supermarket")
        assertNull(named(market, facility("見本スーパー銀行", 12.0, "fsq:business/bank")))
        assertNull("支店名が付いていても、種類が違えば別の施設", named(market, facility("見本スーパー薬局 本町店", 12.0, "fsq:retail/pharmacy")))
        assertNull("種類が同じでも、支店名でなければ別の施設", named(market, facility("見本スーパー別館", 12.0, "fsq:retail/supermarket")))
        assertNull("種類の分からないものどうしは、同じとみなさない", named(facility("見本", 8.0, "openpoi:unknown"), facility("見本酒店", 12.0, "openpoi:unknown")))
        assertNull("前に別の言葉が付いたもの", named(facility("カフェ", 8.0), facility("見本カフェ", 12.0)))
    }

    @Test
    fun `店の集まる場所では、はっきり近くても決めない`() {
        assertNull(named(facility("カフェ見本", 2.0), facility("書店見本", 55.0), crowded = true))
        runBlocking {
            assertEquals(FacilityChoice.None, FacilityChooser.choose(emptyList()) { true })
            val held = FacilityChooser.choose(listOf(facility("カフェ見本", 2.0))) { true }
            assertEquals(listOf("カフェ見本"), (held as FacilityChoice.Held).facilities.map { it.name })
        }
    }

    @Test
    fun `駅が一番なら、店の集まる場所でも駅名を付ける`() {
        for (type in listOf("fsq:travel_and_transportation/transport_hub/rail_station", "openpoi:station", "railway=station", "public_transport=station")) {
            assertEquals(type, "見本駅", named(facility("見本駅", 20.0, type), facility("カフェ見本", 15.0), crowded = true))
        }
        assertNull("駅ではない施設", named(facility("見本ガソリンスタンド", 20.0, "fsq:travel_and_transportation/gas_station"), crowded = true))
    }

    @Test
    fun `決めなかったときの候補は、名前のないままの場所からだけ、保存したとおりに読む`() {
        val saved = listOf(facility("カフェ見本", 8.0, "openpoi:cafe").copy(attribution = "{}", externalId = "jff/1,2"), facility("書店見本", 30.0, "shop=books").copy(isArea = true, wikidata = "Q1"))
        val place = PlaceEntity(latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, poiHeld = FacilityChooser.encode(saved), createdAt = 0, updatedAt = 0)
        fun held(place: PlaceEntity) = FacilityChooser.heldFacilities(place)
        assertEquals(saved.map { it.copy(isHeld = true) }, held(place))
        assertEquals(listOf(PoiSource.OPEN_POI, PoiSource.OPEN_STREET_MAP), held(place).map { PoiSource.ofType(it.type) })
        val none = emptyList<PoiCandidate>()
        assertEquals("候補がない", none, held(place.copy(poiHeld = null)))
        assertEquals("読めない", none, held(place.copy(poiHeld = "{")))
        assertEquals("自分で名前を付けた", none, held(place.copy(name = "行きつけ")))
        assertEquals("施設名が付いている", none, held(place.copy(poiName = "カフェ")))
        assertEquals("自動の施設名を断った", none, held(place.copy(poiDismissedAt = 1)))
        assertEquals("自宅", none, held(place.copy(autoCategory = PlaceEntity.CATEGORY_HOME)))
        assertEquals("取り込んだだけ", none, held(place.copy(importedAt = 1)))
    }

    /** 端末内の施設データに、緯度 36.0 から北へ [facilities]（名前と距離）を入れる */
    private fun store(vararg facilities: Pair<String, Double>): FsqPlacesStore {
        val file = File(context.cacheDir, "facilities.sqlite").apply { delete() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE places (fsq_place_id TEXT PRIMARY KEY, name TEXT, lat REAL, lng REAL, category TEXT)")
            db.execSQL("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT)")
            facilities.forEachIndexed { i, (name, meters) ->
                db.execSQL("INSERT INTO places VALUES (?, ?, ?, 139.0, 'Dining and Drinking > Café')", arrayOf<Any>("id$i", name, 36.0 + meters / 111_320))
            }
            listOf("schema_version" to FsqOsPlaces.SCHEMA_VERSION, "release" to "2026-12-01", "built_at" to "2026-12-12T00:00:00Z", "row_count" to "${facilities.size}")
                .forEach { (k, v) -> db.execSQL("INSERT INTO meta VALUES (?, ?)", arrayOf(k, v)) }
        }
        return FsqPlacesStore(context).also { stores += it; runBlocking { assertTrue(it.import(Uri.fromFile(file)) is FsqImportResult.Imported) } }
    }

    /** 昼（[hour] 時から1時間）に滞在した、まだ名前のない場所 3 を作る */
    private suspend fun CommuteFixture.stayAtUnnamed(hour: Int = 12, minutes: Int = 60) {
        val date = date(12)
        val day = TimelineDay.of(date, zone)
        db.placeDao().insertPlace(PlaceEntity(placeId = 3, latitude = 36.0, longitude = 139.0, radiusMeters = 60.0, addressShort = "見本市見本町", createdAt = 0, updatedAt = 0))
        val start = at(date, hour)
        val end = start + minutes * 60_000L
        db.timelineSnapshotDao().replaceDay(
            TimelineDayEntity(day.start, day.end, date.toEpochDay(), zone.id, builtAt = 0, stayMinDurationMs = 300_000, maxAccuracyM = 50f, smoothing = true),
            listOf(TimelineItemEntity(
                dayStart = day.start, kind = TimelineItemEntity.KIND_VISIT, startTime = start, endTime = end,
                placeId = 3, latitude = 36.0, longitude = 139.0, radiusMeters = 50.0
            ))
        )
        db.placeDao().replaceVisits(day.start, day.end, listOf(VisitEntity(placeId = 3, startTime = start, endTime = end, latitude = 36.0, longitude = 139.0)))
    }

    /** 場所 3 の施設名を自動で調べる */
    private suspend fun CommuteFixture.lookUp(store: FsqPlacesStore): PlaceEntity {
        settings.setPoiLookupEnabled(true)
        PlacePoiNamer(context, db.placeDao(), settings, scope, clock, OverpassClient(clock), store, facilityChooser(store)).ensurePoiNames(listOf(db.placeDao().getPlace(3)!!))
        return withTimeout(20_000) {
            var place = db.placeDao().getPlace(3)!!
            while (place.poiAttemptedAt == null) { delay(20); place = db.placeDao().getPlace(3)!! }
            place
        }
    }

    private suspend fun CommuteFixture.placeIssues() =
        quality.report(date(12), 1, zone)[date(12)].orEmpty().filter { it.kind == QualityKind.PLACE && it.placeId == 3L }

    @Test
    fun `決められない場所は住所で表示し、近くの施設を挙げて確かめる`() = runBlocking {
        val store = store("カフェ見本" to 8.0, "書店見本" to 12.0, "薬局見本" to 20.0)
        CommuteFixture().use { f ->
            f.stayAtUnnamed()
            assertTrue("まだ調べていない間は聞かない", f.placeIssues().isEmpty())

            val place = f.lookUp(store)
            assertNull(place.poiName)
            assertEquals("見本市見本町", place.displayName)
            assertFalse("すぐには調べ直さない", PlacePoiNamer.needsLookup(place, f.clock.millis()))
            assertEquals(
                listOf("近くに「カフェ見本」「書店見本」などがあり、どこにいたかを自動では決めませんでした。行っていれば選んでください"),
                f.placeIssues().map { it.reason }
            )
            assertEquals(listOf("カフェ見本", "書店見本", "薬局見本"), FacilityChooser.heldFacilities(place).map { it.name })

            f.settings.setPoiLookupEnabled(false)
            assertTrue("自動取得をオフにしたら聞かない", f.placeIssues().isEmpty())
        }
    }

    @Test
    fun `端末内のデータがなくても、外の検索先で決められなかった候補を挙げ、選ぶとその出どころで残す`() = runBlocking {
        CommuteFixture().use { f ->
            f.stayAtUnnamed()
            f.settings.setPoiLookupEnabled(true)
            fun shop(name: String, category: String, meters: Double) = PoiCandidate(
                name, "openpoi:$category", 36.0 + meters / 111_320, 139.0, meters, attribution = """{"licenses":["CC0"]}""", externalId = "jff/36.0,139.0"
            )
            val saved = listOf(shop("カフェ見本", "cafe", 8.0), shop("書店見本", "book_store", 12.0))
            f.db.placeDao().updatePoi(3, null, null, null, f.clock.millis(), FacilityChooser.encode(saved))

            assertEquals(
                listOf("近くに「カフェ見本」「書店見本」があり、どこにいたかを自動では決めませんでした。行っていれば選んでください"),
                f.placeIssues().map { it.reason }
            )
            val choices = f.timeline.nearbyFacilities(36.0, 139.0, placeId = 3)
            assertEquals(listOf("カフェ見本", "書店見本"), choices.map { it.name })

            val (cafe, _) = f.timeline.placeForFacility(36.0, 139.0, 0, choices[0])
            assertEquals(ExternalPlaceRef("openpoi", "jff/36.0,139.0", """{"licenses":["CC0"]}""", "openpoi:cafe"), cafe.externalPlace)
            val (books, _) = f.timeline.placeForFacility(36.0, 139.0, 0, choices[1])
            assertEquals("座標が同じでも、名前の違う施設は別の場所にする", "書店見本", books.name)
        }
    }

    @Test
    fun `はっきり近い施設が1つなら、今までどおり名前を付けて聞かない`() = runBlocking {
        val store = store("カフェ見本" to 8.0, "書店見本" to 55.0)
        CommuteFixture().use { f ->
            f.stayAtUnnamed()
            assertEquals("カフェ見本", f.lookUp(store).poiName)
            assertTrue(f.placeIssues().isEmpty())
        }
    }

    @Test
    fun `夜に過ごした場所では、自宅かもしれないので聞かない`() = runBlocking {
        val store = store("カフェ見本" to 8.0, "書店見本" to 12.0)
        CommuteFixture().use { f ->
            f.stayAtUnnamed(hour = 1, minutes = 180)
            assertNull(f.lookUp(store).poiName)
            assertTrue(f.placeIssues().isEmpty())
        }
    }
}
