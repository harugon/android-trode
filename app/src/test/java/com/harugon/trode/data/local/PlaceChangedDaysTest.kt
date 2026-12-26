package com.harugon.trode.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 場所の名前・種類・住所を変えたら、その場所に滞在した日を「変わった日」として拾う（Dropbox の日ごとの JSON の送り直し）
 */
@RunWith(RobolectricTestRunner::class)
class PlaceChangedDaysTest {

    private lateinit var db: AppDatabase
    private val h = 60 * 60 * 1000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    private fun day(n: Long) = TimelineDayEntity(
        dayStart = n * 24 * h, dayEnd = (n + 1) * 24 * h - 1, localDate = n, zoneId = "UTC", builtAt = 0,
        stayMinDurationMs = 0, maxAccuracyM = 0f, smoothing = false
    )

    private fun visit(n: Long, placeId: Long) =
        TimelineItemEntity(dayStart = n * 24 * h, kind = "VISIT", startTime = n * 24 * h + 10 * h, endTime = n * 24 * h + 11 * h, placeId = placeId)

    @Test
    fun `変えた場所に滞在した日だけを、変えた時刻と一緒に返す（作り直し待ちの日は除く）`() = runBlocking {
        val dao = db.placeDao()
        val cafe = dao.insertPlace(PlaceEntity(latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = "カフェ", createdAt = 0, updatedAt = 0))
        val office = dao.insertPlace(PlaceEntity(latitude = 35.1, longitude = 139.1, radiusMeters = 50.0, name = "会社", createdAt = 0, updatedAt = 0))
        val snapshots = db.timelineSnapshotDao()
        snapshots.replaceDay(day(1), listOf(visit(1, cafe)))
        snapshots.replaceDay(day(2), listOf(visit(2, office)))
        snapshots.replaceDay(day(3), listOf(visit(3, cafe), visit(3, office)))
        assertEquals(emptyList<DayRevision>(), snapshots.getDaysWithPlacesChangedSince(0))

        dao.updateCategory(cafe, "CAFE", updatedAt = 500)
        assertEquals(listOf(DayRevision(1, 500), DayRevision(3, 500)), snapshots.getDaysWithPlacesChangedSince(100))
        assertEquals(emptyList<DayRevision>(), snapshots.getDaysWithPlacesChangedSince(500))

        snapshots.markStale(3 * 24 * h + 10 * h, 3 * 24 * h + 11 * h)
        assertEquals(listOf(DayRevision(1, 500)), snapshots.getDaysWithPlacesChangedSince(100))
    }
}
