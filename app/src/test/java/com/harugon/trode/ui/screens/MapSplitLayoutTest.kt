package com.harugon.trode.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * メイン画面の地図とタイムラインの境界（4段階のスナップ）のテスト
 */
class MapSplitLayoutTest {

    /** 一般的なスマートフォンの縦向きで、地図とタイムラインが分け合える高さ */
    private val phone = 760f

    /** ステータスバーの高さ */
    private val statusBar = 24f

    @Test
    fun 四段階の高さは小さい順に並び標準はこれまでの高さ() {
        val heights = MapSplit.entries.map { MapSplitLayout.heightOf(it, phone) }

        assertEquals(heights.sorted(), heights)
        assertEquals(0f, MapSplitLayout.heightOf(MapSplit.TIMELINE_ONLY, phone))
        assertEquals(MapSplitLayout.STANDARD_DP, MapSplitLayout.heightOf(MapSplit.STANDARD, phone))
    }

    @Test
    fun マップ優先でもタイムラインの最初の数件が見える() {
        val map = MapSplitLayout.heightOf(MapSplit.MAP_FIRST, phone)
        assertTrue(phone - map >= MapSplitLayout.MIN_TIMELINE_DP)
    }

    @Test
    fun マップ全画面ではタイムラインは境界のつまみと日付の切り替えだけ残す() {
        assertEquals(phone - MapSplitLayout.FULL_PEEK_DP, MapSplitLayout.heightOf(MapSplit.MAP_FULL, phone))
    }

    @Test
    fun 横向きなど低い画面でも段階は逆転しない() {
        val low = 330f
        val heights = MapSplit.entries.map { MapSplitLayout.heightOf(it, low) }

        assertEquals(heights.sorted(), heights)
        assertTrue(heights.last() <= low)
    }

    @Test
    fun 指を離した位置に近い段階に止まる() {
        assertEquals(MapSplit.TIMELINE_ONLY, MapSplitLayout.snapTarget(60f, 0f, phone))
        assertEquals(MapSplit.STANDARD, MapSplitLayout.snapTarget(230f, 0f, phone))
        assertEquals(MapSplit.MAP_FIRST, MapSplitLayout.snapTarget(420f, 0f, phone))
        assertEquals(MapSplit.MAP_FULL, MapSplitLayout.snapTarget(650f, 0f, phone))
    }

    @Test
    fun 素早く払うと払った向きの次の段階へ進む() {
        assertEquals(MapSplit.MAP_FIRST, MapSplitLayout.snapTarget(220f, 2500f, phone))
        assertEquals(MapSplit.TIMELINE_ONLY, MapSplitLayout.snapTarget(190f, -1500f, phone))
        assertEquals(MapSplit.MAP_FULL, MapSplitLayout.snapTarget(470f, 2500f, phone))
    }

    @Test
    fun ドラッグはタイムラインのみからマップ全画面までの範囲に収める() {
        assertEquals(0f, MapSplitLayout.clamp(-50f, phone))
        assertEquals(MapSplitLayout.heightOf(MapSplit.MAP_FULL, phone), MapSplitLayout.clamp(2000f, phone))
    }

    @Test
    fun 地図を隠すとステータスバーの裏の地図も消えタイムラインはステータスバーのすぐ下から始まる() {
        assertEquals(0f, MapSplitLayout.mapFrameDp(0f, statusBar))
        assertEquals(statusBar, MapSplitLayout.timelineTopDp(0f, statusBar))
    }

    @Test
    fun 地図が見えている段階では枠をステータスバーの裏まで伸ばしタイムラインを下端に重ねる() {
        val standard = MapSplitLayout.STANDARD_DP
        val frame = MapSplitLayout.mapFrameDp(standard, statusBar)

        assertEquals(standard + statusBar, frame)
        assertEquals(frame - MapSplitLayout.OVERLAP_DP, MapSplitLayout.timelineTopDp(standard, statusBar))
    }

