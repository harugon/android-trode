package com.harugon.trode.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.diagnostics.QualityKind
import com.harugon.trode.timeline.ContinuedStay
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.PlaceKind
import com.harugon.trode.timeline.SectionEstimate
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Calendar

/**
 * タイムラインのカードの読み上げ: 種類と時刻を先に伝え、行全体を1つの項目にする
 */
@RunWith(RobolectricTestRunner::class)
class TimelineCardsUiTest {

    @get:Rule
    val compose = createComposeRule()

    private fun at(hour: Int, minute: Int = 0): Long = Calendar.getInstance().apply {
        set(2026, Calendar.OCTOBER, 31, hour, minute, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun hasClickLabel(label: String) = SemanticsMatcher("onClickLabel = $label") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == label
    }

    @Test
    fun `Wi-Fi のお知らせでは、使い続けるか使わないかを選ぶ`() {
        val answers = mutableListOf<Boolean>()
        compose.setContent { TrodeTheme { WifiNoticeCard({ answers += it }) } }
        compose.onNodeWithText("使わない").performClick()
        compose.onNodeWithText("わかりました").performClick()
        assertEquals(listOf(false, true), answers)
    }

    @Test
    fun `滞在は「滞在、時刻」と場所名を1つの項目で読み、タップで詳細を開く`() {
        val visit = TimelineItem(
            kind = TimelineItem.Kind.VISIT,
            startTime = at(9),
            endTime = at(12),
            placeId = 1,
            placeName = "東京駅",
            isPlaceNamed = true
        )
        var opened: TimelineItem? = null
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                ModernTimelineCard(item = visit, onOpenDetail = { opened = it })
            }
        }

