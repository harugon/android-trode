package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.time.FakeClock
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.ui.DayReplay
import com.harugon.trode.ui.ReplaySpeed
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.replay.DayReplayState
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDateTime

/**
 * 1日のリプレイの操作バー: 再生・一時停止・速さ・今の時刻と区間、フレームごとに時刻が進むこと
 */
@RunWith(RobolectricTestRunner::class)
class DayReplayControlsUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val clock = FakeClock.at(LocalDateTime.of(2026, 12, 8, 0, 0))
    private val midnight = clock.now
    private val minute = 60_000L
    private val hour = 60 * minute

    private fun point(t: Long, lat: Double) = LocationEntity(
        fixTime = t, receivedAt = t, savedAt = t, latitude = lat, longitude = 139.0, accuracy = 5f, provider = "GPS"
    )

    /** 0:00〜8:00 家、8:00〜8:30 歩いて 1.1km、8:30〜10:30 カフェ */
    private val items = listOf(
        TimelineItem(TimelineItem.Kind.VISIT, midnight, midnight + 8 * hour, centerLatitude = 35.0, centerLongitude = 139.0, placeName = "家"),
        TimelineItem(
            TimelineItem.Kind.TRIP, midnight + 8 * hour, midnight + 8 * hour + 30 * minute,
            locations = listOf(point(midnight + 8 * hour, 35.0), point(midnight + 8 * hour + 30 * minute, 35.01)),
            mode = MovementMode.WALKING, distanceMeters = 1_100.0
        ),
        TimelineItem(
            TimelineItem.Kind.VISIT, midnight + 8 * hour + 30 * minute, midnight + 10 * hour + 30 * minute,
            centerLatitude = 35.01, centerLongitude = 139.0, placeName = "カフェ"
        )
    )

    private fun show(state: DayReplayState, onClose: () -> Unit = {}) {
        compose.setContent {
            CompositionLocalProvider(LocalAppClock provides clock) {
                TrodeTheme(darkTheme = false) {
                    val replay = DayReplay.of(items, state.speed)!!
                    DayReplayTicker(state, replay)
                    DayReplayControls(state = state, replay = replay, onClose = onClose)
                }
            }
        }
    }

    @Test
    fun `今の時刻と区間、移動の進んだ距離とこの日の移動を出す`() {
        val state = DayReplayState(initialSpeed = ReplaySpeed.X300)
        state.start(DayReplay.of(items, ReplaySpeed.X300)!!)
        state.playing = false
        state.time = midnight + 8 * hour + 15 * minute
        show(state)
        compose.onNodeWithText("8:15").assertExists()
        compose.onNodeWithText("徒歩で移動中").assertExists()
        compose.onNodeWithText("滞在は早送り").assertExists()
        // この移動の半分（その日の移動はこれだけなので、この日の移動も同じ）
        compose.onAllNodesWithText("0.6km").assertCountEquals(2)
        compose.onNodeWithText("移動 1.1km中").assertExists()
        compose.onNodeWithText("この日 1.1km中").assertExists()
    }

    @Test
    fun `滞在中は着いてからの時間と何番目の滞在かを出す`() {
        val state = DayReplayState(initialSpeed = ReplaySpeed.X300)
        state.start(DayReplay.of(items, ReplaySpeed.X300)!!)
        state.playing = false
        state.time = midnight + 9 * hour
        show(state)
        compose.onNodeWithText("カフェ").assertExists()
        compose.onNodeWithText("30分").assertExists()
        compose.onNodeWithText("滞在 2時間中").assertExists()
        compose.onNodeWithText("2番目").assertExists()
        compose.onNodeWithText("滞在 全2回").assertExists()
        compose.onNodeWithText("1.1km").assertExists()
        compose.onNodeWithText("この日 1.1km中").assertExists()
    }

    /** 操作カードを、[width] の幅と [fontScale] の文字で出し、時刻を変えながら高さと数字の位置を集める */
    private fun assertSteady(width: Int, fontScale: Float) {
        val end = midnight + 10 * hour + 30 * minute
        // 長い滞在・記録なしも通る1日（速さも桁が変わるように、途中で速くする）
        val fast = items[1].copy(locations = (0..30).map { point(midnight + 8 * hour + it * minute, 35.0 + it * it * 0.0004) }, distanceMeters = 40_100.0)
        val day = listOf(items[0], fast, items[2], TimelineItem(TimelineItem.Kind.GAP, end, end + hour))
        val replay = DayReplay.of(day, ReplaySpeed.X300)!!
        val state = DayReplayState(initialSpeed = ReplaySpeed.X300)
        state.start(replay)
        state.playing = false
        compose.setContent {
            CompositionLocalProvider(
                LocalAppClock provides clock,
                LocalDensity provides Density(LocalDensity.current.density, fontScale = fontScale)
            ) {
                TrodeTheme(darkTheme = false) {
                    Box(Modifier.width(width.dp)) {
                        DayReplayControls(state = state, replay = replay, onClose = null, modifier = Modifier.testTag("card"))
                    }
                }
            }
        }
        val seen = mutableSetOf<String>()
        val heights = (listOf(1L, 30, 470) + (480L..510L) + listOf(520L, 600, 629, 640, 680)).map { at ->
            state.time = midnight + at * minute
            compose.waitForIdle()
            seen += replay.frameAt(state.time!!).item.kind.name
            // 右の枠（この日の累計）は、どの区間でも同じ所にある
            val caption = compose.onNodeWithText("この日 40.1km中", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            compose.onNodeWithTag("card").fetchSemanticsNode().size.height to (caption.top to caption.bottom)
        }
        assertEquals(setOf("VISIT", "TRIP", "GAP"), seen)
        assertEquals("区間や数字が変わっても、高さと位置は変わらない", 1, heights.toSet().size)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `移動・滞在・記録なしと数字が変わっても、カードの高さは変わらない`() = assertSteady(360, 1f)

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `狭い画面と大きな文字でも、カードの高さは変わらない`() = assertSteady(320, 1.5f)

    @Test
    fun `再生中はフレームごとに時刻が進み、一時停止で止まる`() {
        val state = DayReplayState(initialSpeed = ReplaySpeed.X300)
        state.start(DayReplay.of(items, ReplaySpeed.X300)!!)
        compose.mainClock.autoAdvance = false
        show(state)
        compose.mainClock.advanceTimeBy(2_000)
        val advanced = state.time!!
        assertTrue("2秒の再生で家の滞在（1.2秒に詰める）を過ぎ、移動に入る", advanced > midnight + 8 * hour)

        compose.onNodeWithContentDescription("一時停止").performClick()
        assertFalse(state.playing)
        val paused = state.time
        compose.mainClock.advanceTimeBy(2_000)
        assertEquals("一時停止している間は進まない", paused, state.time)
    }

    @Test
    fun `シークのつまみを動かしている間は、再生中でも時刻を進めず、離した位置から続ける`() {
        val replay = DayReplay.of(items, ReplaySpeed.X300)!!
        val state = DayReplayState(initialSpeed = ReplaySpeed.X300)
        state.start(replay)
        compose.mainClock.autoAdvance = false
        show(state)
        compose.mainClock.advanceTimeBy(500)

        // つまみを 8:15 に合わせたまま、指を離していない
        val target = midnight + 8 * hour + 15 * minute
        state.seeking = true
        state.time = target
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals("動かしている間は指の位置のまま", target, state.time)
        assertTrue(state.playing)

        // 離したら、その位置から続ける（どこかへ飛ばない）
        state.seeking = false
        compose.mainClock.advanceTimeBy(100)
        val resumed = state.time!!
        assertTrue("離した位置から進む", resumed > target && resumed < target + 2 * minute)
    }

    @Test
    fun `再生中に速さを変えても、同じ瞬間から続ける`() {
        val state = DayReplayState(initialSpeed = ReplaySpeed.X300)
        state.start(DayReplay.of(items, ReplaySpeed.X300)!!)
        compose.mainClock.autoAdvance = false
        show(state)
        compose.mainClock.advanceTimeBy(3_000)
        // 速さの一覧を開く（開く動きの間も再生は続く）
        compose.onNodeWithText("300倍").performClick()
        compose.mainClock.advanceTimeBy(300)
        val before = state.time!!
        assertTrue(before > midnight + 8 * hour)

        compose.onNodeWithText("1200倍").performClick()
        compose.mainClock.advanceTimeBy(100)
        val after = state.time!!
        // 1200倍で 100ms ほど進む（2分）より大きく飛ばない
        assertTrue("速さを変えた瞬間に飛ばない: $before → $after", after >= before && after - before < 5 * minute)
        assertTrue(state.playing)
    }

    @Test
    fun `最後まで再生したら止まり、もう一度押すと最初から`() {
        val replay = DayReplay.of(items, ReplaySpeed.X300)!!
        val state = DayReplayState(initialSpeed = ReplaySpeed.X300)
        state.start(replay)
        compose.mainClock.autoAdvance = false
        show(state)
        compose.mainClock.advanceTimeBy(replay.totalPlayMs.toLong() + 1_000)
        assertFalse(state.playing)
        assertEquals(replay.endTime, state.time)

        compose.onNodeWithContentDescription("最初から再生").performClick()
        assertTrue(state.playing)
        assertEquals(replay.startTime, state.time)
    }

    @Test
    fun `速さのボタンで一覧を開き、選んだ速さに変わる`() {
        val state = DayReplayState(initialSpeed = ReplaySpeed.X300)
        state.start(DayReplay.of(items, ReplaySpeed.X300)!!)
        state.playing = false
        show(state)
        compose.onNodeWithText("300倍").performClick()
        // 遅い方も選べる
        compose.onNodeWithText("10倍").assertExists()
        compose.onNodeWithText("1200倍").performClick()
        assertEquals(ReplaySpeed.X1200, state.speed)
        compose.onNodeWithText("1200倍").assertExists()
    }

    @Test
    fun `閉じるボタンで閉じる`() {
        val state = DayReplayState(initialSpeed = ReplaySpeed.X300)
        state.start(DayReplay.of(items, ReplaySpeed.X300)!!)
        state.playing = false
        var closed = false
        show(state, onClose = { closed = true })
        compose.onNodeWithContentDescription("リプレイを閉じる").performClick()
        assertTrue(closed)
    }

    // 文字の幅を本物のフォントで測る（既定の描き方では文字の幅が正しく出ない）
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `幅の狭い画面と大きな文字でも、数字を省略しない`() {
        val state = DayReplayState(initialSpeed = ReplaySpeed.X300)
        state.start(DayReplay.of(items, ReplaySpeed.X300)!!)
        state.playing = false
        state.time = midnight + 8 * hour + 15 * minute
        compose.setContent {
            CompositionLocalProvider(
                LocalAppClock provides clock,
                LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.5f)
            ) {
                TrodeTheme(darkTheme = false) {
                    Box(Modifier.width(320.dp)) {
                        DayReplayControls(state = state, replay = DayReplay.of(items, state.speed)!!, onClose = {})
                    }
                }
            }
        }
        listOf("0.6km", "この日 1.1km中", "移動 1.1km中", "速さ").forEach { text ->
            compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().forEach { node ->
                val layouts = mutableListOf<TextLayoutResult>()
                node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                val l = layouts.first()
                // 1行のまま、文字の本来の幅がすべて入っている（hasVisualOverflow は、左寄せの文字を幅いっぱいで組むので使えない）
                assertEquals("「$text」が折れている", 1, l.lineCount)
                assertFalse("「$text」が省略されている", l.isLineEllipsized(0))
                assertTrue("「$text」が欠けている", l.size.width >= kotlin.math.ceil(l.multiParagraph.intrinsics.maxIntrinsicWidth))
            }
        }
    }
}
