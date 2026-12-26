package com.harugon.trode.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * リプレイの印の、横向きの絵を進む向きに合わせて反転する
 */
class CursorFacingTest {

    @Test
    fun `最初は進む向きにすぐ合わせる`() {
        assertEquals(-1f, CursorFacing().update(270.0, 16), 0f)
        assertEquals(1f, CursorFacing().update(90.0, 16), 0f)
    }

    @Test
    fun `向きを変えるときは少しずつ振り向く`() {
        val facing = CursorFacing()
        facing.update(90.0, 0)
        // 半分の時間で真ん中（絵が細くなっている）
        assertEquals(0f, facing.update(270.0, (CursorFacing.FLIP_MS / 2).toLong()), 0.01f)
        assertTrue(facing.update(270.0, 16) < 0f)
        assertEquals(-1f, facing.update(270.0, 1_000), 0f)
    }

    @Test
    fun `上下へ進んでいる間は、前の向きのまま`() {
        val facing = CursorFacing()
        facing.update(270.0, 0)
        // 北・南・北北東へ進んでも、左を向いたまま
        assertEquals(-1f, facing.update(0.0, 1_000), 0f)
        assertEquals(-1f, facing.update(180.0, 1_000), 0f)
        assertEquals(-1f, facing.update(10.0, 1_000), 0f)
        // はっきり右へ進んだら向きを変える
        assertEquals(1f, facing.update(80.0, 1_000), 0f)
    }

    @Test
    fun `向きが分からなければ変えない`() {
        val facing = CursorFacing()
        facing.update(270.0, 0)
        assertEquals(-1f, facing.update(null, 1_000), 0f)
        assertEquals(1f, CursorFacing().update(null, 16), 0f)
    }

    @Test
    fun `地図を回していれば、画面の上での向きにする`() {
        // 北へ進んでいても、地図を 90° 回していれば（東が上）画面の左へ進む
        assertEquals(-90.0, screenHeading(0.0, 90.0)!!, 0.0)
        assertNull(screenHeading(null, 90.0))
    }
}
