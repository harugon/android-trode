package com.harugon.trode.map

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.ui.ReplaySpeed
import com.harugon.trode.ui.replay.ReplayRouteStyle
import com.harugon.trode.ui.replay.ReplayViewMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReplayPreferencesStoreTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(ReplayPreferencesStore.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `初めはナビで自動ズームをオンにする`() {
        val prefs = ReplayPreferencesStore(context).preferences.value
        assertEquals(ReplayViewMode.NAVIGATION, prefs.viewMode)
        assertTrue(prefs.autoZoom)
    }

    @Test
    fun `選んだ見せ方と自動ズームを次に開いたときも使う`() {
        val store = ReplayPreferencesStore(context)
        store.setViewMode(ReplayViewMode.FOLLOW_2D)
        store.setAutoZoom(false)
        val reopened = ReplayPreferencesStore(context).preferences.value
        assertEquals(ReplayViewMode.FOLLOW_2D, reopened.viewMode)
        assertFalse(reopened.autoZoom)
        assertEquals(
            "follow_2d",
            context.getSharedPreferences(ReplayPreferencesStore.PREFS_NAME, Context.MODE_PRIVATE)
                .getString(ReplayPreferencesStore.KEY_VIEW_MODE, null)
        )
    }

    @Test
    fun `シネマを選んだら cinematic で保存し、次に開いたときも使う`() {
        ReplayPreferencesStore(context).setViewMode(ReplayViewMode.CINEMATIC)
        assertEquals(ReplayViewMode.CINEMATIC, ReplayPreferencesStore(context).preferences.value.viewMode)
        assertEquals(
            "cinematic",
            context.getSharedPreferences(ReplayPreferencesStore.PREFS_NAME, Context.MODE_PRIVATE)
                .getString(ReplayPreferencesStore.KEY_VIEW_MODE, null)
        )
    }

    @Test
    fun `知らない値が保存されていたらナビに戻す`() {
        context.getSharedPreferences(ReplayPreferencesStore.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(ReplayPreferencesStore.KEY_VIEW_MODE, "satellite").commit()
        assertEquals(ReplayViewMode.NAVIGATION, ReplayPreferencesStore(context).preferences.value.viewMode)
    }

    @Test
    fun `再生の速さは初め 60倍（ナビは10倍）で、選んだ速さを次に開いたときも使う`() {
        val store = ReplayPreferencesStore(context)
        assertEquals(ReplaySpeed.X60, store.preferences.value.speed)
        assertEquals(ReplaySpeed.X10, store.preferences.value.navigationSpeed)
        store.setSpeed(ReplaySpeed.X150, ReplayViewMode.CINEMATIC)
        // ナビの速さは別に覚える
        store.setSpeed(ReplaySpeed.X3, ReplayViewMode.NAVIGATION)
        val saved = ReplayPreferencesStore(context).preferences.value
        assertEquals(ReplaySpeed.X150, saved.speed)
        assertEquals(ReplaySpeed.X3, saved.navigationSpeed)
    }

    @Test
    fun `経路の描き方は初め「先を明るく」で、選んだ描き方を次に開いたときも使う`() {
        val store = ReplayPreferencesStore(context)
        assertEquals(ReplayRouteStyle.AHEAD, store.preferences.value.routeStyle)
        store.setRouteStyle(ReplayRouteStyle.TRAIL)
        assertEquals(ReplayRouteStyle.TRAIL, ReplayPreferencesStore(context).preferences.value.routeStyle)
    }
}
