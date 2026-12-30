package com.harugon.trode.timeline

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.time.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 施設名の検索先の初期値（端末の中で探す FSQ OS Places）と、初期値が変わったときの扱い */
@RunWith(RobolectricTestRunner::class)
class PoiSourceDefaultTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = context.getSharedPreferences("timeline_settings", Context.MODE_PRIVATE)
    private val clock = FakeClock(1_790_000_000_000)

    @Before
    fun setUp() { prefs.edit().clear().commit() }

    @Test
    fun `検索先を選んでいなければ、端末の中で探し、前に見つからなかった場所を1度だけ調べ直す`() {
        val store = TimelineSettingsStore(context, clock)
        assertEquals(PoiSource.FSQ_OS_PLACES, store.poiSource.value)
        val changedAt = store.poiSourceChangedAt
        assertTrue(changedAt > 0)

        clock.advance(60_000)
        assertEquals(changedAt, TimelineSettingsStore(context, clock).poiSourceChangedAt)
    }

    @Test
    fun `自分で選んだ検索先は、初期値が変わっても変えない`() {
        prefs.edit().putString("poi_source", "openpoi").putLong("poi_source_changed_at", 1234).commit()

        val store = TimelineSettingsStore(context, clock)
        assertEquals(PoiSource.OPEN_POI, store.poiSource.value)
        assertEquals(1234, store.poiSourceChangedAt)
    }

    @Test
    fun `座標を送る検索先は、同意するまで使えない`() {
        val store = TimelineSettingsStore(context, clock)
        assertTrue(store.isAllowed(PoiSource.FSQ_OS_PLACES))
        assertFalse(store.isAllowed(PoiSource.OPEN_STREET_MAP))
        assertFalse(store.osmFallback.value)

        store.setOsmFallback(true)
        assertTrue(store.isAllowed(PoiSource.OPEN_STREET_MAP))
        assertFalse("ほかの検索先には及ばない", store.isAllowed(PoiSource.WIKIPEDIA))
        assertTrue(TimelineSettingsStore(context, clock).osmFallback.value)
    }

    @Test
    fun `前に自分で選んだ検索先は、同意したものとして続ける`() {
        prefs.edit().putString("poi_source", "osm").commit()
        assertTrue(TimelineSettingsStore(context, clock).isAllowed(PoiSource.OPEN_STREET_MAP))
    }
}
