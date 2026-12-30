package com.harugon.trode.region

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeCountryTest {
    @Test
    fun `SIM の国を先に、なければ端末の地域、最後に携帯網の国を使う`() {
        assertEquals("JP", HomeCountry.pick("jp", "US", "kr"))
        assertEquals("US", HomeCountry.pick("", "US", "kr"))
        assertEquals("KR", HomeCountry.pick(null, "", "kr"))
        // 数字の地域（ラテンアメリカの 419 など）は国ではない
        assertEquals("MX", HomeCountry.pick(null, "419", "mx"))
        assertNull(HomeCountry.pick(null, null, null))
    }
}
