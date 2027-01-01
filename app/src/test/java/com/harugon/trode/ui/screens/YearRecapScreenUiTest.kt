package com.harugon.trode.ui.screens

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.harugon.trode.timeline.RecordSource
import com.harugon.trode.timeline.YearRecap
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 年間のまとめ: 左右にめくるカードを、ボタンでも順に進められること
 */
@RunWith(RobolectricTestRunner::class)
class YearRecapScreenUiTest {

    @get:Rule
    val compose = createComposeRule()

    private fun show(recap: YearRecap = YearRecapSamples.recap(), onOpenPlace: (Long) -> Unit = {}) {
        compose.setContent { TrodeTheme(darkTheme = false) { RecapPager(recap, onOpenPlace) } }
    }

    @Test
    fun `最初のカードで年と記録した日数を出し、次へで距離のカードに進む`() {
        show()
        compose.onNodeWithText("あなたの1年の移動").assertExists()
        compose.onNodeWithText("300日分の記録から振り返ります").assertExists()
        compose.onNodeWithContentDescription("1 / 7 ページ").assertExists()

        compose.onNodeWithText("次へ").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("移動した距離").assertExists()
        compose.onNodeWithText("地球 0.1 周分").assertExists()
        compose.onNodeWithText("いちばん移動したのは 8月（1,200 km）").assertExists()
        compose.onNodeWithContentDescription("2 / 7 ページ").assertExists()
    }

    @Test
    fun `初めて訪れた場所をタップすると、その場所の訪問履歴を開く`() {
        var opened: Long? = null
        show(onOpenPlace = { opened = it })
        repeat(3) {
            compose.onNodeWithText("次へ").performClick()
            compose.waitForIdle()
        }
        compose.onNodeWithText("そのうち 2 か所は、初めて訪れた場所です").assertExists()
        compose.onNodeWithText("美術館").performClick()
        org.junit.Assert.assertEquals(4L, opened)
    }

    @Test
    fun `最後のカードに共有のボタンと、共有する中身の説明を出す`() {
        show()
        repeat(6) {
            compose.onNodeWithText("次へ").performClick()
            compose.waitForIdle()
        }
        compose.onNodeWithText("数字を共有").assertExists()
        compose.onNodeWithText("共有するのは距離・場所の数・記録した日数だけです。場所の名前や住所は含めません。").assertExists()
    }

    @Test
    fun `取り込んだ記録があるときだけ、どちらのまとめかを書く`() {
        assertEquals(null, recapSourceNote(RecordSource.TRODE, otherDays = 0))
        assertEquals("Google タイムラインから取り込んだ12日は含めていません", recapSourceNote(RecordSource.TRODE, otherDays = 12))
        assertEquals("Google タイムラインから取り込んだ記録です", recapSourceNote(RecordSource.GOOGLE_TIMELINE, otherDays = 3))
    }
}

/** 年間のまとめの画面のテストに使う見本 */
internal object YearRecapSamples {
    fun recap(): YearRecap {
        val home = com.harugon.trode.data.local.PlaceEntity(
            placeId = 1, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = "家",
            category = com.harugon.trode.data.local.PlaceEntity.CATEGORY_HOME, createdAt = 0, updatedAt = 0
        )
        val office = home.copy(placeId = 2, name = "会社", category = com.harugon.trode.data.local.PlaceEntity.CATEGORY_WORK)
        val cafe = home.copy(placeId = 3, name = "いつものカフェ", category = com.harugon.trode.data.local.PlaceEntity.CATEGORY_NONE)
        val museum = home.copy(placeId = 4, name = "美術館", category = com.harugon.trode.data.local.PlaceEntity.CATEGORY_NONE)
        val kyoto = home.copy(placeId = 5, name = "京都駅", category = com.harugon.trode.data.local.PlaceEntity.CATEGORY_NONE)
        val hour = 60 * 60_000L
        val modes = linkedMapOf(
            com.harugon.trode.timeline.MovementMode.WALKING to com.harugon.trode.timeline.ModeTotal(180 * hour, 820_000.0),
            com.harugon.trode.timeline.MovementMode.RUNNING to com.harugon.trode.timeline.ModeTotal(20 * hour, 160_000.0),
            com.harugon.trode.timeline.MovementMode.BICYCLE to com.harugon.trode.timeline.ModeTotal(30 * hour, 450_000.0),
            com.harugon.trode.timeline.MovementMode.VEHICLE to com.harugon.trode.timeline.ModeTotal(260 * hour, 4_100_000.0)
        )
        val monthly = listOf(320, 280, 410, 390, 450, 360, 520, 1200, 430, 380, 340, 150)
        return YearRecap(
            year = 2026,
            first = java.time.LocalDate.of(2026, 1, 1),
            last = java.time.LocalDate.of(2026, 12, 8),
            recordedDays = 300,
            total = com.harugon.trode.timeline.DaySummary(
                visitCount = 2100, tripCount = 1900, distanceMeters = 5_530_000.0,
                movingMs = 490 * hour, visitMs = 6_500 * hour, byMode = modes, placeCount = 132
            ),
            months = monthly.mapIndexed { i, km -> com.harugon.trode.timeline.RecapMonth(i + 1, km * 1000.0) },
            farthestDay = com.harugon.trode.timeline.RecapDay(java.time.LocalDate.of(2026, 8, 14), 512_300.0),
            longestTrip = com.harugon.trode.timeline.RecapTrip(
                java.time.LocalDate.of(2026, 8, 14), com.harugon.trode.timeline.MovementMode.VEHICLE,
                476_000.0, 2 * hour + 15 * 60_000L, office, kyoto
            ),
            favoritePlaces = listOf(
                com.harugon.trode.timeline.RecapPlace(office, 1_650 * hour, 210),
                com.harugon.trode.timeline.RecapPlace(cafe, 140 * hour, 96),
                com.harugon.trode.timeline.RecapPlace(museum, 12 * hour, 3)
            ),
            mostVisited = com.harugon.trode.timeline.RecapPlace(cafe, 140 * hour, 96),
            homeMs = 4_300 * hour,
            newPlaces = listOf(museum, kyoto),
            visitedPlaces = 132
        )
    }
}
