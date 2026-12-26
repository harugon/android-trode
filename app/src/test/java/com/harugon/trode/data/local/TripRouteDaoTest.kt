package com.harugon.trode.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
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
 * 経路の照合結果: 問い合わせている間に記録を削除しても、削除した移動の結果が戻らない
 */
@RunWith(RobolectricTestRunner::class)
class TripRouteDaoTest {

    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    private suspend fun recordLocation(time: Long) {
        db.locationDao().insert(
            LocationEntity(
                fixTime = time, receivedAt = time, savedAt = time,
                latitude = 35.68, longitude = 139.76, accuracy = 10f, provider = "fused", isAdopted = true
            )
        )
    }

    private fun route(start: Long, end: Long) =
        TripRouteEntity(startTime = start, endTime = end, kind = "TRAIN", names = "山手線", checkedAt = 1)

    @Test
    fun `移動の記録が残っていれば照合結果を保存する`() = runBlocking {
        recordLocation(1_500)

        assertTrue(db.tripRouteDao().insertIfRecorded(route(1_000, 2_000)))
        assertEquals(1, db.tripRouteDao().getOverlapping(0, Long.MAX_VALUE).size)
    }

    @Test
    fun `問い合わせている間に移動の記録が削除されたら、照合結果を保存しない`() = runBlocking {
        recordLocation(1_500)
        // 問い合わせの前は記録がある
        assertTrue(db.tripRouteDao().hasLocationsBetween(1_000, 2_000))

        // 問い合わせている間に、ユーザーがその時間の記録を削除した
        db.locationDao().deleteLocationsBetween(1_000, 2_000)
        db.tripRouteDao().deleteOverlapping(1_000, 2_000)

        assertFalse(db.tripRouteDao().insertIfRecorded(route(1_000, 2_000)))
        assertTrue(db.tripRouteDao().getOverlapping(0, Long.MAX_VALUE).isEmpty())
    }

    @Test
    fun `問い合わせている間に移動の一部の位置だけが削除されたら、照合結果を保存しない`() = runBlocking {
        recordLocation(1_200)
        recordLocation(1_800)
        val dao = db.tripRouteDao()
        val fingerprint = dao.locationFingerprint(1_000, 2_000)

        // 問い合わせている間に、ユーザーが移動の後半だけを削除した（前半の記録は残っている）
        db.locationDao().deleteLocationsBetween(1_500, 2_000)

        assertTrue(dao.hasLocationsBetween(1_000, 2_000))
        assertFalse(dao.locationFingerprint(1_000, 2_000) == fingerprint)
        assertFalse(dao.insertIfRecorded(route(1_000, 2_000), fingerprint = fingerprint))
        assertTrue(dao.getOverlapping(0, Long.MAX_VALUE).isEmpty())
        // 記録が変わっていなければ保存する
        assertTrue(dao.insertIfRecorded(route(1_000, 2_000), fingerprint = dao.locationFingerprint(1_000, 2_000)))
    }

    @Test
    fun `調べ直した結果は前の結果と入れ替える`() = runBlocking {
        recordLocation(1_500)
        val dao = db.tripRouteDao()
        dao.insert(route(1_000, 2_000))
        val old = dao.getOverlapping(0, Long.MAX_VALUE).single()

        assertTrue(dao.insertIfRecorded(route(1_000, 2_000).copy(kind = "ROAD_VEHICLE", names = "国道246号"), replacing = old.routeId))

        assertEquals(listOf("国道246号"), dao.getOverlapping(0, Long.MAX_VALUE).single().nameList)
    }
}
