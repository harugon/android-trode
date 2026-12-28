package com.harugon.trode.ui

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

/**
 * 編集を保存できなかったときに、落とさずに「再試行」できるお知らせにする
 */
@RunWith(RobolectricTestRunner::class)
class EditNoticeTest {

    @Test
    fun `書き込みに失敗したら、同じ内容でやり直せるお知らせを出す`() = runBlocking {
        val notices = MutableSharedFlow<EditNotice>(replay = 4)
        var retried = 0

        val result = notices.guardEdit(retry = { retried++ }) { throw IOException("No space left on device") }

        assertTrue(result.isFailure)
        val notice = notices.replayCache.single()
        assertTrue(notice.message.contains("保存できませんでした"))
        assertEquals("再試行", notice.actionLabel)
        notice.perform { fail("取り消しではない") }
        assertEquals(1, retried)
    }

    @Test
    fun `取り消せる編集のお知らせは、元に戻すボタンにする`() {
        var undone: Long? = null
        val notice = EditNotice("滞在を分けました", editId = 7)

        notice.perform { undone = it }

        assertEquals("元に戻す", notice.actionLabel)
        assertEquals(7L, undone)
    }

    @Test(expected = CancellationException::class)
    fun `キャンセルは失敗として知らせない`(): Unit = runBlocking {
        val notices = MutableSharedFlow<EditNotice>(replay = 4)
        try {
            notices.guardEdit(retry = null) { throw CancellationException("画面を閉じた") }
        } finally {
            assertTrue(notices.replayCache.isEmpty())
        }
    }

    @Test
    fun `編集の記録に残さない答えも、元に戻すボタンで戻せる`() {
        var reverted = 0
        val notice = EditNotice("「架空の店」で合っていると記録しました", revert = { reverted++ })

        notice.perform { fail("編集の取り消しではない") }

        assertEquals("元に戻す", notice.actionLabel)
        assertEquals(1, reverted)
    }
}
