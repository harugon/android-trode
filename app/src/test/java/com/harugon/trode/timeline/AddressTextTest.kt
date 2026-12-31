package com.harugon.trode.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class AddressTextTest {
    @Test
    fun `日本の住所は広い順に続け、英語の住所は狭い順に区切る`() {
        assertEquals("千代田区丸の内1丁目", AddressText.join(listOf("千代田区", null, "丸の内1丁目")))
        assertEquals("5th Avenue, Manhattan, New York", AddressText.join(listOf("New York", "Manhattan", "5th Avenue")))
        assertEquals("New York", AddressText.join(listOf("New York", "New York", "")))
        assertNull(AddressText.join(listOf(null, "")))
    }

    @Test
    fun `一覧の住所は、都道府県を省き、番地を半角にする`() {
        assertEquals("岐阜市市橋4丁目14-20", AddressText.compact("岐阜県岐阜市市橋４丁目１４−２０"))
        assertEquals("千代田区見本1-2-3", AddressText.compact("東京都千代田区見本1-2-3"))
        assertEquals("山県市高富1", AddressText.compact("岐阜県山県市高富１"))
        assertEquals("見本市見本1-2 センタービル B1", AddressText.compact("神奈川県見本市見本１ー２ センタービル Ｂ１"))
        // 頭に都道府県のない住所・英語の住所・都道府県だけの住所は、そのまま
        assertEquals("山県市高富", AddressText.compact("山県市高富"))
        assertEquals("岐阜市県町1", AddressText.compact("岐阜市県町1"))
        assertEquals("5th Ave, New York", AddressText.compact("5th Ave, New York"))
        assertEquals("東京都", AddressText.compact("東京都"))
    }

    @Test
    fun `日本語の端末では、これまでどおり日本の書き方の住所を頼む`() {
        assertEquals(Locale.JAPAN, PlaceGeocoder.addressLocale(Locale.JAPANESE))
        assertEquals(Locale.JAPAN, PlaceGeocoder.addressLocale(Locale.JAPAN))
        assertEquals(Locale.US, PlaceGeocoder.addressLocale(Locale.US))
    }
}
