package com.harugon.trode.photos

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.data.local.PhotoOverrideEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** 端末の写真の代わりに、同じ列を持つ表を置き、本物と同じ条件の文で読んで確かめる */
@RunWith(RobolectricTestRunner::class)
class DevicePhotosTest {

    class FakeMedia : ContentProvider() {
        private val db: SQLiteDatabase = SQLiteDatabase.create(null).apply {
            execSQL("CREATE TABLE images (_id INTEGER, datetaken INTEGER, relative_path TEXT)")
            listOf(1 to "DCIM/Camera/", 2 to "Pictures/Screenshots/", 3 to "DCIM/Screenshots/", 4 to "Pictures/screenshots/Trode/", 5 to null, 6 to "Pictures/My Screenshots/").forEach { (id, path) ->
                execSQL("INSERT INTO images VALUES (?, ?, ?)", arrayOf<Any?>(id, id * 10L, path))
            }
        }

        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<String>?, args: Bundle?, signal: android.os.CancellationSignal?): Cursor = db.query(
            "images", projection, args?.getString(ContentResolver.QUERY_ARG_SQL_SELECTION), args?.getStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS),
            null, null, args?.getStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS)?.joinToString(), args?.getInt(ContentResolver.QUERY_ARG_LIMIT)?.toString()
        )
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor? = null
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
    }

    private val context: Application = ApplicationProvider.getApplicationContext()
    private val settings = PhotoSettingsStore(context)
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        shadowOf(context).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES)
        Robolectric.buildContentProvider(FakeMedia::class.java).create(MediaStore.AUTHORITY)
        settings.setEnabled(true)
    }

    @After
    fun tearDown() = db.close()

    private fun shown(): List<Long> = runBlocking {
        DevicePhotos(context, db.photoOverrideDao(), settings).observeLinks(0, 100, listOf(PhotoLinks.Slot(0, 0, 100))).first()
            .values.flatten().map { it.takenAt / 10 }
    }

    @Test
    fun `スクリーンショットは初めは出さず、設定で出せる`() {
        // 置き場所の分からない写真・名前の似たフォルダの写真は残す
        assertEquals(listOf(1L, 5L, 6L), shown())
        settings.setScreenshots(true)
        assertEquals((1L..6L).toList(), shown())
        // 設定はアプリを開き直しても残る
        assertEquals(true, PhotoSettingsStore(context).screenshots.value)
    }

    @Test
    fun `外したスクリーンショットは、出さない設定のままでも戻せる`() = runBlocking {
        val excluded = listOf(1, 2, 3).map { "${MediaStore.Images.Media.EXTERNAL_CONTENT_URI}/$it" }
        excluded.forEach { db.photoOverrideDao().insert(PhotoOverrideEntity(uri = it, kind = PhotoOverrideEntity.KIND_EXCLUDE, createdAt = 0)) }
        val photos = DevicePhotos(context, db.photoOverrideDao(), settings)
        assertEquals(excluded, photos.excludedBetween(0, 100))
        assertEquals(excluded.take(1), photos.excludedBetween(0, 10))
    }
}
