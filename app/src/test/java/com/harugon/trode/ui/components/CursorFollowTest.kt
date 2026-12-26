package com.harugon.trode.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 地図の印を見えるところに保つための、地図を動かすかどうかの判断
 */
class CursorFollowTest {

    /** 0〜10 が見えている範囲 */
    private val onScreen = { p: Int -> p in 0..10 }

    @Test
    fun `見えている範囲の外に出たら動かし、見えていれば動かさない`() {
        val follow = CursorFollow<Int>()
        assertNull(follow.onCursor(5, onScreen))
        assertEquals(20, follow.onCursor(20, onScreen))
        assertNull(follow.onCursor(null, onScreen))
    }

    @Test
    fun `動かしている間は動かし直さない（リプレイで毎フレームやり直さない）`() {
        val follow = CursorFollow<Int>()
        assertEquals(20, follow.onCursor(20, onScreen))
        assertNull(follow.onCursor(21, onScreen))
        assertNull(follow.onCursor(22, onScreen))
    }

    @Test
    fun `動かしている間にさらに遠くへシークしたら、動かし終えたときにその印へ続けて動かす`() {
        val follow = CursorFollow<Int>()
        assertEquals(100, follow.onCursor(100, onScreen))
        assertNull(follow.onCursor(500, onScreen))
        // 100 へ動かし終えた。見えている範囲は 95〜105 になったが、500 は外にある
        assertEquals(500, follow.onPanEnded { it in 95..105 })
        // 500 へ動かし終えたら止まる
        assertNull(follow.onPanEnded { it in 495..505 })
    }

    @Test
    fun `動かし終えたときに最新の印が見えていれば、続けて動かさない`() {
        val follow = CursorFollow<Int>()
        assertEquals(100, follow.onCursor(100, onScreen))
        assertNull(follow.onCursor(102, onScreen))
        assertNull(follow.onPanEnded { it in 95..105 })
        // 止まったあとは、また外に出たら動かす
        assertEquals(200, follow.onCursor(200) { it in 95..105 })
    }
}
