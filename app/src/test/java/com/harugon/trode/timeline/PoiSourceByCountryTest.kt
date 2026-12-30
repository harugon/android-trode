package com.harugon.trode.timeline

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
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
    private val store = FsqPlacesStore(context)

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
}
