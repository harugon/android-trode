package com.harugon.trode.data.local

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.backup.BackupFormat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 端末の DB がアプリより新しい版（新しい版のあとに古い版を上書きで入れた）なら、本当の DB を開かないこと
 *
 * Room は下げるマイグレーションがないと「A migration from 15 to 14 was required but not found」で落ちる。
 */
@RunWith(RobolectricTestRunner::class)
// アプリの起動の処理が裏で開いている DB を、消したり置き換えたりしないようにする
@Config(application = Application::class)
class DatabaseGateTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(BackupFormat.DATABASE_NAME)
        DatabaseGate.resetForTest()
    }

    @After
    fun tearDown() {
        context.deleteDatabase(BackupFormat.DATABASE_NAME)
        DatabaseGate.resetForTest()
    }

    /** 本当の DB の場所に、[version] の版の DB を作る（WAL で、Room と同じように） */
    private fun createDatabase(version: Int) {
        val file = context.getDatabasePath(BackupFormat.DATABASE_NAME).apply { parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.enableWriteAheadLogging()
            db.execSQL("CREATE TABLE t (id INTEGER PRIMARY KEY)")
            db.version = version
        }
    }

    @Test
    fun `DB がまだなければ開いてよい`() {
        assertNull(DatabaseGate.block(context))
    }

    @Test
    fun `同じ版の DB なら開いてよい`() {
        createDatabase(AppDatabase.VERSION)
        assertNull(DatabaseGate.block(context))
    }

    @Test
    fun `古い版の DB なら開いてよい（Room が上げる）`() {
        createDatabase(AppDatabase.VERSION - 1)
        assertNull(DatabaseGate.block(context))
    }

    @Test
    fun `新しい版の DB なら開かない`() {
        createDatabase(AppDatabase.VERSION + 1)
        assertEquals(
            DatabaseGate.Block.NewerThanApp(storedVersion = AppDatabase.VERSION + 1, appVersion = AppDatabase.VERSION),
            DatabaseGate.block(context)
        )
    }

    @Test
    fun `版を読んでも DB を変えない`() {
        createDatabase(AppDatabase.VERSION + 1)
        DatabaseGate.block(context)
        val file = context.getDatabasePath(BackupFormat.DATABASE_NAME)
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            assertEquals(AppDatabase.VERSION + 1, db.version)
            db.rawQuery("PRAGMA journal_mode", null).use { c ->
                c.moveToFirst()
                assertEquals("wal", c.getString(0).lowercase())
            }
        }
    }

    @Test
    fun `壊れたファイルなら Room に任せる`() {
        val file = context.getDatabasePath(BackupFormat.DATABASE_NAME).apply { parentFile?.mkdirs() }
        file.writeText("not a database")
        assertFalse(DatabaseGate.isBlocked(context))
    }
}
