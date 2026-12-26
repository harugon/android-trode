package com.harugon.trode.ui.screens

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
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
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                QualityContent(QualityState(1, date, issues = mapOf(date to listOf(trip, gap))), { period = it }, {}) { d, issue ->
                    opened += issue.target(d)
                }
            }
        }
        compose.onNodeWithText("1日").assertExists()
        compose.onNodeWithText("30日間").performClick()
        assertEquals(30, period)
        compose.onNodeWithText("歩数が多い移動").performClick()
        compose.onNodeWithText(gap.reason).performScrollTo().performClick()
        assertEquals(TimelineTarget(date, TimelineFocus(TimelineItem.Kind.TRIP, trip.start, trip.end)), opened.first())
        assertEquals(TimelineTarget(date, scrollTime = 1_800_000), opened.last())
    }

    @Test
    fun 候補を正しいかあとでに分け確かめた候補を戻し1日まとめて確認できる() {
        val date = LocalDate.of(2026, 11, 20)
        val gap = QualityIssue(QualityKind.GAP, 0, 3_600_000, "位置情報が届きませんでした")
        val trip = QualityIssue(QualityKind.MODE, 3_600_000, 4_200_000, "歩数が多い移動", mode = MovementMode.VEHICLE.name)
        val done = mutableListOf<String>()
        val actions = QualityActions(
            confirm = { d, issue -> done += "正しい $d ${issue.kind}" },
            later = { done += "あとで ${it.kind}" },
            showLater = { done += "あとでを戻す" },
            restore = { done += "戻す ${it.kind}" },
            confirmDay = { done += "1日 $it" },
            clearDay = { done += "取り消す $it" }
        )
        var state by mutableStateOf(
            QualityState(
                1, date, issues = mapOf(date to listOf(trip)), later = 1,
                reviews = mapOf(date to DayReview(Confirmations.DayState.NONE, visits = 2, trips = 1, candidates = 2))
            )
        )
        compose.setContent {
            TrodeTheme(darkTheme = false) { QualityContent(state, {}, {}, actions = actions) { _, _ -> } }
        }
        compose.onNodeWithText("正しい").performScrollTo().performClick()
        compose.onNodeWithText("あとで").performScrollTo().performClick()
        compose.onNodeWithText("「あとで」の1件を戻す").performScrollTo().performClick()
        compose.onNodeWithText("この日をまとめて確認").performScrollTo().performClick()
        assertEquals(listOf("正しい $date MODE", "あとで MODE", "あとでを戻す", "1日 $date"), done)

        // 候補がなくなっても、確かめたものを表示して戻せる
        done.clear()
        state = QualityState(
            1, date, issues = emptyMap(), confirmed = mapOf(date to listOf(gap)), showConfirmed = true,
            reviews = mapOf(date to DayReview(Confirmations.DayState.CHANGED, visits = 2, trips = 1, candidates = 0))
        )
        compose.onNodeWithText("この期間に残っている確認候補はありません").assertExists()
        compose.onNodeWithText("候補に戻す").performScrollTo().performClick()
        compose.onNodeWithText("もう一度まとめて確認").performScrollTo().performClick()
        compose.onNodeWithText("確認を取り消す").performScrollTo().performClick()
        assertEquals(listOf("戻す GAP", "1日 $date", "取り消す $date"), done)
    }
}
