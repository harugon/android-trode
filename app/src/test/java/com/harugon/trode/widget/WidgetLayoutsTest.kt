package com.harugon.trode.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ウィジェットに出す項目（大きさ・文字の大きさで文字が欠けたり重なったりしないように）
 */
class WidgetLayoutsTest {

    private fun plan(width: Float, height: Float, fontScale: Float = 1f, hasDetail: Boolean = true) =
        WidgetLayouts.plan(width, height, fontScale, hasDetail)

    @Test
    fun `標準の文字の大きさなら、3×1では状態と今いる場所の2行とアイコンを出す`() {
        val compact = plan(WidgetLayouts.COMPACT_WIDTH, WidgetLayouts.COMPACT_HEIGHT)
        assertFalse(compact.detailed)
        assertTrue(compact.twoLines)
        assertTrue(compact.showBadge)
        assertFalse(compact.showStats)
    }

    @Test
    fun `幅の広い1段なら今日の要約も出し、細い1段ではアイコンを省く`() {
        assertTrue(plan(WidgetLayouts.WIDE_WIDTH, WidgetLayouts.COMPACT_HEIGHT).showStats)
        assertFalse(plan(WidgetLayouts.NARROW_WIDTH, WidgetLayouts.COMPACT_HEIGHT).showBadge)
    }

    @Test
    fun `文字を大きくすると、低い1段では1行にまとめ、要約を出さない`() {
        val large = plan(WidgetLayouts.WIDE_WIDTH, WidgetLayouts.COMPACT_HEIGHT, fontScale = 1.3f)
        assertFalse(large.twoLines)
        assertFalse(large.showStats)
        // 背の高い1段なら、文字が大きくても2行を出せる
        assertTrue(plan(WidgetLayouts.WIDE_WIDTH, WidgetLayouts.COMPACT_TALL_HEIGHT, fontScale = 1.3f).twoLines)
    }

    @Test
    fun `標準の文字の大きさなら、4×2では状態・補足・今日の要約・最終測位・更新を出す`() {
        val detailed = plan(WidgetLayouts.WIDE_WIDTH, WidgetLayouts.DETAILED_HEIGHT)
        assertTrue(detailed.detailed)
        assertTrue(detailed.showDetail)
        assertTrue(detailed.showStats)
        assertTrue(detailed.showLastFix)
        // 更新のボタンは要約の行に置く（1段目に置くと、ボタンの外枠の分だけ要約が入らなくなる）
        assertEquals(RefreshPlacement.BOTTOM, detailed.refresh)
        assertEquals(1, detailed.headlineLines)
        assertTrue(detailed.usedHeight <= detailed.availableHeight)
        // 3×2 では最終測位を省く
        assertFalse(plan(WidgetLayouts.COMPACT_WIDTH, WidgetLayouts.DETAILED_HEIGHT).showLastFix)
    }

    @Test
    fun `背の高い詳細では、今いる場所を2行で出す`() {
        assertEquals(2, plan(WidgetLayouts.WIDE_WIDTH, WidgetLayouts.DETAILED_TALL_HEIGHT).headlineLines)
    }

    @Test
    fun `文字を大きくすると、詳細では今日の要約から省き、状態と補足は残す`() {
        val large = plan(WidgetLayouts.WIDE_WIDTH, WidgetLayouts.DETAILED_HEIGHT, fontScale = 1.3f)
        assertFalse(large.showStats)
        assertTrue(large.showDetail)
        assertEquals(1, large.headlineLines)
    }

    @Test
    fun `とても大きな文字では、補足も省く`() {
        val huge = plan(WidgetLayouts.WIDE_WIDTH, WidgetLayouts.DETAILED_HEIGHT, fontScale = 2f)
        assertFalse(huge.showDetail)
        assertFalse(huge.showStats)
    }

    @Test
    fun `補足がない状態（記録中）では補足を出さず、今日の要約は出す`() {
        val noDetail = plan(WidgetLayouts.WIDE_WIDTH, WidgetLayouts.DETAILED_HEIGHT, hasDetail = false)
        assertFalse(noDetail.showDetail)
        assertTrue(noDetail.showStats)
    }

