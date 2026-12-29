package com.harugon.trode.timeline

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.time.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * タイムライン判定の設定: 「滞在とみなす時間」の標準と、選んだ値
 */
@RunWith(RobolectricTestRunner::class)
class TimelineSettingsStoreTest {

    private fun store() = TimelineSettingsStore(ApplicationProvider.getApplicationContext<Context>(), FakeClock(0L))

    @Test
    fun `滞在とみなす時間は、選んでいなければ3分で、選べる値に入っている`() {
        assertEquals(3 * 60_000L, store().params.value.stayMinDurationMs)
        assertTrue(3 in TimelineSettingsStore.STAY_MIN_MINUTES_OPTIONS)
    }

    @Test
    fun `自分で選んだ滞在とみなす時間は、開き直しても残る`() {
        store().setStayMinMinutes(5)
        assertEquals(5 * 60_000L, store().params.value.stayMinDurationMs)
    }
}
