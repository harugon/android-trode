package com.harugon.trode.diagnostics

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.data.local.PressureSampleEntity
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
 * 気圧の値の保存と記録の削除が重なっても、消した気圧が戻らないことを確かめる
 */
@RunWith(RobolectricTestRunner::class)
class PressureSampleStoreTest {

    private lateinit var db: AppDatabase
    private lateinit var store: PressureSampleStore

    private val minute = 60_000L
    private val boot = 1_700_000_000_000L
    private val now = boot + 120 * minute

    /** 値（[session] はセンサーを登録した時刻。既定は記録を消すよりずっと前に登録したもの） */
    private fun sample(time: Long, hPa: Float = 1000f, session: Long = boot) =
        PressureSampleEntity(time = time, elapsedMs = time - boot, receivedAt = time, pressure = hPa, sampleCount = 10, sessionId = session)

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        store = PressureSampleStore(db.pressureSampleDao(), SystemAppClock)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun all() = db.pressureSampleDao().getBetween(0, Long.MAX_VALUE)

    @Test
    fun `すべて消す前に受け取って保存が遅れた値は、消したあとに保存しない`() = runBlocking {
        store.insert(sample(now - 2 * minute))
        val pending = sample(now - 10_000)

        store.deleteAll(now)

        assertFalse(store.insert(pending))
        assertTrue(all().isEmpty())
    }

    @Test
    fun `範囲を消したあとは、範囲の外の値だけを保存する`() = runBlocking {
        store.insert(sample(now - 30 * minute))
        store.insert(sample(now - 10 * minute))

        store.deleteBetween(now - 40 * minute, now - 20 * minute, now)

        assertFalse(store.insert(sample(now - 25 * minute)))
        assertTrue(store.insert(sample(now - 5 * minute, 999f)))
        assertEquals(listOf(now - 10 * minute, now - 5 * minute), all().map { it.time })
    }

    @Test
    fun `消す前の登録の値は、端末が長く眠ったあとに届いても保存しない`() = runBlocking {
        store.deleteAll(now)
        // 消したあと15分眠っていた端末から、消す前に測った値が届いた（時間で忘れると戻ってしまう）
        assertFalse(store.insert(sample(now - 10_000)))
        // 消す前の登録の値で、消したあとに測ったものは残す
        assertTrue(store.insert(sample(now + 15 * minute)))
        assertEquals(listOf(now + 15 * minute), all().map { it.time })
    }

    @Test
    fun `消したあとに登録した値は、消した範囲の時刻でも保存し、消した範囲を忘れる`() = runBlocking {
        store.deleteBetween(now - 40 * minute, now - 20 * minute, now)
        // 消したあとに登録し直した（端末の時計を戻したなど、時刻が消した範囲に入っても、消す前に測った値ではない）
        val registeredAfter = now + minute

        assertTrue(store.insert(sample(now - 25 * minute, session = registeredAfter)))
        // 消したあとの登録の値が届いたので、それより前の登録の値はもう届かない: 消した範囲を忘れている
        assertTrue(store.insert(sample(now - 30 * minute, 999f)))
        assertEquals(2, all().size)
    }

    @Test
    fun `今日の終わりまでを消しても、消したあとに測った値は保存する`() = runBlocking {
        store.insert(sample(now - 10 * minute))

        store.deleteBetween(now - 60 * minute, now + 600 * minute, now)

        assertFalse(store.insert(sample(now - 10_000)))
        assertTrue(store.insert(sample(now + 15_000)))
        assertEquals(listOf(now + 15_000), all().map { it.time })
    }

    @Test
    fun `消す前に測った通知を含む平均は、平均の時刻が消したあとでも保存しない`() = runBlocking {
        store.deleteBetween(now - 60 * minute, now + 600 * minute, now)

        // 消す5秒前から10秒平均した値（平均の時刻は消したあと）
        assertFalse(store.insert(sample(now + 1_000), measuredFrom = now - 5_000, measuredTo = now + 5_000))
        // 消したあとに測った通知だけの平均は残す
        assertTrue(store.insert(sample(now + 10_000), measuredFrom = now + 5_000, measuredTo = now + 15_000))
        assertEquals(listOf(now + 10_000), all().map { it.time })
    }
}
