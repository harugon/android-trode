package com.harugon.trode.ui.components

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
class MapFitButtonUiTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `経路の全体表示はアイコンのみで、48dp以上で押せる`() {
        var fitted = 0
        compose.setContent {
            TrodeTheme(darkTheme = false) { MapFitButton(onClick = { fitted++ }) }
        }
        compose.onNodeWithText("全体").assertDoesNotExist()
        compose.onNodeWithContentDescription("全体表示")
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, fitted)
        // 1日の再生は、地図ではなく日付の右のメニューから始める
        compose.onNodeWithContentDescription("この日を再生").assertDoesNotExist()
    }
}
