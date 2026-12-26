package com.harugon.trode.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * リプレイの「進んだ距離 / 全体」の表示
 */
class ReplayProgressTextTest {

    @Test
    fun `1km未満は分子と全体を同じ丸め方にする`() {
        assertEquals("800 / 800m", progressText(800.8, 800.8))
        assertEquals("350 / 800m", progressText(350.9, 800.8))
    }

    @Test
    fun `分子は全体を超えない`() {
        assertEquals("800 / 800m", progressText(801.2, 800.8))
        assertEquals("3.4 / 3.4km", progressText(3460.0, 3420.0))
    }

    @Test
    fun `1km以上はkmで小数1桁`() {
        assertEquals("1.2 / 3.4km", progressText(1230.0, 3420.0))
    }
}
