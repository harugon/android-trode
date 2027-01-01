package com.harugon.trode.ui

import com.harugon.trode.timeline.RecordSource
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.timeline.DaySummary
import com.harugon.trode.timeline.ModeTotal
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.RecapMonth
import com.harugon.trode.timeline.YearRecap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * 年間のまとめの文言
 */
class YearRecapTextTest {

    @Test
    fun `km は 100 km 以上なら整数で3桁ごとに区切り、短ければ小数1桁`() {
        assertEquals("1,235", YearRecapText.km(1_234_567.0))
        assertEquals("12.3", YearRecapText.km(12_345.0))
        assertEquals("0.5", YearRecapText.km(500.0))
    }

    @Test
    fun `時間は1時間以上なら時間、短ければ分`() {
        assertEquals("1,000時間", YearRecapText.hours(1_000L * 60 * 60_000))
        assertEquals("45分", YearRecapText.hours(45L * 60_000))
    }

    @Test
    fun `回数は3桁ごとに区切り、1回の移動の長さは分まで出す`() {
        assertEquals("1,900", YearRecapText.count(1900))
        assertEquals("2時間15分", YearRecapText.duration(135L * 60_000))
        assertEquals("1時間", YearRecapText.duration(60L * 60_000))
        assertEquals("45分", YearRecapText.duration(45L * 60_000))
    }

    @Test
    fun `距離に応じて、地球・東京〜新大阪・フルマラソンと比べる`() {
        assertEquals("地球 0.5 周分", YearRecapText.comparison(20_037_500.0))
        assertEquals("東京〜新大阪 2.0 回分", YearRecapText.comparison(1_105_200.0))
        assertEquals("フルマラソン 2.0 回分", YearRecapText.comparison(84_390.0))
        assertNull(YearRecapText.comparison(10_000.0))
    }

    @Test
    fun `共有する文には数字だけを入れ、場所の名前は入れない`() {
        val place = PlaceEntity(placeId = 1, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = "秘密の場所", createdAt = 0, updatedAt = 0)
        val recap = YearRecap(
            year = 2026,
            first = LocalDate.of(2026, 1, 1),
            last = LocalDate.of(2026, 12, 8),
            recordedDays = 300,
            total = DaySummary(distanceMeters = 5_000_000.0, byMode = mapOf(MovementMode.WALKING to ModeTotal(1, 800_000.0)), placeCount = 120),
            months = (1..12).map { RecapMonth(it, 0.0) },
            farthestDay = null,
            longestTrip = null,
            favoritePlaces = emptyList(),
            mostVisited = null,
            homeMs = 0,
            newPlaces = listOf(place),
            visitedPlaces = 120
        )
        val text = YearRecapText.shareText(recap)
        assertTrue(text.contains("2026年は 5,000 km 移動しました（地球 0.1 周分）"))
        assertTrue(text.contains("訪れた場所 120 か所、そのうち初めて訪れた場所 1 か所"))
        assertTrue(text.contains("歩いた・走った距離 800 km"))
        assertTrue(text.contains("300日分の記録から"))
        assertFalse(text.contains("秘密の場所"))
        assertFalse("取り込んだ記録がなければ、記録元は書かない", text.contains("Google"))

        val note = YearRecapText.sourceNote(RecordSource.GOOGLE_TIMELINE, otherDays = 12)
        assertTrue(YearRecapText.shareText(recap, note).endsWith("\nGoogle タイムラインから取り込んだ記録です。Trode で記録した12日は含めていません"))
    }

    @Test
    fun `取り込んだ記録があるときだけ、どちらの記録かと、入れていない日数を書く`() {
        assertNull(YearRecapText.sourceNote(RecordSource.TRODE, otherDays = 0))
        assertEquals("Google タイムラインから取り込んだ12日は含めていません", YearRecapText.sourceNote(RecordSource.TRODE, otherDays = 12))
        assertEquals("Google タイムラインから取り込んだ記録です", YearRecapText.sourceNote(RecordSource.GOOGLE_TIMELINE, otherDays = 0))
    }
}
