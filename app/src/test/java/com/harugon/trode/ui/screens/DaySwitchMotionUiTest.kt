package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

/**
 * 日を移って新しい日の区間を待つ間は、薄くして逃がした前の日の一覧を押せない
 */
@RunWith(RobolectricTestRunner::class)
class DaySwitchMotionUiTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `新しい日を読み込んでいる間は前の日のカードを押せず、届いたら押せる`() {
        val day1 = LocalDate.of(2026, 12, 16)
        val day2 = day1.plusDays(1)
        var date by mutableStateOf(day1)
        var itemsDate by mutableStateOf(day1)
        var clicks = 0
        compose.setContent {
            val motion = rememberDaySwitchMotion(date, itemsDate)
            Box(Modifier.daySwitch(motion)) {
                Button(onClick = { clicks++ }) { Text("カード") }
            }
        }
        compose.onNodeWithText("カード").performClick()
        assertEquals(1, clicks)

        // 翌日へ移ったが、区間はまだ前の日のまま（読み込み中）
        date = day2
        compose.waitForIdle()
        compose.onNodeWithText("カード").assertDoesNotExist()

        // 新しい日の区間が届いたら、また押せる
        itemsDate = day2
        compose.waitForIdle()
        compose.onNodeWithText("カード").performClick()
        assertEquals(2, clicks)
    }
}