        val card = compose.onNode(
            hasText("滞在、9:00から12:00まで") and hasText("東京駅") and hasClickAction()
        )
        card.assert(hasClickLabel("滞在の詳細を開く"))
        card.performClick()
        assertEquals(visit, opened)
    }

    @Test
    fun `移動は移動手段が分からなくても、タップで詳細を開く`() {
        val trip = TimelineItem(kind = TimelineItem.Kind.TRIP, startTime = at(12), endTime = at(13))
        var opened: TimelineItem? = null
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                ModernTimelineCard(item = trip, onOpenDetail = { opened = it })
            }
        }
        val card = compose.onNode(hasText("移動、12:00から13:00まで") and hasClickAction())
        card.assert(hasClickLabel("移動の詳細を開く"))
        card.performClick()
        assertEquals(trip, opened)
    }

    @Test
    fun `地図で見分けた乗り物の移動は、乗り物の種類を見出しにして経由を出す`() {
        val trip = TimelineItem(
            kind = TimelineItem.Kind.TRIP,
            startTime = at(12),
            endTime = at(13),
            mode = MovementMode.VEHICLE,
            distanceMeters = 12_000.0,
            vehicleKind = VehicleKind.TRAIN,
            routeVia = "山手線 → 中央線 経由"
        )
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                ModernTimelineCard(item = trip, onOpenDetail = {})
            }
        }

        compose.onNode(hasText("電車") and hasText("山手線 → 中央線 経由"), useUnmergedTree = false).assertExists()
    }

    @Test
    fun `同じ区間の移動から推定した乗り物は、推定だと分かるように出す`() {
        val estimate = SectionEstimate(VehicleKind.TRAIN, evidenceStart = at(12), count = 3, corrected = 1, settled = true)
        val trip = TimelineItem(
            kind = TimelineItem.Kind.TRIP,
            startTime = at(12),
            endTime = at(13),
            mode = MovementMode.VEHICLE,
            distanceMeters = 12_000.0,
            vehicleKind = VehicleKind.TRAIN,
            vehicleEstimate = estimate
        )
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                ModernTimelineCard(item = trip, onOpenDetail = {})
            }
        }

        compose.onNode(hasText("電車") and hasText("同じ区間の移動から推定"), useUnmergedTree = false).assertExists()
    }

    @Test
    fun `滞在は名前・種類のラベル・住所・時間を、移動は距離と平均の速さも出す`() {
        val cafe = TimelineItem(
            kind = TimelineItem.Kind.VISIT, startTime = at(9), endTime = at(10), placeId = 1, placeName = "見本珈琲店",
            address = "東京都千代田区見本1-2-3", addressShort = "東京都千代田区見本", isPlaceNamed = true, placeKind = PlaceKind.FOOD, placeLabel = "カフェ"
        )
        val walk = TimelineItem(
            kind = TimelineItem.Kind.TRIP, startTime = at(8, 47), endTime = at(9), mode = MovementMode.WALKING, distanceMeters = 900.0, averageSpeedKmh = 3.6
        )
        compose.setContent { TrodeTheme(darkTheme = false) { TimelineList(items = listOf(cafe, walk)) } }
        compose.onNode(hasText("見本珈琲店") and hasText("カフェ") and hasText("千代田区見本1-2-3") and hasText("1時間")).assertExists()
        compose.onNode(hasText("歩行") and hasText("13分") and hasText("900m") and hasText("平均 3.6km/h")).assertExists()
    }

    @Test
    fun `名前を付けるよう促すのは、住所しか分からない場所だけ`() {
        val home = TimelineItem(
            kind = TimelineItem.Kind.VISIT, startTime = at(1, 12), endTime = at(9), placeId = 1, placeName = "自宅", placeCategory = PlaceEntity.CATEGORY_HOME
        )
        val unknown = home.copy(startTime = at(10), endTime = at(11), placeId = 2, placeName = "見本県見本市", placeCategory = null, needsPlaceName = true)
        // 名前は自分で付けていないが、施設の名前が付いている
        val station = home.copy(startTime = at(11), endTime = at(12), placeId = 3, placeName = "見本駅", placeCategory = null, hasPoiName = true)
        compose.setContent { TrodeTheme(darkTheme = false) { TimelineList(items = listOf(station, unknown, home)) } }
        compose.onNode(hasText("自宅") and hasText("名前なし")).assertDoesNotExist()
        compose.onNode(hasText("見本駅") and hasText("名前なし")).assertDoesNotExist()
        compose.onNode(hasText("見本県見本市") and hasText("名前なし")).assertExists()
        // 時刻は、ほかの画面と同じく頭に 0 を付けない
        compose.onNode(hasText("自宅") and hasText("滞在、1:12から9:00まで")).assertExists()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `長い名前は種類のラベルに押されて切れず、2行まで出す`() {
        val name = "見本石油 セルフ見本中央南SS"
        val station = TimelineItem(
            kind = TimelineItem.Kind.VISIT, startTime = at(9), endTime = at(9, 4), placeId = 1, placeName = name, isPlaceNamed = true, placeLabel = "ガソリンスタンド"
        )
        compose.setContent {
            TrodeTheme(darkTheme = false) { Box(Modifier.width(360.dp)) { TimelineList(items = listOf(station), onEdit = {}) } }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(name, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        assertFalse((0 until layout.lineCount).any(layout::isLineEllipsized))
        compose.onNodeWithText("ガソリンスタンド", useUnmergedTree = true).assertExists()
    }

    @Test
    @Config(qualifiers = "ja-rJP-w360dp-h900dp-xxhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `鉛筆は移動に出さず、時刻の右端は滞在と移動でそろえる`() {
        val edited = mutableListOf<TimelineItem>()
        compose.setContent { TrodeTheme(darkTheme = false) { TimelineList(items = listOf(visit, train), onEdit = { edited += it }) } }
        compose.onAllNodes(hasContentDescription("を編集", substring = true)).assertCountEquals(1)
        compose.onNode(hasContentDescription("を編集", substring = true)).assertTouchHeightIsEqualTo(48.dp).performClick()
        assertEquals(listOf(visit), edited)
        val right = compose.onAllNodesWithTag(ENTRY_TIME_TAG, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot.right }
        assertEquals(right[0], right[1], 1f)
    }

    @Test
    fun `記録なしは詳細を開けないので、一覧の鉛筆から直せる`() {
        val gap = TimelineItem(kind = TimelineItem.Kind.GAP, startTime = at(1), endTime = at(5))
        val edited = mutableListOf<TimelineItem>()
        compose.setContent { TrodeTheme(darkTheme = false) { TimelineList(items = listOf(train, gap), onEdit = { edited += it }) } }
        compose.onAllNodes(hasContentDescription("を編集", substring = true)).assertCountEquals(1)
        compose.onNode(hasContentDescription("を編集", substring = true)).performClick()
        assertEquals(listOf(gap), edited)
    }

    @Test
    fun `電車は、乗った駅と降りた駅を手段と一緒に出す`() {
        showCard(train.copy(railSpan = "藤沢 → 鎌倉"))
        compose.onNode(hasText("電車") and hasText("藤沢 → 鎌倉") and hasText("見本線 経由")).assertExists()
    }

    // ============================================================
    // 並びの位置（画面を描いて、アイコンの画素と文字の枠で確かめる）
    // ============================================================

    private val visit = TimelineItem(
        kind = TimelineItem.Kind.VISIT, startTime = at(9), endTime = at(12), placeId = 1, placeName = "見本公園",
        address = "東京都千代田区見本1-2-3", isPlaceNamed = true, placeKind = PlaceKind.OUTING, placeLabel = "公園"
    )
    private val train = TimelineItem(
        kind = TimelineItem.Kind.TRIP, startTime = at(9), endTime = at(9, 35), mode = MovementMode.VEHICLE,
        distanceMeters = 14_200.0, averageSpeedKmh = 24.0, vehicleKind = VehicleKind.TRAIN, routeVia = "見本線 経由"
    )

    /** 一覧の中と同じく、幅は画面いっぱい、高さは中身に合わせて1件だけ描く */
    private fun showCard(item: TimelineItem) = compose.setContent {
        TrodeTheme(darkTheme = false) {
            Column(Modifier.verticalScroll(rememberScrollState()).background(MaterialTheme.colorScheme.background)) {
                Box(Modifier.testTag("card")) { ModernTimelineCard(item = item, onOpenDetail = {}) }
            }
        }
    }

    /** 滞在のアイコンの縦の中心（左の列の真ん中から10dp 左の列で、カードの中の、カードの色と違う画素の範囲） */
    private fun iconCenter(): Float {
        val image = compose.onNodeWithTag("card").captureToImage().asAndroidBitmap()
        val density = compose.density
        val x = with(density) { (16.dp + 22.dp * minOf(fontScale, 1.2f) - 10.dp).roundToPx() }
        val inside = with(density) { 6.dp.roundToPx() }
        val card = image.getPixel(x, inside)
        val rows = (inside until image.height - inside).filter { image.getPixel(x, it) != card }
        assertTrue("アイコンが見つからない", rows.isNotEmpty())
        return (rows.first() + rows.last() + 1) / 2f
    }

    /** 移動の行の縦の中心（跡は行の上から下まで描くので、行の真ん中と同じ） */
    private fun rowCenter(): Float = compose.onNodeWithTag("card").fetchSemanticsNode().boundsInRoot.height / 2

    /** [texts] のまとまりの縦の中心 */
    private fun textCenter(vararg texts: String): Float {
        val card = compose.onNodeWithTag("card").fetchSemanticsNode().boundsInRoot.top
        val bounds = texts.map { compose.onNodeWithText(it, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot }
        return (bounds.minOf { it.top } + bounds.maxOf { it.bottom }) / 2 - card
    }

    /** 時間（長さと時刻の2行）のまとまりの中心は、行の中心にそろう */
    private fun assertCentered(center: Float, vararg texts: String) {
        val tolerance = with(compose.density) { 1.dp.toPx() }
        assertEquals("文字のまとまり", center, textCenter(*texts), tolerance)
        val card = compose.onNodeWithTag("card").fetchSemanticsNode().boundsInRoot.top
        val time = compose.onNodeWithTag(ENTRY_TIME_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals("時間", center, time.center.y - card, tolerance)
    }

    @Test
    @Config(qualifiers = "ja-rJP-w360dp-h900dp-xxhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `移動の文字のまとまりと時間は、縦の中心がそろう`() {
        showCard(train)
        assertCentered(rowCenter(), "電車", "見本線 経由", "14.2km")
    }

    @Test
    @Config(qualifiers = "ja-rJP-w360dp-h900dp-xxhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `滞在は、ラベルを名前の右に添え、アイコンと縦の中心がそろう`() {
        showCard(visit)
        val label = compose.onNodeWithText("公園", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val name = compose.onNodeWithText("見本公園", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals("ラベルと名前", label.center.y, name.center.y, with(compose.density) { 1.dp.toPx() })
        assertTrue("ラベルは名前の右", label.left > name.right)
        assertCentered(iconCenter(), "見本公園", "千代田区見本1-2-3")
    }

    @Test
    @Config(qualifiers = "ja-rJP-w360dp-h900dp-xxhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `滞在の行が高くても、移動の跡はカードの手前で終わり、メモの横には並ばない`() {
        val car = train.copy(vehicleKind = VehicleKind.ROAD_VEHICLE)
        // 折り返す住所・手で直した印・メモで、行を高くする
        val tall = visit.copy(
            address = "東京都千代田区見本1-2-3 とても長い名前の見本ビルディング 12階 南側", isVisitCorrected = true,
            notes = listOf(NoteEntity(noteId = 1, target = NoteEntity.VISIT, text = "見本のメモ", createdAt = 0, updatedAt = 0))
        )
        var cardColor = 0
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                cardColor = MaterialTheme.colorScheme.surfaceContainer.toArgb()
                Box(Modifier.testTag("list").background(MaterialTheme.colorScheme.background)) {
                    TimelineList(items = listOf(car.copy(startTime = at(12), endTime = at(13)), tall, car.copy(startTime = at(8), endTime = at(9))))
                }
            }
        }
        val image = compose.onNodeWithTag("list").captureToImage().asAndroidBitmap()
        val background = image.getPixel(1, 1)
        val density = compose.density
        fun column(x: Float) = with(density) { x.dp.roundToPx() }.let { at -> (0 until image.height).map { image.getPixel(at, it) } }
        fun dp(px: Int) = px / density.density

        // 左の列の真ん中を縦にたどる
        val middle = column(38f)
        val card = middle.indexOf(cardColor)..middle.lastIndexOf(cardColor)
        val icon = card.filter { middle[it] != cardColor }
        assertEquals("カードの中は、アイコンのほかに何も描かない", 28f, dp(icon.last() - icon.first() + 1), 1f)
        assertTrue("アイコンは名前の段に置き、カードの真ん中まで下げない", icon.last() < (card.first + card.last) / 2)
        val above = (0 until card.first).filter { middle[it] != background }
        val below = (card.last + 1 until image.height).filter { middle[it] != background }
        assertEquals("上の跡とカードの間", 6f, dp(card.first - above.last() - 1), 1f)
        assertEquals("カードと下の跡の間", 6f, dp(below.first() - card.last - 1), 1f)

        // 車の線の端は丸い（線の縁では、真ん中より内側から始まる）
        val edge = column(38f - 4f)
        assertTrue("跡の端が角ばっている", dp((0 until card.first).first { edge[it] != background } - above.first()) >= 1.5f)
    }

    @Test
    @Config(qualifiers = "ja-rJP-w360dp-h900dp-xxhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `名前だけの1行でも、縦の中心がそろう`() {
        showCard(train.copy(distanceMeters = 0.0, averageSpeedKmh = null, routeVia = null))
        assertCentered(rowCenter(), "電車")
    }

    @Test
    @Config(qualifiers = "ja-rJP-w360dp-h900dp-xxhdpi", fontScale = 1.3f)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `文字を少し大きくしても、縦の中心がそろう`() {
        showCard(train.copy(routeVia = null))
        assertCentered(rowCenter(), "電車", "14.2km")
    }

    @Test
    @Config(qualifiers = "ja-rJP-w360dp-h900dp-xhdpi", fontScale = 2f)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `文字を2倍にしても、どの行も切れない`() {
        var item by mutableStateOf(visit)
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                Column(Modifier.verticalScroll(rememberScrollState())) { ModernTimelineCard(item = item, onOpenDetail = {}, modifier = Modifier.testTag("card")) }
            }
        }
        for ((shown, texts) in listOf(visit to listOf("見本公園", "公園", "千代田区見本1-2-3", "3時間"), train to listOf("電車", "見本線 経由", "14.2km", "平均 24km/h", "35分"))) {
            item = shown
            compose.waitForIdle()
            val card = compose.onNodeWithTag("card").fetchSemanticsNode().boundsInRoot
            texts.forEach { text ->
                val node = compose.onNodeWithText(text, useUnmergedTree = true)
                val layouts = mutableListOf<TextLayoutResult>()
                node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                val layout = layouts.single()
                assertFalse("$text が切れている", layout.didOverflowHeight || (0 until layout.lineCount).any(layout::isLineEllipsized))
                assertTrue("$text がカードからはみ出す", node.fetchSemanticsNode().boundsInRoot.bottom <= card.bottom)
            }
        }
    }

    @Test
    fun `推定のわけに、根拠の日と回数と、手で直した回数を書く`() {
        val zone = ZoneId.of("Asia/Tokyo")
        val start = LocalDateTime.of(2026, 12, 11, 8, 5).atZone(zone).toInstant().toEpochMilli()
        fun note(count: Int, corrected: Int) = estimateNote(SectionEstimate(VehicleKind.TRAIN, start, count, corrected, settled = false), zone)

        assertEquals(
            "同じ区間の移動（12月11日。地図で見分けた）が電車だったため、電車と推定しています。違うときは移動手段を直すと、次からの推定にも反映します",
            note(1, 0)
        )
        assertTrue(note(3, 1).startsWith("同じ区間の移動（12月11日など3回。うち1回は手で直した）が電車"))
        assertTrue(note(2, 2).startsWith("同じ区間の移動（12月11日など2回。手で直した）が電車"))
    }

    @Test
    fun `推定した移動は、地図で見分けた種類より推定の表示名を優先する`() {
        val trip = TimelineItem(
            kind = TimelineItem.Kind.TRIP,
            mode = MovementMode.VEHICLE,
            startTime = at(12),
            endTime = at(13),
            inferenceLabel = "乗り物（推定）",
            vehicleKind = VehicleKind.TRAIN
        )

        assertEquals("乗り物（推定）", trip.tripTitle)
        assertEquals("車/電車", trip.copy(inferenceLabel = null, vehicleKind = null).tripTitle)
        assertEquals("電車", trip.copy(inferenceLabel = null).tripTitle)
    }

    @Test
    fun `記録なしはタップできないが、1つの項目として読む`() {
        val gap = TimelineItem(kind = TimelineItem.Kind.GAP, startTime = at(1), endTime = at(5))
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                ModernTimelineCard(item = gap)
            }
        }
        compose.onNode(hasText("記録なし、1:00から5:00まで") and hasText("記録なし")).assertExists()
    }

    private val ongoingVisit = TimelineItem(
        kind = TimelineItem.Kind.VISIT,
        startTime = at(9),
        endTime = at(12),
        placeId = 1,
        placeName = "東京駅",
        isPlaceNamed = true,
        isOngoing = true
    )

    @Test
    fun `進行中の滞在は、位置が新しければ「現在」「滞在中」と出す`() {
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                ModernTimelineCard(item = ongoingVisit, locationIsCurrent = true)
            }
        }
        compose.onNode(hasText("滞在、9:00から現在まで") and hasText("東京駅")).assertExists()
        compose.onNode(hasText("滞在中", substring = true), useUnmergedTree = true).assertExists()
    }

    @Test
    fun `位置が届いていなければ、進行中の滞在でも「現在」「滞在中」と言い切らない`() {
        compose.setContent {
            TrodeTheme(darkTheme = false) {
                ModernTimelineCard(item = ongoingVisit, locationIsCurrent = false)
            }
        }
        compose.onNode(hasText("滞在、9:00から、終わりは不明") and hasText("東京駅")).assertExists()
        compose.onNode(hasText("滞在中", substring = true), useUnmergedTree = true).assertDoesNotExist()
        compose.onNode(hasText("現在まで", substring = true)).assertDoesNotExist()
    }

    @Test
    fun `翌日へ続く滞在は、23時59分に出たように見せず、この日の長さと分かるようにする`() {
        val home = TimelineItem(
            kind = TimelineItem.Kind.VISIT, startTime = at(19, 55), endTime = at(24) - 1, placeId = 1, placeName = "自宅",
            continued = ContinuedStay(to = at(31, 30))
        )
        compose.setContent { TrodeTheme(darkTheme = false) { ModernTimelineCard(item = home) } }
        compose.onNode(hasText("滞在、19:55から翌日へ続く") and hasText("自宅") and hasText("この日 4時間5分")).assertExists()
        compose.onNode(hasText("23:59")).assertDoesNotExist()
    }

    @Test
    fun `前日から続く滞在は、0時に来たように見せない`() {
        val home = TimelineItem(
            kind = TimelineItem.Kind.VISIT, startTime = at(0), endTime = at(7, 30), placeId = 1, placeName = "自宅",
            continued = ContinuedStay(from = at(-4))
        )
        compose.setContent { TrodeTheme(darkTheme = false) { ModernTimelineCard(item = home) } }
        compose.onNode(hasText("滞在、前日から7:30まで") and hasText("この日 7時間30分")).assertExists()
    }

    @Test
    fun `一日中の滞在は、前後の日に続くと伝える`() {
        val home = TimelineItem(
            kind = TimelineItem.Kind.VISIT, startTime = at(0), endTime = at(24) - 1, placeId = 1, placeName = "自宅",
            continued = ContinuedStay(from = at(-4), to = at(31))
        )
        compose.setContent { TrodeTheme(darkTheme = false) { ModernTimelineCard(item = home) } }
        compose.onNode(hasText("滞在、前日から翌日へ続く") and hasText("この日 24時間")).assertExists()
    }

    @Test
    fun `確認候補は種類と件数を並べ、多ければまとめる`() {
        assertEquals(listOf("記録の途切れ 1件", "確認したい移動 1件"), qualitySummaryParts(mapOf(QualityKind.MODE to 1, QualityKind.GAP to 1)))
        assertEquals(
            listOf("記録の途切れ 1件", "確認したい移動 2件", "ほか 4件"),
            qualitySummaryParts(mapOf(QualityKind.GAP to 1, QualityKind.MODE to 2, QualityKind.JUMP to 1, QualityKind.VISIT to 3))
        )
        var opened = 0
        compose.setContent { TrodeTheme(darkTheme = false) { QualitySummaryRow(mapOf(QualityKind.VISIT to 2), onClick = { opened++ }) } }
        compose.onNode(hasText("確認したい滞在 2件") and hasClickLabel("記録の確認を開く")).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, opened)
    }
}
