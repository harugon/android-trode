package com.harugon.trode.ui.screens

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.time.FakeClock
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.ArrivalBand
import com.harugon.trode.timeline.PlaceHistories
import com.harugon.trode.ui.theme.TrodeTheme
import androidx.compose.runtime.CompositionLocalProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

/**
 * 場所の詳細: まとめ（最後に来た日・回数・合計・平均）、月ごとの訪問、訪れる傾向、月ごとに区切った訪問の一覧
 */
@RunWith(RobolectricTestRunner::class)
class PlaceDetailUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val zone = ZoneId.of("Asia/Tokyo")
    private val clock = FakeClock.at(LocalDateTime.of(2026, 10, 22, 12, 0), zone)
    private val place = PlaceEntity(
        placeId = 1, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = "カフェ",
        createdAt = 0, updatedAt = 0
    )

    private fun at(m: Int, d: Int, h: Int, min: Int = 0) =
        LocalDateTime.of(2026, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

    private fun visit(start: Long, end: Long) = VisitEntity(placeId = 1, startTime = start, endTime = end, latitude = 35.0, longitude = 139.0)

    // 土曜の昼に2回、月曜の夕方に1回、9月に1回（水曜の朝）
    private val visits = listOf(
        visit(at(10, 17, 12), at(10, 17, 13)),
        visit(at(10, 10, 12), at(10, 10, 14)),
        visit(at(10, 5, 17), at(10, 5, 18)),
        visit(at(9, 2, 8), at(9, 2, 8, 30))
    )
    private val history = PlaceHistories.of(place, visits, now = clock.millis(), zone = zone)

    private fun hasClickLabel(label: String) = SemanticsMatcher("onClickLabel = $label") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == label
    }

    @Test
    fun `まとめは最後に来た日を大きく出し、回数・合計・平均の滞在を名前つきで読む`() {
        compose.setContent {
            CompositionLocalProvider(LocalAppClock provides clock) {
                TrodeTheme(darkTheme = false) { PlaceSummaryCard(history) }
            }
        }
        compose.onNodeWithContentDescription("最後に来た日 5日前").assertExists()
        compose.onNodeWithContentDescription("訪問 4回").assertExists()
        compose.onNodeWithContentDescription("合計 4時間30分").assertExists()
        compose.onNodeWithContentDescription("平均の滞在 1時間7分").assertExists()
        compose.onNodeWithText("初めて来た日: 2026年9月2日(水)").assertExists()
    }

    @Test
    fun `まとめは名前を見出しにして省略せずに出し、正式な住所がなければ短い住所を出す`() {
        val longName = "岐阜市立中央図書館・みんなの森 ぎふメディアコスモス 2階 カフェラウンジ"
        val named = place.copy(name = longName, address = null, addressShort = "岐阜県岐阜市")
        compose.setContent {
            CompositionLocalProvider(LocalAppClock provides clock) {
                TrodeTheme(darkTheme = false) {
                    PlaceSummaryCard(PlaceHistories.of(named, visits, now = clock.millis(), zone = zone))
                }
            }
        }
        compose.onNodeWithText(longName).assert(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Heading))
        compose.onNodeWithText("岐阜県岐阜市").assertExists()
    }

    @Test
    fun `まとめの文字は、どれもカードの色の上で読める`() {
        var dark by mutableStateOf(false)
        var card = Color.Unspecified
        val named = place.copy(addressShort = "岐阜県岐阜市")
        compose.setContent {
            CompositionLocalProvider(LocalAppClock provides clock) {
                TrodeTheme(darkTheme = dark) {
                    card = MaterialTheme.colorScheme.primaryContainer
                    PlaceSummaryCard(PlaceHistories.of(named, visits, now = clock.millis(), zone = zone))
                }
            }
        }
        listOf(false, true).forEach {
            dark = it
            compose.waitForIdle()
            listOf("カフェ", "岐阜県岐阜市", "初めて来た日: 2026年9月2日(水)").forEach { text ->
                val layouts = mutableListOf<TextLayoutResult>()
                compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { get -> get(layouts) }
                val ratio = contrast(layouts.single().layoutInput.style.color, card)
                assertTrue("「$text」（ダーク: $it）のコントラスト: $ratio", ratio >= 4.5f)
            }
        }
    }

    private fun contrast(a: Color, b: Color): Float {
        val (dim, bright) = listOf(a.luminance(), b.luminance()).sorted()
        return (bright + 0.05f) / (dim + 0.05f)
    }

    @Test
    fun `取り込んだ場所に住所がなければ、押したときだけ調べるボタンを出す`() {
        var asked = 0
        var shown by mutableStateOf(place.copy(importedAt = 1L))
        compose.setContent {
            CompositionLocalProvider(LocalAppClock provides clock) {
                TrodeTheme(darkTheme = false) {
                    PlaceSummaryCard(PlaceHistories.of(shown, visits, now = clock.millis(), zone = zone), onLookUpAddress = { asked++ })
                }
            }
        }
        assertEquals("出しただけでは調べない", 0, asked)
        compose.onNodeWithText("住所を調べる").performClick()
        assertEquals(1, asked)
        // 住所が分かった場所・この端末で訪れた場所には出さない
        shown = place.copy(importedAt = 1L, address = "岐阜県岐阜市橋本町1丁目")
        compose.onNodeWithText("住所を調べる").assertDoesNotExist()
        shown = place
        compose.onNodeWithText("住所を調べる").assertDoesNotExist()
    }

    @Test
    fun `名前に住所を使っている場所は、同じ住所を重ねて出さない`() {
        val unnamed = place.copy(name = null, address = null, addressShort = "岐阜県岐阜市")
        assertEquals("岐阜県岐阜市", unnamed.displayName)
        assertNull(placeAddressText(unnamed))
        assertEquals("岐阜県岐阜市橋本町1丁目", placeAddressText(unnamed.copy(address = "岐阜県岐阜市橋本町1丁目")))
    }

    @Test
    fun `訪問のない場所は、まとめでそう伝え、回数の段を出さない`() {
        compose.setContent {
            CompositionLocalProvider(LocalAppClock provides clock) {
                TrodeTheme(darkTheme = false) {
                    PlaceSummaryCard(PlaceHistories.of(place, emptyList(), now = clock.millis(), zone = zone))
                }
            }
        }
        compose.onNodeWithContentDescription("訪問の記録はまだありません").assertExists()
        compose.onNodeWithContentDescription("訪問 0回").assertDoesNotExist()
    }

    @Test
    fun `月ごとの訪問は、訪問のあった月だけを読み、いちばん多い月を一言で示す`() {
        compose.setContent {
            TrodeTheme(darkTheme = false) { MonthlyVisitsCard(history) }
        }
        compose.onNodeWithContentDescription("月ごとの訪問: 2026年9月 1回、2026年10月 3回（ほかの月は0回）").assertExists()
        compose.onNodeWithText("いちばん多い月: 10月（3回）").assertExists()
    }

    @Test
    fun `訪れる傾向は、曜日ごとの訪問と来た時間帯の行を読み、多い曜日と時間帯を一言で示す`() {
        compose.setContent {
            TrodeTheme(darkTheme = false) { VisitTrendCard(history) }
        }
        compose.onNodeWithContentDescription("曜日ごとの訪問: 月曜 1回、火曜 0回、水曜 1回、木曜 0回、金曜 0回、土曜 2回、日曜 0回").assertExists()
        compose.onNodeWithText("土曜日に来ることが多い").assertExists()
        compose.onNodeWithContentDescription("昼 10〜15時 2回").assertExists()
        compose.onNodeWithContentDescription("深夜 0〜5時 0回").assertExists()
        compose.onNodeWithText("昼（10〜15時）に来ることが多い").assertExists()
    }

    @Test
    fun `訪問の記録は月ごとに回数と合計を見出しにし、行のタップでその日を開く`() {
        val october = visitsByMonth(history.visits, zone).first()
        var opened: VisitEntity? = null
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                VisitMonthCard(group = october, zone = zone, onOpenVisit = { opened = it })
            }
        }
        compose.onNodeWithText("2026年10月").assertExists()
        compose.onNodeWithText("3回・合計 4時間").assertExists()
        compose.onNodeWithContentDescription("10月10日(土)、12:00〜14:00、2時間")
            .assert(hasClickLabel("この日のタイムラインを開く"))
            .performClick()
        assertEquals(at(10, 10, 12), opened?.startTime)
    }

    @Test
    fun `月ごとのまとめと時刻の書き方`() {
        val months = visitsByMonth(history.visits, zone)
        assertEquals(listOf(YearMonth.of(2026, 10), YearMonth.of(2026, 9)), months.map { it.month })
        assertEquals(listOf(3, 1), months.map { it.visits.size })
        assertEquals("2025年11月〜2026年10月", monthlyRangeText(history))
        assertEquals("直近12か月の訪問はありません", monthlyVisitsDescription(List(12) { YearMonth.of(2026, it + 1) to 0 }))
        // 日をまたぐ訪問は、終わりに日付を添える
        assertEquals("21:00〜10/18 7:00", visitTimeRange(visit(at(10, 17, 21), at(10, 18, 7)), zone))
    }

    @Test
    fun `多い曜日・時間帯の一言は、偏りがないときは出さない`() {
        assertEquals("土曜日・日曜日に来ることが多い", frequentWeekdaysText(listOf(0, 0, 0, 0, 0, 3, 3)))
        assertNull(frequentWeekdaysText(listOf(1, 1, 1, 0, 0, 0, 0)))
        assertNull(frequentWeekdaysText(List(7) { 0 }))
        assertNull(frequentArrivalText(listOf(ArrivalBand.MORNING to 2, ArrivalBand.NIGHT to 2)))
        assertEquals("夜（19〜24時）に来ることが多い", frequentArrivalText(listOf(ArrivalBand.MORNING to 1, ArrivalBand.NIGHT to 2)))
    }
}
