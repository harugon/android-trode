package com.harugon.trode.ui.screens

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.harugon.trode.export.ExportFormat
import com.harugon.trode.export.ExportRange
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 書き出しの画面: 形式と期間の行は1つのラジオボタンとして読み、画面を作り直しても選んだものを保つ
 */
@RunWith(RobolectricTestRunner::class)
class ExportScreenUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val isRadio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)

    @Test
    fun `形式と期間の行は、それぞれ1つのラジオボタンで、押せる所は1つだけ`() {
        compose.setContent { TrodeTheme(darkTheme = false) { ExportScreen(onBackClick = {}, onExportClick = { _, _ -> }) } }
        (ExportFormat.entries.map { it.displayName } + ExportRange.entries.map { it.displayName }).forEach { label ->
            val rows = compose.onAllNodes(hasClickAction() and isRadio and androidx.compose.ui.test.hasAnyDescendant(hasText(label)) or
                (hasClickAction() and isRadio and hasText(label)))
            assertEquals("「$label」の行", 1, rows.fetchSemanticsNodes().size)
        }
        // 行の中のラジオボタンは、別に押せない
        assertEquals(
            ExportFormat.entries.size + ExportRange.entries.size,
            compose.onAllNodes(hasClickAction() and isRadio).fetchSemanticsNodes().size
        )
    }

    @Test
    fun `画面を作り直しても、選んだ形式と期間を保つ`() {
        val restoration = StateRestorationTester(compose)
        var exported: Pair<ExportFormat, ExportRange>? = null
        restoration.setContent {
            TrodeTheme(darkTheme = false) { ExportScreen(onBackClick = {}, onExportClick = { f, r -> exported = f to r }) }
        }
        compose.onNodeWithText(ExportFormat.JSON.displayName).performScrollTo().performClick()
        compose.onNodeWithText(ExportRange.LAST_30_DAYS.displayName).performScrollTo().performClick()

        restoration.emulateSavedInstanceStateRestore()

        compose.onNodeWithText("${ExportFormat.JSON.displayName}で書き出し").performScrollTo().performClick()
        assertEquals(ExportFormat.JSON to ExportRange.LAST_30_DAYS, exported)
    }

    @Test
    fun 書き出し中は形式も期間も変更できない() {
        compose.setContent { TrodeTheme(darkTheme = false) { ExportScreen({}, true) { _, _ -> } } }
        compose.onNodeWithText(ExportFormat.CSV.displayName).assertIsNotEnabled()
        compose.onNodeWithText(ExportRange.LAST_30_DAYS.displayName).assertIsNotEnabled()
        compose.onNodeWithText("書き出し中…", substring = true).assertIsNotEnabled()
    }
}
