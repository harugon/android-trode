package com.harugon.trode.timeline

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.data.local.StepSampleEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 判定に使う歩数を DB から読む処理（StepEvidence.load）のテスト
 *
 * 歩数は増えたときにしか残らないので、読む範囲の前と後の値も読み、範囲の端の時間帯も確かめられることを確かめる。
 */
@RunWith(RobolectricTestRunner::class)
class StepEvidenceLoadTest {

    private val minute = 60_000L
    private val bootAt = 1_700_000_000_000L
    private val t0 = bootAt + 60 * minute

    private lateinit var db: AppDatabase

    private fun sample(time: Long, steps: Long, session: Long = 1) =
        StepSampleEntity(time = time, elapsedMs = time - bootAt, receivedAt = time, steps = steps, sessionId = session)

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `読む範囲の前と後の値も読み、範囲の端の時間帯を数えられる`() = runBlocking {
        val dao = db.diagnosticsDao()
        // 範囲の前に歩き終わり、範囲の後（翌朝）まで歩かなかった（翌朝の値は歩き出しの数歩）
        dao.insertStepSample(sample(t0, 1000))
        dao.insertStepSample(sample(t0 + 8 * 60 * minute, 1003))

        val evidence = StepEvidence.load(dao, t0 + 60 * minute, t0 + 3 * 60 * minute)

        assertNotNull(evidence)
        assertEquals(0.0, evidence!!.countedSteps(t0 + 170 * minute, t0 + 175 * minute)!!, 0.001)
    }
}
