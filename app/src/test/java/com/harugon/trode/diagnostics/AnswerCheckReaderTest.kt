package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.ConfirmationEntity
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.timeline.CommuteFixture
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.placeMatching
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 答え合わせの読み込み（本物の DB） */
@RunWith(RobolectricTestRunner::class)
class AnswerCheckReaderTest {

    private val fixture = CommuteFixture()
    private val db get() = fixture.db

    private val reader = AnswerCheckReader(
        db.locationDao(), db.activityDao(), db.timelineSnapshotDao(), db.confirmationDao(), db.importedSegmentDao(), db.diagnosticsDao(),
        PressureSampleStore(db.pressureSampleDao(), fixture.clock), placeMatching(db, fixture.clock), fixture.settings, fixture.clock
    )

    @After
    fun close() = fixture.close()

    private fun point(time: Long, north: Double, speed: Float) = LocationEntity(
        fixTime = time, receivedAt = time, savedAt = time, latitude = 35.0 + north / 111_320.0, longitude = 139.0,
        accuracy = 10f, speed = speed, provider = LocationEntity.PROVIDER_FUSED
    )

    /** 13日の 9:00〜21:00 は家にいて、18:00 から20分だけ 200m 先まで歩いた */
    private suspend fun saveWalk() {
        val date = fixture.date(13)
        val nine = fixture.at(date, 9)
        val six = fixture.at(date, 18)
        val points = (nine until six step 60_000L).map { point(it, 0.0, 0f) } +
                (0 until 240).map { i -> point(six + i * 5_000L, if (i < 120) i / 120.0 * 200 else (240 - i) / 120.0 * 200, 1.0f) } +
                (six + 20 * 60_000L until fixture.at(date, 21) step 60_000L).map { point(it, 0.0, 0f) }
        db.locationDao().insertAll(points)
    }

    @Test
    fun `散歩を残すようにして増えた移動と、答えとの合い方を出す`() = runBlocking {
        saveWalk()
        val date = fixture.date(13)
        db.confirmationDao().insertAll(
            listOf(
                ConfirmationEntity(target = ConfirmationEntity.TRIP, localDate = date.toEpochDay(), startTime = fixture.at(date, 18), endTime = fixture.at(date, 18, 20), mode = "WALKING", createdAt = 0)
            )
        )
        val progress = mutableListOf<Int>()
        val report = reader.check { progress += it }
        assertEquals("位置のない日は比べない", 1, report.days)
        assertEquals(1, report.answers)
        assertEquals((1..AnswerCheckReader.DAYS).toList(), progress)
        assertEquals("前の判定では消えていた", 0, report.scores.getValue(JudgementVariant.BEFORE).tripsFound)
        val current = report.scores.getValue(JudgementVariant.CURRENT)
        assertEquals(1, current.tripsFound)
        assertEquals(0.9, current.rightModeMs.toDouble() / current.tripMs, 0.1)
        val walk = report.walks.single()
        assertEquals(date, walk.date)
        assertEquals(MovementMode.WALKING, walk.trip.mode)
        assertFalse(report.driftPlaces)
        assertEquals("何も保存しない", 1, db.confirmationDao().getBetween(0, Long.MAX_VALUE).size)
        assertEquals(null, db.timelineSnapshotDao().getDaysByLocalDate(date.toEpochDay(), date.toEpochDay()).firstOrNull())
    }

    @Test
    fun `記録がなければ、比べた日は0日になる`() = runBlocking {
        assertEquals(0, reader.check().days)
    }
}
