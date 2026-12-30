package com.harugon.trode.ui.screens

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.harugon.trode.diagnostics.Confirmations
import com.harugon.trode.diagnostics.QualityIssue
import com.harugon.trode.diagnostics.QualityKind
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.timeline.MovementLines
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.HeatFilter
import com.harugon.trode.timeline.PlacesPeriod
import com.harugon.trode.timeline.RailCheck
import com.harugon.trode.timeline.RailOption
import com.harugon.trode.timeline.RailRide
import com.harugon.trode.ui.*
import com.harugon.trode.ui.components.MovementOverlay
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ja-rJP-w411dp-h891dp-xxhdpi")
class HeatAndQualityUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun 移動の線の期間と手段を切り替えて日数を読める() {
        var period: PlacesPeriod? = null
        var filter: HeatFilter? = null
        fun point(time: Long, lon: Double) = LocationEntity(
            fixTime = time, receivedAt = time, savedAt = time, provider = "GPS", latitude = 35.0, longitude = lon
        )
        val trip = TripSegment(0, 60_000, MovementMode.WALKING, listOf(point(0, 139.0), point(60_000, 139.003)), 270.0, 4.5, 5.0)
        val days = List(6) { MovementLines.day(listOf(TimelineEntry(trip))) }
        val overlay = MovementOverlay(MovementLines.lines(days, HeatFilter.ALL))
        val state = HeatState(PlacesPeriod.MONTH, overlay = overlay, progress = null)
        compose.setContent {
            TrodeTheme(darkTheme = true) {
                HeatContent(state, { period = it }, { filter = it }, {}, false, {}) { Text("地図") }
            }
        }
        compose.onNodeWithText("全期間").performClick()
        compose.onNodeWithText("自転車").performClick()
        compose.onNodeWithText("6日分").assertExists()
        compose.onNodeWithText("地図").assertIsDisplayed()
        assertEquals(PlacesPeriod.ALL, period)
        assertEquals(HeatFilter.BIKE, filter)
        assertEquals(6, overlay.features.features()!!.size)
        // 日数が多いほど1本を薄くする
        assertTrue(overlay.opacity < MovementOverlay(MovementLines.lines(days.take(1), HeatFilter.ALL)).opacity)
    }

    @Test
    fun 記録のない地図は空の状態を伝える() {
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                HeatContent(HeatState(PlacesPeriod.ALL, progress = null), {}, {}, {}, false, {})
            }
        }
        compose.onNodeWithText("この期間・移動手段の実測経路はありません").assertExists()
    }

    @Test
    fun 過去の日の候補から移動の詳細と途切れの時刻に戻れる() {
        val date = LocalDate.of(2026, 11, 20)
        val gap = QualityIssue(QualityKind.GAP, 0, 3_600_000, "位置情報が届きませんでした")
        val trip = QualityIssue(QualityKind.MODE, 3_600_000, 4_200_000, "歩数が多い移動")
        val opened = mutableListOf<TimelineTarget>()
        var period = 0
        var problems by mutableStateOf(false)
        val state = QualityState(1, date, issues = mapOf(date to listOf(trip, gap)))
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                QualityContent(state, { period = it }, {}, problems = problems) { d, issue ->
                    opened += issue.target(d)
                }
            }
        }
        compose.onNodeWithText("1日").assertExists()
        compose.onNodeWithText("30日間").performClick()
        assertEquals(30, period)
        compose.onNodeWithText("歩数が多い移動").performClick()
        compose.onNodeWithText(gap.reason).assertDoesNotExist()
        problems = true
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(gap.reason))
        compose.onNodeWithText(gap.reason).performClick()
        assertEquals(TimelineTarget(date, TimelineFocus(TimelineItem.Kind.TRIP, trip.start, trip.end)), opened.first())
        assertEquals(TimelineTarget(date, scrollTime = 1_800_000), opened.last())
    }

    @Test
    fun 途切れや測位の問題は一覧に出すだけで確認を求めない() {
        val date = LocalDate.of(2026, 11, 20)
        val issues = listOf(QualityKind.GAP, QualityKind.ACCURACY, QualityKind.JUMP).mapIndexed { i, kind ->
            QualityIssue(kind, i * 3_600_000L, (i + 1) * 3_600_000L, "理由$i")
        }
        val opened = mutableListOf<QualityKind>()
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                QualityContent(QualityState(7, date, issues = mapOf(date to issues)), {}, {}, problems = true) { _, issue -> opened += issue.kind }
            }
        }
        compose.onNodeWithText("回答は不要です").assertExists()
        for (label in listOf("未確認", "まとめて選ぶ")) compose.onNodeWithText(label, substring = true).assertDoesNotExist()
        val list = compose.onNode(hasScrollToNodeAction())
        issues.forEach {
            list.performScrollToNode(hasText(it.reason))
            compose.onNodeWithText(it.reason).performClick()
            for (label in listOf("合っている", "修正する", "今回は保留する")) compose.onNodeWithText(label).assertDoesNotExist()
        }
        // 設定を直しても、過ぎた時間は戻らないことも伝える
        list.performScrollToNode(hasText("元に戻りません", substring = true))
        assertEquals(issues.map { it.kind }, opened)
    }

    @Test
    fun 種類ごとの質問と理由を見て1件ずつ答え1日まとめて確認できる() {
        val date = LocalDate.of(2026, 11, 20)
        val place = QualityIssue(QualityKind.PLACE, 0, 660_000, "短い滞在です", placeId = 1, title = "駅の中の店", reasons = listOf("ほかの日に3回訪れている"))
        val vehicle = QualityIssue(QualityKind.VEHICLE, 3_600_000, 4_200_000, "決めきれませんでした", mode = MovementMode.VEHICLE.name, title = "車/電車")
        val rail = vehicle.copy(
            kind = QualityKind.RAIL,
            rail = RailCheck(RailRide(date, vehicle.start, vehicle.end, emptyList()), null, choices = listOf("東線", "西線", "南線").map { it to RailOption(emptyList()) })
        )
        val done = mutableListOf<String>()
        val actions = QualityActions(
            confirm = { done += "合っている ${it.map { one -> one.issue.kind }}" },
            hold = { done += "保留 ${it.map { one -> one.issue.kind }}" },
            fix = { _, issue -> done += "修正 ${issue.kind}" },
            vehicle = { _, kind -> done += kind.label },
            rail = { _, choice -> done += "路線$choice" },
            confirmDay = { done += "1日 $it" },
            clearDay = { done += "取り消す $it" }
        )
        var state by mutableStateOf(
            QualityState(
                1, date, issues = mapOf(date to listOf(place)), changed = mapOf(Picked(date, place) to "滞在先"),
                reviews = mapOf(date to DayReview(Confirmations.DayState.NONE, visits = 2, trips = 1, candidates = 1, undecided = 1))
            )
        )
        compose.setContent {
            TrodeTheme(darkTheme = false) { QualityContent(state, {}, {}, actions = actions) { _, _ -> done += "開く" } }
        }
        val list = compose.onNode(hasScrollToNodeAction())
        fun press(label: String) {
            list.performScrollToNode(hasText(label))
            compose.onNodeWithText(label).performClick()
        }
        for (text in listOf("滞在先は合っていますか？", "駅の中の店", "ほかの日に3回訪れている", "確認後に滞在先が変わりました")) {
            compose.onNodeWithText(text, useUnmergedTree = true).assertExists()
        }
        for (label in listOf("合っている", "修正する", "今回は保留する", "この日をまとめて確認")) press(label)
        compose.onNodeWithText("記録は変わらず", substring = true).assertExists()
        compose.onNodeWithText("決まっていない1件は残る", substring = true).assertExists()
        press("タイムラインで見る")
        assertEquals(listOf("合っている [PLACE]", "修正 PLACE", "保留 [PLACE]", "1日 $date", "開く"), done)

        // 自動で決めきれなかったものには「合っている」がなく、選んで決める
        done.clear()
        state = state.copy(issues = mapOf(date to listOf(vehicle)), reviews = mapOf(date to DayReview(Confirmations.DayState.CHANGED, 2, 1, 1)))
        compose.onNodeWithText("合っている").assertDoesNotExist()
        for (label in listOf("電車", "もう一度まとめて確認", "まとめての確認を取り消す")) press(label)
        state = state.copy(issues = mapOf(date to listOf(rail)))
        compose.onNodeWithText("南線").assertDoesNotExist()
        for (label in listOf("西線", "ほかの答え")) press(label)
        assertEquals(listOf("電車", "1日 $date", "取り消す $date", "路線1", "修正 RAIL"), done)
    }

    @Test
    fun 住所しか分からない場所は合っているかを聞かず選んでもらう() {
        val date = LocalDate.of(2026, 11, 20)
        val unknown = QualityIssue(QualityKind.PLACE, 0, 3_600_000, "近くに「カフェ」があります", placeId = 1, title = "見本市見本町", isPlaceUnknown = true)
        val done = mutableListOf<String>()
        val actions = QualityActions(
            fix = { _, issue -> done += "選ぶ ${issue.title}" }, keepUnknown = { done += "このまま ${it.issue.title}" }, hold = { done += "保留 ${it.size}" }
        )
        compose.setContent {
            TrodeTheme(darkTheme = false) { QualityContent(QualityState(1, date, issues = mapOf(date to listOf(unknown))), {}, {}, actions = actions) { _, _ -> } }
        }
        val list = compose.onNode(hasScrollToNodeAction())
        compose.onNodeWithText("どこにいましたか？", useUnmergedTree = true).assertExists()
        for (text in listOf("滞在先は合っていますか？", "合っている", "修正する")) compose.onNodeWithText(text, useUnmergedTree = true).assertDoesNotExist()
        for (label in listOf("場所を選ぶ", "このままでよい", "今回は保留する")) {
            list.performScrollToNode(hasText(label))
            compose.onNodeWithText(label).performClick()
        }
        assertEquals(listOf("選ぶ 見本市見本町", "このまま 見本市見本町", "保留 1"), done)

        // まとめて「合っている」にする件数にも入れない
        list.performScrollToNode(hasText("まとめて選ぶ"))
        compose.onNodeWithText("まとめて選ぶ").performClick()
        list.performScrollToNode(hasText("見本市見本町"))
        compose.onNodeWithText("見本市見本町").performClick()
        compose.onNodeWithText("0件は合っている").assertIsNotEnabled()
        compose.onNodeWithText("1件を保留").assertExists()
    }

    @Test
    fun 選んでいる間だけまとめて決められ選んで決めるものは合っているに数えない() {
        val date = LocalDate.of(2026, 11, 20)
        fun place(hour: Int) = QualityIssue(QualityKind.PLACE, hour * 3_600_000L, (hour + 1) * 3_600_000L, "理由$hour", placeId = 1, title = "店$hour")
        val vehicle = QualityIssue(QualityKind.VEHICLE, 6 * 3_600_000L, 7 * 3_600_000L, "決めきれませんでした", mode = MovementMode.VEHICLE.name, title = "車/電車")
        val done = mutableListOf<String>()
        fun titles(picked: List<Picked>) = picked.map { "${it.date.dayOfMonth}${it.issue.title}" }
        var state by mutableStateOf(
            QualityState(
                7, date, issues = mapOf(date to listOf(vehicle, place(2)), date.minusDays(1) to listOf(place(3))),
                confirmed = mapOf(date to listOf(place(4))), held = mapOf(date to listOf(place(5)))
            )
        )
        val actions = QualityActions(
            confirm = { done += "合っている ${titles(it)}" }, hold = { done += "保留 ${titles(it)}" },
            restore = { done += "戻す ${titles(it)}" }, filter = { state = state.copy(filter = it) }, fix = { _, issue -> done += "修正 ${issue.title}" }
        )
        lateinit var selection: QualitySelection
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            selection = rememberSaveable(saver = QualitySelection.Saver) { QualitySelection() }
            TrodeTheme(darkTheme = false) { QualityContent(state, {}, {}, actions = actions, selection = selection) { _, _ -> done += "開く" } }
        }
        val list = compose.onNode(hasScrollToNodeAction())
        fun press(label: String) {
            list.performScrollToNode(hasText(label))
            compose.onNodeWithText(label).performClick()
        }
        compose.onNodeWithText("件は合っている", substring = true).assertDoesNotExist()
        press("まとめて選ぶ")
        // 選んでいる間は、1件ずつの操作を出さず、カードを押すと選ぶ
        compose.onNodeWithText("修正する").assertDoesNotExist()
        compose.onNodeWithText("0件は合っている").assertIsNotEnabled()
        list.performScrollToNode(hasContentDescription("11月20日", substring = true))
        compose.onNodeWithContentDescription("11月20日", substring = true).performClick()
        compose.onNodeWithText("2件を保留").assertExists()
        // 候補を地図で見て戻っても、選んだものは残る
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("2件を保留").assertExists()
        compose.onNodeWithText("1件は合っている").performClick()
        assertFalse(selection.active)
        press("まとめて選ぶ")
        press("店2")
        compose.onNodeWithText("1件を保留").performClick()
        // やめると、選んだものは残らない
        press("まとめて選ぶ")
        press("店2")
        compose.runOnIdle { selection.close() }
        compose.onNodeWithText("件を保留", substring = true).assertDoesNotExist()
        assertEquals(listOf("合っている [20車/電車, 20店2]", "保留 [20店2]"), done)

        // 確認済みと保留は分けて数え、どちらも未確認に戻せる
        done.clear()
        press("確認済み 1")
        press("確認を取り消す")
        press("修正する")
        press("保留 1")
        compose.onNodeWithText("店4").assertDoesNotExist()
        press("未確認に戻す")
        press("まとめて選ぶ")
        press("店5")
        compose.onNodeWithText("1件を未確認に戻す").performClick()
        assertEquals(listOf("戻す [20店4]", "修正 店4", "戻す [20店5]", "戻す [20店5]"), done)
    }

    @Test
    fun 未確認がないときも記録の問題の件数は別に知らせる() {
        val date = LocalDate.of(2026, 11, 20)
        val gap = QualityIssue(QualityKind.GAP, 0, 3_600_000, "位置情報が届きませんでした")
        var opened = 0
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                QualityContent(QualityState(7, date, issues = mapOf(date to listOf(gap))), {}, {}, actions = QualityActions(problems = { opened++ })) { _, _ -> }
            }
        }
        compose.onNodeWithText("未確認 0").assertExists()
        compose.onNodeWithText("この期間に未確認の記録はありません").assertExists()
        compose.onNodeWithText("記録の問題 1件").performScrollTo().performClick()
        assertEquals(1, opened)
    }
}
