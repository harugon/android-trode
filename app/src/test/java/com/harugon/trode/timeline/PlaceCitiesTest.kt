package com.harugon.trode.timeline

import com.harugon.trode.data.local.PlaceEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaceCitiesTest {

    private fun city(address: String?) = PlaceCities.cityOf(address)?.let { it.prefecture + "|" + it.name }

    @Test
    fun `住所から市区町村を読む`() {
        assertEquals("岐阜県|岐阜市", city("岐阜県岐阜市金華山天守閣18"))
        assertEquals("東京都|千代田区", city("東京都千代田区丸の内1丁目9−1"))
        assertEquals("東京都|府中市", city("東京都府中市宮町1丁目"))
        assertEquals("東京都|町田市", city("東京都町田市森野2丁目"))
        assertEquals("神奈川県|横浜市", city("神奈川県横浜市西区みなとみらい2丁目"))
        assertEquals("愛知県|名古屋市", city("愛知県名古屋市中区栄3丁目"))
        assertEquals("北海道|札幌市", city("北海道札幌市中央区北1条西2丁目"))
        assertEquals("大阪府|大阪市", city("大阪府大阪市北区梅田3丁目"))
        assertEquals("京都府|京都市", city("京都府京都市下京区烏丸通七条下る"))
    }

    @Test
    fun `国名と郵便番号が前に付いていても読む`() {
        assertEquals("岐阜県|大垣市", city("日本、〒503-0000 岐阜県大垣市郭町2丁目"))
        assertEquals("岐阜県|大垣市", city("〒503-0000 岐阜県大垣市郭町2丁目"))
    }

    @Test
    fun `名前に市・町・村を含む市を1つの市として読む`() {
        assertEquals("千葉県|市川市", city("千葉県市川市市川1丁目"))
        assertEquals("富山県|上市町", city("富山県中新川郡上市町法音寺1"))
        assertEquals("栃木県|市貝町", city("栃木県芳賀郡市貝町市塙"))
        assertEquals("千葉県|市川市", city("千葉県市川市八幡1丁目"))
        assertEquals("千葉県|市原市", city("千葉県市原市国分寺台中央1丁目"))
        assertEquals("三重県|四日市市", city("三重県四日市市諏訪町1"))
        assertEquals("広島県|廿日市市", city("広島県廿日市市下平良1丁目"))
        assertEquals("長野県|大町市", city("長野県大町市大町3887"))
        assertEquals("新潟県|十日町市", city("新潟県十日町市千歳町3丁目"))
        assertEquals("東京都|東村山市", city("東京都東村山市本町1丁目"))
        assertEquals("東京都|武蔵村山市", city("東京都武蔵村山市本町1丁目"))
        assertEquals("長崎県|大村市", city("長崎県大村市玖島1丁目"))
        assertEquals("福島県|郡山市", city("福島県郡山市朝日1丁目"))
        assertEquals("奈良県|大和郡山市", city("奈良県大和郡山市北郡山町248"))
        assertEquals("鹿児島県|いちき串木野市", city("鹿児島県いちき串木野市昭和通133"))
    }

    @Test
    fun `郡の町村は町村を読む`() {
        assertEquals("東京都|瑞穂町", city("東京都西多摩郡瑞穂町箱根ケ崎2335"))
        assertEquals("北海道|ニセコ町", city("北海道虻田郡ニセコ町富士見47"))
        assertEquals("北海道|余市町", city("北海道余市郡余市町朝日町26"))
        assertEquals("岐阜県|白川村", city("岐阜県大野郡白川村荻町"))
    }

    @Test
    fun `都道府県の分からない住所は読まない`() {
        assertNull(city(null))
        assertNull(city("千代田区丸の内1丁目"))
        assertNull(city("Main Street 1, Springfield"))
    }

    @Test
    fun `市区町村ごとに場所と回数をまとめ、回数の多い順に並べる`() {
        fun listing(id: Long, address: String?, visits: Int, hours: Long) = PlaceListing(
            PlaceEntity(placeId = id, latitude = 35.0, longitude = 136.0, radiusMeters = 50.0, address = address, createdAt = 0, updatedAt = 0),
            visitCount = visits, totalDurationMs = hours * 3_600_000L, lastVisitAt = id, kind = null
        )
        val cities = PlaceCities.cities(
            listOf(
                listing(1, "岐阜県大垣市郭町2丁目", 2, 1),
                listing(2, "岐阜県岐阜市金華山天守閣18", 3, 2),
                listing(3, "岐阜県岐阜市長良", 4, 1),
                listing(4, null, 9, 9)
            )
        )
        assertEquals(listOf("岐阜市", "大垣市"), cities.map { it.city.name })
        val gifu = cities.first()
        assertEquals(2, gifu.placeCount)
        assertEquals(7, gifu.visitCount)
        assertEquals(3 * 3_600_000L, gifu.totalDurationMs)
        assertEquals(3L, gifu.lastVisitAt)
        // 市で絞り込める
        val filtered = PlaceDirectory.filter(
            listOf(listing(1, "岐阜県大垣市郭町2丁目", 2, 1), listing(2, "岐阜県岐阜市長良", 3, 2)),
            PlaceFilter(city = "岐阜県岐阜市")
        )
        assertEquals(listOf(2L), filtered.map { it.place.placeId })
    }
}
