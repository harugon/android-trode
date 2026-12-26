package com.harugon.trode.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.photos.LinkedPhoto
import com.harugon.trode.photos.PlaceImage
import com.harugon.trode.timeline.ContinuedStay
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.ui.TimelineDetail
import com.harugon.trode.ui.TimelineFocus
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Calendar

/**
 * 区間の詳細: 見出しの操作（戻る・位置の記録・編集）と、滞在・移動それぞれの中身
 */
@RunWith(RobolectricTestRunner::class)
class TimelineItemDetailUiTest {

    @get:Rule
    val compose = createComposeRule()

    private fun at(hour: Int, minute: Int = 0, second: Int = 0): Long = Calendar.getInstance().apply {
        set(2026, Calendar.OCTOBER, 3, hour, minute, second)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun point(time: Long, speedMs: Float, altitude: Double) = LocationEntity(
        fixTime = time, receivedAt = time, savedAt = time, latitude = 35.0, longitude = 139.0,
        speed = speedMs, altitude = altitude, provider = "GPS"
    )

    private val trip = TimelineItem(
        kind = TimelineItem.Kind.TRIP,
        startTime = at(17, 34),
        endTime = at(17, 45),
        locations = (0..10).map { point(at(17, 34 + it), speedMs = 10f + it, altitude = 5.0 + it) },
        distanceMeters = 10_900.0,
        averageSpeedKmh = 61.0,
        mode = MovementMode.VEHICLE
    )

    private val visit = TimelineItem(
        kind = TimelineItem.Kind.VISIT,
        startTime = at(9),
        endTime = at(12, 30),
        placeId = 3,
        placeName = null,
        addressShort = "千代田区",
        address = "東京都千代田区丸の内1丁目",
        isPlaceNamed = false
    )

    private fun shown(item: TimelineItem) = TimelineDetail.Shown(TimelineFocus.of(item)!!, item)

    @Test
    fun `滞在の詳細は、場所の画像を出典と一緒に出す（自分の写真があれば出さない）`() {
        val image = PlaceImage("https://sample.invalid/a.jpg", "撮影者 / CC BY-SA 4.0", isLogo = false)
        var item by mutableStateOf(visit.copy(placeImage = image))
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                TimelineItemDetail(detail = shown(item), onBack = {}, onEdit = {}, onNamePlace = {}, onOpenPlace = {}, onPhotoClick = {})
            }
        }
        compose.onNodeWithText("撮影者 / CC BY-SA 4.0").assertExists()
        item = item.copy(photos = listOf(LinkedPhoto("content://photo/1", at(10))))
        compose.waitForIdle()
        compose.onNodeWithText("撮影者 / CC BY-SA 4.0").assertDoesNotExist()
    }

    @Test
    fun `移動の詳細は、時間・距離・速度とグラフを出し、編集で移動手段を直せる`() {
        var edited: TimelineItem? = null
        var back = 0
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                TimelineItemDetail(
                    detail = shown(trip),
                    onBack = { back++ },
                    onEdit = { edited = it },
                    onNamePlace = {},
                    onOpenPlace = {},
                    onPhotoClick = {}
                )
            }
        }
        compose.onNodeWithText(MovementMode.VEHICLE.label).assertIsDisplayed()
        compose.onNodeWithText("10月3日(土) 17:34〜17:45・11分").assertExists()
        compose.onNode(hasText("距離") and hasText("10.9km")).assertExists()
        compose.onNode(hasText("平均速度") and hasText("61 km/h")).assertExists()
        compose.onNode(hasText("最高速度") and hasText("72 km/h")).assertExists()
        // グラフは範囲と平均を1文で読む
        compose.onNode(hasContentDescription("移動速度。36 km/hから72 km/h、平均61 km/h")).assertExists()
        // 高度のグラフは画面の下にあるので、スクロールして確かめる
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasContentDescription("移動高度", substring = true))
        compose.onNode(hasContentDescription("移動高度。5 mから15 m", substring = true)).assertExists()

        // 見出しの操作はスクロールしても隠れない
        compose.onNodeWithContentDescription("移動手段を直す").performClick()
        assertEquals(trip, edited)
        compose.onNodeWithContentDescription("タイムラインに戻る").performClick()
        assertEquals(1, back)
    }

    @Test
    fun `位置の記録のボタンで、区間の点の一覧に切り替える`() {
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                TimelineItemDetail(
                    detail = shown(trip), onBack = {}, onEdit = null,
                    onNamePlace = {}, onOpenPlace = {}, onPhotoClick = {}
                )
            }
        }
        // 直せない区間には編集ボタンを出さない
        compose.onNodeWithContentDescription("移動手段を直す").assertDoesNotExist()
        compose.onNodeWithContentDescription("位置の記録を見る").performClick()
        compose.onNodeWithText("位置の記録（11地点）").assertExists()
        compose.onNodeWithContentDescription("詳細に戻る").performClick()
        compose.onNodeWithText("移動の詳細").assertExists()
    }

    @Test
    fun `名前のない場所の滞在は、名前を付ける・訪問履歴を開く操作を出す`() {
        var named: TimelineItem? = null
        var openedPlace: Long? = null
        var edited: TimelineItem? = null
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                TimelineItemDetail(
                    detail = shown(visit), onBack = {}, onEdit = { edited = it },
                    onNamePlace = { named = it }, onOpenPlace = { openedPlace = it }, onPhotoClick = {}
                )
            }
        }
        compose.onNodeWithText("千代田区").assertIsDisplayed()
        compose.onNode(hasText("滞在時間") and hasText("3時間30分")).assertExists()
        compose.onNode(hasText("住所") and hasText("東京都千代田区丸の内1丁目")).assertExists()

        compose.onNodeWithText("名前を付ける").performClick()
        assertEquals(visit, named)
        compose.onNodeWithText("場所の訪問履歴").performClick()
        assertEquals(3L, openedPlace)
        compose.onNodeWithContentDescription("滞在を編集").performClick()
        assertEquals(visit, edited)
    }

    @Test
    fun `区間が見つからなければ推測せずにそう伝え、一覧に戻れる`() {
        var back = 0
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                TimelineItemDetail(
                    detail = TimelineDetail.Missing(TimelineFocus.of(visit)!!), onBack = { back++ }, onEdit = {},
                    onNamePlace = {}, onOpenPlace = {}, onPhotoClick = {}
                )
            }
        }
        compose.onNodeWithText("この滞在は見つかりませんでした").assertExists()
        compose.onNodeWithContentDescription("滞在を編集").assertDoesNotExist()
        compose.onNodeWithText("この日のタイムラインを見る").performClick()
        assertTrue(back == 1)
    }

    @Test
    fun `その日を読めなかったときは、削除されたとは言わずに読み直せる`() {
        var retried = 0
        var back = 0
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                TimelineItemDetail(
                    detail = TimelineDetail.Failed(TimelineFocus.of(visit)!!), onBack = { back++ }, onEdit = {},
                    onNamePlace = {}, onOpenPlace = {}, onPhotoClick = {}, onRetry = { retried++ }
                )
            }
        }
        compose.onNodeWithText("タイムラインを読み込めませんでした").assertExists()
        compose.onNodeWithText("この滞在は見つかりませんでした").assertDoesNotExist()
        compose.onNodeWithText("再読み込み").performClick()
        assertEquals(1, retried)
        compose.onNodeWithText("一覧に戻る").performClick()
        assertEquals(1, back)
    }

    private fun selected(state: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state)
    private val notSelected = SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription)

    /** 移動の詳細を開き、速度のグラフが見えるところまでスクロールする */
    private fun showTrip(cursor: TripCursor) {
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                TimelineItemDetail(
                    detail = shown(trip), onBack = {}, onEdit = null,
                    onNamePlace = {}, onOpenPlace = {}, onPhotoClick = {}, tripCursor = cursor
                )
            }
        }
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasContentDescription("移動速度", substring = true))
    }

    private val speedChart = hasContentDescription("移動速度", substring = true)
    private val altitudeChart = hasContentDescription("移動高度", substring = true)

    @Test
    fun `グラフをタップすると、いちばん近い記録の時刻を選び、速度と高度のグラフで同じ時刻の値を出す`() {
        val cursor = TripCursor()
        showTrip(cursor)
        compose.onNode(speedChart).assert(notSelected)

        // グラフの左端（移動の始め）をタップ
        compose.onNode(speedChart).performTouchInput { click(Offset(1f, centerY)) }
        assertEquals(at(17, 34), cursor.time)
        compose.onNode(speedChart).assert(selected("17時34分、36 km/h"))
        // 高度のグラフも同じ時刻を選んだ状態になる（地図の印と同じ時刻を共有する）
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(altitudeChart)
        compose.onNode(altitudeChart).assert(selected("17時34分、5 m"))
    }

    @Test
    fun `グラフを横になぞると、指の位置の時刻に合わせて選ぶ`() {
        val cursor = TripCursor()
        showTrip(cursor)
        // 左端から右端までなぞる（右の目盛りの上で離しても、移動の終わりに近い最後の記録を選ぶ）
        compose.onNode(speedChart).performTouchInput { swipeRight(startX = 1f, endX = right - 1f) }
        assertEquals(at(17, 44), cursor.time)
        compose.onNode(speedChart).assert(selected("17時44分、72 km/h"))
    }

    @Test
    fun `選んだ縦線の近くをもう一度タップすると、選択を解除する`() {
        val cursor = TripCursor()
        showTrip(cursor)
        compose.onNode(speedChart).performTouchInput { click(Offset(1f, centerY)) }
        compose.onNode(speedChart).performTouchInput { click(Offset(8f, centerY)) }
        assertNull(cursor.time)
        compose.onNode(speedChart).assert(notSelected)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `読み上げでは、操作で時刻を前後に送り、解除できる`() {
        val cursor = TripCursor()
        showTrip(cursor)
        // 選んでいなければ、後へは最初の記録から
        compose.onNode(speedChart).performCustomAccessibilityActionWithLabel(ACTION_NEXT)
        compose.onNode(speedChart).assert(selected("17時34分、36 km/h"))
        // 移動の時間（11分）の5%（33秒）以上先の最初の記録
        compose.onNode(speedChart).performCustomAccessibilityActionWithLabel(ACTION_NEXT)
        compose.onNode(speedChart).assert(selected("17時35分、39 km/h"))
        compose.onNode(speedChart).performCustomAccessibilityActionWithLabel(ACTION_PREVIOUS)
        compose.onNode(speedChart).assert(selected("17時34分、36 km/h"))
        compose.onNode(speedChart).performCustomAccessibilityActionWithLabel(ACTION_CLEAR)
        compose.onNode(speedChart).assert(notSelected)
        assertNull(cursor.time)
    }

    private fun showVisit(item: TimelineItem) = compose.setContent {
        TrodeTheme(darkTheme = false) {
            TimelineItemDetail(detail = shown(item), onBack = {}, onEdit = null, onNamePlace = {}, onOpenPlace = {}, onPhotoClick = {})
        }
    }

    @Test
    fun `翌日へ続く滞在の詳細は、この日の長さと通しの長さ、本当の出発を出す`() {
        showVisit(visit.copy(startTime = at(19, 55), endTime = at(24) - 1, continued = ContinuedStay(to = at(31, 30))))
        compose.onNodeWithText("10月3日(土) 19:55〜翌日へ").assertExists()
        compose.onNode(hasText("この日の滞在") and hasText("4時間5分")).assertExists()
        compose.onNode(hasText("通しの滞在") and hasText("11時間35分")).assertExists()
        compose.onNode(hasText("到着") and hasText("10/3 19:55")).assertExists()
        compose.onNode(hasText("出発") and hasText("10/4 7:30")).assertExists()
    }

    @Test
    fun `続きの終わりが決まっていなければ、出発と言い切らない`() {
        showVisit(visit.copy(startTime = at(0), endTime = at(24) - 1, continued = ContinuedStay(from = at(-4), to = at(33, 32), isEndKnown = false)))
        compose.onNodeWithText("10月3日(土) 前日から〜翌日へ").assertExists()
        compose.onNode(hasText("通しの滞在") and hasText("37時間32分以上")).assertExists()
        compose.onNode(hasText("到着") and hasText("10/2 20:00")).assertExists()
        compose.onNode(hasText("出発")).assertDoesNotExist()
    }
}
