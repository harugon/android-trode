package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.harugon.trode.timeline.MunicipalityEvent
import com.harugon.trode.timeline.MunicipalityLevel
import com.harugon.trode.timeline.MunicipalityMap
import com.harugon.trode.timeline.MunicipalityRecords
import com.harugon.trode.ui.MunicipalitiesUiState
import com.harugon.trode.ui.components.MunicipalityShapes
import com.harugon.trode.ui.components.MunicipalityViewport
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import com.harugon.trode.region.countryName
import com.harugon.trode.timeline.CountryMap
import com.harugon.trode.ui.WorldPaint
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.util.Locale

/** 市区町村: 達成率・新しく塗った一覧・都道府県と全国の行き来と、地図の形 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ja-rJP-w360dp-h760dp-xhdpi")
class MunicipalitiesScreenTest {
    @get:Rule val compose = createComposeRule()

    private companion object {
        val map by lazy { MunicipalityMap.load() }
        const val HAKONE = 14382
        const val HAYAMA = 14301
        const val KAMAKURA = 14204
        const val HACHIJO = 13401
    }

    private fun event(code: Int, level: MunicipalityLevel, date: LocalDate) = MunicipalityEvent(code, level, date, 0, 1, 1)
    private val events = listOf(
        event(HAKONE, MunicipalityLevel.SLEPT, LocalDate.of(2020, 12, 12)),
        event(HAYAMA, MunicipalityLevel.STAYED, LocalDate.of(2020, 11, 3)),
        event(KAMAKURA, MunicipalityLevel.PASSED, LocalDate.of(2020, 6, 7))
    )
    private val records = MunicipalityRecords(events.associate { it.code to it.level }, events)

    @Test
    fun 都道府県の達成率と新しく塗った市町村を読んで日を開ける() {
        val opened = mutableListOf<MunicipalityEvent>()
        val selected = mutableListOf<Int?>()
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                MunicipalitiesContent(MunicipalitiesUiState(map, records, 14), { selected += it }, { opened += it }, {}, Modifier.fillMaxSize())
            }
        }
        compose.onNodeWithContentDescription("神奈川県。33市町村のうち3を塗りました").assertIsDisplayed()
        compose.onNodeWithContentDescription("泊まった 1、立ち寄った 1、通過した 1、まだ 30").assertIsDisplayed()
        compose.onNodeWithText("国土数値情報（行政区域）を加工").assertIsDisplayed()
        compose.onNodeWithText("2020年12月12日(土)・初めて泊まった", substring = true).performClick()
        assertEquals(listOf(events[0]), opened)
        compose.onNodeWithText("全国を見る").performClick()
        assertEquals(listOf<Int?>(null), selected)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("まだの市町村（30）"))
        compose.onNodeWithText("横浜市", substring = true).assertExists()
    }

    @Test
    fun 全国では都道府県ごとの達成率から選べる() {
        val selected = mutableListOf<Int?>()
        compose.setContent {
            TrodeTheme(darkTheme = true) {
                MunicipalitiesContent(MunicipalitiesUiState(map, records, null), { selected += it }, {}, {}, Modifier.fillMaxSize())
            }
        }
        compose.onNodeWithContentDescription("全国。1741市区町村のうち3を塗りました").assertIsDisplayed()
        compose.onNodeWithText("神奈川県 箱根町", substring = true).assertExists()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasContentDescription("62区市町村のうち0を塗りました", substring = true))
        compose.onNodeWithText("東京都").performClick()
        assertEquals(listOf<Int?>(13), selected)
    }

    @Test
    fun 通過を調べている間は途中の結果をまだと決めつけない() {
        val state = mutableStateOf(MunicipalitiesUiState(map, records, 14, progress = "通過した市区町村を調べています　20日 / 400日"))
        var retried = 0
        compose.setContent {
            TrodeTheme(darkTheme = false) { MunicipalitiesContent(state.value, {}, {}, { retried++ }, Modifier.fillMaxSize()) }
        }
        compose.onNodeWithText("通過した市区町村を調べています　20日 / 400日").assertIsDisplayed()
        compose.onNodeWithText("まだの市町村", substring = true).assertDoesNotExist()
        state.value = state.value.copy(progress = null, failed = true)
        compose.onNodeWithText("もう一度試す").performClick()
        assertEquals(1, retried)
    }

    private val world by lazy { CountryMap.load().paintable { countryName(it, Locale.JAPANESE) } }
    private val japan = CountryMap.codeOf("JP")
    private val singapore = CountryMap.codeOf("SG")
    private val trips = listOf(
        event(singapore, MunicipalityLevel.SLEPT, LocalDate.of(2020, 10, 2)),
        event(CountryMap.codeOf("US"), MunicipalityLevel.STAYED, LocalDate.of(2019, 10, 2)),
        event(japan, MunicipalityLevel.SLEPT, LocalDate.of(2018, 1, 1))
    )
    private val worldPaint by lazy { WorldPaint(world, MunicipalityRecords(trips.associate { it.code to it.level }, trips)) }

    @Test
    fun 日本の外の記録があれば国を塗り日本の市区町村と行き来できる() {
        val state = mutableStateOf(MunicipalitiesUiState(map, records, 14, world = worldPaint, showWorld = true))
        val selected = mutableListOf<Int?>()
        var worlds = 0
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                MunicipalitiesContent(state.value, { selected += it }, {}, {}, Modifier.fillMaxSize(), onShowWorld = { worlds++ })
            }
        }
        compose.onNodeWithContentDescription("訪れた国と地域 3").assertIsDisplayed()
        compose.onNodeWithContentDescription("泊まった 2、立ち寄った 1、通過した 0").assertIsDisplayed()
        compose.onNodeWithText("シンガポール").assertExists()
        compose.onNodeWithText("Natural Earth を加工").assertIsDisplayed()
        compose.onNodeWithText("日本の市区町村").performClick()
        assertEquals(listOf<Int?>(null), selected)
        state.value = state.value.copy(prefecture = null, showWorld = false)
        compose.onNodeWithContentDescription("全国。1741市区町村のうち3を塗りました").assertIsDisplayed()
        compose.onNodeWithText("世界を見る").performClick()
        assertEquals(1, worlds)
    }

    @Test
    fun 日本の記録だけなら世界の地図へ切り替えるボタンを出さない() {
        compose.setContent {
            TrodeTheme(darkTheme = false) { MunicipalitiesContent(MunicipalitiesUiState(map, records, null), {}, {}, {}, Modifier.fillMaxSize()) }
        }
        compose.onNodeWithText("世界を見る").assertDoesNotExist()
    }

    @Test
    fun 日本の記録がなければ日本の市区町村へ切り替えるボタンを出さない() {
        val state = MunicipalitiesUiState(map, MunicipalityRecords(), 13, world = worldPaint, showWorld = true, japan = false)
        compose.setContent { TrodeTheme(darkTheme = false) { MunicipalitiesContent(state, {}, {}, {}, Modifier.fillMaxSize()) } }
        compose.onNodeWithText("日本の市区町村").assertDoesNotExist()
    }

    @Test
    fun 世界の地図の位置から国を引ける() {
        val shapes = MunicipalityShapes.build(world, null, frame, world = true)
        assertTrue(frame.contains(shapes.shapes.first { it.municipality.code == japan }.label))
        // ごく小さな国は、画面の1点に入らないことがある
        shapes.shapes.filter { it.labelRadius > 1f }.forEach { assertEquals(it.municipality.name, shapes.at(it.label)?.name) }
        assertTrue(shapes.extent.width in 900f..1100f)
        assertTrue(shapes.extent.height.isFinite())
    }

    private val frame = Rect(0f, 0f, 1000f, 800f)

    @Test
    fun 地図の位置から市区町村を引け見ていない都道府県は選ばない() {
        val shapes = MunicipalityShapes.build(map, 14, frame)
        assertEquals(33, shapes.shapes.size)
        shapes.shapes.forEach { assertEquals(it.municipality.name, shapes.at(it.label)?.name) }
        // 画面の左上は神奈川県の外（山梨県）
        assertNull(shapes.at(Offset(1f, 1f)))
        val nation = MunicipalityShapes.build(map, null, frame)
        assertEquals(1747, nation.shapes.size)
        assertEquals(listOf(null, MunicipalityLevel.PASSED, MunicipalityLevel.STAYED, MunicipalityLevel.SLEPT), nation.merge { records.levels[it.code] }.map { it.first })
    }

    @Test
    fun 東京都は本土に寄せて出し縮めると離島まで見える() {
        val shapes = MunicipalityShapes.build(map, 13, frame)
        val island = shapes.shapes.first { it.municipality.code == HACHIJO }
        assertFalse(frame.contains(island.label))
        assertTrue(shapes.extent.contains(island.label))
        val viewport = MunicipalityViewport(8f)
        repeat(30) { viewport.transform(frame.center, Offset.Zero, 0.8f, Size(frame.width, frame.height), shapes.extent) }
        // 縮めたうえで上へ動かすと、画面の中に入る
        viewport.transform(frame.center, Offset(0f, -10_000f), 1f, Size(frame.width, frame.height), shapes.extent)
        val top = viewport.toScreen(island.label).y
        viewport.transform(frame.center, Offset(0f, frame.height / 2 - top), 1f, Size(frame.width, frame.height), shapes.extent)
        assertTrue(frame.contains(viewport.toScreen(island.label)))
        assertTrue(viewport.moved)
        viewport.reset()
        assertFalse(viewport.moved)
    }
}
