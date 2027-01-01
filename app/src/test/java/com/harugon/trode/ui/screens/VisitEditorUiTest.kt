package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.harugon.trode.data.local.ExternalPlaceRef
import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.diagnostics.QualityIssue
import com.harugon.trode.diagnostics.QualityKind
import com.harugon.trode.time.FakeClock
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.PoiCandidate
import com.harugon.trode.timeline.TimeRange
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.timeline.VisitEdit
import com.harugon.trode.ui.NearbyPoiState
import com.harugon.trode.ui.NewPlace
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.VisitNeighbors
import com.harugon.trode.ui.VisitSave
import com.harugon.trode.ui.theme.TrodeTheme
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 滞在の編集画面（仕様書の E01〜E06）の操作と、狭い画面・大きな文字での収まり */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ja-rJP-w411dp-h891dp-xxhdpi")
class VisitEditorUiTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val zone = ZoneId.of("Asia/Tokyo")
    private val date = LocalDate.of(2026, 10, 3)
    private val clock = FakeClock.at(LocalDateTime.of(2026, 10, 4, 12, 0), zone)
    private fun at(hour: Int, minute: Int) = date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
    private fun visit(start: Long, end: Long, name: String, id: Long) =
        TimelineItem(TimelineItem.Kind.VISIT, start, end, placeId = id, placeName = name, isPlaceNamed = true, centerLatitude = 35.0, centerLongitude = 139.0)
    private fun walk(start: Long, end: Long) = TimelineItem(TimelineItem.Kind.TRIP, start, end, mode = MovementMode.WALKING, distanceMeters = 500.0)

    private val home = visit(at(8, 0), at(10, 10), "自宅", 1)
    private val cafe = visit(at(10, 20), at(12, 45), "喫茶ノラ", 2)
    private val office = visit(at(12, 55), at(18, 0), "見本オフィス", 3)
    private val day = listOf(home, walk(at(10, 10), at(10, 20)), cafe, walk(at(12, 45), at(12, 55)), office)
    private val allowed = TimeRange(at(0, 0), at(23, 59))
    private val noPreview: VisitPreview = { _: VisitEdit -> null }

    private var fontScale by mutableStateOf(1f)

    private fun show(content: @Composable () -> Unit) = compose.setContent { Themed(content) }

    @Composable
    private fun Themed(content: @Composable () -> Unit) = CompositionLocalProvider(
        LocalAppClock provides clock, LocalDensity provides Density(LocalDensity.current.density, fontScale)
    ) { TrodeTheme(darkTheme = false, content = content) }

    private fun scrollTo(text: String) = compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = true))
    private fun press(text: String) { compose.onNodeWithText(text).performClick() }
    private fun nudge(label: String, times: Int) = repeat(times) { compose.onNodeWithContentDescription(label).performClick() }
    private fun back() = compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

    @Test
    fun `編集メニューは場所のことを1つにまとめ、使えない操作はわけを書く`() {
        val log = mutableListOf<String>()
        var item by mutableStateOf(cafe)
        var neighbors by mutableStateOf(VisitNeighbors(home, office))
        show {
            VisitMenuScreen(
                item, neighbors,
                VisitMenuActions(
                    assignPlace = { log += "滞在先" }, retime = { log += "時刻" }, join = { log += "結合" }, split = { log += "分割" }, makeTrip = { log += "移動" },
                    reset = { log += "自動" }, note = { log += "メモ" }, history = { log += "履歴" }
                ),
                onClose = { log += "閉じる" }
            )
        }
        val entries = listOf("ここはどこ？", "時刻を変更", "前後の滞在と結合", "滞在を分割", "移動の一部にする", "メモを書く", "編集の履歴")
        for (label in entries) {
            scrollTo(label)
            compose.onNodeWithText(label).assertHeightIsAtLeast(48.dp).performClick()
        }
        assertEquals(listOf("滞在先", "時刻", "結合", "分割", "移動", "メモ", "履歴"), log)
        compose.onNodeWithText("アプリの判定に戻す").assertDoesNotExist()
        compose.onNodeWithText("写真を追加").assertDoesNotExist()

        // 手で直した滞在だけ、消える内容を確かめてから自動判定に戻せる
        log.clear()
        item = cafe.copy(isVisitCorrected = true, placeId = null, endTime = cafe.startTime + 90_000)
        neighbors = VisitNeighbors(null, null)
        scrollTo("アプリの判定に戻す")
        press("アプリの判定に戻す")
        compose.onNodeWithText("アプリの判定に戻しますか？").assertExists()
        press("キャンセル")
        assertTrue(log.isEmpty())
        for ((label, reason) in listOf(
            "前後の滞在と結合" to "結合できる滞在がありません", "滞在を分割" to "2分に満たない滞在は分割できません"
        )) {
            scrollTo(label)
            compose.onNode(hasText(label) and hasText(reason, substring = true)).assertIsNotEnabled()
        }
    }

    @Test
    fun `時刻は1分ずつ動かせ、元に戻すと変更なしになり、1分に満たないと保存できない`() {
        val saved = mutableListOf<Pair<Long, Long>>()
        val item = cafe.copy(startTime = at(10, 30), endTime = at(11, 55))
        show { RetimeVisitScreen(item, day, allowed, noPreview, onClose = {}, onSave = { start, end -> saved += start to end }) }
        compose.onNodeWithText("変更はありません").assertIsNotEnabled()
        nudge("出発を1分早くする", 5)
        scrollTo("変更前 10:30〜11:55")
        compose.onNodeWithText("1時間20分").assertExists()
        compose.onNodeWithText("（5分短縮）", substring = true).assertExists()
        compose.onNodeWithText("この時刻に変更").assertIsEnabled().performClick()
        assertEquals(listOf(at(10, 30) to at(11, 50)), saved)
        scrollTo("出発")
        nudge("出発を1分遅くする", 5)
        compose.onNodeWithText("変更はありません").assertIsNotEnabled()
        assertEquals(1, saved.size)
    }

    @Test
    fun `見通しは計算中・完了・計算できないを分け、前の時刻の結果を新しい時刻のものとして見せない`() {
        // 編集ごとに、計算の終わりをテストから決める
        val results = mutableMapOf<Long, CompletableDeferred<List<TimelineItem>?>>()
        fun result(start: Long) = results.getOrPut(start) { CompletableDeferred() }
        fun moved(start: Long) = listOf(home, walk(at(10, 10), start), cafe.copy(startTime = start), walk(at(12, 45), at(12, 55)), office)
        val calculating = "変更結果を計算しています…"
        show { RetimeVisitScreen(cafe, day, allowed, { result(it.corrections.single().startTime).await() }, onClose = {}, onSave = { _, _ -> }) }
        fun shows(vararg texts: String) = texts.forEach { scrollTo(it) }
        fun hides(text: String) = compose.onAllNodes(hasText(text, substring = true)).assertCountEquals(0)

        nudge("到着を1分遅くする", 1)
        shows(calculating)
        result(at(10, 21)).complete(moved(at(10, 21)))
        shows("10:10〜10:21")
        hides(calculating)

        // 次の時刻の計算が終わるまで、10:21 の結果は出さない
        scrollTo("到着")
        nudge("到着を1分遅くする", 1)
        shows(calculating)
        hides("10:10〜10:21")
        compose.onNodeWithText("この時刻に変更").assertIsEnabled()
        // 追い越された計算が後から終わっても、いまの時刻のものだけを出す
        nudge("到着を1分遅くする", 1)
        compose.mainClock.advanceTimeBy(500)
        result(at(10, 22)).complete(moved(at(10, 22)))
        shows(calculating)
        hides("10:10〜10:22")
        result(at(10, 23)).complete(null)
        shows("計算できませんでした。保存した後に再判定します")
        hides(calculating)
        compose.onNodeWithText("この時刻に変更").assertIsEnabled()

        // 元の時刻に戻せば、計算を待たずに変更なしになる
        scrollTo("到着")
        nudge("到着を1分早くする", 3)
        compose.onNodeWithText("変更はありません").assertIsNotEnabled()
    }

    @Test
    fun `滞在の確認は、違うところに合う直し方へ分け、できないことはわけを書く`() {
        val log = mutableListOf<String>()
        var item by mutableStateOf(cafe)
        var neighbors by mutableStateOf(VisitNeighbors(home, office))
        var issue by mutableStateOf<QualityIssue?>(QualityIssue(QualityKind.VISIT, cafe.startTime, cafe.endTime, "滞在中に毎分90歩を記録しました", placeId = 2))
        var save by mutableStateOf<VisitSave>(VisitSave.Idle)
        var loading by mutableStateOf(true)
        show {
            VisitReviewScreen(
                item, neighbors, issue,
                VisitReviewActions(
                    correct = { log += "合っている" }, assignPlace = { log += "滞在先" }, retime = { log += "時刻" },
                    split = { log += "分割" }, join = { log += "結合" }, makeTrip = { log += "移動" }, hold = { log += "保留" }
                ),
                onClose = {}, save = save, loading = loading
            )
        }
        // 調べている間に押すと、質問が出て項目が動いたときに別の項目を押してしまうので、まだ選ばせない
        compose.onNodeWithText("確かめることを調べています…").assertExists()
        for (label in listOf("合っている", "別の場所にいた", "滞在時間が違う")) compose.onNodeWithText(label).assertDoesNotExist()
        loading = false
        compose.waitForIdle()
        compose.onNodeWithText("確かめることを調べています…").assertDoesNotExist()
        scrollTo("ここに滞在していましたか？")
        scrollTo("滞在中に毎分90歩を記録しました")
        for (label in listOf("合っている", "別の場所にいた", "滞在時間が違う", "途中で別の場所へ移った", "前後の滞在の続きだった", "移動の途中だった", "今回は保留する")) {
            scrollTo(label)
            compose.onNodeWithText(label).assertHeightIsAtLeast(48.dp).performClick()
        }
        assertEquals(listOf("合っている", "滞在先", "時刻", "分割", "結合", "移動", "保留"), log)

        // 確かめたあとで直すときは、直し方だけを出す。使えない直し方もわけを書いて残す
        issue = null
        item = cafe.copy(endTime = cafe.startTime + 90_000)
        neighbors = VisitNeighbors(null, null)
        compose.waitForIdle()
        for (label in listOf("ここに滞在していましたか？", "合っている", "今回は保留する")) compose.onNodeWithText(label).assertDoesNotExist()
        for (reason in listOf("2分に満たない滞在は分割できません", "結合できる滞在がありません")) {
            scrollTo(reason)
            compose.onNode(hasText(reason, substring = true)).assertIsNotEnabled()
        }
        // 今いる場所が分からなくなるので、滞在中は移動の一部にできない
        item = cafe.copy(isOngoing = true)
        compose.waitForIdle()
        scrollTo("移動の途中だった")
        compose.onNode(hasText("移動の途中だった") and hasText("出発してから選べます", substring = true)).assertIsNotEnabled()
        // その場で保存する画面なので、失敗したときは、わけだけを出して空のボタンは出さない
        save = VisitSave.Failed("保存できませんでした")
        compose.waitForIdle()
        compose.onNodeWithText("保存できませんでした").assertExists()
        compose.onAllNodes(hasText("") and hasClickAction() and isNotEnabled()).assertCountEquals(0)
    }

    @Test
    fun `滞在先の地図は近くの候補を一覧と同じ番号で出し、地図と一覧のどちらで選んでも連動する`() {
        var shown: PlaceMapState? = null
        val map: PlaceMap = { state, modifier ->
            shown = state
            Box(modifier.testTag("map"))
        }
        val candidates = listOf(place(11, "前の店") to 30.0, place(20, "遠い店").copy(latitude = 35.004) to 440.0)
        val facilities = listOf(PoiCandidate("甲", "fsq:shop", 35.0002, 139.0, 20.0))
        var item by mutableStateOf(cafe)
        show { AssignPlaceScreen(item, candidates, facilities, onClose = {}, onAnswer = { _, _ -> }, map = map) }
        fun pins() = compose.runOnIdle { shown!!.pins.map { it.name to it.number } }
        assertEquals("ほかの場所は、選ぶまで地図に出さない", listOf<Pair<String, Int?>>("前の店" to 1, "甲" to 2), pins())
        assertEquals(listOf(35.0, 139.0, null), shown!!.run { listOf(latitude, longitude, selected) })
        scrollTo("甲")
        compose.onNodeWithContentDescription("地図の番号 2", useUnmergedTree = true).assertExists()

        compose.runOnIdle { shown.onSelect(shown.pins[1].key) }
        compose.onNodeWithText("「甲」に変更").assertIsEnabled()
        scrollTo("遠い店")
        press("遠い店")
        assertEquals(listOf("前の店" to 1, "甲" to 2, "遠い店" to null), pins())
        assertEquals(shown.pins.last().key, shown.selected)

        // 位置の分からない滞在では、地図も番号も出さない
        item = cafe.copy(centerLatitude = null)
        compose.onNodeWithTag("map").assertDoesNotExist()
        compose.onNodeWithContentDescription("地図の番号 1", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `短すぎる滞在は、わけを出して保存させない`() {
        val item = cafe.copy(startTime = at(10, 30), endTime = at(10, 32))
        show { RetimeVisitScreen(item, day, allowed, noPreview, onClose = {}, onSave = { _, _ -> error("保存しない") }) }
        nudge("到着を1分遅くする", 2)
        compose.onNodeWithText("到着から出発まで、1分以上あけてください").assertExists()
        compose.onNodeWithText("この時刻に変更").assertIsNotEnabled()
    }

    @Test
    fun `変更があるときだけ、戻る操作と閉じるボタンで破棄してよいか確かめる`() {
        var closed = 0
        show { RetimeVisitScreen(cafe, day, allowed, noPreview, onClose = { closed++ }, onSave = { _, _ -> error("保存しない") }) }
        back()
        assertEquals("変えていなければ、そのまま閉じる", 1, closed)
        nudge("到着を1分早くする", 1)
        back()
        compose.onNodeWithText("変更を破棄しますか？").assertExists()
        press("編集を続ける")
        compose.onNodeWithText("この時刻に変更").assertIsEnabled()
        compose.onNodeWithContentDescription("閉じる").performClick()
        press("破棄")
        assertEquals(2, closed)
    }

    @Test
    fun `画面を作り直しても、変えた時刻と選んだ滞在先は残る`() {
        val tester = StateRestorationTester(compose)
        var place by mutableStateOf(false)
        tester.setContent {
            Themed {
                if (place) AssignPlaceScreen(cafe, listOf(place(9, "となりの店") to 40.0), emptyList(), onClose = {}, onAnswer = { _, _ -> })
                else RetimeVisitScreen(cafe, day, allowed, noPreview, onClose = {}, onSave = { _, _ -> })
            }
        }
        nudge("到着を1分早くする", 3)
        tester.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("10:17").assertExists()
        place = true
        compose.waitForIdle()
        press("となりの店")
        tester.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("「となりの店」に変更").assertIsEnabled()
    }

    @Test
    fun `保存中は何も押せず、失敗と競合はわけを出して入力を残す`() {
        var save by mutableStateOf<VisitSave>(VisitSave.Saving)
        var closed = 0
        var reloaded = 0
        var saved = 0
        show { RetimeVisitScreen(cafe, day, allowed, noPreview, onClose = { closed++ }, onSave = { _, _ -> saved++ }, save = save, onReload = { reloaded++ }) }
        compose.onNodeWithText("保存しています…").assertIsNotEnabled()
        compose.onNodeWithContentDescription("閉じる").assertIsNotEnabled()
        back()
        assertEquals(0, closed)
        save = VisitSave.Idle
        compose.waitForIdle()
        nudge("到着を1分早くする", 1)
        save = VisitSave.Failed("保存できませんでした")
        compose.waitForIdle()
        compose.onNodeWithText("保存できませんでした").assertExists()
        compose.onNodeWithText("10:19").assertExists()
        press("この時刻に変更")
        save = VisitSave.Stale
        compose.waitForIdle()
        compose.onNodeWithText("記録が変わりました", substring = true).assertExists()
        press("最新の内容を読み直す")
        assertEquals(1 to 1, saved to reloaded)
    }

    @Test
    fun `分割は前半と後半の長さを先に見せ、続けて後半の滞在先を選べる`() {
        val done = mutableListOf<Pair<Long, Boolean>>()
        show { SplitVisitScreen(cafe, day, noPreview, onClose = {}, onSplit = { at, choose -> done += at to choose }) }
        // 初めは真ん中（11:32）。11:30 まで戻す
        val start = clockText(com.harugon.trode.timeline.VisitEdits.splitDefault(com.harugon.trode.timeline.VisitSpan(cafe.startTime, cafe.endTime, 2, false))!!, zone)
        nudge("分ける時刻を1分早くする", start.substringAfter(':').toInt() - 30)
        scrollTo("前半")
        compose.onNodeWithText("10:20〜11:30・1時間10分").assertExists()
        scrollTo("後半")
        compose.onNodeWithText("11:30〜12:45・1時間15分").assertExists()
        // つまみを止めて少し待つと、計算できなかったことが分かる
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("保存後に自動で決めます").assertExists()
        scrollTo("続けて後半の場所を選ぶ")
        press("続けて後半の場所を選ぶ")
        press("11:30 で2件に分割")
        assertEquals(listOf(at(11, 30) to true), done)
    }

    @Test
    fun `結合は長い方の場所を初めに選び、残す場所を変えられ、結合した後の長さを見せる`() {
        val first = cafe.copy(startTime = at(10, 0), endTime = at(11, 0))
        val between = walk(at(11, 0), at(11, 10))
        val second = office.copy(startTime = at(11, 10), endTime = at(12, 30))
        val done = mutableListOf<Pair<Int, String?>>()
        show {
            JoinVisitsScreen(first, emptyList(), listOf(first, between, second), onClose = {}, onJoin = { parts, keep -> done += parts.size to keep.placeName })
        }
        compose.onNodeWithText("10分 ・ 滞在に変わります", substring = true).assertExists()
        press("「見本オフィス」の1件に結合")
        scrollTo("2時間30分")
        compose.onNodeWithText("10:00〜12:30").assertExists()
        scrollTo("残す場所")
        compose.onNode(hasText("喫茶ノラ") and androidx.compose.ui.test.isSelectable()).performClick()
        press("「喫茶ノラ」の1件に結合")
        assertEquals(listOf(3 to "見本オフィス", 3 to "喫茶ノラ"), done)
    }

    private fun place(id: Long, name: String?) = PlaceEntity(
        placeId = id, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = name, addressShort = "中央区", createdAt = 0, updatedAt = 0
    )

    @Test
    fun `滞在先は選んだだけでは変わらず、前に行った店と近くの施設を先に出し、名前で絞り込める`() {
        val done = mutableListOf<PlaceAnswer>()
        val candidates = listOf(place(11, "前の店") to 30.0, place(12, null) to 40.0) + (13L..20L).map { place(it, "遠い店$it") to it * 50.0 }
        val facilities = listOf("前の店", "甲", "乙", "丙", "丁", "戊").map { PoiCandidate(it, "fsq:shop", 35.0, 139.0, 20.0) }
        show { AssignPlaceScreen(cafe, candidates, facilities, onClose = {}, onAnswer = { answer, _ -> done += answer }, allowNotHere = true) }
        compose.onNodeWithText("場所を選んでください").assertIsNotEnabled()
        for (name in listOf("前の店", "甲", "乙", "丙")) scrollTo(name)
        compose.onNodeWithText("丁").assertDoesNotExist()
        scrollTo("乙")
        press("乙")
        assertTrue(done.isEmpty())
        press("「乙」に変更")
        // 件数が多ければ、残りは押してから出す
        scrollTo("残りの4件を表示")
        compose.onNodeWithText("遠い店20").assertDoesNotExist()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("名前や住所で候補を絞り込む"))
        compose.onNodeWithText("名前や住所で候補を絞り込む", useUnmergedTree = true).performClick()
        compose.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("店20")
        scrollTo("遠い店20")
        press("遠い店20")
        press("「遠い店20」に変更")
        scrollTo("現在の候補ではない")
        press("現在の候補ではない")
        press("「喫茶ノラ」ではないと記録")
        compose.onNodeWithText("今回は保留する").assertDoesNotExist()
        assertEquals(listOf(PlaceAnswer.Facility(facilities[2]), PlaceAnswer.Known(20), PlaceAnswer.NotHere), done)
    }

    @Test
    fun `確かめている施設は、前に行った店が多くても近くの候補に出し、検索先を添える`() {
        val candidates = (11L..15L).map { place(it, "前の店$it") to it * 2.0 }
        val facilities = listOf(
            PoiCandidate("甲", "openpoi:cafe", 35.0, 139.0, 20.0, isHeld = true), PoiCandidate("乙", "shop=books", 35.0, 139.0, 60.0, isArea = true, isHeld = true),
            PoiCandidate("丙", "openpoi:cafe", 35.0, 139.0, 30.0, isHeld = true), PoiCandidate("丁", "openpoi:cafe", 35.0, 139.0, 40.0, isHeld = true)
        )
        show { AssignPlaceScreen(cafe, candidates, facilities, onClose = {}, onAnswer = { _, _ -> }) }
        for (text in listOf("甲", "約20m ・ 近くの施設（OpenPOI", "乙", "ほかの場所", "前の店15")) scrollTo(text)
        compose.onNodeWithText("丙").assertDoesNotExist()
    }

    @Test
    fun `近くの候補の続きは押してから出し、地図の番号もそろい、開かなくても名前で探せる`() {
        var shown: PlaceMapState? = null
        val map: PlaceMap = { state, modifier ->
            shown = state
            Box(modifier.testTag("map"))
        }
        val facilities = (1..9).map { PoiCandidate("店$it", "fsq:shop", 35.0, 139.0, it * 5.0) }
        show { AssignPlaceScreen(cafe, emptyList(), facilities, onClose = {}, onAnswer = { _, _ -> }, map = map) }
        fun pins() = compose.runOnIdle { shown!!.pins.map { it.name to it.number } }
        val first = (1..4).map { "店$it" to it }
        assertEquals(first, pins())
        scrollTo("残りの5件を表示")
        compose.onNodeWithText("店5").assertDoesNotExist()

        // 絞り込みは隠れている候補も探し、選んだものは消しても残る
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("名前や住所で候補を絞り込む"))
        compose.onNodeWithText("名前や住所で候補を絞り込む", useUnmergedTree = true).performClick()
        compose.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("店8")
        scrollTo("約40m")
        compose.onNodeWithText("約40m", substring = true).performClick()
        compose.onNodeWithText("「店8」に変更").assertIsEnabled()
        compose.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextClearance()
        assertEquals(first + ("店8" to 8), pins())

        scrollTo("残りの4件を表示")
        press("残りの4件を表示")
        for (i in 1..9) scrollTo("店$i")
        assertEquals((1..9).map { "店$it" to it }, pins())
    }

    @Test
    fun `確かめている途中の滞在先には、合っているとも保留するとも答えられる`() {
        val done = mutableListOf<PlaceAnswer>()
        show { AssignPlaceScreen(cafe, null, emptyList(), onClose = {}, onAnswer = { answer, _ -> done += answer }, allowNotHere = true, asking = true) }
        // 候補を読み終える前でも答えられ、「候補なし」とは見せない
        compose.onNodeWithText("候補を探しています…").assertExists()
        compose.onNodeWithText("ほかの場所の記録はありません", substring = true).assertDoesNotExist()
        press("喫茶ノラ")
        press("「喫茶ノラ」で合っている")
        scrollTo("記録は変えません")
        compose.onNode(hasText("今回は保留する") and hasText("記録は変えません", substring = true)).performClick()
        compose.onNode(hasText("今回は保留する") and !hasText("記録は変えません", substring = true)).performClick()
        assertEquals(listOf(PlaceAnswer.Correct, PlaceAnswer.Hold), done)
    }

    @Test
    fun `特定できていない滞在先には、合っているとは答えさせず、このままにできる`() {
        val done = mutableListOf<PlaceAnswer>()
        val unknown = cafe.copy(placeName = "見本市見本町", isPlaceUnknown = true)
        show { AssignPlaceScreen(unknown, emptyList(), emptyList(), onClose = {}, onAnswer = { answer, _ -> done += answer }, allowNotHere = true, asking = true) }
        for (text in listOf("合っている", "現在の候補ではない")) compose.onNodeWithText(text, substring = true).assertDoesNotExist()
        press("見本市見本町")
        press("このままでよい")
        assertEquals(listOf<PlaceAnswer>(PlaceAnswer.Correct), done)
    }

    @Test
    fun `呼び方は、ほかの訪問も変わることを聞かずに示し、開いただけでは外へ問い合わせない`() {
        val saved = mutableListOf<String?>()
        var searched = 0
        show {
            PlaceEditScreen(
                cafe, NearbyPoiState.Idle, searchOnOpen = true, onSearchNearby = { searched++ }, onClose = {},
                onSave = { name, _, _, _ -> saved += name }, onChoosePlace = {}, otherVisits = 3
            )
        }
        compose.onNodeWithText("変更はありません").assertIsNotEnabled()
        compose.onAllNodes(hasText("ほかの3回の表示も変わります")).let { assertTrue(it.fetchSemanticsNodes().isNotEmpty()) }
        scrollTo("近くの施設を検索")
        assertEquals(0, searched)
        scrollTo("名前")
        compose.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("新")
        press("変更を保存")
        assertEquals(1, saved.size)
        assertTrue("${saved.single()}", saved.single()!!.contains("新"))
        // 名前を直している間は、別の画面へ移って入力を失わないようにする
        scrollTo("この画面の変更を反映するか")
        compose.onNode(hasText("ほかの場所から選ぶ")).assertIsNotEnabled()
    }

    /** 編集画面で保存したもの */
    private data class SavedPlace(val name: String?, val external: ExternalPlaceRef?, val dismissed: Boolean)

    private val station = ExternalPlaceRef(ExternalPlaceRef.SOURCE_FSQ, null, facilityType = "fsq:travel_and_transportation/fuel_station")
    private val automatic = cafe.copy(placeName = "見本石油", isPlaceNamed = false, autoPoiName = "見本石油", autoFacility = station, hasPoiName = true)
    private val nameField get() = compose.onNode(androidx.compose.ui.test.hasSetTextAction())
    private val yes = "はい、呼び方だけ変える"
    private val no = "いいえ、別の場所として登録する"

    private fun editPlace(item: TimelineItem): List<SavedPlace> {
        val saved = mutableListOf<SavedPlace>()
        show { PlaceEditScreen(item, NearbyPoiState.Idle, false, {}, {}, { name, _, external, dismissed -> saved += SavedPlace(name, external, dismissed) }, {}) }
        return saved
    }

    @Test
    fun `施設と違う名前を書いたら、答えるまで保存できず、呼び方だけ変えるなら施設の種類を残す`() {
        val saved = editPlace(automatic)
        compose.onNodeWithText("ここは「見本石油」ですか？").assertIsDisplayed()
        compose.onNodeWithText("種類（ガソリンスタンド）は残ります", substring = true).assertExists()
        compose.onNodeWithText(yes).assertIsNotSelected()
        compose.onNodeWithText(no).assertIsNotSelected()
        compose.onNodeWithText("変更はありません").assertIsNotEnabled()
        nameField.performTextInput("いつもの店")
        compose.onNodeWithText("この施設かどうかを選んでください").assertIsNotEnabled()
        press(yes)
        compose.onNodeWithText(yes).assertIsSelected()
        press("変更を保存")
        assertEquals(listOf(SavedPlace("いつもの店", station, false)), saved)
    }

    @Test
    fun `別の場所として登録すると、施設を外して付けた名前を保存する`() {
        val saved = editPlace(automatic)
        press(no)
        compose.onNodeWithText("空欄にすると、住所で表示します").assertExists()
        nameField.performTextInput("見本さんの家")
        press("別の場所として登録")
        assertEquals(listOf(SavedPlace("見本さんの家", null, true)), saved)
    }

    @Test
    fun `前にも来ている場所を別の場所にするときだけ、ほかの訪問も変えるかを聞く`() {
        val done = mutableListOf<Pair<PlaceAnswer, Boolean?>>()
        val item = automatic.copy(placeId = 9)
        var others by mutableStateOf<Int?>(null)
        show {
            AssignPlaceScreen(
                item, listOf(place(11, "前の店") to 30.0), emptyList(), onClose = {}, onAnswer = { answer, every -> done += answer to every },
                allowNotHere = true, otherVisits = others, onRename = {}
            )
        }
        scrollTo("前の店")
        press("前の店")
        compose.onNodeWithText("「前の店」に変更").assertIsNotEnabled()
        others = 3
        press("「前の店」に変更")
        compose.onNodeWithText("ほかの3回も「前の店」ですか？").assertIsDisplayed()
        compose.onNodeWithText("「見本石油」には、ほかに3回来ています。").assertIsDisplayed()
        // やめれば、選んだものを残したまま戻る
        press("キャンセル")
        assertTrue(done.isEmpty())
        press("「前の店」に変更")
        press("はい、全部変える")

        // 新しい場所は、その場で名前を付けられる
        scrollTo("新しい場所")
        press("新しい場所")
        nameField.performTextInput("見本さんの家")
        press("「見本さんの家」に変更")
        compose.onNodeWithText("ほかの3回も「見本さんの家」ですか？").assertIsDisplayed()
        press("いいえ、今回だけ変える")

        // この場所ではない、とだけ答えるときと、来たのが今回だけのときは聞かない
        scrollTo("現在の候補ではない")
        press("現在の候補ではない")
        press("「見本石油」ではないと記録")
        others = 0
        scrollTo("前の店")
        press("前の店")
        press("「前の店」に変更")
        assertEquals(
            listOf(PlaceAnswer.Known(11) to true, PlaceAnswer.New(NewPlace("見本さんの家")) to false, PlaceAnswer.NotHere to null, PlaceAnswer.Known(11) to null), done
        )
    }

    @Test
    fun `一覧にない名前を探してから新しい場所を選ぶと、その名前で登録できる`() {
        val done = mutableListOf<PlaceAnswer>()
        val candidates = (11L..16L).map { place(it, "店$it") to it * 20.0 }
        show { AssignPlaceScreen(cafe, candidates, emptyList(), onClose = {}, onAnswer = { answer, _ -> done += answer }) }
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("名前や住所で候補を絞り込む"))
        nameField.performTextInput("見本さんの家")
        scrollTo("「見本さんの家」に合う候補はありません")
        scrollTo("ここを、新しい場所として登録します")
        compose.onNodeWithText("新しい場所").performClick()
        press("「見本さんの家」に変更")
        assertEquals(listOf<PlaceAnswer>(PlaceAnswer.New(NewPlace("見本さんの家"))), done)
    }

    @Test
    fun `呼び方の画面でも、別の場所として登録するなら、ほかの訪問も変えるかを聞く`() {
        val saved = mutableListOf<SavedPlace>()
        val only = mutableListOf<NewPlace>()
        show {
            PlaceEditScreen(
                automatic, NearbyPoiState.Idle, false, {}, {}, { name, _, external, dismissed -> saved += SavedPlace(name, external, dismissed) },
                onChoosePlace = null, otherVisits = 2, onOnlyThisTime = { only += it }
            )
        }
        press(no)
        nameField.performTextInput("見本さんの家")
        press("別の場所として登録")
        press("いいえ、今回だけ変える")
        assertEquals(listOf(NewPlace("見本さんの家")), only)
        assertTrue(saved.isEmpty())
        press("別の場所として登録")
        press("はい、全部変える")
        assertEquals(listOf(SavedPlace("見本さんの家", null, true)), saved)
        // 「ここはどこ？」から来たときは、戻れば選べるので出さない
        compose.onNodeWithText("別の場所だったとき").assertDoesNotExist()
    }

    @Test
    fun `今回だけ別の場所にするとき、元の場所の自宅・職場は引き継がず、選び直した種別だけを付ける`() {
        val only = mutableListOf<NewPlace>()
        var item by mutableStateOf(automatic.copy(placeUserCategory = PlaceEntity.CATEGORY_HOME, placeCategory = PlaceEntity.CATEGORY_HOME))
        show { PlaceEditScreen(item, NearbyPoiState.Idle, false, {}, {}, { _, _, _, _ -> }, null, otherVisits = 2, onOnlyThisTime = { only += it }) }
        fun register() {
            press("別の場所として登録")
            press("いいえ、今回だけ変える")
        }
        press(no)
        nameField.performTextInput("見本さんの家")
        register()
        item = item.copy(placeId = 8, placeUserCategory = PlaceEntity.CATEGORY_NONE)
        press(no)
        scrollTo("職場")
        press("職場")
        register()
        assertEquals(listOf(PlaceEntity.CATEGORY_NONE, PlaceEntity.CATEGORY_WORK), only.map { it.category })
    }

    @Test
    fun `施設を指す名前なら、聞かずに保存できる`() {
        val saved = editPlace(automatic)
        nameField.performTextInput("見本石油 駅前")
        compose.onNodeWithText(yes).assertIsSelected()
        press("変更を保存")
        assertEquals(listOf(SavedPlace("見本石油 駅前", null, false)), saved)
    }

    @Test
    fun `前の答えを見せ、前に付けた違う名前は別の場所として見せる`() {
        var item by mutableStateOf(automatic.copy(placeId = 5, placeName = "いつもの店", isPlaceNamed = true, placeExternal = station))
        show { PlaceEditScreen(item, NearbyPoiState.Idle, false, {}, {}, { _, _, _, _ -> }, {}) }
        compose.onNodeWithText(yes).assertIsSelected()
        compose.onNodeWithText("空欄にすると、施設名か住所で表示します").assertExists()
        compose.onNodeWithText("変更はありません").assertIsNotEnabled()
        item = automatic.copy(placeId = 6, placeName = "見本さんの家", isPlaceNamed = true)
        compose.onNodeWithText(no).assertIsSelected()
        compose.onNodeWithText("変更はありません").assertIsNotEnabled()
        // 自宅・職場には施設の種類を付けないので、聞かずに保存できる
        item = automatic.copy(placeId = 7, placeUserCategory = PlaceEntity.CATEGORY_WORK, placeCategory = PlaceEntity.CATEGORY_WORK)
        nameField.performTextInput("見本オフィス")
        compose.onNodeWithText("変更を保存").assertIsEnabled()
    }

    @Test
    fun `前に付けた違う名前の場所は、別の場所と選び直したときだけ、施設の情報を外す`() {
        val named = automatic.copy(placeName = "見本さんの家", isPlaceNamed = true)
        val saved = mutableListOf<SavedPlace>()
        var item by mutableStateOf(named)
        show {
            PlaceEditScreen(
                item, NearbyPoiState.Idle, false, {}, {}, { name, _, external, dismissed -> saved += SavedPlace(name, external, dismissed) }, {}, otherVisits = 3
            )
        }
        // 名前から推測しただけの答えでは外さない
        nameField.performTextInput("新")
        press("変更を保存")
        assertEquals(false, saved.single().dismissed)
        // 呼び方は変わらないので、ほかの訪問も変えるかは聞かない
        saved.clear()
        item = named.copy(placeId = 8)
        compose.onNodeWithText(no).assertIsSelected()
        press(no)
        press("変更を保存")
        assertEquals(listOf(SavedPlace("見本さんの家", null, true)), saved)
        // 名前を消すと、違う施設だと分かる手がかりもなくなるので、どちらとも見せない
        item = named.copy(placeId = 9)
        nameField.performTextClearance()
        compose.onNodeWithText(no).assertIsNotSelected()
        compose.onNodeWithText("空欄にすると、施設名か住所で表示します").assertExists()
    }

    @Test
    fun `名前のない新しい場所にするときは、外す施設名があれば、ほかの訪問も変えるかを聞く`() {
        val done = mutableListOf<Boolean?>()
        var item by mutableStateOf(automatic)
        show { AssignPlaceScreen(item, emptyList(), emptyList(), onClose = {}, onAnswer = { _, every -> done += every }, otherVisits = 3) }
        fun choose() {
            scrollTo("新しい場所")
            press("新しい場所")
            press("新しい場所に変更")
        }
        choose()
        press("いいえ、今回だけ変える")
        item = automatic.copy(autoPoiName = null)
        press("新しい場所に変更")
        assertEquals(listOf(false, null), done)
    }

    @Test
    fun `別の場所として登録した後は、施設かどうかを聞かず、自動取得に戻せる`() {
        val saved = editPlace(cafe.copy(placeName = "見本さんの家", isAutoPoiDismissed = true))
        compose.onNodeWithText(yes).assertDoesNotExist()
        scrollTo("施設名を自動で調べる")
        press("施設名を自動で調べる")
        press("変更を保存")
        assertEquals(listOf(SavedPlace("見本さんの家", null, false)), saved)
    }

    @Test
    fun `一覧のカードは、編集アイコンと詳細を開く範囲を分け、未確認なら確認画面を直接開く`() {
        val log = mutableListOf<String>()
        show {
            TimelineList(
                items = day, onOpenDetail = { log += "詳細 ${it.kind}" }, onEdit = { log += "編集 ${it.kind}" },
                checks = mapOf((TimelineItem.Kind.VISIT to cafe.startTime) to QualityKind.PLACE), onCheck = { item, kind -> log += "確認 ${item.placeName} $kind" }
            )
        }
        val edit = compose.onNode(androidx.compose.ui.test.hasContentDescription("喫茶ノラ（", substring = true) and androidx.compose.ui.test.hasClickAction())
        edit.assertTouchHeightIsEqualTo(48.dp).assertTouchWidthIsEqualTo(48.dp).performClick()
        compose.onNodeWithText("場所を確認", useUnmergedTree = true).performClick()
        compose.onNode(hasText("喫茶ノラ")).performClick()
        assertEquals(listOf("編集 VISIT", "確認 喫茶ノラ PLACE", "詳細 VISIT"), log)
        compose.onNodeWithText("移動手段を確認").assertDoesNotExist()
    }

    /** どの編集画面でも、見出しと確定のボタンが見え、中身を最後まで送れる */
    private fun checkLayouts() {
        val candidates = listOf(place(11, "とても長い名前の付いた架空の喫茶店 駅前本店") to 30.0, place(12, null) to 40.0)
        val screens = listOf<Triple<String, String, @Composable () -> Unit>>(
            Triple("時刻を変更", "変更はありません") { RetimeVisitScreen(cafe, day, allowed, noPreview, {}, { _, _ -> }) },
            Triple("滞在を分割", "で2件に分割") { SplitVisitScreen(cafe, day, noPreview, {}, { _, _ -> }) },
            Triple("滞在を結合", "の1件に結合") { JoinVisitsScreen(cafe, day.take(3), day.drop(2), {}, { _, _ -> }) },
            Triple("ここはどこ？", "場所を選んでください") { AssignPlaceScreen(cafe, candidates, emptyList(), {}, { _, _ -> }, allowNotHere = true, asking = true) },
            Triple("呼び方・種別を変える", "変更はありません") { PlaceEditScreen(automatic, NearbyPoiState.Idle, false, {}, {}, { _, _, _, _ -> }, {}) }
        )
        val ends = listOf("変更できるのは", "続けて後半の場所を選ぶ", "後から取り消せます", "今回は保留する", "前に行った場所や")
        var index by mutableStateOf(0)
        show { androidx.compose.runtime.key(index) { screens[index].third() } }
        for ((scale, i) in listOf(1f, 1.6f, 2f).flatMap { scale -> screens.indices.map { scale to it } }) {
            fontScale = scale
            index = i
            compose.waitForIdle()
            val (title, action) = screens[i]
            compose.onNode(hasText(action, substring = true) and androidx.compose.ui.test.hasClickAction() and !androidx.compose.ui.test.isSelectable())
                .assertIsDisplayed().assertHeightIsAtLeast(56.dp)
            compose.onNodeWithContentDescription("閉じる").assertIsDisplayed()
            compose.onAllNodes(hasText(title)).let { assertTrue("$title（文字 $scale 倍）", it.fetchSemanticsNodes().isNotEmpty()) }
            scrollTo(ends[i])
            compose.onNode(hasText(ends[i], substring = true)).assertIsDisplayed()
        }
    }

    @Test
    @Config(qualifiers = "ja-rJP-w320dp-h640dp-xhdpi")
    fun `幅320dpで文字を2倍にしても、確定のボタンが見えて最後まで送れる`() = checkLayouts()

    @Test
    @Config(qualifiers = "ja-rJP-w740dp-h360dp-land-xhdpi")
    fun `横向きの低い画面でも、確定のボタンが見えて最後まで送れる`() = checkLayouts()

    @Test
    fun `移動の一部にする画面は、変わったあとの移動を確かめてから保存できる`() {
        val done = CompletableDeferred<List<TimelineItem>?>()
        var saved = 0
        val noted = cafe.copy(notes = listOf(NoteEntity(target = NoteEntity.VISIT, localDate = 0, startTime = cafe.startTime, endTime = cafe.endTime, text = "行列", createdAt = 0, updatedAt = 0)))
        val seen = day.map { if (it === cafe) noted else it }
        show { VisitToTripScreen(noted, seen, { done.await() }, onClose = {}, onSave = { saved++ }) }
        for (text in listOf("滞在をやめます", "変更結果を計算しています…", "付け先がなくなったメモ")) scrollTo(text)
        compose.onNodeWithText("この滞在を移動に含める").assertIsNotEnabled()

        val joined = walk(at(10, 10), at(12, 55)).copy(distanceMeters = 1_200.0)
        done.complete(listOf(home, joined, office))
        compose.mainClock.advanceTimeBy(500)
        scrollTo("10:10〜12:55")
        compose.onNodeWithText("2時間45分", substring = true).assertExists()
        compose.onNode(hasText("計算しています", substring = true)).assertDoesNotExist()
        compose.onNodeWithText("一部は滞在のまま残ります").assertDoesNotExist()
        compose.onNodeWithText("この滞在を移動に含める").assertIsEnabled().performClick()
        assertEquals(1, saved)
    }

    @Test
    fun `移動の一部にした滞在を含む移動だけ、移動の画面から滞在に戻せる`() {
        var item by mutableStateOf(day[1])
        var restored = 0
        show { TripModeDialog(item, onDismiss = {}, onSelect = {}, onRestoreStay = if (item.hasFormerStay) ({ restored++ }) else null) }
        compose.onNodeWithText("滞在に戻す（アプリの判定）").assertDoesNotExist()
        item = day[1].copy(hasFormerStay = true)
        compose.waitForIdle()
        compose.onNodeWithText("滞在に戻す（アプリの判定）").performScrollTo().performClick()
        assertEquals(1, restored)
    }

    @Test
    fun `移動の画面は、一覧に出ている手段が選ばれていて、選び直して保存できる`() {
        var item by mutableStateOf(day[1].copy(mode = MovementMode.VEHICLE, vehicleKind = VehicleKind.TRAIN, isModeCorrected = false, isVehicleKindCorrected = true))
        val chosen = mutableListOf<TripModeChoice?>()
        show { TripModeDialog(item, onDismiss = {}, onSelect = { chosen += it }) }
        compose.onNodeWithText("電車").assertIsSelected()
        compose.onNodeWithText("保存").assertIsNotEnabled()
        compose.onNodeWithText("車").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("電車").assertIsNotSelected()
        compose.onNodeWithText("保存").assertIsEnabled().performClick()
        compose.onNodeWithText("アプリの判定に戻す").performScrollTo().performClick()
        assertEquals(listOf(TripModeChoice(MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE), null), chosen)

        item = item.copy(startTime = item.startTime + 1, vehicleKind = null, isVehicleKindCorrected = false)
        compose.waitForIdle()
        compose.onNodeWithText("電車").assertIsNotSelected()
        compose.onNodeWithText("保存").assertIsNotEnabled()
        compose.onNodeWithText("アプリの判定に戻す").assertDoesNotExist()
    }
}
