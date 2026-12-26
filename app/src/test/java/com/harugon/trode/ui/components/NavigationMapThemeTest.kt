package com.harugon.trode.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 3D カーナビ専用の地図配色（レイヤー分類・アプリ独自レイヤーの除外・明暗パレット）
 */
class NavigationMapThemeTest {

    @Test
    fun `OpenFreeMap Liberty・Mapbox・地理院のベース地図レイヤーを正しく分類する`() {
        assertEquals(
            NavigationMapTheme.LayerRole.BACKGROUND,
            NavigationMapTheme.classify("background", null, NavigationMapTheme.LayerKind.BACKGROUND)
        )
        assertEquals(
            NavigationMapTheme.LayerRole.WATER,
            NavigationMapTheme.classify("water", "water", NavigationMapTheme.LayerKind.FILL)
        )
        assertEquals(
            NavigationMapTheme.LayerRole.WATER,
            NavigationMapTheme.classify("waterarea", "waterarea", NavigationMapTheme.LayerKind.FILL)
        )
        assertEquals(
            NavigationMapTheme.LayerRole.PARK,
            NavigationMapTheme.classify("park", "park", NavigationMapTheme.LayerKind.FILL)
        )
        assertEquals(
            NavigationMapTheme.LayerRole.BUILDING_FOOTPRINT,
            NavigationMapTheme.classify("building", "building", NavigationMapTheme.LayerKind.FILL)
        )
        assertEquals(
            NavigationMapTheme.LayerRole.ROAD_FILL,
            NavigationMapTheme.classify("road_primary", "transportation", NavigationMapTheme.LayerKind.LINE)
        )
        assertEquals(
            NavigationMapTheme.LayerRole.ROAD_CASING,
            NavigationMapTheme.classify("road_primary_casing", "transportation", NavigationMapTheme.LayerKind.LINE)
        )
        assertEquals(
            NavigationMapTheme.LayerRole.ROAD_FILL,
            NavigationMapTheme.classify("rdCL-0", "rdCL", NavigationMapTheme.LayerKind.LINE)
        )
    }

    @Test
    fun `アプリ独自の経路・ピン・オーバーレイや鉄道・境界線は塗り替えない`() {
        assertTrue(NavigationMapTheme.isAppLayer("segment-routes-layer"))
        assertTrue(NavigationMapTheme.isAppLayer("replay-current-layer"))
        assertTrue(NavigationMapTheme.isAppLayer("place-pins-layer"))
        assertTrue(NavigationMapTheme.isAppLayer("background-layer"))
        assertFalse(NavigationMapTheme.isAppLayer("road_motorway"))

        assertNull(NavigationMapTheme.classify("segment-routes-layer", "segment-routes-source", NavigationMapTheme.LayerKind.LINE))
        assertNull(NavigationMapTheme.classify("replay-buildings-3d", "building", NavigationMapTheme.LayerKind.FILL))
        assertNull(NavigationMapTheme.classify("railway_transit", "transportation", NavigationMapTheme.LayerKind.LINE))
        assertNull(NavigationMapTheme.classify("admin_country_boundary", "boundary", NavigationMapTheme.LayerKind.LINE))
        assertNull(NavigationMapTheme.classify("waterway_river", "waterway", NavigationMapTheme.LayerKind.LINE))
    }

    @Test
    fun `明暗それぞれに専用パレットがあり、全ロールに有効な色コードを持つ`() {
        val light = NavigationMapTheme.paletteFor(isDarkMap = false)
        val dark = NavigationMapTheme.paletteFor(isDarkMap = true)
        assertNotEquals(light.background, dark.background)
        assertNotEquals(light.roadFill, dark.roadFill)
        val hexRegex = Regex("^#[0-9A-Fa-f]{6}$")
        NavigationMapTheme.LayerRole.entries.forEach { role ->
            assertTrue("light $role", hexRegex.matches(light.colorFor(role)))
            assertTrue("dark $role", hexRegex.matches(dark.colorFor(role)))
        }
    }
}
