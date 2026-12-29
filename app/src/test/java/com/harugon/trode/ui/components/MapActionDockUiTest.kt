package com.harugon.trode.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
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
    fun `再生と経路の全体表示はアイコンのみで、それぞれ48dp以上で押せる`() {
        var played = 0
        var fitted = 0
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                MapActionDock(
                    onFitClick = { fitted++ },
                    onReplayClick = { played++ }
                )
            }
        }

        compose.onNodeWithText("再生").assertDoesNotExist()
        compose.onNodeWithText("全体").assertDoesNotExist()
        compose.onNodeWithContentDescription("この日を再生")
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithContentDescription("全体表示")
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, played)
        assertEquals(1, fitted)
        compose.onNodeWithContentDescription("全画面").assertDoesNotExist()
    }

    @Test
    fun `全体に戻したときや再生できない日は必要な操作のみ出す`() {
        val canReplay = mutableStateOf(true)
        val canFit = mutableStateOf(false)
        compose.setContent {
            TrodeTheme(darkTheme = true) {
                Box(Modifier.width(300.dp)) {
                    MapActionDock(
                        onFitClick = if (canFit.value) ({ canFit.value = false }) else null,
                        onReplayClick = if (canReplay.value) ({}) else null,
                        modifier = Modifier.align(Alignment.CenterEnd)
                    )
                }
            }
        }

        val replayBounds = compose.onNodeWithContentDescription("この日を再生").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithContentDescription("全体表示").assertDoesNotExist()

        compose.runOnIdle { canFit.value = true }
        compose.onNodeWithContentDescription("全体表示").assertExists()
        // 「全体」が出ても再生の位置は動かない
        assertEquals(replayBounds, compose.onNodeWithContentDescription("この日を再生").fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithContentDescription("全体表示").performClick()
        compose.onNodeWithContentDescription("全体表示").assertDoesNotExist()
        compose.onNodeWithContentDescription("この日を再生").assertExists()

        compose.runOnIdle {
            canReplay.value = false
            canFit.value = true
        }
        compose.onNodeWithContentDescription("この日を再生").assertDoesNotExist()
        compose.onNodeWithContentDescription("全体表示").assertExists()

        compose.onNodeWithContentDescription("全体表示").performClick()
        compose.onNodeWithContentDescription("全体表示").assertDoesNotExist()
    }
}