    @Test
    fun `更新のボタンは続けて押しても30秒は何もしない`() {
        assertTrue(WidgetRefreshPolicy.allowManual(lastRefreshedAt = 0L, now = 1_000L))
        assertFalse(WidgetRefreshPolicy.allowManual(lastRefreshedAt = 1_000L, now = 20_000L))
        assertTrue(WidgetRefreshPolicy.allowManual(lastRefreshedAt = 1_000L, now = 31_000L))
        // 時計が戻されたとき
        assertTrue(WidgetRefreshPolicy.allowManual(lastRefreshedAt = 50_000L, now = 1_000L))
    }

    @Test
    fun `どの大きさ・文字の大きさでも、出す項目の高さの合計は使える高さに収まる`() {
        val widths = listOf(WidgetLayouts.NARROW_WIDTH, WidgetLayouts.COMPACT_WIDTH, WidgetLayouts.WIDE_WIDTH)
        val heights = listOf(
            WidgetLayouts.COMPACT_HEIGHT, WidgetLayouts.COMPACT_TALL_HEIGHT,
            WidgetLayouts.DETAILED_HEIGHT, WidgetLayouts.DETAILED_TALL_HEIGHT
        )
        val fontScales = listOf(0.85f, 1f, 1.15f, 1.3f, 1.5f, 1.8f, 2f)
        for (w in widths) for (h in heights) for (f in fontScales) for (detail in listOf(true, false)) {
            val p = plan(w, h, f, detail)
            assertTrue("${w}x$h 文字 $f 補足 $detail: ${p.usedHeight} > ${p.availableHeight}", p.usedHeight <= p.availableHeight)
        }
    }

    @Test
    fun `更新のボタンは、タップできる範囲（外枠）の大きさで高さを数える`() {
        // 要約の行は、文字が小さくてもボタンの外枠より低くはならない
        val small = plan(WidgetLayouts.WIDE_WIDTH, WidgetLayouts.DETAILED_HEIGHT, fontScale = 0.85f)
        assertEquals(RefreshPlacement.BOTTOM, small.refresh)
        assertTrue(small.usedHeight >= 0.85f * 12 * 1.15f + 4 + WidgetLayouts.DETAILED_BADGE + WidgetLayouts.REFRESH_TOUCH)
        assertTrue(WidgetLayouts.REFRESH_TOUCH > WidgetLayouts.REFRESH_ICON)
    }

    @Test
    fun `要約を出さないときは、入れば更新のボタンを1段目に置き、入らなければ置かない`() {
        val large = plan(WidgetLayouts.WIDE_WIDTH, WidgetLayouts.DETAILED_HEIGHT, fontScale = 1.3f)
        assertFalse(large.showStats)
        assertEquals(RefreshPlacement.TOP, large.refresh)

        val huge = plan(WidgetLayouts.WIDE_WIDTH, WidgetLayouts.DETAILED_HEIGHT, fontScale = 2f)
        assertNotEquals(RefreshPlacement.BOTTOM, huge.refresh)
        assertTrue(huge.usedHeight <= huge.availableHeight)
    }

    @Test
    fun `コンパクトには更新のボタンを置かない`() {
        assertEquals(RefreshPlacement.NONE, plan(WidgetLayouts.WIDE_WIDTH, WidgetLayouts.COMPACT_HEIGHT).refresh)
    }

    @Test
    fun `とても大きな文字の低い1段では、1行の文字を入る大きさまで小さくする`() {
        assertEquals(WidgetLayouts.COMPACT_HEADLINE_SP, plan(WidgetLayouts.COMPACT_WIDTH, WidgetLayouts.COMPACT_HEIGHT, fontScale = 1.3f).singleLineSp)
        val huge = plan(WidgetLayouts.COMPACT_WIDTH, WidgetLayouts.COMPACT_HEIGHT, fontScale = 2f)
        assertFalse(huge.twoLines)
        assertTrue(huge.singleLineSp < WidgetLayouts.COMPACT_HEADLINE_SP)
        assertTrue(huge.singleLineSp >= WidgetLayouts.MIN_SINGLE_LINE_SP)
        assertTrue(huge.usedHeight <= huge.availableHeight)
    }
}
