package com.harugon.trode.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 画面に出す時間・距離の書式（タイムライン・詳細・統計・場所の詳細で同じ書き方にする）
 */
class UiFormatsTest {

    private val minute = 60_000L

    @Test
    fun `時間は1時間ちょうどなら分を付けず、端数があれば時間と分`() {
        assertEquals("10分", UiFormats.duration(10 * minute))
        assertEquals("59分", UiFormats.duration(59 * minute + 59_000))
        assertEquals("1時間", UiFormats.duration(60 * minute))
        assertEquals("1時間5分", UiFormats.duration(65 * minute))
        assertEquals("25時間", UiFormats.duration(25 * 60 * minute))
    }

    @Test
    fun `1分に満たない長さは画面ごとの言い方にする`() {
        assertEquals("1分未満", UiFormats.duration(30_000))
        // タイムラインの札は出さない・統計の合計は0分
        assertEquals("", UiFormats.duration(30_000, underMinute = ""))
        assertEquals("0分", UiFormats.duration(0, underMinute = "0分"))
    }

    @Test
    fun `距離は1km未満をm、それより長ければkmの小数1桁`() {
        assertEquals("0m", UiFormats.distance(0.0))
        assertEquals("999m", UiFormats.distance(999.9))
        assertEquals("1.0km", UiFormats.distance(1000.0))
        assertEquals("4.2km", UiFormats.distance(4_200.0))
        assertEquals("123.5km", UiFormats.distance(123_456.0))
    }

    @Test
    fun `距離の小数点は端末の言語に関係なく「点」にする`() {
        val saved = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            assertEquals("4.2km", UiFormats.distance(4_200.0))
        } finally {
            java.util.Locale.setDefault(saved)
        }
    }

    @Test
    fun `割合は四捨五入し、ごく短い区間も0%にしない`() {
        assertEquals("50%", UiFormats.percent(1, 2))
        assertEquals("33%", UiFormats.percent(1, 3))
        assertEquals("1%", UiFormats.percent(1, 1_000))
        assertEquals("100%", UiFormats.percent(5, 5))
        assertNull(UiFormats.percent(0, 5))
        assertNull(UiFormats.percent(1, 0))
    }
}
