package com.harugon.trode.ui.screens

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.harugon.trode.diagnostics.DebugReportRequest
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

/**
 * 不具合の報告の入力: 初めの日・期間の選び方・入れるものの選び方が、作る依頼にそのまま入る
 */
@RunWith(RobolectricTestRunner::class)
class DebugReportFormUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.now()
    private var submitted: DebugReportRequest? = null

    private fun show(initial: LocalDate) {
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                DebugReportForm(initialDate = initial, onSubmit = { submitted = it }, onDismiss = {})
            }
        }
    }

    @Test
    fun `初めはその日だけで、すべてを入れる`() {
        val day = today.minusDays(4)
        show(day)
        compose.onNodeWithText("作る").performClick()
        assertEquals(DebugReportRequest(day, day), submitted)
    }

    @Test
    fun `期間・何が起きたか・入れるものを選べる`() {
        show(today)
        compose.onNodeWithText("7日間").performClick()
        compose.onNodeWithText("何が起きましたか").performTextInput("記録が止まった")
        compose.onNodeWithText("入れるものを選ぶ").performScrollTo().performClick()
        compose.onNodeWithText("その期間の記録（DB）").performScrollTo().performClick()
        compose.onNodeWithText("アプリのログ").performScrollTo().performClick()
        compose.onNodeWithText("4つのうち 2つ").assertExists()
        compose.onNodeWithText("作る").performClick()
        assertEquals(
            DebugReportRequest(today.minusDays(6), today, note = "記録が止まった", database = false, appLog = false),
            submitted
        )
    }
}
