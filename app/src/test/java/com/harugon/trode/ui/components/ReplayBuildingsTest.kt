package com.harugon.trode.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.android.style.expressions.Expression

/**
 * リプレイのナビで立ち上げる建物（どの面を使うか・高さの決め方）
 */
class ReplayBuildingsTest {

    private fun ftCode(code: Int) = Expression.eq(Expression.get("ftCode"), Expression.literal(code))

    @Test
    fun `建物の種類ごとに分かれた面を、まとめて立ち上げる`() {
        // 国土地理院の標準地図: 普通建物・堅ろう建物・高層建物が別のレイヤー
        val layers = listOf(
            ReplayBuildings.Footprint("gsibv", "road", null),
            ReplayBuildings.Footprint("gsibv", "building", ftCode(3101)),
            ReplayBuildings.Footprint("gsibv", "building", ftCode(3102)),
            ReplayBuildings.Footprint("gsibv", "building", ftCode(3103))
        )
        val footprint = ReplayBuildings.footprint(layers)!!
        assertEquals("gsibv", footprint.sourceId)
        assertEquals("building", footprint.sourceLayer)
        assertEquals(Expression.any(ftCode(3101), ftCode(3102), ftCode(3103)).toString(), footprint.filter.toString())
    }

    @Test
    fun `絞り込みのない面があれば、絞り込まない`() {
        val layers = listOf(
            ReplayBuildings.Footprint("openmaptiles", "building", null),
            ReplayBuildings.Footprint("openmaptiles", "building", ftCode(1))
        )
        assertNull(ReplayBuildings.footprint(layers)!!.filter)
        // 別のソースの面は混ぜない
        val other = listOf(
            ReplayBuildings.Footprint("a", "building", ftCode(1)),
            ReplayBuildings.Footprint("b", "building", ftCode(2))
        )
        assertEquals(ftCode(1).toString(), ReplayBuildings.footprint(other)!!.filter.toString())
        assertNull(ReplayBuildings.footprint(listOf(ReplayBuildings.Footprint("a", "water", null))))
    }

    @Test
    fun `高さは値のないものを飛ばしてから数にする`() {
        // to-number を先にすると、値がないとき 0 になって次の候補へ進まない
        assertEquals(
            Expression.toNumber(
                Expression.coalesce(Expression.get("render_height"), Expression.get("height"), Expression.literal(ReplayBuildings.DEFAULT_HEIGHT_M))
            ).toString(),
            ReplayBuildings.heightExpression().toString()
        )
        assertEquals(
            Expression.toNumber(
                Expression.coalesce(Expression.get("render_min_height"), Expression.get("min_height"), Expression.literal(0f))
            ).toString(),
            ReplayBuildings.baseExpression().toString()
        )
    }

    @Test
    fun `ナビはシネマより不透明度が高く方向光を持ち、シネマは控えめな設定を保つ`() {
        val navLight = ReplayBuildings.styleFor(isDarkMap = false, appearance = ReplayBuildings.Appearance.NAVIGATION)
        val navDark = ReplayBuildings.styleFor(isDarkMap = true, appearance = ReplayBuildings.Appearance.NAVIGATION)
        val cinemaLight = ReplayBuildings.styleFor(isDarkMap = false, appearance = ReplayBuildings.Appearance.CINEMATIC)

        assertTrue(navLight.opacity > cinemaLight.opacity)
        assertTrue(navLight.opacity >= 0.85f)
        assertTrue(navDark.opacity >= 0.80f)
        assertNotNull(navLight.light)
        assertNotNull(navDark.light)
        assertNull(cinemaLight.light)
        assertTrue(navLight.fullZoom > navLight.fadeInZoom)
        assertTrue(ReplayBuildings.opacityExpression(navLight).toString().contains(navLight.opacity.toString()))
    }

    @Test
    fun `元のライトはスタイルの JSON から読み、指定のない項目は既定値にする`() {
        // 国土地理院・OpenFreeMap はライトの指定がない
        assertEquals(ReplayBuildings.SavedLight.DEFAULT, ReplayBuildings.originalLight("""{"version":8,"layers":[]}"""))
        assertEquals(
            ReplayBuildings.SavedLight.DEFAULT.copy(intensity = 0.2f, color = "hsl(0,0%,90%)"),
            ReplayBuildings.originalLight("""{"light":{"intensity":0.2,"color":"hsl(0,0%,90%)"}}""")
        )
        assertEquals(
            ReplayBuildings.SavedLight("map", 1.5f, 90f, 80f, "white", 0.4f),
            ReplayBuildings.originalLight("""{"light":{"anchor":"map","position":[1.5,90,80],"color":"white","intensity":0.4}}""")
        )
    }

    @Test
    fun `決まった値でないライトや読めないスタイルでは、ライトを変えない`() {
        assertNull(ReplayBuildings.originalLight("""{"light":{"intensity":["interpolate",["linear"],["zoom"],10,0.2,16,0.5]}}"""))
        assertNull(ReplayBuildings.originalLight("""{"light":{"position":["literal",[1,2,3]]}}"""))
        assertNull(ReplayBuildings.originalLight(""))
    }
}
