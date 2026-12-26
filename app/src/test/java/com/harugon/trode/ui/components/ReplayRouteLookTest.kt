package com.harugon.trode.ui.components

import com.harugon.trode.ui.replay.ReplayRouteStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * リプレイの経路の見せ方: シネマは「線を描いていく」によらず、1日の経路をうっすら出して通った部分を重ねる
 */
class ReplayRouteLookTest {

    @Test
    fun `シネマは描き方の設定によらず、これから進む経路を消さない`() {
        ReplayRouteStyle.entries.forEach { style ->
            assertEquals(style.name, ReplayRouteLook.PASSED, ReplayRouteLook.of(style, cinematic = true))
        }
        assertTrue(ReplayRouteLook.PASSED.drawsPassed)
    }

    @Test
    fun `シネマでなければ、描き方の設定どおり`() {
        assertEquals(ReplayRouteLook.TRAIL, ReplayRouteLook.of(ReplayRouteStyle.TRAIL, cinematic = false))
        assertEquals(ReplayRouteLook.AHEAD, ReplayRouteLook.of(ReplayRouteStyle.AHEAD, cinematic = false))
    }

    @Test
    fun `ナビでは太い1本の線になり、先を明るく・描いていくの両方に対応する`() {
        val ahead = ReplayRouteLook.of(ReplayRouteStyle.AHEAD, cinematic = false, navigation = true)
        val trail = ReplayRouteLook.of(ReplayRouteStyle.TRAIL, cinematic = false, navigation = true)
        assertEquals(ReplayRouteLook.NAV_AHEAD, ahead)
        assertEquals(ReplayRouteLook.NAV_TRAIL, trail)
        assertTrue(ahead.isNavigation)
        assertTrue(trail.isNavigation)
        assertFalse(ahead.drawsPassed)
        assertTrue(trail.drawsPassed)
        // シネマはナビ指定より優先される
        assertEquals(ReplayRouteLook.PASSED, ReplayRouteLook.of(ReplayRouteStyle.AHEAD, cinematic = true, navigation = true))
        // 通常モードはナビ扱いにならない
        assertFalse(ReplayRouteLook.AHEAD.isNavigation)
        assertFalse(ReplayRouteLook.TRAIL.isNavigation)
        assertFalse(ReplayRouteLook.PASSED.isNavigation)
        assertTrue(NAV_ROUTE_LINE_WIDTH > 5f)
        assertTrue(NAV_ROUTE_CASING_WIDTH > NAV_ROUTE_LINE_WIDTH)
    }
}
