package com.harugon.trode.ui.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.harugon.trode.data.local.ImportedSummary
import com.harugon.trode.importer.ImportFile
import com.harugon.trode.importer.ImportPreview
import com.harugon.trode.importer.ImportState
import com.harugon.trode.importer.UnsupportedTimelineException
import com.harugon.trode.importer.YearDays
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/** Google タイムラインの取り込み: 確かめてから取り込む・まとめて消す・読めないファイルのわけ */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ja-rJP-w360dp-h760dp-xhdpi")
class ImportScreenTest {
    @get:Rule val compose = createComposeRule()

    private val actions = mutableListOf<String>()

    private fun show(state: ImportState, summary: ImportedSummary? = null, unnamed: Int = 0) = compose.setContent {
        TrodeTheme(darkTheme = false) {
            ImportContent(
                state, summary, unnamed, ZoneId.of("Asia/Tokyo"), LocalDate.of(2026, 12, 24),
                onBack = { actions += "back" }, onPick = { actions += "pick" }, onImport = { actions += "import:$it" },
                onDismiss = { actions += "dismiss" }, onRemove = { actions += "remove" }, onLookUpAddresses = { actions += "addresses" }
            )
        }
    }

    private val preview = ImportPreview(
        ImportFile("Timeline.json", 88_289_000), 2418, LocalDate.of(2019, 4, 1), LocalDate.of(2026, 12, 20),
        listOf(YearDays(2025, 300), YearDays(2026, 187)), 11204, 9870, 1036, 38, 0, true
    )

    @Test
    fun 見つかった日数を見てから取り込む() {
        show(ImportState.Preview(preview))
        compose.onNodeWithText("2,418日").assertIsDisplayed()
        compose.onNodeWithText("取り込む").performClick()
        assertEquals(listOf("import:true"), actions)
    }

    @Test
    fun 読めないファイルはわけを伝えて選び直せる() {
        show(ImportState.Failed(UnsupportedTimelineException.Reason.TAKEOUT.message))
        compose.onNodeWithText(UnsupportedTimelineException.Reason.TAKEOUT.message, substring = true).assertExists()
        compose.onNodeWithText("ファイルを選び直す").performClick()
        assertEquals(listOf("pick"), actions)
    }

    @Test
    fun 取り込んだ記録は確かめてからまとめて消す() {
        show(ImportState.Idle, ImportedSummary(2380, 11000, 9700, 1_554_000_000_000, 1_790_000_000_000, 0), 412)
        compose.onNodeWithText("取り込んだ記録を削除", substring = true).performClick()
        assertEquals(emptyList<String>(), actions)
        compose.onNodeWithText("削除").performClick()
        assertEquals(listOf("remove"), actions)
    }
}
