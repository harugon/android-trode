package com.harugon.trode.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.HingeInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveLayoutTest {

    @Test
    fun `スマートフォンの縦向きは下のバーで、地図とタイムラインは上下に分ける`() {
        assertFalse(AdaptiveLayout.useNavigationRail(411f))
        assertFalse(AdaptiveLayout.useTwoPane(411f, 891f))
    }

    @Test
    fun `スマートフォンの横向きはレールにし、地図とタイムラインを左右に並べる`() {
        assertTrue(AdaptiveLayout.useNavigationRail(891f))
        // レールの幅を引いた残りでも並べる
        assertTrue(AdaptiveLayout.useTwoPane(891f - 80f, 411f))
    }

    @Test
    fun `折りたたみ・小さいタブレットの縦向きはレールにし、上下に分けたまま`() {
        assertTrue(AdaptiveLayout.useNavigationRail(673f))
        assertFalse(AdaptiveLayout.useTwoPane(673f - 80f, 841f))
    }

    @Test
    fun `大きいタブレットは縦向きでも左右に並べる`() {
        assertTrue(AdaptiveLayout.useTwoPane(1000f, 1280f))
    }

    @Test
    fun `タイムラインの幅は狭すぎず広すぎない`() {
        assertEquals(AdaptiveLayout.TIMELINE_PANE_MIN_DP, AdaptiveLayout.timelinePaneWidth(600f))
        assertEquals(AdaptiveLayout.TIMELINE_PANE_MAX_DP, AdaptiveLayout.timelinePaneWidth(2000f))
        assertEquals(400f, AdaptiveLayout.timelinePaneWidth(1000f))
    }

    @Test
    fun `横向きのスマートフォンだけ1日のサマリーを1行にする`() {
        assertTrue(AdaptiveLayout.useCompactSummary(390f))
        assertFalse(AdaptiveLayout.useCompactSummary(891f))
        assertFalse(AdaptiveLayout.useCompactSummary(800f))
    }

    @Test
    fun `右のパネルは、幅の半分までに収まるなら 360dp を確保する`() {
        // 横向きのスマートフォン（891dp からレールを引いた幅）では、4割だと日付の曜日が切れる
        assertEquals(AdaptiveLayout.TIMELINE_PANE_COMFORTABLE_DP, AdaptiveLayout.timelinePaneWidth(795f))
        // 小さい横画面では地図も残す
        assertEquals(330f, AdaptiveLayout.timelinePaneWidth(660f))
    }

    @Test
    fun `読み物の幅は上限で止め、残りを左右に分ける`() {
        assertEquals(0f, AdaptiveLayout.sideGutter(411f))
        assertEquals(180f, AdaptiveLayout.sideGutter(1200f))
    }

    private fun hinge(vertical: Boolean, bounds: Rect) = HingeInfo(
        bounds = bounds, isFlat = false, isVertical = vertical, isSeparating = true, isOccluding = false
    )

    @Test
    fun `本のように半分開いた折りたたみは、幅が足りなくても折り目で左右に並べる`() {
        val fold = hinge(vertical = true, Rect(673f, 0f, 673f, 1682f))
        val half = WindowLayout.of(673f, 841f, Posture(hingeList = listOf(fold)), density = 2f)
        assertTrue(half.useTwoPane)
        assertTrue(half.useListDetail)
        assertEquals(listOf(fold.bounds), half.verticalHinges)
        // 平らに開いたときは幅で決める
        assertFalse(WindowLayout.of(673f, 841f, Posture(), density = 2f).useTwoPane)
    }

    @Test
    fun `半分に折って立てているときは、地図を折り目の上に置き、設定は左右に並べたまま`() {
        val fold = hinge(vertical = false, Rect(0f, 673f, 1682f, 673f))
        val tabletop = WindowLayout.of(841f, 673f, Posture(isTabletop = true, hingeList = listOf(fold)), density = 2f)
        assertEquals(336.5f, tabletop.tabletopFoldDp)
        assertFalse(tabletop.useTwoPane)
        assertTrue(tabletop.useListDetail)
    }
}
