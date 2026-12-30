package com.harugon.trode.ui.navigation

import com.harugon.trode.ui.components.MapPaneScaffold
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Rect
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.HingeInfo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.harugon.trode.ui.AdaptiveLayout
import com.harugon.trode.ui.LocalWindowLayout
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 実際の画面の枠（下のバー・レール込み）で、画面の大きさごとに期待する並べ方になるか
 *
 * 中の画面には、メイン画面と同じく LocalWindowLayout から並べ方を読ませる。
 */
@RunWith(RobolectricTestRunner::class)
class AdaptiveAppScaffoldUiTest {

    @get:Rule
    val compose = createComposeRule()

    /** 中の画面が測れる幅（レールを引いた残り） */
    private var contentWidthDp = 0f

    private fun show() {
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                AdaptiveAppScaffold(
                    showNavigation = true,
                    items = bottomNavItems,
                    isSelected = { it == Screen.Timeline },
                    onSelect = {}
                ) { modifier ->
                    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
                        contentWidthDp = maxWidth.value
                        val twoPane = LocalWindowLayout.current!!.useTwoPane
                        Text(if (twoPane) "左右に並べる" else "上下に分ける")
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    @Config(qualifiers = "ja-rJP-w411dp-h891dp")
    fun `スマートフォンの縦向きは下のバーで上下に分ける`() {
        show()
        compose.onNodeWithTag(NAVIGATION_BAR_TAG).assertExists()
        compose.onNodeWithTag(NAVIGATION_RAIL_TAG).assertDoesNotExist()
        compose.onNodeWithText("上下に分ける").assertExists()
    }

    @Test
    @Config(qualifiers = "ja-rJP-w891dp-h411dp")
    fun `スマートフォンの横向きはレールで左右に並べる`() {
        show()
        compose.onNodeWithTag(NAVIGATION_RAIL_TAG).assertExists()
        compose.onNodeWithTag(NAVIGATION_BAR_TAG).assertDoesNotExist()
        compose.onNodeWithText("左右に並べる").assertExists()
    }

    @Test
    @Config(qualifiers = "ja-rJP-w900dp-h1280dp")
    fun `幅 840dp 以上の縦向きのタブレットは、レールを引くと 840dp を切っても左右に並べる`() {
        show()
        compose.onNodeWithTag(NAVIGATION_RAIL_TAG).assertExists()
        // レールを引いた残りの幅で決めると上下に分かれてしまう
        assertTrue("レールを引いた幅 $contentWidthDp", contentWidthDp < AdaptiveLayout.TWO_PANE_MIN_WIDTH_DP)
        compose.onNodeWithText("左右に並べる").assertExists()
    }

    @Test
    @Config(qualifiers = "ja-rJP-w673dp-h841dp")
    fun `折りたたみの縦向きはレールで上下に分ける`() {
        show()
        compose.onNodeWithTag(NAVIGATION_RAIL_TAG).assertExists()
        compose.onNodeWithText("上下に分ける").assertExists()
    }

    @Test
    @Config(qualifiers = "ja-rJP-w1280dp-h800dp")
    fun `広い画面では、設定のカテゴリや個別の画面でもレールを残す`() {
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                AdaptiveAppScaffold(false, bottomNavItems, { it == Screen.Settings }, {}, settingsDetail = true) { Text("詳細") }
            }
        }
        compose.onNodeWithTag(NAVIGATION_RAIL_TAG).assertExists()
    }

    @Test
    @Config(qualifiers = "ja-rJP-w673dp-h841dp")
    fun `折りたたみを本のように半分開くと、折り目で左右に並べる`() {
        compose.setContent {
            val density = LocalDensity.current.density
            val fold = Rect(336f * density, 0f, 336f * density, 841f * density)
            TrodeTheme(darkTheme = false) {
                AdaptiveAppScaffold(
                    true, bottomNavItems, { it == Screen.Timeline }, {},
                    posture = Posture(hingeList = listOf(HingeInfo(fold, isFlat = false, isVertical = true, isSeparating = true, isOccluding = false)))
                ) { modifier ->
                    Box(modifier) {
                        MapPaneScaffold(
                            showMap = LocalWindowLayout.current!!.useTwoPane, showPane = true,
                            map = { Box(it) { Text("地図") } },
                            pane = { Box(it.testTag("pane")) }
                        )
                    }
                }
            }
        }
        compose.onNodeWithText("地図").assertIsDisplayed()
        // レールの分だけずれずに、窓の座標の折り目から始まる
        compose.onNodeWithTag("pane").assertLeftPositionInRootIsEqualTo(336.dp)
    }
}
