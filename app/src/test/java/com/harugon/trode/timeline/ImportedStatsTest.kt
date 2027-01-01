package com.harugon.trode.timeline

import org.junit.Assert.assertNull
import com.harugon.trode.ui.StatsViewModel
import com.harugon.trode.importer.ImportedPoints
import com.harugon.trode.importer.ImportedRecord
import com.harugon.trode.importer.ImportedRecords
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 取り込んだ日のある月の統計（本物の DB）。6〜11日は Trode の通勤（1日 10km）、4・5日は Google の 200km ずつ */
@RunWith(RobolectricTestRunner::class)
class ImportedStatsTest {
    private lateinit var f: CommuteFixture

    @Before
    fun setUp() {
        f = CommuteFixture()
        runBlocking {
            val records = listOf(4, 5).flatMap { d ->
                val (start, end) = f.at(f.date(d), 9) to f.at(f.date(d), 12)
                listOf(
                    ImportedRecord.Visit(f.at(f.date(d), 0), start, 33.6, 130.4, null, null),
                    ImportedRecord.Trip(start, end, 200_000.0, "IN_TRAIN"),
                    ImportedRecord.Visit(end, f.at(f.date(d + 1), 0) - 1, 34.7, 135.5, null, null)
                )
            }
            val points = ImportedPoints.Builder().apply {
                for (d in 4..5) { add(f.at(f.date(d), 9), 33.6, 130.4); add(f.at(f.date(d), 12), 34.7, 135.5) }
            }.build()
            f.materializer.importDays(ImportedRecords(records, points), listOf(f.date(4), f.date(5)), f.clock.now, f.materializer.deletionCount())
        }
    }

    @After
    fun tearDown() = f.close()

    @Test
    fun `初めは Trode の記録だけを合計し、切り替えると取り込んだ記録だけを合計する`() = runBlocking<Unit> {
        val trode = f.timeline.periodSummary(StatsPeriod.MONTH, f.date(1), f.date(11))
        assertEquals(RecordSource.TRODE, trode.source)
        assertEquals(60_000.0, trode.total.distanceMeters, 1.0)
        assertEquals(6, trode.recordedDays)
        assertEquals(2, trode.otherDays)
        assertEquals("グラフの日付は詰めない", 11, trode.buckets.size)

        val google = f.timeline.periodSummary(StatsPeriod.MONTH, f.date(1), f.date(11), RecordSource.GOOGLE_TIMELINE)
        assertEquals(400_000.0, google.total.distanceMeters, 1.0)
        assertEquals(2, google.recordedDays)
        assertEquals(6, google.otherDays)
    }

    @Test
    fun `日ごとに、取り込んだ日かが分かる。年間のまとめも片方だけを読む`() = runBlocking<Unit> {
        assertTrue(f.timeline.isImported(f.timeline.resolveDay(f.date(5), f.zone)))
        assertFalse(f.timeline.isImported(f.timeline.resolveDay(f.date(6), f.zone)))

        val year = f.timeline.sourcedDaysForStats(f.date(1), f.date(11), RecordSource.TRODE)
        assertTrue(year.days.single { it.first == f.date(5) }.second.isEmpty())
        assertTrue(year.days.single { it.first == f.date(6) }.second.isNotEmpty())
        assertEquals(2, year.otherDays)
    }

    @Test
    fun `0時をまたいで時刻と手段が続いていても、記録元が違えば移動の距離を足さない`() = runBlocking<Unit> {
        val (d11, d12) = TimelineDay.of(f.date(11), f.zone) to TimelineDay.of(f.date(12), f.zone)
        val own = TripSegment(d11.nextDayStart - 600_000, d11.end, MovementMode.VEHICLE, emptyList(), 5_000.0, 10.0, 20.0)
        f.db.timelineSnapshotDao().insertItems(TimelineSnapshot.toItems(d11.start, listOf(TimelineEntry(own))))
        val arrive = f.at(f.date(12), 1)
        val records = listOf(
            ImportedRecord.Trip(d12.start, arrive, 40_000.0, "IN_PASSENGER_VEHICLE"),
            ImportedRecord.Visit(arrive, d12.end, 34.7, 135.5, null, null)
        )
        val points = ImportedPoints.Builder().apply { add(d12.start, 34.5, 135.3); add(arrive, 34.7, 135.5) }.build()
        f.materializer.importDays(ImportedRecords(records, points), listOf(f.date(12)), f.clock.now, f.materializer.deletionCount())

        val days = f.timeline.daysForStats(f.date(11), f.date(12)).toMap()
        val last = days.getValue(f.date(11)).last().segment as TripSegment
        val first = days.getValue(f.date(12)).first().segment as TripSegment
        assertEquals("時刻は続いている", last.endTime + 1, first.startTime)
        assertEquals("手段も同じ", last.mode, first.mode)

        val stats = StatsViewModel(f.timeline, f.clock)
        assertNull(stats.wholeDistance(d11, last))
        assertNull(stats.wholeDistance(d12, first))
    }
}
