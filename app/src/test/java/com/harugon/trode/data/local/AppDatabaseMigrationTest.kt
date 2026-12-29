package com.harugon.trode.data.local

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * DB のマイグレーションを、書き出したスキーマ（app/schemas）から作った旧版の DB で確かめる
 *
 * 位置の記録は取り戻せないので、旧版の記録が残ったまま最新版まで上げられることを確かめる。
 * Room は開くときにマイグレーション後のスキーマをエンティティの定義と照合し、
 * 列・インデックスが1つでも違えば例外を投げるので、手書きの SQL の食い違いもここで見つかる。
 *
 * （Room の MigrationTestHelper は assets からスキーマを読むが、Robolectric は単体テストの
 * assets を読まないため、スキーマの JSON から旧版の DB を直接作る）
 */
@RunWith(RobolectricTestRunner::class)
// アプリの起動の処理が裏で開いている DB を、消したり置き換えたりしないようにする
@Config(application = Application::class)
class AppDatabaseMigrationTest {

    private val dbName = "migration-test.db"
    private lateinit var context: Context
    private var opened: AppDatabase? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(dbName)
    }

    @After
    fun tearDown() {
        opened?.close()
        context.deleteDatabase(dbName)
    }

    /** 書き出したスキーマ（[version].json）のとおりに旧版の DB を作り、[populate] で記録を入れる */
    private fun createDatabase(version: Int, populate: SupportSQLiteDatabase.() -> Unit) {
        val schema = JSONObject(File("schemas/${AppDatabase::class.java.name}/$version.json").readText())
            .getJSONObject("database")
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(version) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    val entities = schema.getJSONArray("entities")
                    for (i in 0 until entities.length()) {
                        val entity = entities.getJSONObject(i)
                        val table = entity.getString("tableName")
                        db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                        val indices = entity.optJSONArray("indices") ?: continue
                        for (j in 0 until indices.length()) {
                            db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                        }
                    }
                    // Room が版の同一性を確かめる room_master_table
                    val setup = schema.getJSONArray("setupQueries")
                    for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        FrameworkSQLiteOpenHelperFactory().create(config).use { it.writableDatabase.populate() }
    }

    /** アプリと同じマイグレーションで最新版まで上げて開く（破壊的マイグレーションには逃がさない） */
    private fun migrateAndOpen(): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(*AppDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
            .also {
                opened = it
                it.openHelper.writableDatabase // ここでマイグレーションとスキーマの照合が走る
            }

    private fun SupportSQLiteDatabase.insertRecords() {
        execSQL(
            "INSERT INTO raw_locations (fixTime, receivedAt, savedAt, latitude, longitude, provider, isMock, shouldSave) " +
                    "VALUES (1000, 1000, 1000, 35.68, 139.76, 'FUSED', 0, 1)"
        )
        execSQL(
            "INSERT INTO activity_events (eventId, detectedAt, receivedAt, savedAt, mostType, mostConfidence, source) " +
                    "VALUES ('e1', 1000, 1000, 1000, 'STILL', 90, 'AR_UPDATES')"
        )
    }

    private fun SupportSQLiteDatabase.insertPlace() {
        execSQL(
            "INSERT INTO places (latitude, longitude, radiusMeters, name, category, autoCategory, createdAt, updatedAt) " +
                    "VALUES (35.68, 139.76, 60, 'いつものカフェ', 'NONE', 'NONE', 1000, 1000)"
        )
        execSQL("INSERT INTO visits (placeId, startTime, endTime, latitude, longitude) VALUES (1, 1000, 2000, 35.68, 139.76)")
    }

    @Test
    fun `v1 の記録・場所・確定した日・手直しを残したまま最新版まで上げ、新しい列は未取得として null にする`() = runBlocking {
        createDatabase(1) {
            insertRecords()
            insertPlace()
            execSQL(
                "INSERT INTO timeline_days (dayStart, dayEnd, localDate, zoneId, engineVersion, builtAt, stayMinDurationMs, maxAccuracyM, smoothing, stale, keepParams) " +
                        "VALUES (0, 86399999, 0, 'UTC', 1, 1000, 300000, 50.0, 1, 0, 0)"
            )
            execSQL("INSERT INTO visit_corrections (startTime, endTime, placeId, openEnd, createdAt) VALUES (1000, 2000, 1, 0, 3000)")
            execSQL("INSERT INTO mode_corrections (startTime, endTime, mode, createdAt) VALUES (2000, 3000, 'WALKING', 3000)")
            execSQL("INSERT INTO rail_decisions (startTime, endTime, accepted, route, createdAt) VALUES (2000, 3000, 1, 'テスト線', 3000)")
            execSQL("INSERT INTO notes (target, localDate, text, tags, createdAt, updatedAt) VALUES ('DAY', 0, 'よい日', '', 3000, 3000)")
        }

        val db = migrateAndOpen()

        val old = db.locationDao().getLatestLocation()!!
        assertEquals(35.68, old.latitude, 1e-9)
        assertNull(old.gnssQzssUsed)
        assertNull(old.gnssElevation)
        assertEquals(1, db.activityDao().getActivitiesBetween(0, 5000).size)
        val place = db.placeDao().getPlaces().single()
        assertEquals("いつものカフェ", place.name)
        assertEquals(1, db.placeDao().getVisitsForPlace(place.placeId).size)
        assertEquals("確定した日は作り直さない", 1, db.timelineSnapshotDao().getDay(0)!!.engineVersion)
        assertEquals(1L, db.timelineSnapshotDao().getVisitCorrections(0, Long.MAX_VALUE).single().placeId)
        assertEquals("WALKING", db.timelineSnapshotDao().getCorrections(0, Long.MAX_VALUE).single().mode)
        assertEquals(RailDecisionEntity.Answer.CORRECT, db.railDecisionDao().observeAll().first().single().answer)

        db.locationDao().insert(old.copy(rawId = 0, fixTime = 2000, gnssQzssUsed = 2, gnssElevation = 47.5f))
        val added = db.locationDao().getLatestLocation()!!
        assertEquals(2, added.gnssQzssUsed)
        assertEquals(47.5f, added.gnssElevation!!, 1e-6f)
    }

    @Test
    fun `v1 から上げると、Android Auto の接続は空で用意され、消す範囲からはみ出す分は残る`() = runBlocking {
        createDatabase(1) { insertRecords() }

        val dao = migrateAndOpen().vehicleKindCorrectionDao()

        assertTrue(dao.getCarLinks(0, Long.MAX_VALUE).isEmpty())
        dao.insertCarLink(CarLinkEntity(startTime = 1000, endTime = 5000))
        dao.insertCarLink(CarLinkEntity(startTime = 8000, endTime = 9000))
        dao.deleteCarLinksBetween(2000, 3000)
        assertEquals(listOf(1000L to 2000L, 3000L to 5000L, 8000L to 9000L), dao.getCarLinks(0, Long.MAX_VALUE).map { it.startTime to it.endTime })
        dao.deleteCarLinksBetween(0, 6000)
        assertEquals(listOf(8000L to 9000L), dao.getCarLinks(0, Long.MAX_VALUE).map { it.startTime to it.endTime })
    }

    @Test
    fun `v1 の1日まとめての確認を、1つずつの「正しい」と分ける`() = runBlocking {
        createDatabase(1) {
            fun mark(id: Int, target: String, date: Int, createdAt: Int) = execSQL(
                "INSERT INTO confirmations (confirmationId, target, localDate, startTime, endTime, placeId, mode, createdAt) VALUES ($id, '$target', $date, $id, $id, NULL, NULL, $createdAt)"
            )
            mark(1, "DAY", 10, 500)
            mark(2, "VISIT", 10, 500)
            mark(3, "TRIP", 10, 500)
            mark(4, "VISIT", 10, 900)
            mark(5, "GAP", 10, 500)
            mark(6, "VISIT", 11, 500)
        }

        val dao = migrateAndOpen().confirmationDao()

        val marks = dao.getBetween(0, 100).associate { it.confirmationId to it.target }
        assertEquals(mapOf(1L to "DAY", 2L to "DAY_VISIT", 3L to "DAY_TRIP", 4L to "VISIT", 5L to "GAP", 6L to "VISIT"), marks)
        dao.deleteForDate(10)
        assertEquals("1日まとめての確認を消しても、1つずつの印は残す", listOf(4L, 5L, 6L), dao.getBetween(0, 100).map { it.confirmationId }.sorted())
    }

    @Test
    fun `v2 の滞在の修正は滞在のまま残り、移動の一部にする修正も残せるようになる`() = runBlocking {
        createDatabase(2) {
            insertPlace()
            execSQL("INSERT INTO visit_corrections (correctionId, startTime, endTime, placeId, openEnd, createdAt) VALUES (5, 1000, 2000, 1, 1, 3000)")
        }

        val dao = migrateAndOpen().timelineSnapshotDao()

        val kept = VisitCorrectionEntity(correctionId = 5, startTime = 1000, endTime = 2000, placeId = 1, openEnd = true, asTrip = false, createdAt = 3000)
        assertEquals(listOf(kept), dao.getVisitCorrections(0, Long.MAX_VALUE))
        dao.insertVisitCorrection(VisitCorrectionEntity(startTime = 4000, endTime = 5000, asTrip = true, createdAt = 6000))
        assertEquals(listOf(false, true), dao.getVisitCorrections(0, Long.MAX_VALUE).map { it.asTrip })
    }

    @Test
    fun `v3 の場所は残り、決められなかった施設の候補を残せるようになる`() = runBlocking {
        createDatabase(3) { insertPlace() }

        val dao = migrateAndOpen().placeDao()

        assertEquals(listOf("いつものカフェ" to null), dao.getPlaces().map { it.name to it.poiHeld })
        dao.updatePoi(1, null, null, null, 2000, held = "[]")
        assertEquals("[]", dao.getPlace(1)!!.poiHeld)
        dao.updatePoi(1, "カフェ", "amenity=cafe", null, 3000)
        assertNull("名前が決まったら候補は消す", dao.getPlace(1)!!.poiHeld)
    }
}
