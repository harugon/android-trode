package com.harugon.trode.ui.screens

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.harugon.trode.backup.BackupLayout
import com.harugon.trode.cloud.DropboxConfig
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Dropbox の項目: つなぐ前はつなぐ項目だけ、つないだら送るものを選べ、接続を切る前に確かめる
 */
@RunWith(RobolectricTestRunner::class)
class DropboxBackupUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private fun show(config: DropboxConfig, running: Boolean = false) {
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    DropboxBackupContent(
                        config = config,
                        running = running,
                        onConnect = { calls += "connect" },
                        onDisconnect = { calls += "disconnect" },
                        onFullBackupChange = { calls += "full=$it" },
                        onLayoutChange = { calls += "layout=$it" },
                        onKeepChange = { calls += "keep=$it" },
                        onDailyJsonChange = { calls += "daily=$it" },
                        onWifiOnlyChange = { calls += "wifi=$it" },
                        onRunNow = { calls += "now" }
                    )
                }
            }
        }
    }

    @Test
    fun `つなぐ前に送るものを選び、選ぶまではつなげない`() {
        show(DropboxConfig())
        compose.onNodeWithText("フルバックアップ（zip）").assertIsOff()
        compose.onNodeWithText("日ごとの JSON").assertIsOff()
        compose.onNodeWithText("先に、送るものを1つ以上選んでください").assertExists()
        compose.onNodeWithText("Dropbox につなぐ").performScrollTo().assertIsNotEnabled().performClick()
        assertEquals(emptyList<String>(), calls)
        compose.onNodeWithText("今すぐ送る").assertDoesNotExist()
    }

    @Test
    fun `選んでいればつなげ、つなぐとすぐに送ると伝える`() {
        show(DropboxConfig(dailyJson = true))
        compose.onNodeWithText("Dropbox につなぐ").performScrollTo().assertIsEnabled().performClick()
        assertEquals(listOf("connect"), calls)
        compose.onNodeWithText("つなぐと、選んだものをすぐに送ります", substring = true).assertExists()
    }

    @Test
    fun `つないだら、フルバックアップと日ごとの JSON を選べる`() {
        show(DropboxConfig(connected = true, accountName = "山田", fullBackup = true, dailyJson = false, lastAt = 1L, lastMessage = "送りました"))
        compose.onNodeWithText("山田").assertExists()
        compose.onNodeWithText("フルバックアップ（zip）").assertIsOn().performClick()
        compose.onNodeWithText("日ごとの JSON").assertIsOff().performClick()
        compose.onNodeWithText("Wi-Fi のときだけ送る").performScrollTo().performClick()
        compose.onNodeWithText("今すぐ送る").performScrollTo().performClick()
        assertEquals(listOf("full=false", "daily=true", "wifi=false", "now"), calls)
        compose.onNodeWithText("送りました").assertExists()
    }

    @Test
    fun `失敗したら理由を出す`() {
        show(DropboxConfig(connected = true, lastAt = 1L, lastError = "Dropbox との接続が無効になりました。もう一度つないでください"))
        compose.onNodeWithText("Dropbox との接続が無効になりました。もう一度つないでください").assertExists()
    }

    @Test
    fun `送っている間は、前の結果の代わりに送っていると出す`() {
        show(DropboxConfig(connected = true, lastAt = 1L, lastError = "前の失敗"), running = true)
        compose.onNodeWithText("送っています…").assertExists()
        compose.onNodeWithText("前の失敗").assertDoesNotExist()
    }

    @Test
    fun `接続を切る前に確かめる`() {
        show(DropboxConfig(connected = true))
        compose.onNodeWithText("Dropbox との接続を切る").performScrollTo().performClick()
        assertEquals(emptyList<String>(), calls)
        compose.onNodeWithText("やめる").performClick()
        assertEquals(emptyList<String>(), calls)
        compose.onNodeWithText("Dropbox との接続を切る").performScrollTo().performClick()
        compose.onNodeWithText("接続を切る").performClick()
        assertEquals(listOf("disconnect"), calls)
    }

    @Test
    fun `フルバックアップの分け方を選べ、1つのファイルなら残す数も選べる`() {
        show(DropboxConfig(fullBackup = true, layout = BackupLayout.FULL))
        compose.onNodeWithText("新しい7個").assertExists()
        compose.onNodeWithText("残す数").performScrollTo().performClick()
        compose.onNodeWithText("新しい3個").performClick()
        compose.onNodeWithText("分け方").performScrollTo().performClick()
        compose.onNodeWithText("月ごとに分ける（おすすめ）").performClick()
        assertEquals(listOf("keep=3", "layout=MONTHLY"), calls)
    }

    @Test
    fun `月ごとに分けるときは残す数を出さない`() {
        show(DropboxConfig(fullBackup = true))
        compose.onNodeWithText("月ごとに分ける。直近7回分の状態を残します").assertExists()
        compose.onNodeWithText("残す数").assertDoesNotExist()
    }
}
