package com.harugon.trode.service

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * ウィジェットを描けなかったときに、描いたことにしない（次の確認でもう一度描く）
 */
class WidgetRefreshCoordinatorTest {

    private val key = WidgetRefreshGate.Key(RecordingStatus.LOCATION_DELAYED, LocalDate.of(2026, 10, 31))
    private val minute = 60_000L

    @Test
    fun `描けなかったときは、次の自動の確認で同じ状態でももう一度描く`() = runBlocking {
        var attempts = 0
        var succeed = false
        val coordinator = WidgetRefreshCoordinator { attempts++; succeed }

        assertFalse(coordinator.refresh(key, now = 0L, force = false))
        succeed = true
        assertTrue(coordinator.refresh(key, now = 2 * minute, force = false))
        assertEquals(2, attempts)

        // 描けた後は、同じ状態なら描かない
        assertFalse(coordinator.refresh(key, now = 4 * minute, force = false))
        assertEquals(2, attempts)
    }

    @Test
    fun `描けなかった直後でも、間隔を空けずに次の確認で描き直す`() = runBlocking {
        var succeed = false
        var attempts = 0
        val coordinator = WidgetRefreshCoordinator { attempts++; succeed }
        // 一度描いておく
        succeed = true
        coordinator.refresh(WidgetRefreshGate.Key(RecordingStatus.RECORDING, key.day), now = 0L, force = false)

        // 1分以上たって状態が変わったが、描けなかった
        succeed = false
        assertFalse(coordinator.refresh(key, now = 2 * minute, force = false))
        // 次の確認（さらに1分後）で描き直す
        succeed = true
        assertTrue(coordinator.refresh(key, now = 3 * minute, force = false))
        assertEquals(3, attempts)
    }

    @Test
    fun `アプリのロックをオンにして描けなければ、記録の状態が同じでも、隠せるまで描き直す`() = runBlocking {
        var succeed = true
        val coordinator = WidgetRefreshCoordinator { succeed }
        assertTrue(coordinator.refresh(key, now = 0L, force = false))

        val concealed = key.copy(concealed = true)
        succeed = false
        assertFalse(coordinator.refresh(concealed, now = 2 * minute, force = true))
        assertFalse(coordinator.refresh(concealed, now = 3 * minute, force = false))
        succeed = true
        assertTrue(coordinator.refresh(concealed, now = 4 * minute, force = false))
        assertFalse("隠せた後は描かない", coordinator.refresh(concealed, now = 6 * minute, force = false))
    }
}
