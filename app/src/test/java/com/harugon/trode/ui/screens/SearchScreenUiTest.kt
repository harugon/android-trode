package com.harugon.trode.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.PlaceVisitStats
import com.harugon.trode.time.FakeClock
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.FrequentPlace
import com.harugon.trode.timeline.PlaceSearchResult
import com.harugon.trode.ui.SearchResults
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 場所の検索: 入力前のよく行く場所、探している間に「見つかりませんでした」を出さないこと、結果の行の読み上げ
 */
@RunWith(RobolectricTestRunner::class)
class SearchScreenUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val zone = ZoneId.of("Asia/Tokyo")
    private val clock = FakeClock.at(LocalDateTime.of(2026, 10, 22, 12, 0), zone)
    private val yesterday = clock.millis() - 24 * 60 * 60 * 1000L

    private val cafe = PlaceEntity(
        placeId = 3, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = "カフェ",
        addressShort = "渋谷区神南", createdAt = 0, updatedAt = 0
    )
    private val cafeStats = PlaceVisitStats(placeId = 3, visitCount = 12, totalDurationMs = 3_600_000L, lastVisitAt = yesterday)

    private var opened: Long? = null
    private var asked: String? = null

    private fun show(query: String, results: SearchResults, suggestions: List<FrequentPlace> = emptyList()) {
        compose.setContent {
            CompositionLocalProvider(LocalAppClock provides clock) {
                TrodeTheme(darkTheme = false) {
                    SearchContent(
                        query = query,
                        results = results,
                        suggestions = suggestions,
                        onQueryChange = {},
                        onOpenPlace = { opened = it },
                        onAsk = { asked = it },
                        requestFocus = false
                    )
                }
            }
        }
    }

    private fun hasClickLabel(label: String) = SemanticsMatcher("onClickLabel = $label") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == label
    }

    @Test
    fun `入力する前はよく行く場所を出し、タップで場所の詳細を開く`() {
        show(query = "", results = SearchResults("", emptyList()), suggestions = listOf(FrequentPlace(cafe, cafeStats)))
        compose.onNodeWithText("よく行く場所").assertExists()
        compose.onNodeWithContentDescription("カフェ、最後に来た日 昨日・12回・渋谷区神南")
            .assert(hasClickLabel("場所の詳細を開く"))
            .performClick()
        assertEquals(3L, opened)
    }

    @Test
    fun `候補もないときは、何で探せるかを案内する`() {
        show(query = "", results = SearchResults("", emptyList()))
        compose.onNodeWithText("名前・店名・住所の一部で、これまでに行った場所を探せます").assertExists()
    }

    @Test
    fun `探し終えるまでは「見つかりませんでした」を出さない`() {
        // 入力は「カフ」だが、結果はまだ前の「カ」のもの
        show(query = "カフ", results = SearchResults("カ", emptyList()))
        compose.onNodeWithText("見つかりませんでした", substring = true).assertDoesNotExist()
    }

    @Test
    fun `探し終えて一致がなければ、探した言葉を添えて伝える`() {
        show(query = "図書館 ", results = SearchResults("図書館", emptyList()))
        compose.onNodeWithText("「図書館」に一致する場所は見つかりませんでした", substring = true).assertExists()
    }

    @Test
    fun `入力した言葉を、質問として履歴に聞ける`() {
        show(query = "最後に歯医者へ行ったのは？ ", results = SearchResults("最後に歯医者へ行ったのは？", emptyList()))
        compose.onNodeWithText("「最後に歯医者へ行ったのは？」を質問として聞く").performClick()
        assertEquals("最後に歯医者へ行ったのは？", asked)
    }

    @Test
    fun `結果は件数を見出しにし、訪問のない場所はそう書く`() {
        val park = cafe.copy(placeId = 4, name = "公園", addressShort = null)
        show(
            query = "カ",
            results = SearchResults("カ", listOf(PlaceSearchResult(cafe, cafeStats), PlaceSearchResult(park, null)))
        )
        compose.onNodeWithText("2件").assertExists()
        compose.onNodeWithContentDescription("公園、訪問の記録なし").performClick()
        assertEquals(4L, opened)
    }

    @Test
    fun 新しい検索が終わるまで前の件数や場所と入力前の候補を表示しない() {
        show(
            query = "図書館",
            results = SearchResults("カフェ", listOf(PlaceSearchResult(cafe, cafeStats))),
            suggestions = listOf(FrequentPlace(cafe, cafeStats))
        )
        compose.onNodeWithText("検索中…").assertExists()
        compose.onNodeWithText("1件").assertDoesNotExist()
        compose.onNodeWithText("よく行く場所").assertDoesNotExist()
        compose.onNodeWithContentDescription("カフェ", substring = true).assertDoesNotExist()
    }
}
