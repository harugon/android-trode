package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import com.harugon.trode.data.local.RailDecisionEntity
import com.harugon.trode.time.FakeClock
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.RailFixtures
import com.harugon.trode.timeline.RailFixtures.Ride
import com.harugon.trode.timeline.RailRecords
import com.harugon.trode.timeline.RailRides
import com.harugon.trode.ui.PlacesMode
import com.harugon.trode.ui.RailLineDetail
import com.harugon.trode.ui.RailwaysUiState
import com.harugon.trode.ui.components.RailOverlay
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDateTime
import java.time.ZoneId

/** 鉄道: 乗った距離・自動で塗った知らせ・確かめてほしい移動・路線の詳細 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ja-rJP-w360dp-h760dp-xhdpi")
class RailwaysScreenTest {
    @get:Rule val compose = createComposeRule()

    private companion object {
        fun at(year: Int, month: Int, day: Int) = LocalDateTime.of(year, month, day, 9, 0).atZone(ZoneId.of("Asia/Tokyo")).toInstant().toEpochMilli()
        val network = RailFixtures.network
        val subway = Ride("半蔵門線", "東京メトロ", "渋谷", "大手町")
        val found by lazy {
            listOf(
                RailFixtures.day(at(2026, 12, 20) to listOf(Ride("江ノ島電鉄線", "江ノ島電鉄", "藤沢", "鎌倉"))),
                RailFixtures.day(at(2025, 10, 3) to listOf(Ride("横須賀線", "JR東日本", "大船", "鎌倉"))),
                RailFixtures.day(at(2026, 12, 18) to listOf(subway), at(2026, 12, 17) to listOf(subway), hidden = true)
            ).flatMap { RailFixtures.matches(it) }
        }
    }

    private fun state(records: RailRecords, line: String? = null): RailwaysUiState {
        val record = records.lines.firstOrNull { it.line.name == line }
        return RailwaysUiState(
            network, records, RailOverlay(network, records.lines.flatMap { it.edges }.toSet(), record),
            record?.let { RailLineDetail(it, RailRides.sections(network, it.line.id, it.edges), RailRides.rest(network, it.line.id, it.edges)) }
        )
    }

    private fun show(state: () -> RailwaysUiState, actions: RailwaysActions = RailwaysActions()) = compose.setContent {
        CompositionLocalProvider(LocalAppClock provides FakeClock(at(2026, 12, 24))) {
            TrodeTheme(darkTheme = false) { RailwaysContent(state(), actions) { _, _, _, modifier -> Box(modifier) } }
        }
    }

    private fun scrollTo(text: String) = compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = true))

    @Test
    fun 乗った距離と自動で塗った路線を読んで路線を開ける() {
        val selected = mutableListOf<Int?>()
        show({ state(RailRides.records(network, found, emptyList())) }, RailwaysActions(onSelect = { selected += it }))
        compose.onNodeWithContentDescription("全国の鉄道 27,205キロのうち、14キロに乗りました").assertIsDisplayed()
        compose.onNodeWithContentDescription("完乗 1路線").assertIsDisplayed()
        compose.onNodeWithText("12月20日(日)の移動から江ノ島電鉄線を自動で塗りました").performClick()
        scrollTo("9.9 / 9.9 km")
        compose.onNodeWithText("横須賀線", substring = true).performScrollTo().performClick()
        assertEquals(listOf<Int?>(RailFixtures.line("江ノ島電鉄線", "江ノ島電鉄"), RailFixtures.line("横須賀線", "JR東日本")), selected)
        scrollTo("国土数値情報（鉄道）")
        compose.onNodeWithText("この端末の中だけで行います", substring = true).assertExists()
    }

    @Test
    fun はっきりしない地下鉄は路線を選ぶか鉄道ではないと答えられる() {
        val confirmed = mutableListOf<List<String>>()
        var rejected = 0
        val records = RailRides.records(network, found, emptyList())
        show({ state(records) }, RailwaysActions(
            onConfirm = { _, option -> confirmed += option.legs.map { network.lines[it.line].name } }, onReject = { rejected++ }
        ))
        scrollTo("渋谷 → 大手町")
        compose.onNodeWithText("12月18日(金)・ほか1回も同じ区間・どの路線に乗りましたか？").assertIsDisplayed()
        scrollTo("半蔵門線")
        compose.onNodeWithText("半蔵門線").performClick()
        compose.onNodeWithText("鉄道ではない").performClick()
        assertEquals(listOf(listOf("半蔵門線")), confirmed)
        assertEquals(1, rejected)
    }

    @Test
    fun 路線の詳細にまだの区間と乗った日を出し移動を外せる() {
        val removed = mutableListOf<Long>()
        val opened = mutableListOf<Long>()
        show(
            { state(RailRides.records(network, found, emptyList()), "横須賀線") },
            RailwaysActions(onRemove = { removed += it.start }, onOpenRide = { opened += it.start })
        )
        compose.onNodeWithText("まだの区間").assertIsDisplayed()
        compose.onNodeWithText("久里浜", substring = true).assertExists()
        scrollTo("2025年10月3日(金)・自動")
        compose.onNodeWithText("2025年10月3日(金)・自動").performClick()
        compose.onNodeWithContentDescription("この移動の操作").performClick()
        // 自動で塗った移動には、戻すものがない
        compose.onNodeWithText("アプリの判定に戻す").assertDoesNotExist()
        compose.onNodeWithText("この移動を外す").performClick()
        assertEquals(listOf(at(2025, 10, 3)), removed)
        assertEquals(listOf(at(2025, 10, 3)), opened)
    }

    @Test
    fun 外した移動は一覧の下から元に戻せる() {
        val restored = mutableListOf<List<Long>>()
        val decision = RailDecisionEntity(7, at(2025, 10, 3), found[1].end, accepted = false, route = "", createdAt = 1)
        show({ state(RailRides.records(network, found, listOf(decision))) }, RailwaysActions(onRestore = { restored += it.decisionIds }))
        scrollTo("外した移動（1）")
        compose.onNodeWithText("外した移動（1）").performClick()
        scrollTo("元に戻す")
        compose.onNodeWithText("元に戻す").performClick()
        assertEquals(listOf(listOf(7L)), restored)
    }

    @Test
    fun 調べている間とまだ乗っていないときと読めなかったときを出し分ける() {
        var retried = 0
        val state = mutableStateOf(state(RailRecords()).copy(progress = "乗った鉄道を調べています　20日 / 400日"))
        show({ state.value }, RailwaysActions(onRetry = { retried++ }))
        compose.onNodeWithText("乗った鉄道を調べています　20日 / 400日").assertIsDisplayed()
        // 調べ終わるまでは、乗っていないと決めつけない
        compose.onNodeWithText("電車の移動を記録すると", substring = true).assertDoesNotExist()
        state.value = state.value.copy(progress = null)
        compose.onNodeWithText("電車の移動を記録すると", substring = true).assertExists()
        state.value = RailwaysUiState(failed = true)
        compose.onNodeWithText("もう一度試す").performClick()
        assertEquals(1, retried)
    }

    @Test
    fun 選んだ路線は乗っていない区間も描きほかの路線は淡くする() {
        val records = RailRides.records(network, found, emptyList())
        fun kinds(overlay: RailOverlay) = overlay.features.features()!!.map { it.getStringProperty("kind") }.toSet()
        assertEquals(setOf("ridden"), kinds(state(records).overlay!!))
        val selected = state(records, "横須賀線").overlay!!
        assertEquals(setOf("ridden", "rest", "other"), kinds(selected))
        // 選んだ路線（大船〜久里浜）に寄せる
        assertTrue(selected.bounds.minOf { it.latitude } < 35.24)
        assertFalse(selected.bounds.minOf { it.longitude } < 139.52)
        // まだ乗っていなければ、日本全体を出す
        assertTrue(RailOverlay(network, emptySet()).bounds.maxOf { it.latitude } > 45)
    }

    @Test
    fun 場所タブの4つの切り替えは文字を大きくしても選べる() {
        val picked = mutableListOf<Int>()
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 2f)) {
                TrodeTheme(darkTheme = false) { ChoiceButtons(PlacesMode.entries.map { it.label }, 2, { picked += it }) }
            }
        }
        compose.onNodeWithText("鉄道").assertIsOn()
        compose.onNodeWithText("市区町村").performScrollTo().performClick()
        assertEquals(listOf(3), picked)
    }

    @Test
    fun 乗った日に合っているか答え合っているとしたあとでも修正できる() {
        val log = mutableListOf<String>()
        val key = RailRides.records(network, found, emptyList()).lines.first { it.line.name == "横須賀線" }.rides.single().let { RailRides.key(network, it) }
        val decisions = mutableStateOf(emptyList<RailDecisionEntity>())
        show({ state(RailRides.records(network, found, decisions.value), "横須賀線") }, RailwaysActions(
            onCorrect = { log += "正しい" }, onWrong = { _, instead -> log += "正しくない$instead" }, onAskAgain = { log += "戻す${it.decisionIds}" }
        ))
        fun menu(item: String) {
            compose.onNode(hasScrollToNodeAction()).performScrollToNode(androidx.compose.ui.test.hasContentDescription("この移動の操作"))
            compose.onNodeWithContentDescription("この移動の操作").performClick()
            compose.onNodeWithText(item).performClick()
        }
        menu("この路線で合っている")
        decisions.value = listOf(RailDecisionEntity(3, at(2025, 10, 3), found[1].end, accepted = true, route = key, createdAt = 1))
        scrollTo("合っていると確かめた路線")
        menu("修正する")
        compose.onNodeWithText("分からない").performClick()
        compose.onNodeWithText("決定").performClick()
        menu("アプリの判定に戻す")
        assertEquals(listOf("正しい", "正しくないnull", "戻す[3]"), log)
    }
}
