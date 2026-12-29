package com.harugon.trode.tracker

import android.content.Context
import android.database.sqlite.SQLiteDatabaseLockedException
import android.database.sqlite.SQLiteFullException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.data.local.LocationDao
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.time.FakeClock
import kotlinx.coroutines.runBlocking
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
import java.time.LocalDateTime

/**
 * 記録の保存（PersistenceWriter）が、DB に書けない間も記録を失わないことを確かめる
 */
@RunWith(RobolectricTestRunner::class)
class PersistenceWriterTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private val clock = FakeClock.at(LocalDateTime.of(2026, 12, 28, 10, 0))
    private val pending = PendingRecords()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    private fun writer(dao: LocationDao = db.locationDao(), reserve: StorageReserve? = null) =
        PersistenceWriter(dao, db.activityDao(), db.eventGeocodeDao(), pending, reserve, clock)

    private fun location(time: Long, adopted: Boolean = true) = LocationEntity(
        eventId = "event-$time", fixTime = time, receivedAt = time, savedAt = time, latitude = 35.0, longitude = 139.0,
        provider = "FUSED", isAdopted = adopted, rejectReason = if (adopted) null else "WARP"
    )

    private fun activity(time: Long) = ActivityEntity(
        eventId = "event-$time", detectedAt = time, receivedAt = time, savedAt = time, mostType = "STILL", mostConfidence = 90, source = ActivityEntity.SOURCE_AR_UPDATES
    )

    private suspend fun saved() = db.locationDao().getAllLocationsBetween(0, Long.MAX_VALUE)
    private suspend fun savedActivities() = db.activityDao().getActivitiesBetween(0, Long.MAX_VALUE)

    /** 決めた例外で書けなくできる位置の DAO */
    private inner class BreakableDao(var error: () -> Exception? = { null }) : LocationDao by db.locationDao() {
        override suspend fun insertAll(locations: List<LocationEntity>): List<Long> {
            error()?.let { throw it }
            return db.locationDao().insertAll(locations)
        }
    }

    /** DB をこれ以上大きくできなくする（本物の SQLite に「空きがない」と言わせる） */
    private fun limitPages(count: Long) =
        db.openHelper.writableDatabase.query("PRAGMA max_page_count = $count").use { it.moveToFirst() }

    @Test
    fun `書けるときはすぐに書き、行の ID を返す`() = runBlocking {
        val record = writer().persistLocation(location(1))
        assertEquals(SavedRecord.State.SAVED, record.state)
        assertEquals(saved().single().rawId, record.rowId)
        assertNull(pending.failure.value)
    }

    @Test
    fun `DB が本当に満杯の間の記録は待たせ、空きが戻ったら届いた順にすべて書く`() = runBlocking {
        val writer = writer()
        limitPages(1) // 今の大きさより小さい値にすると、今の大きさが上限になる
        val total = 600
        (1..total).forEach { writer.persistLocation(location(it.toLong())) }
        (1..total).forEach { writer.persistActivity(activity(it.toLong())) }

        val failure = pending.failure.value
        assertNotNull("満杯になっている", failure)
        assertTrue("原因は空き容量", failure!!.storageFull)
        assertTrue("すぐ知らせる", failure.shouldReport(clock.millis()))
        assertEquals("書いた分と待っている分で全部", 2 * total, saved().size + savedActivities().size + failure.waiting)
        assertEquals(0, failure.lost)

        limitPages(1_000_000)
        writer.flushPending()
        assertEquals((1L..total).toList(), saved().sortedBy { it.rawId }.map { it.fixTime })
        assertEquals((1L..total).toList(), savedActivities().sortedBy { it.sampleId }.map { it.detectedAt })
        assertNull("元に戻った", pending.failure.value)
    }

    @Test
    fun `空き容量がなければ予備を手放し、待たせずに書き続ける`() = runBlocking {
        val file = File(context.noBackupFilesDir, "reserve").apply { writeText("reserve") }
        val dao = BreakableDao { if (file.exists()) SQLiteFullException() else null }
        val record = writer(dao, StorageReserve(file) { 0L }).persistLocation(location(1))

        assertEquals(SavedRecord.State.SAVED, record.state)
        assertFalse(file.exists())
        assertNull(pending.failure.value)
    }

    @Test
    fun `空き容量のほかの一時的な失敗は、続いたときだけ知らせる`() = runBlocking {
        val dao = BreakableDao { SQLiteDatabaseLockedException() }
        val writer = writer(dao)
        val start = clock.millis()
        assertEquals(SavedRecord.State.WAITING, writer.persistLocation(location(1)).state)
        val failure = pending.failure.value!!
        assertFalse(failure.storageFull)
        assertFalse(failure.shouldReport(start + SaveFailure.REPORT_AFTER_MS - 1))
        assertTrue(failure.shouldReport(start + SaveFailure.REPORT_AFTER_MS))

        dao.error = { null }
        writer.persistLocation(location(2))
        assertEquals(listOf(1L, 2L), saved().map { it.fixTime })
        assertNull(pending.failure.value)
    }

    @Test
    fun `中身の問題で保存できない記録だけを捨て、ほかの記録は書く`() = runBlocking {
        val dao = BreakableDao { SQLiteFullException() }
        val writer = writer(dao)
        writer.persistLocation(location(1).copy(rawId = 7))
        val broken = writer.persistLocation(location(2).copy(rawId = 7)) // 行の ID が重なり、何度書いても失敗する
        dao.error = { null }
        writer.persistLocation(location(3))

        assertTrue(broken.isLost)
        assertEquals(listOf(1L, 3L), saved().map { it.fixTime })
        assertNull(pending.failure.value)
    }

    @Test
    fun `DB が閉じている・処理が打ち切られたときも、記録を捨てずに待たせる`() = runBlocking {
        for (error in listOf(IllegalStateException("closed"), kotlinx.coroutines.CancellationException("stopped"))) {
            db.locationDao().deleteAll()
            val dao = BreakableDao { error }
            val writer = writer(dao)
            val records = (1L..3L).map { writer.persistLocation(location(it)) }
            assertTrue(error.toString(), records.none { it.isLost })
            dao.error = { null }
            writer.persistLocation(location(4))
            assertEquals(listOf(1L, 2L, 3L, 4L), db.locationDao().getAdoptedLocationsBetween(0, 10).map { it.fixTime })
        }
    }

    @Test
    fun `待っている間に採用へ戻した点は、採用として書く`() = runBlocking {
        val dao = BreakableDao { SQLiteFullException() }
        val writer = writer(dao)
        val record = writer.persistLocation(location(1, adopted = false))
        assertTrue(writer.markLocationAdopted(record))
        dao.error = { null }
        writer.flushPending()
        assertTrue(saved().single().isAdopted)
        assertNull(saved().single().rejectReason)

        // 書いた後は、DB の行を直す
        val written = writer.persistLocation(location(2, adopted = false))
        assertTrue(writer.markLocationAdopted(written))
        assertTrue(saved().all { it.isAdopted })
    }

    @Test
    fun `上限を超えたら古いものから捨て、失った件数を数える`() = runBlocking {
        val writer = writer(BreakableDao { SQLiteFullException() })
        val first = writer.persistLocation(location(1))
        pending.exclusive { repeat(PendingRecords.MAX_LOCATIONS) { pending.locations.addLast(SavedRecord(location(it + 10L))) } }
        val last = writer.persistLocation(location(Long.MAX_VALUE))

        assertTrue(first.isLost)
        assertEquals(SavedRecord.State.WAITING, last.state)
        assertEquals(PendingRecords.MAX_LOCATIONS, pending.failure.value!!.waiting)
        assertEquals(2, pending.failure.value!!.lost)
    }
}
