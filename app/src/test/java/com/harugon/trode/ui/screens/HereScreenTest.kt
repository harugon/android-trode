package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.timeline.HereArea
import com.harugon.trode.timeline.HereDay
import com.harugon.trode.timeline.HerePass
import com.harugon.trode.timeline.HereStay
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.PassName
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.HereRadius
import com.harugon.trode.ui.HereRow
import com.harugon.trode.ui.HereUiState
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** ここにいつ来た: 来た日の一覧・円の大きさの切り替え・日を開く */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ja-rJP-w360dp-h760dp-xhdpi")
class HereScreenTest {
    @get:Rule val compose = createComposeRule()

    private val area = HereArea(35.319, 139.5505, 500.0)
    private val cafe = PlaceEntity(placeId = 1, name = "小町通りのカフェ", latitude = 35.32, longitude = 139.551, radiusMeters = 50.0, createdAt = 0, updatedAt = 0)
    private val stay = HereDay(LocalDate.of(2025, 11, 22), listOf(HereStay(0, 125 * 60_000L, cafe)))
    private val pass = HereDay(LocalDate.of(2021, 6, 7), emptyList(), listOf(HerePass(0, 1, MovementMode.VEHICLE, emptyList())))
    private val state = HereUiState(
        area,
        rows = listOf(HereRow(stay), HereRow(pass, listOf(PassName("横須賀線", MovementMode.VEHICLE, VehicleKind.TRAIN)))),
        label = "鎌倉駅のまわり"
    )

    @Test
    fun 来た日を滞在と通過で見分けて開ける() {
        val opened = mutableListOf<HereDay>()
        var radius: HereRadius? = null
        var staysOnly = false
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                HereContent(state, {}, { radius = it }, { staysOnly = it }, {}, { opened += it }) { _, m -> Box(m) { Text("地図") } }
            }
        }
        compose.onNodeWithText("ここに来たのは 2回").assertIsDisplayed()
        compose.onNodeWithText("鎌倉駅のまわり・はじめては2021年・うち通過1回").assertIsDisplayed()
        compose.onNodeWithText("2時間5分", substring = true).assertHasClickAction()
        compose.onNodeWithText("横須賀線で通過", substring = true).performClick()
        assertEquals(listOf(pass), opened)
        compose.onNodeWithText("500m").assertIsSelected()
        compose.onNodeWithText("2km").performClick()
        compose.onNodeWithText("滞在だけ").performClick()
        assertEquals(HereRadius.WIDE, radius)
        assertTrue(staysOnly)
    }

    @Test
    fun 通過を調べている間も滞在を先に出し失敗したら調べ直せる() {
        var retried = 0
        val current = androidx.compose.runtime.mutableStateOf(state.copy(rows = state.rows!!.take(1), progress = "通過した日を調べています　20日 / 400日"))
        compose.setContent {
            TrodeTheme(darkTheme = false) { HereContent(current.value, {}, {}, {}, { retried++ }, {}) { _, _ -> } }
        }
        compose.onNodeWithText("ここに来たのは 1回").assertIsDisplayed()
        compose.onNodeWithText("通過した日を調べています　20日 / 400日").assertIsDisplayed()
        current.value = current.value.copy(progress = null, failed = true)
        compose.onNodeWithText("もう一度試す").performClick()
        assertEquals(1, retried)
    }

    @Test
    fun 来た記録がなければ次にできることを伝える() {
        var back = 0
        compose.setContent {
            TrodeTheme(darkTheme = false) { HereContent(HereUiState(area, rows = emptyList()), { back++ }, {}, {}, {}, {}) { _, _ -> } }
        }
        compose.onNodeWithText("この円の中に来た記録はありません", substring = true).assertExists()
        compose.onNodeWithContentDescription("戻る").performClick()
        assertEquals(1, back)
    }
}
