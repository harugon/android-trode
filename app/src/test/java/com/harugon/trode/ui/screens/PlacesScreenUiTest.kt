package com.harugon.trode.ui.screens

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.SemanticsProperties
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.photos.CommonsImage
import com.harugon.trode.timeline.PlaceCities
import com.harugon.trode.timeline.PlaceDirectory
import com.harugon.trode.timeline.PlaceFilter
import com.harugon.trode.timeline.PlaceKind
import com.harugon.trode.timeline.PlaceKinds
import com.harugon.trode.timeline.PlaceListing
import com.harugon.trode.timeline.PlaceSort
import com.harugon.trode.timeline.PlacesPeriod
import com.harugon.trode.ui.PlacesUiState
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 場所タブ: 期間・絞り込み・並べ方と、場所の行
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ja-rJP-w411dp-h891dp-xxhdpi")
class PlacesScreenUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val hour = 60 * 60 * 1000L

    private fun place(id: Long, name: String? = null, poiName: String? = null, poiType: String? = null, address: String? = null) =
        PlaceEntity(placeId = id, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = name,
            poiName = poiName, poiType = poiType, addressShort = address, createdAt = 0, updatedAt = 0)

    private val now = System.currentTimeMillis()
    private val listings = listOf(
        place(1, poiName = "珈琲店", poiType = "amenity=cafe"),
        place(2, name = "駅", poiType = "railway=station"),
        place(3, address = "渋谷区神南")
    ).mapIndexed { i, p -> PlaceListing(p, visitCount = 3 + i, totalDurationMs = (i + 1) * hour, lastVisitAt = now, kind = PlaceKinds.of(p)) }

    private val periods = mutableListOf<PlacesPeriod>()
    private val sorts = mutableListOf<PlaceSort>()
    private val filters = mutableListOf<PlaceFilter>()
    private val opened = mutableListOf<Long>()

    private fun show(filter: PlaceFilter = PlaceFilter(), all: List<PlaceListing>? = listings, images: Map<String, CommonsImage> = emptyMap()) {
        val list = all.orEmpty()
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                PlacesContent(
                    state = PlacesUiState(
                        filter = filter,
                        listings = all,
                        shown = PlaceDirectory.filter(list, filter),
                        unnamedCount = list.count { it.unnamed },
                        kinds = PlaceDirectory.kindsIn(list),
                        cities = PlaceCities.cities(list),
                        cityImages = images
                    ),
                    onPeriodChange = { periods += it },
                    onSortChange = { sorts += it },
                    onFilterChange = { filters += it },
                    onOpenPlace = { opened += it },
                    map = { _, _, _, _ -> }
                )
            }
        }
    }

    private fun descriptionContains(text: String) =
        SemanticsMatcher("説明に「$text」を含む") { node ->
            node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.any { it.contains(text) }
        }

    @Test
    fun `場所の行に回数・合計・種類を出し、タップで詳細を開く`() {
        show()
        compose.onNodeWithText("3か所").assertExists()
        compose.onNodeWithTag(placesRowTag(1))
            .assert(descriptionContains("珈琲店"))
            .assert(descriptionContains("3回・合計 1時間"))
            .assert(descriptionContains("飲食・カフェ"))
            .performClick()
        assertEquals(listOf(1L), opened)
        compose.onNodeWithTag(placesRowTag(3)).assert(descriptionContains("名前なし"))
    }

    @Test
    fun `名前なしと種類の絞り込みを、場所の数つきで出す`() {
        show()
        compose.onNodeWithText("すべて 3").assertIsSelected()
        compose.onNodeWithText("名前なし 1").performClick()
        assertEquals(listOf(PlaceFilter(unnamedOnly = true)), filters)
        compose.onNodeWithText("飲食 1").performClick()
        assertEquals(PlaceFilter(kind = PlaceKind.FOOD), filters.last())
    }

    @Test
    fun `名前なしで絞り込むと、名前を付けられることを添える`() {
        show(filter = PlaceFilter(unnamedOnly = true))
        compose.onNodeWithText("1か所").assertExists()
        compose.onNodeWithText("タップして名前を付けられます").assertExists()
        compose.onNodeWithTag(placesRowTag(1)).assertDoesNotExist()
    }

    @Test
    fun `期間と並べ方を変えられる`() {
        show()
        compose.onNodeWithText("全期間").performClick()
        assertEquals(listOf(PlacesPeriod.ALL), periods)
        compose.onNodeWithContentDescription("並べ方: 最近").performClick()
        compose.onNodeWithText("回数の順").performClick()
        assertEquals(listOf(PlaceSort.VISITS), sorts)
    }

    @Test
    fun `訪れた場所がない期間は、そう伝える`() {
        show(all = emptyList())
        compose.onNodeWithText("直近30日に訪れた場所はありません").assertExists()
    }

    @Test
    fun `訪れた都市を並べ、タップでその都市の場所に絞り込む`() {
        val withCities = listOf(
            listing(11, "岐阜県岐阜市金華山天守閣18", 5),
            listing(12, "岐阜県岐阜市長良", 2),
            listing(13, "岐阜県大垣市郭町2丁目", 1)
        )
        show(all = withCities, images = mapOf("岐阜県岐阜市" to CommonsImage("https://u/gifu.jpg", "Taro / CC BY-SA 4.0 / Wikimedia Commons")))
        compose.onNodeWithText("都市").assertExists()
        compose.onNodeWithTag(placesCityTag("岐阜県岐阜市")).assert(descriptionContains("岐阜市、2か所・7回")).performClick()
        assertEquals(listOf(PlaceFilter(city = "岐阜県岐阜市")), filters)
    }

    @Test
    fun `都市で絞り込むと、都市の名前と画像の出典を出す`() {
        val withCities = listOf(
            listing(11, "岐阜県岐阜市金華山天守閣18", 5),
            listing(13, "岐阜県大垣市郭町2丁目", 1)
        )
        show(
            filter = PlaceFilter(city = "岐阜県岐阜市"),
            all = withCities,
            images = mapOf("岐阜県岐阜市" to CommonsImage("https://u/gifu.jpg", "Taro / CC BY-SA 4.0 / Wikimedia Commons"))
        )
        compose.onNodeWithTag(placesCityTag("岐阜県岐阜市")).assertIsSelected()
        compose.onNodeWithText("岐阜市の場所").assertExists()
        compose.onNodeWithText("画像: Taro / CC BY-SA 4.0 / Wikimedia Commons").assertExists()
        compose.onNodeWithTag(placesRowTag(13)).assertDoesNotExist()
    }

    @Test
    fun `都市が1つだけなら並べない`() {
        show(all = listOf(listing(11, "岐阜県岐阜市金華山天守閣18", 5)))
        compose.onNodeWithText("都市").assertDoesNotExist()
    }

    private fun listing(id: Long, address: String, visits: Int): PlaceListing {
        val p = PlaceEntity(placeId = id, latitude = 35.0, longitude = 136.0, radiusMeters = 50.0, name = "場所$id",
            address = address, createdAt = 0, updatedAt = 0)
        return PlaceListing(p, visitCount = visits, totalDurationMs = hour, lastVisitAt = now, kind = PlaceKinds.of(p))
    }

    @Test
    fun 期間を変えた後も候補から消えた都市を確認して解除できる() {
        show(PlaceFilter(city = "東京都新宿区"))
        compose.onNodeWithText("条件に合う場所はありません").assertExists()
        compose.onNodeWithText("東京都新宿区　絞り込みを解除").performClick()
        assertEquals(listOf(PlaceFilter()), filters)
    }
}
