package com.harugon.trode.timeline

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * 端末用ファイルの取り込みと検索（ファイルの形は tools/fsq/build_jp_sqlite.py の DDL と同じにする）
 */
@RunWith(RobolectricTestRunner::class)
class FsqPlacesStoreTest {

    private lateinit var context: Context
    private lateinit var work: File
    private lateinit var store: FsqPlacesStore
    private var bundled: FsqDataInfo? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        work = File(context.cacheDir, "fsq-test").apply { deleteRecursively(); mkdirs() }
        File(context.noBackupFilesDir, FsqPlacesStore.FILE_NAME).delete()
        bundled = FsqBundle.info(context.assets)
        store = FsqPlacesStore(context)
    }

    @After
    fun tearDown() {
        runBlocking { store.delete() }
        work.deleteRecursively()
    }

    /** build_jp_sqlite.py が作るのと同じ形の見本ファイル */
    private fun fixture(name: String = "fsq.sqlite", schemaVersion: String = FsqOsPlaces.SCHEMA_VERSION): File {
        val file = File(work, name)
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(
                "CREATE TABLE places (fsq_place_id TEXT PRIMARY KEY, name TEXT NOT NULL, lat REAL NOT NULL, lng REAL NOT NULL, " +
                        "category TEXT, address TEXT, locality TEXT, tel TEXT, website TEXT, date_refreshed TEXT)"
            )
            db.execSQL("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT)")
            db.execSQL("CREATE INDEX places_lat_lng ON places (lat, lng)")
            listOf(
                arrayOf<Any>("a1", "スターバックス 東京駅店", 35.68140, 139.76710, "Dining and Drinking > Café"),
                arrayOf<Any>("a2", "東京駅", 35.68153, 139.76710, "Travel and Transportation > Transport Hub > Rail Station"),
                arrayOf<Any>("far", "皇居外苑", 35.68500, 139.75800, "Landmarks and Outdoors > Park")
            ).forEach {
                db.execSQL("INSERT INTO places (fsq_place_id, name, lat, lng, category) VALUES (?, ?, ?, ?, ?)", it)
            }
            listOf("schema_version" to schemaVersion, "release" to "2026-12-01", "built_at" to "2026-12-12T00:00:00Z", "row_count" to "3")
                .forEach { (k, v) -> db.execSQL("INSERT INTO meta VALUES (?, ?)", arrayOf(k, v)) }
        }
        return file
    }

    @Test
    fun `取り込む前は同梱データだけが使える`() = runBlocking {
        assertEquals(bundled, store.info.value)
        assertEquals(bundled != null, store.queryNearby(35.6812, 139.7671, 100.0) != null)
    }

    @Test
    fun `取り込んだファイルから半径の中の施設を引ける`() = runBlocking {
        val result = store.import(Uri.fromFile(fixture()))

        assertTrue(result is FsqImportResult.Imported)
        assertEquals(FsqDataInfo("2026-12-01", "2026-12-12T00:00:00Z", 3L), store.info.value)
        val rows = store.queryNearby(35.6812, 139.7671, 100.0)!!
        assertEquals(setOf("a1", "a2"), rows.map { it.fsqPlaceId }.toSet())
        val candidates = FsqOsPlaces.toCandidates(rows, 35.6812, 139.7671, 100.0)
        // 駅（約37m）は店（約22m）より遠いが、駅を少し優先するので先に来る
        assertEquals(listOf("東京駅", "スターバックス 東京駅店"), candidates.map { it.name })

        // 作り直しても（アプリの再起動）取り込んだデータが残る
        assertNotNull(FsqPlacesStore(context).info.value)
    }

    @Test
    fun `形の版が違うファイルは取り込まず、前のデータを残す`() = runBlocking {
        store.import(Uri.fromFile(fixture()))

        val result = store.import(Uri.fromFile(fixture(name = "old.sqlite", schemaVersion = "0")))

        assertTrue(result is FsqImportResult.Invalid)
        assertEquals(3L, store.info.value?.rowCount)
        assertEquals(2, store.queryNearby(35.6812, 139.7671, 100.0)?.size)
    }

    @Test
    fun `SQLite でないファイルは取り込まない`() = runBlocking {
        val text = File(work, "not.sqlite").apply { writeText("hello") }

        val result = store.import(Uri.fromFile(text))

        assertTrue(result is FsqImportResult.Invalid)
        assertEquals(bundled, store.info.value)
    }

    @Test
    fun `消すと取り込む前の状態に戻る`() = runBlocking {
        store.import(Uri.fromFile(fixture()))

        store.delete()

        assertEquals(bundled, store.info.value)
        assertEquals(bundled != null, store.queryNearby(35.6812, 139.7671, 100.0) != null)
    }
}
