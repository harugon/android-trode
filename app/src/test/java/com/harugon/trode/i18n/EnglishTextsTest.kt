package com.harugon.trode.i18n

import android.app.Application
import android.app.LocaleManager
import android.content.Context
import android.os.LocaleList
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.R
import com.harugon.trode.time.FakeClock
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.StatsPeriod
import com.harugon.trode.timeline.TripRoutes
import com.harugon.trode.ui.SearchResults
import com.harugon.trode.ui.UiFormats
import com.harugon.trode.ui.YearRecapText
import com.harugon.trode.ui.screens.SearchContent
import com.harugon.trode.ui.screens.periodTitle
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 日本語以外の端末では英語で出し、動かしたまま言語を変えても前の言語が残らないこと
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS")
class EnglishTextsTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun install() = Texts.install(ApplicationProvider.getApplicationContext<Context>())

    @After
    fun reset() = Texts.reset()

    private val first = LocalDate.of(2026, 12, 28)

    @Test
    fun `日付・期間・長さを英語で書く`() {
        assertEquals("Mon, Dec 28, 2026", periodTitle(StatsPeriod.DAY, first, first))
        assertEquals("Dec 2026", periodTitle(StatsPeriod.MONTH, first, first))
        assertEquals("1 h 5 min", UiFormats.duration(65 * 60_000L))
        assertEquals("1,234" to "hours", YearRecapText.hoursWithUnit(1234 * 3_600_000L))
        assertEquals("1 day", txtCount(R.plurals.days_2, 1, 1))
        assertEquals("2 days", txtCount(R.plurals.days_2, 2, 2))
    }

    @Test
    fun `文を用意していない言語の端末では、日付も英語にする`() {
        RuntimeEnvironment.setQualifiers("fr-rFR")
        assertEquals("Mon, Dec 28, 2026", periodTitle(StatsPeriod.DAY, first, first))
        assertEquals("Walking", MovementMode.WALKING.label)
    }

    @Test
    fun `動かしたまま言語を変えると、名前も日付の書き方も変わる`() {
        val labels by localized { listOf(MovementMode.WALKING.label, periodTitle(StatsPeriod.DAY, first, first)) }
        assertEquals(listOf("Walking", "Mon, Dec 28, 2026"), labels)
        RuntimeEnvironment.setQualifiers("ja-rJP")
        assertEquals(listOf("徒歩", "2026年12月28日(月)"), labels)
    }

    @Test
    fun `「アプリの言語」を決めていれば、画面を閉じて端末の言語に戻っても、決めた言語で書く`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val manager = app.getSystemService(LocaleManager::class.java)
        manager.applicationLocales = LocaleList.forLanguageTags("ja")
        app.onConfigurationChanged(app.resources.configuration)
        assertEquals("en", app.resources.configuration.locales[0].language)
        assertEquals("徒歩", MovementMode.WALKING.label)
        assertEquals("2026年12月28日(月)", periodTitle(StatsPeriod.DAY, first, first))

        // 「システムのデフォルト」に戻すと、端末の言語になる
        manager.applicationLocales = LocaleList.getEmptyLocaleList()
        app.onConfigurationChanged(app.resources.configuration)
        assertEquals("Walking", MovementMode.WALKING.label)
    }

    @Test
    fun `道路は英語名を先に使い、路線の集計で突き合わせる線路の名前は変えない`() {
        val json = """
            {"elements": [
              {"type": "way", "id": 1, "tags": {"highway": "motorway", "name": "名神高速道路", "name:en": "Meishin Expressway"},
               "geometry": [{"lat": 35.0, "lon": 135.0}, {"lat": 35.0, "lon": 135.1}]},
              {"type": "way", "id": 2, "tags": {"highway": "primary", "name": "御堂筋"},
               "geometry": [{"lat": 35.0, "lon": 135.0}, {"lat": 35.0, "lon": 135.1}]},
              {"type": "way", "id": 3, "tags": {"railway": "rail", "name": "山手線", "name:en": "Yamanote Line"},
               "geometry": [{"lat": 35.0, "lon": 135.0}, {"lat": 35.0, "lon": 135.1}]}
            ]}
        """
        assertEquals(listOf("Meishin Expressway", "御堂筋", "山手線"), TripRoutes.parse(json).ways.map { it.name })
        RuntimeEnvironment.setQualifiers("ja-rJP")
        assertEquals(listOf("名神高速道路", "御堂筋", "山手線"), TripRoutes.parse(json).ways.map { it.name })
    }

    @Test
    fun `日本語で聞く「履歴に聞く」は、英語の画面には出さない`() {
        val clock = FakeClock.at(LocalDateTime.of(2026, 10, 22, 12, 0), ZoneId.of("America/New_York"))
        compose.setContent {
            CompositionLocalProvider(LocalAppClock provides clock) {
                TrodeTheme(darkTheme = false) {
                    SearchContent(
                        query = "", results = SearchResults("", emptyList()), suggestions = emptyList(),
                        onQueryChange = {}, onOpenPlace = {}, onAsk = {}, requestFocus = false
                    )
                }
            }
        }
        compose.onNodeWithText("Search places you have visited by part of a name, shop or address").assertExists()
        compose.onNodeWithText("Ask your history").assertDoesNotExist()
    }
}
