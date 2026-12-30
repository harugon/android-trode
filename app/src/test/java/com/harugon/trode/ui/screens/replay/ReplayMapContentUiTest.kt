package com.harugon.trode.ui.screens.replay

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.time.FakeClock
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.ui.DayReplay
import com.harugon.trode.ui.ReplaySpeed
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.replay.DayReplayState
import com.harugon.trode.ui.replay.ReplayRouteStyle
import com.harugon.trode.ui.replay.ReplayViewMode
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
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 1日のリプレイの再生専用画面に重ねるもの: 閉じる・日付・見せ方の切り替え・追尾に戻る・「⋯」の再生オプション・隠れる高さ
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ja-rJP-w411dp-h891dp-xxhdpi")
class ReplayMapContentUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val clock = FakeClock.at(LocalDateTime.of(2026, 12, 8, 0, 0))
    private val midnight = clock.now
    private val minute = 60_000L
    private val hour = 60 * minute

    private fun point(t: Long, lat: Double) = LocationEntity(
        fixTime = t, receivedAt = t, savedAt = t, latitude = lat, longitude = 139.0, accuracy = 5f, provider = "GPS"
    )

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

    private val replay = DayReplay.of(items, ReplaySpeed.X300)!!
    private var closed = 0
    private var bottomInset = 0f
    private var topInset = 0f

    private fun show(state: DayReplayState) {
        compose.setContent {
            CompositionLocalProvider(LocalAppClock provides clock) {
                TrodeTheme(darkTheme = false) {
                    ReplayMapContent(
                        state = state,
                        replay = replay,
                        date = LocalDate.of(2026, 12, 8),
                        topPadding = 24.dp,
                        bottomPadding = 16.dp,
                        onClose = { closed++ },
                        onSelectMode = state::selectMode,
                        onAutoZoomChange = state::updateAutoZoom,
                        onInsetsChanged = { top, bottom ->
                            topInset = top.value
                            bottomInset = bottom.value
                        }
                    )
                }
            }
        }
    }

    private fun started(mode: ReplayViewMode = ReplayViewMode.NAVIGATION) = DayReplayState(mode).apply {
        start(replay, LocalDate.of(2026, 12, 8))
        playing = false
        time = midnight + 8 * hour + 15 * minute
    }

    @Test
    fun `日付と見せ方を出し、閉じるボタンで閉じる`() {
        show(started())
        compose.onNodeWithText("12月8日(火)").assertExists()
        compose.onNodeWithContentDescription("リプレイを閉じる").performClick()
        assertEquals(1, closed)
        // 操作カードには閉じるボタンを出さない（見出しの1つだけ）
        compose.onNodeWithText("8:15").assertExists()
    }

    @Test
    fun `見せ方を切り替えると、追い直す`() {
        val state = started()
        show(state)
        state.onUserPan()
        compose.waitForIdle()
        openModes()
        compose.onNodeWithContentDescription("2D：北を上にして追う").performClick()
        assertEquals(ReplayViewMode.FOLLOW_2D, state.viewMode)
        assertTrue(state.following)
    }

    @Test
    fun `指で動かしたら追尾に戻るボタンを出し、押すと追尾に戻る`() {
        val state = started()
        show(state)
        compose.onNodeWithText("追尾に戻る").assertDoesNotExist()
        state.onUserPan()
        compose.waitForIdle()
        compose.onNodeWithText("追尾に戻る").performClick()
        assertTrue(state.following)
        compose.waitForIdle()
        compose.onNodeWithText("追尾に戻る").assertDoesNotExist()
    }

    /** 見せ方の一覧を開く */
    private fun openModes() {
        compose.onNodeWithTag(REPLAY_MODE_SELECTOR_TAG).performClick()
        compose.waitForIdle()
    }

    /** 「⋯」の再生オプションを開く */
    private fun openOptions() {
        compose.onNodeWithContentDescription("再生オプション").performClick()
        compose.waitForIdle()
    }

    @Test
    fun `再生オプションは操作カードに出さず、メニューを開いたときだけ出す`() {
        show(started())
        compose.onNodeWithText("線を描いていく").assertDoesNotExist()
        compose.onNodeWithText("自動ズーム").assertDoesNotExist()
        openOptions()
        compose.onNodeWithText("線を描いていく").assertExists()
        compose.onNodeWithText("自動ズーム").assertExists()
    }

    @Test
    fun `全体の見せ方では全体に戻るボタンにし、自動ズームは出さない`() {
        val state = started(ReplayViewMode.OVERVIEW)
        show(state)
        openOptions()
        compose.onNodeWithText("線を描いていく").assertExists()
        compose.onNodeWithText("自動ズーム").assertDoesNotExist()
        state.onUserPan()
        compose.waitForIdle()
        compose.onNodeWithText("全体に戻る").assertExists()
    }

    @Test
    fun `自動ズームを切り替え、指で縮尺を変えたあとは手動ズーム中と出す`() {
        val state = started()
        show(state)
        openOptions()
        compose.onNodeWithText("自動ズーム").assertIsOn()
        state.onUserZoom()
        compose.waitForIdle()
        compose.onNodeWithText("手動ズーム中").assertExists()
        compose.onNodeWithText("自動ズーム").assertIsOff()
        // 押すと自動に戻す
        compose.onNodeWithText("自動ズーム").performClick()
        assertTrue(state.zoomsAutomatically)
        compose.onNodeWithText("自動ズーム").performClick()
        assertFalse(state.autoZoom)
    }

    @Test
    fun `指で縮尺だけを変えたら、自動ズームに戻るボタンを出す`() {
        val state = started()
        show(state)
        compose.onNodeWithText("自動ズームに戻る").assertDoesNotExist()
        state.onUserZoom()
        compose.waitForIdle()
        compose.onNodeWithText("追尾に戻る").assertDoesNotExist()
        compose.onNodeWithText("自動ズームに戻る").performClick()
        assertTrue(state.zoomsAutomatically)
        compose.waitForIdle()
        compose.onNodeWithText("自動ズームに戻る").assertDoesNotExist()
    }

    @Test
    fun `自動ズームを切っていれば、指で縮尺を変えても戻るボタンは出さない`() {
        val state = started()
        state.updateAutoZoom(false)
        show(state)
        state.onUserZoom()
        compose.waitForIdle()
        compose.onNodeWithText("自動ズームに戻る").assertDoesNotExist()
    }

    @Test
    fun `経路の描き方を切り替える（全体の見せ方でも出す）`() {
        val state = started(ReplayViewMode.OVERVIEW)
        show(state)
        assertEquals(ReplayRouteStyle.AHEAD, state.routeStyle)
        openOptions()
        compose.onNodeWithText("線を描いていく").assertIsOff()
        compose.onNodeWithText("線を描いていく").performClick()
        assertEquals(ReplayRouteStyle.TRAIL, state.routeStyle)
        compose.onNodeWithText("線を描いていく").assertIsOn()
        compose.onNodeWithText("線を描いていく").performClick()
        assertEquals(ReplayRouteStyle.AHEAD, state.routeStyle)
    }

    @Test
    fun `見出しと操作カードで隠れる高さを知らせる`() {
        show(started())
        compose.waitForIdle()
        assertTrue(topInset > 24f)
        assertTrue(bottomInset > 16f)
    }

    @Test
    fun `シネマでは描き方を選べず、シネマの描き方を説明する`() {
        val state = started(ReplayViewMode.CINEMATIC)
        show(state)
        openOptions()
        compose.onNodeWithText("線を描いていく").assertIsNotEnabled().performClick()
        assertEquals(ReplayRouteStyle.AHEAD, state.routeStyle)
        compose.onNodeWithText("シネマでは、通った経路を明るく、これから進む経路を薄く描きます").assertExists()
    }

    @Test
    fun `シネマを選べて、読み上げで説明する`() {
        val state = started()
        show(state)
        openModes()
        compose.onNodeWithContentDescription("シネマ：移動を映像のように振り返る").performClick()
        assertEquals(ReplayViewMode.CINEMATIC, state.viewMode)
        assertTrue(state.following)
        // シネマも追う見せ方なので、自動ズームを出す
        openOptions()
        compose.onNodeWithText("自動ズーム").assertExists()
    }

    @Test
    fun `見出しは閉じる・日付・見せ方・再生オプションを1行に、同じ高さで並べる`() {
        show(started())
        val close = compose.onNodeWithContentDescription("リプレイを閉じる").fetchSemanticsNode().boundsInRoot
        val date = compose.onNodeWithText("12月8日(火)").fetchSemanticsNode().boundsInRoot
        val selector = compose.onNodeWithTag(REPLAY_MODE_SELECTOR_TAG).fetchSemanticsNode().boundsInRoot
        val options = compose.onNodeWithContentDescription("再生オプション").fetchSemanticsNode().boundsInRoot
        val centers = listOf(close, date, selector, options).map { it.center.y }
        assertTrue("同じ行: $centers", centers.max() - centers.min() < 1f)
        assertTrue("左から順に並ぶ", close.right <= date.left && date.right <= selector.left && selector.right <= options.left)
        // 今の見せ方をチップに出す
        compose.onNodeWithText("ナビ").assertExists()
    }

    @Test
    fun `見せ方の一覧から選ぶと閉じ、選んだ見せ方をチップに出す`() {
        val state = started()
        show(state)
        openModes()
        ReplayViewMode.entries.forEach { compose.onNodeWithContentDescription("${it.label}：${it.description}").assertExists() }
        compose.onNodeWithContentDescription("全体：1日の全体を表示").performClick()
        compose.waitForIdle()
        assertEquals(ReplayViewMode.OVERVIEW, state.viewMode)
        compose.onNodeWithContentDescription("2D：北を上にして追う").assertDoesNotExist()
        compose.onNodeWithText("全体").assertExists()
    }

    // 文字の幅を本物のフォントで測る（既定の描き方では文字の幅が正しく出ず、日付が入りきるかを確かめられない）
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "ja-rJP-w320dp-h640dp-xxhdpi")
    fun `狭い画面でも見出しを1行に収める`() {
        show(started())
        val close = compose.onNodeWithContentDescription("リプレイを閉じる").fetchSemanticsNode().boundsInRoot
        val options = compose.onNodeWithContentDescription("再生オプション").fetchSemanticsNode().boundsInRoot
        assertTrue("同じ行: $close / $options", kotlin.math.abs(close.center.y - options.center.y) < 1f)
        assertTrue("画面に収まる: $options", options.right <= 320f * 3f)
        // 日付は省略せず、短い書き方にする
        compose.onNodeWithText("12/8(火)").assertExists()
    }

    @Test
    fun `ナビの移動中だけ、着く場所までの距離を案内する`() {
        val state = started()
        show(state)
        compose.onNodeWithTag(REPLAY_GUIDANCE_TAG).assertExists()
        compose.onNodeWithText("カフェまで", substring = true).assertExists()
        // 滞在中と、ほかの見せ方では出さない
        state.time = midnight + 9 * hour
        compose.waitForIdle()
        compose.onNodeWithTag(REPLAY_GUIDANCE_TAG).assertDoesNotExist()
        state.time = midnight + 8 * hour + 15 * minute
        state.selectMode(ReplayViewMode.FOLLOW_2D)
        compose.waitForIdle()
        compose.onNodeWithTag(REPLAY_GUIDANCE_TAG).assertDoesNotExist()
    }
}
