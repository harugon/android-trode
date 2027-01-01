package com.harugon.trode.ui.screens

import android.os.CancellationSignal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.harugon.trode.lock.AuthResult
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppLockScreenUiTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var asked = 0
    private var answer: (AuthResult) -> Unit = {}
    private var unlocked = 0

    private fun showLock() = compose.setContent {
        TrodeTheme(darkTheme = false) {
            AppLockScreen(onUnlock = { unlocked++ }, authenticate = { _, _, result -> asked++; answer = result; CancellationSignal() })
        }
    }

    private fun leaveAndReturn() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
    }

    @Test
    fun `開いたらすぐに確認を出し、確かめられたらロックを外す`() {
        showLock()
        compose.onNodeWithText("Trode はロック中です").assertIsDisplayed()
        assertEquals(1, asked)
        compose.runOnIdle { answer(AuthResult.OK) }
        assertEquals(1, unlocked)
    }

    @Test
    fun `本人がやめたら、ボタンを押すまで出し直さない`() {
        showLock()
        compose.runOnIdle { answer(AuthResult.DECLINED) }
        leaveAndReturn()
        assertEquals(1, asked)
        compose.onNodeWithText("ロックを解除").performClick()
        compose.waitForIdle()
        assertEquals(2, asked)
        assertEquals(0, unlocked)
    }

    @Test
    fun `画面を離れて途切れたら、戻ったときに出し直す。出ている間は重ねない`() {
        showLock()
        compose.waitForIdle()
        leaveAndReturn()
        assertEquals("まだ出ている", 1, asked)
        compose.runOnIdle { answer(AuthResult.INTERRUPTED) }
        leaveAndReturn()
        assertEquals(2, asked)
    }

    @Test
    fun `ロックするとダイアログも消え、外すと開いていた画面と入力の続きに戻る`() {
        var locked by mutableStateOf(false)
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                AppLockGate(locked, lockScreen = { Text("鍵") }) {
                    val nav = rememberNavController()
                    NavHost(nav, startDestination = "list") {
                        composable("list") { TextButton(onClick = { nav.navigate("detail") }) { Text("一覧") } }
                        composable("detail") {
                            var count by rememberSaveable { mutableIntStateOf(0) }
                            AlertDialog(onDismissRequest = {}, title = { Text("自宅 $count") }, confirmButton = { TextButton({ count++ }) { Text("足す") } })
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("一覧").performClick()
        compose.onNodeWithText("足す").performClick()
        compose.onNodeWithText("自宅 1").assertIsDisplayed()

        locked = true
        compose.waitForIdle()
        compose.onNodeWithText("鍵").assertIsDisplayed()
        compose.onNodeWithText("自宅 1").assertDoesNotExist()

        locked = false
        compose.waitForIdle()
        compose.onNodeWithText("自宅 1").assertIsDisplayed()
    }
}
