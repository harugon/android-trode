package com.harugon.trode.diagnostics

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.data.local.EditHistoryEntity
import com.harugon.trode.data.local.TimelineDayEntity
import com.harugon.trode.data.local.TimelineItemEntity
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.RecordingEventEntity
import com.harugon.trode.data.local.VisitEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * 不具合の報告に入れる DB: 期間の行だけを残し、参照されない場所や決まりのない表の中身は入れない
 */
@RunWith(RobolectricTestRunner::class)
// アプリの起動の処理が裏で開いている DB を、消したり置き換えたりしないようにする
@Config(application = Application::class)
class DebugDatabaseExtractTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private val name = "debug_extract_test.db"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(name)
        db = Room.databaseBuilder(context, AppDatabase::class.java, name).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        db.close()
        context.deleteDatabase(name)
    }

    private fun snapshot(): File {
        val file = File(context.cacheDir, "extract.db").apply { delete() }
        db.openHelper.writableDatabase.execSQL("VACUUM INTO ?", arrayOf<Any>(file.absolutePath))
        return file
    }

    private fun location(t: Long) = LocationEntity(fixTime = t, receivedAt = t, savedAt = t, latitude = 35.68, longitude = 139.76, provider = "GPS")

    @Test
    fun `記録の DB のすべての表に、期間で絞る決まりがある（表を足したら決まりも足す）`() {
        val file = snapshot()
        val tables = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { d ->
            d.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'", null).use { c ->
                buildList { while (c.moveToNext()) add(c.getString(0)) }
            }
        } - setOf("room_master_table", "android_metadata")
        val ruled = DebugDatabaseExtract.RULES.map { it.first }.toSet()
        assertEquals("決まりのない表", emptySet<String>(), tables.toSet() - ruled)
    }

    @Test
    fun `前後の余白にかかった日の区間は、余白の外のものを入れない（その場所も入れない）`() = runBlocking {
        val h = 60 * 60 * 1000L
        fun place(name: String) = runBlocking {
            db.placeDao().insertPlace(PlaceEntity(latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = name, createdAt = 0, updatedAt = 0))
        }
        val morningBefore = place("前日の朝の場所")
        val evening = place("前日の夜の場所")
        val afternoonAfter = place("翌日の昼の場所")
        fun day(start: Long) = TimelineDayEntity(
            // 隣の日とは重ならない区切り（DAO は境目が接しても重なりとみなす）
            dayStart = start, dayEnd = start + 24 * h - 1, localDate = start / (24 * h), zoneId = "UTC", builtAt = 0,
            stayMinDurationMs = 0, maxAccuracyM = 0f, smoothing = false
        )
        fun visit(dayStart: Long, start: Long, placeId: Long?) =
            TimelineItemEntity(dayStart = dayStart, kind = "VISIT", startTime = start, endTime = start + h, placeId = placeId)
        // 選んだ日は 24h〜48h。前後6時間の余白を入れて 18h〜54h を残す
        listOf(day(0), day(24 * h), day(48 * h)).forEach { d ->
            db.timelineSnapshotDao().replaceDay(
                d,
                when (d.dayStart) {
                    0L -> listOf(visit(0, 8 * h, morningBefore), visit(0, 19 * h, evening))
                    24 * h -> listOf(visit(24 * h, 32 * h, evening))
                    else -> listOf(visit(48 * h, 51 * h, null), visit(48 * h, 64 * h, afternoonAfter))
                }
            )
        }
        db.editHistoryDao().insert(EditHistoryEntity(kind = "RENAME", summary = "前の名前", payload = "{}", createdAt = 30 * h))

        val file = snapshot()
        val counts = DebugDatabaseExtract.keepRange(file, from = 18 * h, to = 54 * h)

        SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { d ->
            val starts = d.rawQuery("SELECT startTime FROM timeline_items ORDER BY startTime", null).use { c ->
                buildList { while (c.moveToNext()) add(c.getLong(0) / h) }
            }
            assertEquals("前日8時と翌日16時の滞在は入れない", listOf(19L, 32L, 51L), starts)
            val names = d.rawQuery("SELECT name FROM places", null).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
            assertEquals(listOf("前日の夜の場所"), names)
        }
        assertEquals("編集の履歴は入れない", 0L, counts["edit_history"])
        file.delete()
        Unit
    }

    @Test
    fun `作り直し待ちの日（場所を消した直後など）の区間は、座標が残っていても入れない`() = runBlocking {
        val h = 60 * 60 * 1000L
        val gone = db.placeDao().insertPlace(PlaceEntity(latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = "消した場所", createdAt = 0, updatedAt = 0))
        val day = TimelineDayEntity(
            dayStart = 0, dayEnd = 24 * h - 1, localDate = 0, zoneId = "UTC", builtAt = 0,
            stayMinDurationMs = 0, maxAccuracyM = 0f, smoothing = false
        )
        db.timelineSnapshotDao().replaceDay(
            day, listOf(TimelineItemEntity(dayStart = 0, kind = "VISIT", startTime = 10 * h, endTime = 11 * h, placeId = gone, latitude = 35.0, longitude = 139.0))
        )
        // 場所を消すと、その日は作り直し待ちになる（作り直すまで、区間に座標が残る）
        db.timelineSnapshotDao().markStale(10 * h, 11 * h)

        val file = snapshot()
        val counts = DebugDatabaseExtract.keepRange(file, from = 0, to = 24 * h)
        assertEquals(0L, counts["timeline_items"])
        assertEquals(0L, counts["timeline_days"])
        assertEquals(0L, counts["places"])
        file.delete()
        Unit
    }

    @Test
    fun `期間の行だけを残し、残った滞在が参照しない場所は入れない`() = runBlocking {
        listOf(500L, 1_000L, 1_500L, 2_500L).forEach { db.locationDao().insert(location(it)) }
        val used = db.placeDao().insertPlace(PlaceEntity(latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = "期間の場所", createdAt = 0, updatedAt = 0))
        val other = db.placeDao().insertPlace(PlaceEntity(latitude = 34.0, longitude = 135.0, radiusMeters = 50.0, name = "ほかの日の場所", createdAt = 0, updatedAt = 0))
        db.placeDao().insertVisits(
            listOf(
                VisitEntity(placeId = used, startTime = 900L, endTime = 1_100L, latitude = 35.0, longitude = 139.0),
                VisitEntity(placeId = other, startTime = 3_000L, endTime = 4_000L, latitude = 34.0, longitude = 135.0)
            )
        )
        db.diagnosticsDao().insertEvent(RecordingEventEntity(time = 1_200L, type = "START", detail = null))
        db.diagnosticsDao().insertEvent(RecordingEventEntity(time = 9_000L, type = "STOP", detail = null))

        val file = snapshot()
        val counts = DebugDatabaseExtract.keepRange(file, from = 1_000L, to = 2_000L)

        assertEquals(2L, counts["raw_locations"])
        assertEquals(1L, counts["visits"])
        assertEquals(1L, counts["places"])
        assertEquals(1L, counts["recording_events"])
        SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { d ->
            d.rawQuery("SELECT name FROM places", null).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("期間の場所", c.getString(0))
            }
            d.rawQuery("SELECT fixTime FROM raw_locations ORDER BY fixTime", null).use { c ->
                val times = buildList { while (c.moveToNext()) add(c.getLong(0)) }
                assertEquals(listOf(1_000L, 1_500L), times)
            }
        }
        // 元の DB はそのまま
        assertEquals(4, db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM raw_locations").use { c -> c.moveToFirst(); c.getInt(0) })
        file.delete()
        Unit
    }
}
