package com.harugon.trode.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

/** 日付を払っている間の動き: 移れる距離までは指について動き、越えた分と移れない向きは重くする */
class DaySwipeTest {

    private val threshold = 100f

    @Test
    fun `移れる距離までは指と同じだけ動く`() {
        assertEquals(60f, DaySwipe.offsetFor(60f, threshold, movable = true), 0.001f)
        assertEquals(-100f, DaySwipe.offsetFor(-100f, threshold, movable = true), 0.001f)
    }

    @Test
    fun `移れる距離を越えた分は少しだけ動く`() {
        assertEquals(130f, DaySwipe.offsetFor(200f, threshold, movable = true), 0.001f)
        assertEquals(-130f, DaySwipe.offsetFor(-200f, threshold, movable = true), 0.001f)
    }

    @Test
    fun `移れない向き（今日より先）は重くして少しだけ動く`() {
        assertEquals(-20f, DaySwipe.offsetFor(-100f, threshold, movable = false), 0.001f)
    }
}
