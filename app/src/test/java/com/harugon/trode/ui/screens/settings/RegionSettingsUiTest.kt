package com.harugon.trode.ui.screens.settings

import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.region.RegionCatalog
import com.harugon.trode.region.RegionFixture
import com.harugon.trode.region.RegionStatus
import com.harugon.trode.region.RegionDownload
import com.harugon.trode.region.RegionDownload.Step
import com.harugon.trode.region.RegionFailure
import com.harugon.trode.ui.RegionViewModel
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ja-rJP-w400dp-h1600dp")
class RegionSettingsUiTest {
    @get:Rule val compose = createComposeRule()
    private var regions = RegionFixture(ApplicationProvider.getApplicationContext())

    private fun show(manualImport: Boolean = true) {
        val vm = RegionViewModel(regions.packs, regions.advisor, regions.store, regions.settings)
        compose.setContent { TrodeTheme(false) { RegionSettingsScreen({}, vm, manualImport) } }
    }

    @Test
    fun 日本のデータを選んで入れ_進み具合を見て_確かめてから消せる() {
        show()
        compose.onNodeWithText("日本").assertExists()
        compose.onNodeWithText("147MB・2026-12-17 版").assertExists()
        compose.onNodeWithText("ダウンロード").performClick()
        // テストの回線は従量制とみなされるので、確かめる
        if (regions.packs.isMetered) compose.onNodeWithText("Wi-Fi を待つ").performClick()
        compose.runOnIdle {
            assertEquals(listOf("jp" to false), regions.source.requests)
            regions.source.states.value = mapOf("jp" to RegionStatus(download = RegionDownload(40, 100, Step.RECEIVING)))
        }
        compose.onNodeWithText("ダウンロード中 40%").assertExists()
        compose.runOnIdle { regions.source.states.value = mapOf("jp" to RegionStatus(failure = RegionFailure.STORAGE)) }
        compose.onNodeWithText("端末の空き容量が足りません").assertExists()
        compose.runOnIdle { regions.source.states.value = mapOf("jp" to RegionStatus(File("jp"))) }
        compose.onNodeWithText("ダウンロード済み").assertExists()
        compose.onNodeWithText("削除").performClick()
        compose.onNodeWithText("やめる").performClick()
        assertTrue("jp" in regions.source.states.value)
    }

    @Test
    fun 国の多いパックは_入っている国をすべて見られる() {
        val oceania = RegionFixture.JP.copy(id = "oceania", countries = listOf("AU", "NZ", "GU", "FJ", "NC", "TO"))
        regions = RegionFixture(ApplicationProvider.getApplicationContext(), catalog = RegionCatalog(listOf(RegionFixture.JP, oceania)))
        show()
        compose.onNodeWithText("オーストラリア・ニュージーランド・グアム・フィジーなど").assertExists()
        compose.onNodeWithText("トンガ", substring = true).assertDoesNotExist()
        compose.onNodeWithText("入っている国と地域をすべて見る（6）").performClick()
        compose.onNodeWithText("トンガ", substring = true).assertExists()
    }

    @Test
    fun 国の名前で検索すると_そのデータだけを出し_消すと元に戻る() {
        val oceania = RegionFixture.JP.copy(id = "oceania", countries = listOf("AU", "NZ", "GU", "FJ", "NC", "TO"))
        regions = RegionFixture(ApplicationProvider.getApplicationContext(), catalog = RegionCatalog(listOf(RegionFixture.JP, oceania)))
        show()
        val field = compose.onNodeWithText("国・州・地方の名前で検索")
        field.performTextInput("とんが")
        compose.onNodeWithText("トンガが入っています").assertExists()
        compose.onNodeWithText("日本").assertDoesNotExist()
        compose.onNodeWithText("データのない国は OpenStreetMap で調べる").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextReplacement("ない国")
        compose.onNodeWithText("一致するデータがありません。国・州・地方の名前で検索してください。").assertExists()
        compose.onNodeWithContentDescription("検索をクリア").performClick()
        compose.onNodeWithText("日本").assertExists()
    }

    @Test
    fun 地方で分けた国は_どの地方が入っているかを出す() {
        val west = RegionFixture.JP.copy(id = "us-west", countries = listOf("US"), part = "west", areas = listOf("US-CA", "US-WA", "US-NV", "US-HI", "US-AK"))
        regions = RegionFixture(ApplicationProvider.getApplicationContext(), catalog = RegionCatalog(listOf(RegionFixture.JP, west)))
        show()
        compose.onNodeWithText("アメリカ合衆国（西部）").assertExists()
        compose.onNodeWithText("カリフォルニア・ワシントン州・ネバダ・ハワイなど").assertExists()
        compose.onNodeWithText("入っている地方をすべて見る（5）").performClick()
        compose.onNodeWithText("カリフォルニア・ワシントン州・ネバダ・ハワイ・アラスカ").assertExists()
    }

    @Test
    fun データのない国の検索は_送る内容を説明して同意したときだけオンになる() {
        show()
        val toggle = compose.onNodeWithText("データのない国は OpenStreetMap で調べる")
        toggle.performScrollTo().assertIsOff().performClick()
        assertFalse(regions.settings.osmFallback.value)
        compose.onNodeWithText("設定 → 地域データ でやめられます", substring = true).assertExists()
        compose.onNodeWithText("同意して使う").performClick()
        toggle.assertIsOn()
    }

    @Test
    fun 自分のデータの取り込みは_直接配る版だけに出す() {
        show(manualImport = true)
        compose.onNodeWithText("ファイルから取り込む").performScrollTo().assertExists()
    }

    @Test
    fun GooglePlayの版には_自分のデータの取り込みを出さない() {
        show(manualImport = false)
        compose.onNodeWithText("データのない国は OpenStreetMap で調べる").performScrollTo().assertExists()
        compose.onNodeWithText("ファイルから取り込む").assertDoesNotExist()
        compose.onNodeWithText("自分で作ったデータ").assertDoesNotExist()
    }
}
