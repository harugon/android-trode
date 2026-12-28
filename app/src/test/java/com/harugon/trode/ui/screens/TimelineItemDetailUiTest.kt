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
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.diagnostics.QualityIssue
import com.harugon.trode.diagnostics.QualityKind
import com.harugon.trode.photos.LinkedPhoto
import com.harugon.trode.photos.PlaceImage
import com.harugon.trode.timeline.ContinuedStay
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.RailCheck
import com.harugon.trode.timeline.RailRide
import com.harugon.trode.ui.DetailQuestion
import com.harugon.trode.ui.PlaceCheck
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

    private fun scrollTo(text: String) = compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text))

    private fun showVerdicts(item: () -> TimelineItem, check: () -> PlaceCheck?, actions: VerdictActions) = compose.setContent {
        TrodeTheme(darkTheme = false) {
            TimelineItemDetail(
                detail = shown(item()), onBack = {}, onEdit = {}, onNamePlace = {}, onOpenPlace = {}, onPhotoClick = {},
                placeCheck = check(), verdicts = actions
            )
        }
    }

    @Test
    fun `記録の品質から開いた移動は、いちばん上で同じことを聞き、戻る先と一覧を選べる`() {
        val log = mutableListOf<String>()
        fun issue(kind: QualityKind) =
            QualityIssue(kind, trip.startTime, trip.endTime, "確かめてほしいわけ", mode = MovementMode.VEHICLE.name, title = "車/電車", reasons = listOf("平均時速61km"))
        var question by mutableStateOf(DetailQuestion(issue(QualityKind.MODE)))
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                TimelineItemDetail(
                    detail = shown(trip), onBack = { log += "戻る" }, onEdit = {}, onNamePlace = {}, onOpenPlace = {}, onPhotoClick = {},
                    question = question, onShowDay = { log += "一覧" },
                    verdicts = VerdictActions(
                        onQuestionCorrect = { log += "正しい" }, onTripWrong = { log += "正しくない" },
                        onVehicle = { _, kind -> log += kind.label }, onSkip = { log += "設定しない" }
                    )
                )
            }
        }
        // 送らなくても見える
        compose.onNodeWithText("「車/電車」と自動で決めました。合っていますか？").assertIsDisplayed()
        compose.onNodeWithText("確かめてほしいわけ").assertIsDisplayed()
        for (label in listOf("正しい", "正しくない", "今は設定しない")) compose.onNodeWithText(label).performClick()
        question = DetailQuestion(issue(QualityKind.MODE), confirmed = true)
        compose.onNodeWithText("正しくないに変える").performClick()
        question = DetailQuestion(issue(QualityKind.VEHICLE), skipped = true)
        compose.onNodeWithText("今は設定しない").assertDoesNotExist()
        compose.onNodeWithText("電車").performClick()
        compose.onNodeWithContentDescription("この日のタイムラインを見る").performClick()
        compose.onNodeWithContentDescription("戻る").performClick()
        assertEquals(listOf("正しい", "正しくない", "設定しない", "正しくない", "電車", "一覧", "戻る"), log)
    }

    @Test
    fun `場所を決めていない滞在や、自分で名前を付けた場所の滞在でも、記録の品質と同じことを聞く`() {
        val log = mutableListOf<String>()
        val issue = QualityIssue(QualityKind.VISIT, visit.startTime, visit.endTime, "滞在中に毎分90歩を記録しました")
        var item by mutableStateOf(visit.copy(placeId = null))
        var check by mutableStateOf(PlaceCheck())
        var question by mutableStateOf(DetailQuestion(issue))
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                TimelineItemDetail(
                    detail = shown(item), onBack = {}, onEdit = {}, onNamePlace = {}, onOpenPlace = {}, onPhotoClick = {},
                    placeCheck = check, question = question,
                    verdicts = VerdictActions(
                        onQuestionCorrect = { log += "正しい" }, onPlaceWrong = { log += "正しくない" }, onSkip = { log += "設定しない" }
                    )
                )
            }
        }
        fun answerAll() {
            compose.onNodeWithText("滞在中に毎分90歩を記録しました").assertIsDisplayed()
            for (label in listOf("正しい", "正しくない", "今は設定しない")) compose.onNodeWithText(label).performClick()
        }
        answerAll()
        question = DetailQuestion(issue, confirmed = true)
        compose.onNodeWithText("正しいと確かめた滞在です").assertIsDisplayed()

        item = visit
        check = PlaceCheck(named = true)
        question = DetailQuestion(issue.copy(placeId = visit.placeId, title = "駅前の店"))
        answerAll()
        assertEquals(List(2) { listOf("正しい", "正しくない", "設定しない") }.flatten(), log)
    }

    @Test
    fun `自動で決めた場所に正しい・正しくないを付け、正しいとしたあとでも変えられる`() {
        val log = mutableListOf<String>()
        var item by mutableStateOf(visit)
        var check by mutableStateOf(PlaceCheck(reasons = listOf("前に2回、ここだと答えた場所")))
        showVerdicts({ item }, { check }, VerdictActions(
            onPlaceCorrect = { log += "正しい" }, onPlaceWrong = { log += "正しくない" }, onPlaceRestore = { _, denied -> log += "取り消す${denied.markIds}" }
        ))
        scrollTo("正しくない")
        compose.onNodeWithText("前に2回、ここだと答えた場所").assertExists()
        compose.onNodeWithText("正しい").performClick()
        compose.onNodeWithText("正しくない").performClick()

        check = PlaceCheck(confirmed = true)
        scrollTo("正しくないに変える")
        compose.onNodeWithText("正しい").assertDoesNotExist()
        compose.onNodeWithText("正しくないに変える").performClick()

        check = PlaceCheck(denied = listOf(PlaceCheck.Denied("駅前の店", listOf(5))))
        scrollTo("取り消す")
        compose.onNodeWithText("「駅前の店」は正しくないとしました").assertExists()
        compose.onNodeWithText("取り消す").performClick()
        assertEquals(listOf("正しい", "正しくない", "正しくない", "取り消す[5]"), log)

        // 手動で店を選んだ場所には、合っているかを聞かない（直すことはできる）
        check = PlaceCheck(named = true)
        scrollTo("手動で決めた場所です")
        compose.onNodeWithText("正しい").assertDoesNotExist()
        compose.onNodeWithText("正しくないに変える").assertExists()

        // ユーザーが選んだ場所には聞かない
        item = visit.copy(isPlaceChosen = true)
        check = PlaceCheck()
        compose.waitForIdle()
        compose.onNodeWithText("正しくない").assertDoesNotExist()
    }

    @Test
    fun `自動で決めた路線に正しい・正しくないを付け、決めきれないときは選べる`() {
        val log = mutableListOf<String>()
        val ride = RailRide(java.time.LocalDate.of(2026, 10, 3), trip.startTime, trip.endTime, emptyList())
        var item by mutableStateOf(trip.copy(rail = RailCheck(ride, "東海道線", reasons = listOf("通った道がこの路線に沿っている"))))
        showVerdicts({ item }, { null }, VerdictActions(onRailCorrect = { log += "正しい" }, onRailFix = { log += "選ぶ" }, onRailReset = { log += "戻す" }))
        scrollTo("正しくない")
        compose.onNodeWithText("「東海道線」と自動で決めました。合っていますか？").assertExists()
        compose.onNodeWithText("通った道がこの路線に沿っている").assertExists()
        compose.onNodeWithText("正しい").performClick()
        compose.onNodeWithText("正しくない").performClick()

        item = trip.copy(rail = RailCheck(ride, "東海道線", confirmed = true))
        scrollTo("自動に戻す")
        compose.onNodeWithText("正しくないに変える").performClick()
        compose.onNodeWithText("自動に戻す").performClick()

        item = trip.copy(rail = RailCheck(ride, null))
        scrollTo("路線を選ぶ")
        compose.onNodeWithText("路線を選ぶ").performClick()
        assertEquals(listOf("正しい", "選ぶ", "選ぶ", "戻す", "選ぶ"), log)

        // 鉄道に乗っていなさそうな移動には出さない
        item = trip
        compose.waitForIdle()
        compose.onNodeWithText("路線を選ぶ").assertDoesNotExist()
    }

    @Test
    fun `本当の路線と場所は、分からないとも答えられる`() {
        val log = mutableListOf<String>()
        var place by mutableStateOf(false)
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                if (place) AssignPlaceDialog(visit.copy(centerLatitude = 35.0, centerLongitude = 139.0), emptyList(), onDismiss = {}, onPick = { log += "場所$it" }, onUnknown = { log += "場所不明" })
                else RailFixDialog("東海道線", listOf("京浜急行電鉄本線"), { log += "路線$it" }, { log += "路線不明" }, { log += "鉄道ではない" }, {})
            }
        }
        compose.onNodeWithText("決定").assertIsNotEnabled()
        compose.onNodeWithText("京浜急行電鉄本線").performClick()
        compose.onNodeWithText("決定").performClick()
        compose.onNodeWithText("分からない").performClick()
        compose.onNodeWithText("決定").performClick()
        compose.onNodeWithText("鉄道ではない").performClick()
        compose.onNodeWithText("決定").performClick()

        place = true
        compose.onNodeWithText("本当はどこにいましたか？").assertExists()
        compose.onNodeWithText("分からない").performClick()
        compose.onNodeWithText("決定").performClick()
        compose.onNodeWithText("新しい場所").performClick()
        compose.onNodeWithText("決定").performClick()
        assertEquals(listOf("路線0", "路線不明", "鉄道ではない", "場所不明", "場所null"), log)
    }

    @Test
    fun `滞在先の候補は、前に行った店を先に、残りを近くの施設で4つまで出す`() {
        fun place(id: Long, name: String?) = com.harugon.trode.data.local.PlaceEntity(
            placeId = id, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = name, addressShort = "中央区", createdAt = 0, updatedAt = 0
        )
        fun facility(name: String) = com.harugon.trode.timeline.PoiCandidate(name, "fsq:shop", 35.0, 139.0, 20.0)
        val log = mutableListOf<String>()
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                AssignPlaceDialog(
                    visit.copy(centerLatitude = 35.0, centerLongitude = 139.0),
                    listOf(place(1, "前の店") to 30.0, place(2, null) to 40.0, place(3, "遠い店") to 600.0),
                    onDismiss = {}, onPick = { log += "場所$it" },
                    facilities = listOf("前の店", "甲", "乙", "丙", "丁").map(::facility), onPickFacility = { log += it.name }
                )
            }
        }
        for (name in listOf("前の店", "甲", "乙", "丙")) compose.onNodeWithText(name).assertExists()
        for (name in listOf("遠い店", "新しい場所")) compose.onNodeWithText(name).assertDoesNotExist()
        compose.onNodeWithText("ほかの場所を探す").performScrollTo().performClick()
        for (name in listOf("遠い店", "中央区", "新しい場所")) compose.onNodeWithText(name).assertExists()
        compose.onNodeWithText("丁").assertDoesNotExist()
        for (name in listOf("乙", "前の店")) {
            compose.onNodeWithText(name).performScrollTo().performClick()
            compose.onNodeWithText("決定").performClick()
        }
        assertEquals(listOf("乙", "場所1"), log)
    }
}
