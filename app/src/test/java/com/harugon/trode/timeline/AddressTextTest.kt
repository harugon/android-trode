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
    fun `日本語の端末では、これまでどおり日本の書き方の住所を頼む`() {
        assertEquals(Locale.JAPAN, PlaceGeocoder.addressLocale(Locale.JAPANESE))
        assertEquals(Locale.JAPAN, PlaceGeocoder.addressLocale(Locale.JAPAN))
        assertEquals(Locale.US, PlaceGeocoder.addressLocale(Locale.US))
    }
}
