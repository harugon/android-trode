package com.harugon.trode.ui.components

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MapActionDockUiTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `コンパクトに並べても再生と全画面はそれぞれ48dpで押せる`() {
        var played = 0
        val fullscreen = mutableStateOf(false)
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                MapActionDock(
                    onReplayClick = { played++ },
                    onFullscreenClick = { fullscreen.value = !fullscreen.value },
                    isFullscreen = fullscreen.value
                )
            }
        }

        compose.onNodeWithContentDescription("この日を再生")
            .assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp).performClick()
        assertEquals(1, played)
        compose.onNodeWithContentDescription("全画面")
            .assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp).performClick()
        compose.onNodeWithContentDescription("全画面を閉じる").performClick()
        compose.onNodeWithContentDescription("全画面").assertExists()
    }

    @Test
    fun `再生できない日や横並びの画面では使える操作のみ出す`() {
        val canReplay = mutableStateOf(false)
        val canFullscreen = mutableStateOf(true)
        compose.setContent {
            TrodeTheme(darkTheme = true) {
                MapActionDock(
                    onReplayClick = if (canReplay.value) ({}) else null,
                    onFullscreenClick = if (canFullscreen.value) ({}) else null,
                    isFullscreen = false
                )
            }
        }

        compose.onNodeWithContentDescription("この日を再生").assertDoesNotExist()
        compose.onNodeWithContentDescription("全画面").assertExists()

        compose.runOnIdle {
            canReplay.value = true
            canFullscreen.value = false
        }
        compose.onNodeWithContentDescription("この日を再生").assertExists()
        compose.onNodeWithContentDescription("全画面").assertDoesNotExist()

        compose.runOnIdle { canReplay.value = false }
        compose.onNodeWithContentDescription("この日を再生").assertDoesNotExist()
        compose.onNodeWithContentDescription("全画面").assertDoesNotExist()
    }
}
