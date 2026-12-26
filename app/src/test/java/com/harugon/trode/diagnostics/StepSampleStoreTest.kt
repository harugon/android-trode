package com.harugon.trode.diagnostics

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.data.local.StepSampleEntity
import com.harugon.trode.time.SystemAppClock
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 歩数の値の保存と記録の削除が重なっても、消した歩数が戻らないことを確かめる
 */
@RunWith(RobolectricTestRunner::class)
class StepSampleStoreTest {

    private val clock = SystemAppClock

    private lateinit var db: AppDatabase
    private lateinit var store: StepSampleStore

    private val minute = 60_000L
    private val boot = 1_700_000_000_000L
    private val now = boot + 120 * minute

    private fun sample(time: Long, steps: Long, session: Long = 1) =
        StepSampleEntity(time = time, elapsedMs = time - boot, receivedAt = time, steps = steps, sessionId = session)

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        store = StepSampleStore(db.diagnosticsDao(), clock)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun all() = db.diagnosticsDao().getStepSamplesBetween(0, Long.MAX_VALUE)

    @Test
    fun `すべて消す前に受け取って保存が遅れた値は、消したあとに保存しない`() = runBlocking {
        store.insert(sample(now - 2 * minute, 1000), now)
        // 歩き終わりを待って保存する値（消す前に数えた歩数）
        val pending = sample(now - 10_000, 1020)

        store.deleteAll(now)

        assertFalse(store.insert(pending, now))
        assertTrue(all().isEmpty())
        // 消したあとに歩いた分は残す
        assertTrue(store.insert(sample(now + minute, 1050), now + minute))
        assertEquals(listOf(1050L), all().map { it.steps })
    }

    @Test
    fun `範囲を消したあとに届いた、その範囲の値は保存しない`() = runBlocking {
        store.insert(sample(now - 60 * minute, 1000), now - 60 * minute)

        store.deleteBetween(now - 30 * minute, now + 60 * minute, now)

        // センサーがまとめて届けた、消す前の時刻の値
        assertFalse(store.insert(sample(now - minute, 1300), now + 10_000))
        assertTrue(store.insert(sample(now + minute, 1310), now + minute))
        val intervals = StepCounts.intervals(all())
        assertEquals("消す前の値（1000）と消したあとの値（1310）の差分を数えない", 0L, intervals.sumOf { it.steps })
    }

    @Test
    fun `範囲の直前の値が保存待ちのまま消しても、その値と範囲の後の値の差分を数えない`() = runBlocking {
        // 範囲の直前に受け取って、まだ保存していない値（DB にはまだない）
        val pending = sample(now - 31 * minute, 1000)

        store.deleteBetween(now - 30 * minute, now, now)

        // 消し終えてから保存される。範囲の外の時刻なので保存する
        assertTrue(store.insert(pending, now + 1_000))
        assertTrue(store.insert(sample(now + minute, 1300), now + minute))
        val intervals = StepCounts.intervals(all())
        assertEquals("消した範囲の歩数（1000→1300 の差分）を数え直さない", 0L, intervals.sumOf { it.steps })
    }

    @Test
    fun `過去の日を消したとき、前の値がなければ境目の印は置かない`() = runBlocking {
        store.deleteBetween(now - 48 * 60 * minute, now - 24 * 60 * minute, now)

        assertTrue(all().isEmpty())
    }

    @Test
    fun `過去の日を消しても、今の記録の保存は止めない`() = runBlocking {
        store.deleteBetween(now - 48 * 60 * minute, now - 24 * 60 * minute, now)

        assertTrue(store.insert(sample(now, 1000), now))
    }

    @Test
    fun `消した範囲は、覚えておく時間を過ぎれば次に消さなくても忘れる`() = runBlocking {
        store.deleteBetween(now - 30 * minute, now, now)

        assertFalse(store.insert(sample(now - minute, 1000), now + 9 * minute))
        // 11分後に届いた、消した範囲の時刻の値（時刻を直した値など）は拒まない
        assertTrue(store.insert(sample(now - minute, 1000), now + 11 * minute))
    }
}
