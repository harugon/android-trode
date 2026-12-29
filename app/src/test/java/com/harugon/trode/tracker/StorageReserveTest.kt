package com.harugon.trode.tracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** 空き容量がなくなったときのための予備 */
@RunWith(RobolectricTestRunner::class)
class StorageReserveTest {

    @get:Rule
    val folder = TemporaryFolder()

    private var free = Long.MAX_VALUE
    private val file by lazy { File(folder.root, "reserve") }
    private val reserve by lazy { StorageReserve(file) { free } }

    @Test
    fun `空きが十分あるときだけ作り、手放した後も空きが戻れば作り直す`() {
        free = StorageReserve.PREPARE_FREE_BYTES - 1
        reserve.prepare()
        assertFalse(file.exists())
        assertFalse("予備がなければ手放せない", reserve.release())

        free = StorageReserve.PREPARE_FREE_BYTES
        reserve.prepare()
        assertEquals(StorageReserve.SIZE_BYTES, file.length())
        assertTrue(reserve.release())
        assertFalse(file.exists())
        reserve.prepare()
        assertEquals(StorageReserve.SIZE_BYTES, file.length())
    }

    @Test
    fun `途中までしか作れていない予備は作り直す`() {
        file.writeText("途中")
        reserve.prepare()
        assertEquals(StorageReserve.SIZE_BYTES, file.length())
    }
}
