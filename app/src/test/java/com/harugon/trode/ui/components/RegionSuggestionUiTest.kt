package com.harugon.trode.ui.components

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.harugon.trode.region.RegionFixture
import com.harugon.trode.region.RegionPack
import com.harugon.trode.region.RegionSuggestion
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ja-rJP-w400dp-h1600dp")
class RegionSuggestionUiTest {
    @get:Rule val compose = createComposeRule()
    private val west = RegionFixture.JP.copy(id = "us-west", countries = listOf("US"), part = "west", areas = listOf("US-CA", "US-WA"))
    private var accepted: List<RegionPack>? = null

    private fun show(certain: Boolean) = compose.setContent {
        TrodeTheme(false) {
            RegionSuggestionDialog(RegionSuggestion.Install("US", listOf(west), certain), metered = false, onAccept = { chosen, _ -> accepted = chosen }, onDecline = {})
        }
    }

    @Test
    fun どれが要るか分からないときは_候補が1つでも選んで入れられる() {
        show(certain = false)
        compose.onNodeWithText("行く地域を選んでください。", substring = true).assertExists()
        compose.onNodeWithText("ダウンロード").assertIsNotEnabled()
        compose.onNode(isToggleable()).performClick()
        compose.onNodeWithText("ダウンロード").assertIsEnabled().performClick()
        assertEquals(listOf(west), accepted)
    }

    @Test
    fun 要るものが1つに決まれば_選ぶ欄を出さずに入れられる() {
        show(certain = true)
        compose.onNode(isToggleable()).assertDoesNotExist()
        compose.onNodeWithText("ダウンロード").assertIsEnabled().performClick()
        assertEquals(listOf(west), accepted)
    }
}
