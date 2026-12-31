package com.harugon.trode.timeline

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.region.InstalledRegion
import com.harugon.trode.region.RegionCatalog
import com.harugon.trode.region.RegionFiles
import com.harugon.trode.region.RegionFixture
import com.harugon.trode.region.RegionPack
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** 自動取得の検索先を、場所のある国で決める */
@RunWith(RobolectricTestRunner::class)
class PoiSourceByCountryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    /** 日本のデータだけを用意しているとき（同梱の一覧には世界の国が入っているので、テストでは固定する） */
    private val store = FsqPlacesStore(context, RegionFiles.None, RegionCatalog(listOf(RegionFixture.JP)))

    @After
    fun tearDown() = runBlocking { store.delete() }

    private fun install(lat: Double, lng: Double) {
        val file = File(context.cacheDir, "by-country.sqlite").apply { delete() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE places (fsq_place_id TEXT PRIMARY KEY, name TEXT, lat REAL, lng REAL, category TEXT)")
            db.execSQL("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT)")
            db.execSQL("INSERT INTO places VALUES ('id', 'Cafe', ?, ?, 'Dining and Drinking > Café')", arrayOf<Any>(lat, lng))
            listOf("schema_version" to FsqOsPlaces.SCHEMA_VERSION, "row_count" to "1")
                .forEach { (k, v) -> db.execSQL("INSERT INTO meta VALUES (?, ?)", arrayOf(k, v)) }
        }
        runBlocking { assertTrue(store.import(Uri.fromFile(file)) is FsqImportResult.Imported) }
    }

    private fun CommuteFixture.sourceAt(lat: Double, lng: Double) = runBlocking {
        PlacePoiNamer(context, db.placeDao(), settings, scope, clock, OverpassClient(clock), store, facilityChooser(store)).sourceFor(lat, lng)
    }

    @Test
    fun `日本は端末内のデータ、データのない国は同意したときだけ OpenStreetMap`() {
        CommuteFixture().use { f ->
            assertNull("データを入れるまで調べない", f.sourceAt(35.68, 139.76))
            assertNull("同意するまで送らない", f.sourceAt(48.8566, 2.3522))

            install(35.68, 139.76)
            assertEquals(PoiSource.FSQ_OS_PLACES, f.sourceAt(35.68, 139.76))
            assertNull(f.sourceAt(48.8566, 2.3522))

            f.settings.setOsmFallback(true)
            assertEquals("日本では送らない", PoiSource.FSQ_OS_PLACES, f.sourceAt(35.68, 139.76))
            assertEquals(PoiSource.OPEN_STREET_MAP, f.sourceAt(48.8566, 2.3522))
        }
    }

    @Test
    fun `自分で作った国のデータを取り込めば、その国では端末の中で探す`() {
        CommuteFixture().use { f ->
            f.settings.setOsmFallback(true)
            install(48.8570, 2.3530)
            assertEquals(PoiSource.FSQ_OS_PLACES, f.sourceAt(48.8566, 2.3522))
            assertEquals("ほかの国は変わらない", PoiSource.OPEN_STREET_MAP, f.sourceAt(52.52, 13.405))
        }
    }

    @Test
    fun `自分で選んだ外の検索先は、どの国でも使う`() {
        CommuteFixture().use { f ->
            f.settings.setPoiSource(PoiSource.OPEN_STREET_MAP)
            assertEquals(PoiSource.OPEN_STREET_MAP, f.sourceAt(35.68, 139.76))
            assertEquals(PoiSource.OPEN_STREET_MAP, f.sourceAt(48.8566, 2.3522))
        }
    }

    @Test
    fun `入れた地域データで引け、自分で取り込んだデータを優先する`() {
        val jp = RegionPack("jp", listOf("JP"), tag = "t", sha256 = "s", size = 1, places = 1, release = "2026-12-17")
        val us = jp.copy(id = "us", countries = listOf("US"))
        val files = listOf(
            InstalledRegion(jp, fsqpFile(File(context.cacheDir, "jp.fsqp"), "東京の店", 35.68, 139.76)),
            InstalledRegion(us, fsqpFile(File(context.cacheDir, "us.fsqp"), "NY Shop", 40.75, -73.99))
        )
        val store = FsqPlacesStore(context, object : RegionFiles { override val installed = files }, RegionCatalog(listOf(jp, us, jp.copy(id = "kr", countries = listOf("KR")))))
        fun names(lat: Double, lng: Double) = runBlocking { store.queryNearby(lat, lng, 100.0)?.map { it.name } }
        fun coverage(country: String, lat: Double, lng: Double) = runBlocking { store.coverage(CountrySpot(country, lng), lat, lng) }
        assertEquals(listOf("東京の店"), names(35.68, 139.76))
        assertEquals(listOf("NY Shop"), names(40.75, -73.99))
        assertEquals(emptyList<String>(), names(48.85, 2.35))
        assertEquals(FsqCoverage.READY, coverage("US", 40.75, -73.99))
        assertEquals(FsqCoverage.NOT_INSTALLED, coverage("KR", 37.5, 127.0))
        assertEquals(FsqCoverage.NO_DATA, coverage("FR", 48.85, 2.35))

        // 地方で分けた国で、場所の地方が分からないとき
        val west = us.copy(id = "us-west", areas = listOf("US-CA"))
        val east = us.copy(id = "us-northeast", areas = listOf("US-NY"))
        fun unsure(lat: Double, lng: Double, vararg packs: RegionPack) = runBlocking {
            val installed = packs.map { InstalledRegion(it, files[1].file) }
            FsqPlacesStore(context, object : RegionFiles { override val installed = installed }, RegionCatalog(listOf(west, east))).coverage(CountrySpot("US", lng), lat, lng)
        }
        assertEquals("1つだけでは、入っているとみなさない", FsqCoverage.NOT_INSTALLED, unsure(32.0, -117.0, west))
        assertEquals("近くに施設があれば調べられる", FsqCoverage.READY, unsure(40.75, -73.99, east))
        assertEquals("全部入れてある", FsqCoverage.READY, unsure(32.0, -117.0, west, east))

        install(35.68, 139.76)
        val both = FsqPlacesStore(context, object : RegionFiles { override val installed = files }, RegionCatalog(emptyList()))
        assertEquals(listOf("Cafe"), runBlocking { both.queryNearby(35.68, 139.76, 100.0)?.map { it.name } })
        assertEquals(listOf("NY Shop"), runBlocking { both.queryNearby(40.75, -73.99, 100.0)?.map { it.name } })
        runBlocking { both.delete() }
    }

    @Test
    fun `日付変更線の近くでは、線の両側の施設を引く`() {
        val fj = RegionPack("fj", listOf("FJ"), tag = "t", sha256 = "s", size = 1, places = 1, release = "2026-12-17")
        val files = listOf(
            InstalledRegion(fj, fsqpFile(File(context.cacheDir, "west.fsqp"), "West Shop", -16.8, 179.9998)),
            InstalledRegion(fj, fsqpFile(File(context.cacheDir, "east.fsqp"), "East Shop", -16.8, -179.9998))
        )
        val store = FsqPlacesStore(context, object : RegionFiles { override val installed = files }, RegionCatalog(listOf(fj)))
        for (lng in listOf(179.9999, -179.9999)) {
            assertEquals(setOf("West Shop", "East Shop"), runBlocking { store.queryNearby(-16.8, lng, 100.0) }?.map { it.name }?.toSet())
        }
    }
}