    @Test
    fun 隠す途中も地図の枠とタイムラインの上端はなめらかに動く() {
        var previousFrame = -1f
        var previousTop = -1f
        for (h in 0..200) {
            val frame = MapSplitLayout.mapFrameDp(h.toFloat(), statusBar)
            val top = MapSplitLayout.timelineTopDp(h.toFloat(), statusBar)
            assertTrue("地図の枠は高さとともに伸びる", frame >= previousFrame)
            assertTrue("タイムラインの上端は高さとともに下がる", top >= previousTop)
            assertTrue("1dp 動かしても大きく跳ばない", previousFrame < 0 || frame - previousFrame < 2f)
            previousFrame = frame
            previousTop = top
        }
    }

    @Test
    fun タップでは標準と直前の段階を行き来する() {
        assertEquals(MapSplit.STANDARD, MapSplit.MAP_FULL.toggled(MapSplit.MAP_FIRST))
        assertEquals(MapSplit.STANDARD, MapSplit.TIMELINE_ONLY.toggled(null))
        assertEquals(MapSplit.TIMELINE_ONLY, MapSplit.STANDARD.toggled(MapSplit.TIMELINE_ONLY))
        assertEquals(MapSplit.MAP_FULL, MapSplit.STANDARD.toggled(MapSplit.MAP_FULL))
        // 直前がない・標準のときはマップ優先へ
        assertEquals(MapSplit.MAP_FIRST, MapSplit.STANDARD.toggled(null))
        assertEquals(MapSplit.MAP_FIRST, MapSplit.STANDARD.toggled(MapSplit.STANDARD))
    }

    @Test
    fun ラベルは地図が広い段階だけで出す() {
        assertTrue(MapSplit.MAP_FULL.showsLabels)
        assertTrue(MapSplit.MAP_FIRST.showsLabels)
        assertFalse(MapSplit.STANDARD.showsLabels)
        assertFalse(MapSplit.TIMELINE_ONLY.showsLabels)
    }

    @Test
    fun 段階の高さを通り過ぎたときだけ手応えを返す段階を知らせる() {
        val standard = MapSplitLayout.heightOf(MapSplit.STANDARD, phone)
        val first = MapSplitLayout.heightOf(MapSplit.MAP_FIRST, phone)
        // 標準の高さをまたいで上へ・下へ
        assertEquals(MapSplit.STANDARD, MapSplitLayout.crossedStage(standard - 5f, standard + 5f, phone))
        assertEquals(MapSplit.STANDARD, MapSplitLayout.crossedStage(standard + 5f, standard - 5f, phone))
        // ちょうど段階に着いたときも返す
        assertEquals(MapSplit.MAP_FIRST, MapSplitLayout.crossedStage(first - 10f, first, phone))
        // 段階から離れるとき・段階の間で動くとき・動かないときは返さない
        assertEquals(null, MapSplitLayout.crossedStage(standard, standard + 10f, phone))
        assertEquals(null, MapSplitLayout.crossedStage(standard + 10f, standard + 20f, phone))
        assertEquals(null, MapSplitLayout.crossedStage(standard, standard, phone))
    }

    @Test
    fun 幅の広い画面の標準は高さの四割まで広げ低い画面では二百のまま() {
        assertEquals(480f, MapSplitLayout.standardDp(1200f, wide = true))
        assertEquals(MapSplitLayout.STANDARD_DP, MapSplitLayout.standardDp(1200f))
        assertEquals(MapSplitLayout.STANDARD_DP, MapSplitLayout.standardDp(450f, wide = true))
        val heights = MapSplit.entries.map { MapSplitLayout.heightOf(it, 1200f, 480f) }
        assertEquals(heights.sorted().distinct(), heights)
    }

    @Test
    fun 立てて置いているときの標準ではタイムラインが折り目のすぐ下から始まる() {
        val foldBottom = 336.5f
        val standard = MapSplitLayout.heightOf(
            MapSplit.STANDARD, 673f - statusBar, foldBottom - statusBar + MapSplitLayout.OVERLAP_DP
        )
        assertEquals(foldBottom, MapSplitLayout.timelineTopDp(standard, statusBar))
    }
}
