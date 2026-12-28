package com.harugon.trode.ui.screens

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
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
        compose.onNodeWithText(gap.reason).performScrollTo().performClick()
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
        compose.onNodeWithText("確認する", substring = true).assertDoesNotExist()
        compose.onNodeWithText("すべて選ぶ").assertDoesNotExist()
        issues.forEach {
            compose.onNodeWithText(it.reason).performScrollTo().performClick()
            listOf("正しい", "今は設定しない", "確認に戻す").forEach { label -> compose.onNodeWithText(label).assertDoesNotExist() }
        }
        assertEquals(issues.map { it.kind }, opened)
    }

    @Test
    fun 判定の理由を見て1件ずつ答え1日まとめて確認できる() {
        val date = LocalDate.of(2026, 11, 20)
        val place = QualityIssue(QualityKind.PLACE, 0, 660_000, "短い滞在です", placeId = 1, title = "駅の中の店", reasons = listOf("ほかの日に3回訪れている"))
        val vehicle = QualityIssue(QualityKind.VEHICLE, 3_600_000, 4_200_000, "決めきれませんでした", mode = MovementMode.VEHICLE.name, title = "車/電車")
        val done = mutableListOf<String>()
        val actions = QualityActions(
            confirm = { done += "正しい ${it.map { one -> one.issue.kind }}" },
            skip = { done += "設定しない ${it.map { one -> one.issue.kind }}" },
            fix = { _, issue -> done += "直す ${issue.kind}" },
            vehicle = { _, kind -> done += kind.label },
            confirmDay = { done += "1日 $it" },
            clearDay = { done += "取り消す $it" }
        )
        var state by mutableStateOf(
            QualityState(
                1, date, issues = mapOf(date to listOf(place)),
                reviews = mapOf(date to DayReview(Confirmations.DayState.NONE, visits = 2, trips = 1, candidates = 1))
            )
        )
        compose.setContent {
            TrodeTheme(darkTheme = false) { QualityContent(state, {}, {}, actions = actions) { _, _ -> } }
        }
        compose.onNodeWithText("駅の中の店").assertExists()
        compose.onNodeWithText("ほかの日に3回訪れている").assertExists()
        for (label in listOf("正しい", "正しくない", "今は設定しない", "この日をまとめて確認")) compose.onNodeWithText(label).performScrollTo().performClick()
        assertEquals(listOf("正しい [PLACE]", "直す PLACE", "設定しない [PLACE]", "1日 $date"), done)

        // 自動で決めきれなかったものには「正しい」がなく、選んで決める
        done.clear()
        state = state.copy(issues = mapOf(date to listOf(vehicle)), reviews = mapOf(date to DayReview(Confirmations.DayState.CHANGED, 2, 1, 1)))
        compose.onNodeWithText("正しい").assertDoesNotExist()
        for (label in listOf("電車", "もう一度まとめて確認", "確認を取り消す")) compose.onNodeWithText(label).performScrollTo().performClick()
        assertEquals(listOf("電車", "1日 $date", "取り消す $date"), done)
    }

    @Test
    fun 日ごとにまとめて選んで決め絞り込んで確認に戻せる() {
        val date = LocalDate.of(2026, 11, 20)
        fun place(hour: Int) = QualityIssue(QualityKind.PLACE, hour * 3_600_000L, (hour + 1) * 3_600_000L, "理由$hour", placeId = 1, title = "店$hour")
        val done = mutableListOf<String>()
        fun titles(picked: List<Picked>) = picked.map { "${it.date.dayOfMonth}${it.issue.title}" }
        var state by mutableStateOf(
            QualityState(
                7, date, issues = mapOf(date to listOf(place(2), place(1)), date.minusDays(1) to listOf(place(3))),
                confirmed = mapOf(date to listOf(place(4))), skipped = mapOf(date to listOf(place(5)))
            )
        )
        val actions = QualityActions(
            confirm = { done += "正しい ${titles(it)}" }, skip = { done += "設定しない ${titles(it)}" },
            restore = { done += "戻す ${titles(it)}" }, filter = { state = state.copy(filter = it) }
        )
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            TrodeTheme(darkTheme = false) { QualityContent(state, {}, {}, actions = actions) { _, _ -> } }
        }
        compose.onNodeWithText("まとめて正しい").assertDoesNotExist()
        compose.onNodeWithContentDescription("11月20日", substring = true).performScrollTo().performClick()
        compose.onNodeWithText("2件を選択中").assertExists()
        // 候補を地図で見て戻っても、選んだものは残る
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("2件を選択中").assertExists()
        compose.onNodeWithText("まとめて正しい").performClick()
        compose.onNodeWithText("件を選択中", substring = true).assertDoesNotExist()
        // 1件だけ外してから決める
        compose.onNodeWithContentDescription("11月20日", substring = true).performScrollTo().performClick()
        compose.onAllNodesWithContentDescription("場所の確認 を選ぶ", substring = true)[0].performScrollTo().performClick()
        compose.onNodeWithText("まとめて設定しない").performClick()
        assertEquals(listOf("正しい [20店2, 20店1]", "設定しない [20店1]"), done)

        done.clear()
        compose.onNodeWithText("済んだもの 2").performScrollTo().performClick()
        compose.onNodeWithText("店1").assertDoesNotExist()
        val list = compose.onNode(hasScrollToNodeAction())
        for (text in listOf("答え: 正しい", "答え: 今は設定しない")) list.performScrollToNode(hasText(text))
        compose.onAllNodesWithText("確認に戻す")[0].performScrollTo().performClick()
        list.performScrollToNode(hasContentDescription("11月20日", substring = true))
        compose.onNodeWithContentDescription("11月20日", substring = true).performClick()
        compose.onNodeWithText("まとめて確認に戻す").performClick()
        assertEquals(listOf("戻す [20店5]", "戻す [20店5, 20店4]"), done)
    }
}
