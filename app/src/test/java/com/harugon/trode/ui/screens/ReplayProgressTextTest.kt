package com.harugon.trode.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * リプレイの進んだ距離の表示
 */
class ReplayProgressTextTest {

    @Test
    fun `1km未満は全体と同じ丸め方にする`() {
        assertEquals("800m", doneDistance(800.8, 800.8))
        assertEquals("350m", doneDistance(350.9, 800.8))
    }

    @Test
    fun `進んだ距離は全体を超えない`() {
        assertEquals("800m", doneDistance(801.2, 800.8))
        assertEquals("3.4km", doneDistance(3460.0, 3420.0))
    }

    @Test
    fun `1km以上はkmで小数1桁`() {
        assertEquals("1.2km", doneDistance(1230.0, 3420.0))
        assertEquals("途中で単位を変えない", "0.4km", doneDistance(350.0, 3420.0))
    }
}
