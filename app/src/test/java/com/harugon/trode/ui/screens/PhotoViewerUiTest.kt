package com.harugon.trode.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.IntSize
import com.harugon.trode.photos.LinkedPhoto
import com.harugon.trode.time.FakeClock
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 写真を大きく見る画面: めくる・拡大する・外す・閉じる
 */
@RunWith(RobolectricTestRunner::class)
class PhotoViewerUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val photos = (1..6).map { LinkedPhoto("content://photo/$it", it * 60_000L) }
    private val removed = mutableListOf<LinkedPhoto>()
    private var closed = 0

    private fun show(start: LinkedPhoto, list: List<LinkedPhoto> = photos) = compose.setContent {
        CompositionLocalProvider(LocalAppClock provides FakeClock(0L)) {
            TrodeTheme(darkTheme = false) { PhotoViewer(list, start, "見本の店", onDismiss = { closed++ }, onRemove = { removed += it }) }
        }
    }

    @Test
    fun `押した写真から始まり、一覧に出ない5枚目以降へもめくれて、見ている写真を外す`() {
        show(photos[3])
        compose.onNodeWithText("見本の店").assertExists()
        compose.onNodeWithText("4 / 6").assertExists()
        compose.onRoot().performTouchInput { swipeLeft() }
        compose.onNodeWithText("5 / 6").assertExists()
        compose.onNodeWithText("記録から外す").performClick()
        assertEquals(listOf(photos[4]), removed)
        compose.onNodeWithContentDescription("閉じる").performClick()
        assertEquals(1, closed)
    }

    @Test
    fun `拡大している間はめくらず、戻すとまためくれる`() {
        show(photos[0])
        compose.onRoot().performTouchInput { doubleClick() }
        compose.waitForIdle()
        compose.onRoot().performTouchInput { swipeLeft() }
        compose.onNodeWithText("1 / 6").assertExists()
        compose.onRoot().performTouchInput { doubleClick() }
        compose.waitForIdle()
        compose.onRoot().performTouchInput { swipeLeft() }
        compose.onNodeWithText("2 / 6").assertExists()
    }

    @Test
    fun `写真を押すと文字とボタンが隠れ、もう一度押すと戻る`() {
        show(photos[0])
        val tap = { compose.onRoot().performTouchInput { down(center); up() }; compose.mainClock.advanceTimeBy(1_000); compose.waitForIdle() }
        tap()
        compose.onNodeWithText("記録から外す").assertDoesNotExist()
        tap()
        compose.onNodeWithText("記録から外す").assertExists()
    }

    @Test
    fun `1枚だけなら、何枚目かは出さない`() {
        show(photos[0], listOf(photos[0]))
        compose.onNodeWithText("1 / 1").assertDoesNotExist()
        assertTrue(removed.isEmpty())
    }

    @Test
    fun `拡大した写真は、端より内側へは動かない`() {
        val size = IntSize(100, 200)
        assertEquals(Offset(50f, -100f), zoomOffset(Offset(80f, -300f), 2f, size))
        assertEquals(Offset(0f, 0f), zoomOffset(Offset(80f, 80f), 1f, size))
    }
}
