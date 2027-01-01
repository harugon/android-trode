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
import com.harugon.trode.data.local.PressureSampleEntity
import com.harugon.trode.diagnostics.QualityIssue
import com.harugon.trode.diagnostics.QualityKind
import com.harugon.trode.photos.LinkedPhoto
import com.harugon.trode.photos.PlaceImage
import com.harugon.trode.timeline.PlaceLookup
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
        compose.onNode(speedChart).assert(selected("17時35分、40 km/h"))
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
    fun `記録の確認から開いた移動は、いちばん上で同じことを聞き、戻る先と一覧を選べる`() {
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
                        onQuestionCorrect = { log += "合っている" }, onTripWrong = { log += "修正する" },
                        onVehicle = { _, kind -> log += kind.label }, onHold = { log += "保留" }
                    )
                )
            }
        }
        // 送らなくても見える
        compose.onNodeWithText("「車/電車」と自動で決めました。合っていますか？").assertIsDisplayed()
        compose.onNodeWithText("確かめてほしいわけ").assertIsDisplayed()
        for (label in listOf("合っている", "修正する", "今回は保留する")) compose.onNodeWithText(label).performClick()
        question = DetailQuestion(issue(QualityKind.MODE), confirmed = true)
        compose.onNodeWithText("修正する").performClick()
        question = DetailQuestion(issue(QualityKind.VEHICLE), held = true)
        compose.onNodeWithText("今回は保留する").assertDoesNotExist()
        compose.onNodeWithText("電車").performClick()
        compose.onNodeWithContentDescription("この日のタイムラインを見る").performClick()
        compose.onNodeWithContentDescription("戻る").performClick()
        assertEquals(listOf("合っている", "修正する", "保留", "修正する", "電車", "一覧", "戻る"), log)
    }

    @Test
    fun `場所を決めていない滞在や、自分で名前を付けた場所の滞在でも、記録の確認と同じことを聞く`() {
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
                        onQuestionCorrect = { log += "合っている" }, onPlaceWrong = { log += "場所だけ" }, onStayWrong = { log += "修正する" }, onHold = { log += "保留" }
                    )
                )
            }
        }
        fun answerAll() {
            compose.onNodeWithText("ここに滞在していましたか？").assertIsDisplayed()
            compose.onNodeWithText("滞在中に毎分90歩を記録しました").assertIsDisplayed()
            for (label in listOf("合っている", "修正する", "今回は保留する")) compose.onNodeWithText(label).performClick()
        }
        answerAll()
        question = DetailQuestion(issue, confirmed = true)
        compose.onNodeWithText("合っていると確かめた滞在です").assertIsDisplayed()

        item = visit
        check = PlaceCheck(named = true)
        question = DetailQuestion(issue.copy(placeId = visit.placeId, title = "駅前の店"))
        answerAll()
        assertEquals(List(2) { listOf("合っている", "修正する", "保留") }.flatten(), log)

        // 自動で決めた場所でも、滞在していたかを聞いているときは、場所だけの質問にしない。確かめたあとの「修正する」も同じ画面を開く
        log.clear()
        check = PlaceCheck(reasons = listOf("前に2回、ここだと答えた場所"))
        answerAll()
        check = PlaceCheck(confirmed = true)
        question = question.copy(confirmed = true)
        compose.onNodeWithText("修正する").performClick()
        assertEquals(listOf("合っている", "修正する", "保留", "修正する"), log)
    }

    @Test
    fun `自動で決めた場所が合っているか答え、合っているとしたあとでも修正できる`() {
        val log = mutableListOf<String>()
        var item by mutableStateOf(visit)
        var check by mutableStateOf(PlaceCheck(reasons = listOf("前に2回、ここだと答えた場所")))
        showVerdicts({ item }, { check }, VerdictActions(
            onPlaceCorrect = { log += "正しい" }, onPlaceWrong = { log += "修正" }, onPlaceRestore = { _, denied -> log += "取り消す${denied.markIds}" }
        ))
        scrollTo("修正する")
        compose.onNodeWithText("前に2回、ここだと答えた場所").assertExists()
        compose.onNodeWithText("合っている").performClick()
        compose.onNodeWithText("修正する").performClick()

        check = PlaceCheck(confirmed = true)
        scrollTo("修正する")
        compose.onNodeWithText("合っている").assertDoesNotExist()
        compose.onNodeWithText("修正する").performClick()

        check = PlaceCheck(denied = listOf(PlaceCheck.Denied("駅前の店", listOf(5))))
        scrollTo("取り消す")
        compose.onNodeWithText("「駅前の店」ではないと記録しました").assertExists()
        compose.onNodeWithText("取り消す").performClick()
        assertEquals(listOf("正しい", "修正", "修正", "取り消す[5]"), log)

        // 手動で店を選んだ場所には、合っているかを聞かない（直すことはできる）
        check = PlaceCheck(named = true)
        scrollTo("手動で決めた場所です")
        compose.onNodeWithText("合っている").assertDoesNotExist()
        compose.onNodeWithText("修正する").assertExists()

        // ユーザーが選んだ場所には聞かない
        item = visit.copy(isPlaceChosen = true)
        check = PlaceCheck()
        compose.waitForIdle()
        compose.onNodeWithText("修正する").assertDoesNotExist()
    }

    @Test
    fun `住所しか分からない場所には、合っているかを聞かない`() {
        val log = mutableListOf<String>()
        val item = visit.copy(placeName = "見本市見本町", isPlaceUnknown = true)
        val issue = QualityIssue(QualityKind.PLACE, visit.startTime, visit.endTime, "近くに「カフェ」があります", placeId = visit.placeId, isPlaceUnknown = true)
        var check by mutableStateOf(PlaceCheck())
        var question by mutableStateOf<DetailQuestion?>(null)
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                TimelineItemDetail(
                    detail = shown(item), onBack = {}, onEdit = {}, onNamePlace = {}, onOpenPlace = {}, onPhotoClick = {}, placeCheck = check, question = question,
                    verdicts = VerdictActions(onPlaceCorrect = { log += "このまま" }, onPlaceWrong = { log += "選ぶ" }, onHold = { log += "保留" })
                )
            }
        }
        // 候補がなければ、答えは求めずに選べるようにだけする
        scrollTo("場所を選ぶ")
        compose.onNodeWithText("場所を特定できていません").assertExists()
        // 調べ具合が分かれば、まだなのか・決められなかったのか・調べないのかを言い分ける
        for ((lookup, texts) in listOf(
            PlaceLookup.AfterLeaving to listOf("まだ調べていません", "この場所を離れると、自動で調べます"),
            PlaceLookup.Undecided(listOf("カフェ", "書店")) to listOf("近くの候補から、1つに決められませんでした", "近くにカフェ、書店があります"),
            PlaceLookup.NotFound to listOf("近くに施設が見つかりませんでした"),
            PlaceLookup.Off to listOf("自動では調べません", "設定の「施設名を自動で取得」がオフです")
        )) {
            check = PlaceCheck(lookup = lookup)
            scrollTo("場所を選ぶ")
            texts.forEach { compose.onNodeWithText(it).assertExists() }
            compose.onNodeWithText("場所を特定できていません").assertDoesNotExist()
        }
        check = PlaceCheck()
        for (text in listOf("合っています", "合っている", "修正する", "このままでよい", "今回は保留する")) compose.onNodeWithText(text, substring = true).assertDoesNotExist()

        question = DetailQuestion(issue)
        scrollTo("場所を選ぶ")
        compose.onNodeWithText("近くに「カフェ」があります").assertExists()
        compose.onNodeWithText("合っている", substring = true).assertDoesNotExist()
        for (label in listOf("場所を選ぶ", "このままでよい", "今回は保留する")) compose.onNodeWithText(label).performClick()
        assertEquals(listOf("選ぶ", "このまま", "保留"), log)

        check = PlaceCheck(confirmed = true)
        question = DetailQuestion(issue, confirmed = true)
        scrollTo("場所を選ぶ")
        compose.onNodeWithText("このままでよい").assertDoesNotExist()
        compose.onNodeWithText("合っている", substring = true).assertDoesNotExist()
    }

    @Test
    fun `速さは四捨五入し、10km未満だけ小数を付ける`() {
        assertEquals(listOf("0 km/h", "5.6 km/h", "9.9 km/h", "10 km/h", "63 km/h", "64 km/h"), listOf(0.0, 5.55, 9.94, 9.96, 63.4, 63.6).map(::formatSpeed))
    }

    @Test
    fun `電車の移動の詳細に、乗った駅と降りた駅を出す`() {
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                TimelineItemDetail(detail = shown(trip.copy(railSpan = "藤沢 → 鎌倉")), onBack = {}, onEdit = {}, onNamePlace = {}, onOpenPlace = {}, onPhotoClick = {})
            }
        }
        compose.onNode(hasText("区間") and hasText("藤沢 → 鎌倉")).assertExists()
    }

    @Test
    fun `自動で決めた路線が合っているか答え、決めきれないときは選べる`() {
        val log = mutableListOf<String>()
        val ride = RailRide(java.time.LocalDate.of(2026, 10, 3), trip.startTime, trip.endTime, emptyList())
        var item by mutableStateOf(trip.copy(rail = RailCheck(ride, "東海道線", reasons = listOf("通った道がこの路線に沿っている"))))
        showVerdicts({ item }, { null }, VerdictActions(onRailCorrect = { log += "正しい" }, onRailFix = { log += "選ぶ" }, onRailReset = { log += "戻す" }))
        scrollTo("修正する")
        compose.onNodeWithText("「東海道線」と自動で決めました。合っていますか？").assertExists()
        compose.onNodeWithText("通った道がこの路線に沿っている").assertExists()
        compose.onNodeWithText("合っている").performClick()
        compose.onNodeWithText("修正する").performClick()

        item = trip.copy(rail = RailCheck(ride, "東海道線", confirmed = true))
        scrollTo("アプリの判定に戻す")
        compose.onNodeWithText("修正する").performClick()
        compose.onNodeWithText("アプリの判定に戻す").performClick()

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
    fun `本当の路線は、分からないとも鉄道ではないとも答えられる`() {
        val log = mutableListOf<String>()
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                RailFixDialog("東海道線", listOf("京浜急行電鉄本線"), { log += "路線$it" }, { log += "路線不明" }, { log += "鉄道ではない" }, {})
            }
        }
        compose.onNodeWithText("決定").assertIsNotEnabled()
        for (choice in listOf("京浜急行電鉄本線", "分からない", "鉄道ではない")) {
            compose.onNodeWithText(choice).performClick()
            compose.onNodeWithText("決定").performClick()
        }
        assertEquals(listOf("路線0", "路線不明", "鉄道ではない"), log)
    }

    @Test
    fun `気圧のある移動の詳細は、累積の上り下りと最高・最低地点を出す（気圧がなければ出さない）`() {
        // 10分で 80m 上り、最後の1分で 20m 下る
        fun height(m: Int) = if (m <= 10) 100.0 + 8 * m else 160.0
        val climbing = trip.copy(locations = (0..11).map { point(at(17, 34 + it), speedMs = 10f, altitude = height(it)) })
        val samples = (-2..13).map {
            PressureSampleEntity(
                time = at(17, 34 + it), elapsedMs = 0, receivedAt = 0, sampleCount = 10, sessionId = 1,
                pressure = (1013.25 * Math.pow(1 - height(it.coerceIn(0, 11)) / 44_330, 5.255)).toFloat()
            )
        }
        var pressure by mutableStateOf(emptyList<PressureSampleEntity>())
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                TimelineItemDetail(detail = shown(climbing), pressure = pressure, onBack = {}, onEdit = {}, onNamePlace = {}, onOpenPlace = {}, onPhotoClick = {})
            }
        }
        compose.onNode(hasText("累積の上り下り")).assertDoesNotExist()
        pressure = samples
        compose.waitForIdle()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("最低地点"))
        compose.onNode(hasText("累積の上り下り") and hasText("上り 80 m・下り 20 m")).assertExists()
        compose.onNode(hasText("最高地点") and hasText("180 m（17:44）")).assertExists()
        compose.onNode(hasText("最低地点") and hasText("100 m（17:34）")).assertExists()
    }
}
