package com.harugon.trode.tracker

import com.harugon.trode.data.local.WifiLinkEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Wi-Fi が切れたとき、出かけたかもしれないとみるか */
class WifiDepartureTest {

    private val minute = 60_000L

    /** [from] につながり、[to] に切れた */
    private fun WifiDeparture.stay(from: Long, to: Long, event: String = WifiLinkEntity.CONNECTED): Boolean {
        onLink(event, from)
        return onLink(WifiLinkEntity.LOST, to)
    }

    @Test
    fun `しばらくつながっていた Wi-Fi が切れたら、出かけたかもしれないとみる`() {
        val departure = WifiDeparture()
        assertTrue(departure.stay(0, 60 * minute))
        assertTrue(departure.confirm(60 * minute + WifiDeparture.SETTLE_MS))
    }

    @Test
    fun `番号を読めない Wi-Fi でも使う`() = assertTrue(WifiDeparture().stay(0, 60 * minute, WifiLinkEntity.UNREADABLE))

    @Test
    fun `通りがかりの短いつながりと、一緒に動く機器では何もしない`() {
        assertFalse(WifiDeparture().stay(0, 1 * minute))
        assertFalse(WifiDeparture().stay(0, 60 * minute, WifiLinkEntity.EXCLUDED))
        assertFalse("つながりを見ていない", WifiDeparture().onLink(WifiLinkEntity.LOST, 60 * minute))
    }

    @Test
    fun `機器を切り替えながら、つながり続けていた時間も数える`() {
        val departure = WifiDeparture()
        departure.onLink(WifiLinkEntity.CONNECTED, 0)
        departure.onLink(WifiLinkEntity.CONNECTED, 10 * minute)
        assertTrue(departure.onLink(WifiLinkEntity.LOST, 11 * minute))
    }

    @Test
    fun `すぐつなぎ直したら何もしない`() {
        val departure = WifiDeparture()
        departure.stay(0, 60 * minute)
        departure.onLink(WifiLinkEntity.CONNECTED, 60 * minute + 5_000)
        assertFalse(departure.confirm(60 * minute + WifiDeparture.SETTLE_MS))
    }

    @Test
    fun `切れてはつながるのを繰り返しても、続けては頼まない`() {
        val departure = WifiDeparture()
        assertTrue(departure.stay(0, 10 * minute))
        assertTrue(departure.confirm(10 * minute))
        assertTrue(departure.stay(11 * minute, 15 * minute))
        assertFalse(departure.confirm(15 * minute))
        assertTrue(departure.stay(16 * minute, 21 * minute))
        assertTrue(departure.confirm(21 * minute))
    }
}
