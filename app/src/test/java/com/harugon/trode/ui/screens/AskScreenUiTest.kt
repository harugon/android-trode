package com.harugon.trode.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.harugon.trode.ask.HistoryAnswer
import com.harugon.trode.ask.HistoryAnswers
import com.harugon.trode.ask.HistoryField
import com.harugon.trode.ask.HistoryHit
import com.harugon.trode.ask.HistoryQuery
import com.harugon.trode.ask.HistoryQuestionRules
import com.harugon.trode.ask.HistoryRecords
import com.harugon.trode.ask.HistorySuggestion
import com.harugon.trode.ask.HistoryVocabulary
import com.harugon.trode.ask.HistoryWord
import com.harugon.trode.ask.QuestionModelStatus
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.time.FakeClock
import com.harugon.trode.photos.LinkedPhoto
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.PlaceKind
import com.harugon.trode.ui.AskResult
import com.harugon.trode.ui.AskUiState
import com.harugon.trode.ui.AskedQuestion
import com.harugon.trode.timeline.DayIndex
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** 履歴に聞く: 答え・条件の札・断り・入力 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ja-rJP-w400dp-h900dp")
class AskScreenUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val zone = ZoneId.of("Asia/Tokyo")
    private val today = LocalDate.of(2026, 12, 24)
    private val clock = FakeClock.at(LocalDateTime.of(2026, 12, 24, 9, 41), zone)
    private val dentist = PlaceEntity(
        placeId = 1, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = "駅前歯科", poiType = "amenity=dentist", createdAt = 0, updatedAt = 0
    )

    private fun visit(id: Long, month: Int, day: Int) = LocalDateTime.of(2026, month, day, 17, 0).atZone(zone).toInstant().toEpochMilli()
        .let { VisitEntity(visitId = id, placeId = 1, startTime = it, endTime = it + 45 * 60_000L, latitude = 35.0, longitude = 139.0) }

    private val records = HistoryRecords(DayIndex(emptyList(), zone), listOf(dentist), listOf(visit(1, 10, 14), visit(2, 6, 17)), emptyList(), emptyList())

    private var asked: String? = null
    private var query: HistoryQuery? = null
    private var opened: HistoryHit? = null
    private var downloads = 0
    private var openedPlace: Long? = null

    /** 地図は JVM のテストでは描けないので、出す場所だけを書く */
    private val map: AskMap = { pins, onOpen, modifier ->
        Text("地図: " + pins.joinToString { "${it.order ?: ""}${it.place.displayName}" }, modifier.clickable { onOpen(pins.first().place.placeId) })
    }

    private fun answered(question: String, model: QuestionModelStatus = QuestionModelStatus.Ready, byModel: Boolean = true): AskUiState {
        val read = HistoryQuestionRules.read(question, HistoryVocabulary(listOf(dentist)), today)
        val answer: HistoryAnswer = HistoryAnswers.answer(read.query, records, today, zone).copy(since = LocalDate.of(2025, 1, 1))
        val relax = if (answer.hits.isEmpty()) HistoryAnswers.relax(read.query, records, zone) else emptyList()
        return AskUiState(AskedQuestion(question, read.query, read.unread, byModel), AskResult.Done(answer.copy(relax = relax)), model)
    }

    private fun show(state: AskUiState) {
        compose.setContent {
            CompositionLocalProvider(LocalAppClock provides clock) {
                TrodeTheme(darkTheme = false) {
                    AskContent(state, {}, { asked = it }, { query = it }, {}, { downloads++ }, { opened = it }, {}, { openedPlace = it }, map)
                }
            }
        }
    }

    @Test
    fun `答えと、調べた条件と、数えた記録を出す`() {
        show(answered("最後に歯医者へ行ったのはいつ？"))
        compose.onAllNodesWithText("駅前歯科・17:00〜17:45", substring = true).assertCountEquals(1) // 一覧を開くまでは、答えだけ
        compose.onNodeWithText("地図: 駅前歯科").performClick()
        assertEquals(1L, openedPlace)
        compose.onNodeWithText("この日を開く").performClick()
        assertEquals(records.visits[0].startTime, opened?.start)
        compose.onNodeWithText("71日前です。今年は2回行っています。", substring = true).assertIsDisplayed()
        listOf("種類: 医療", "名前: 歯科", "新しい順").forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        compose.onNodeWithText("数えた訪問を見る（2件）").performClick()
        val list = compose.onAllNodes(hasScrollToNodeAction()).onFirst()
        list.performScrollToNode(hasText("6月17日(水)", substring = true))
        compose.onNodeWithText("6月17日(水)", substring = true).performClick()
        assertEquals(records.visits[1].startTime, opened?.start)
    }

    @Test
    fun `時間だけを聞いたら、写真も地図も出さず、一覧はたたんでおく`() {
        show(answered("歯医者にいた時間は？"))
        compose.onNodeWithText("1時間30分").assertIsDisplayed()
        compose.onAllNodesWithText("地図", substring = true).assertCountEquals(0)
        compose.onNodeWithText("数えた訪問を見る（2件）").assertExists()
    }

    @Test
    fun `そのとき撮った写真を答えに添え、押すと大きく見られる`() {
        val photo = LinkedPhoto("content://media/1", records.visits[0].startTime + 60_000)
        show(answered("最後に歯医者へ行ったのはいつ？").copy(photos = mapOf(records.visits[0].startTime to listOf(photo))))
        compose.onNode(SemanticsMatcher("写真を開ける") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "写真を大きく見る" }).performClick()
        compose.onNodeWithText("2026年10月14日(水) 17:01").assertExists()
        compose.onAllNodesWithText("記録から外す").assertCountEquals(0)
    }

    @Test
    fun `よく行く場所は、地図と一覧に同じ番号を付ける`() {
        show(answered("いちばんよく行く場所は？"))
        compose.onNodeWithText("地図: 1駅前歯科").assertIsDisplayed()
        compose.onNodeWithText("場所ごと").assertExists()
        compose.onNodeWithText("1").assertExists()
    }

    @Test
    fun `見つからなければ、条件を外して調べ直せる`() {
        show(answered("夜に歯医者へ行ったのはいつ？"))
        compose.onNodeWithText("見つかりませんでした", substring = true).assertIsDisplayed()
        compose.onNodeWithText("「夜」を外すと2件").performClick()
        assertEquals(emptySet<Any>(), query?.bands)
        assertEquals(PlaceKind.MEDICAL, query?.kind)
    }

    @Test
    fun `合う場所がなければ、似た名前の場所を挙げる`() {
        val state = answered("最後に美容院へ行ったのはいつ？")
        val suggested = HistoryQuery(words = listOf(HistoryWord("カットハウスみほん", address = false)))
        val current = mutableStateOf(state.copy(suggesting = true))
        compose.setContent {
            CompositionLocalProvider(LocalAppClock provides clock) {
                TrodeTheme(darkTheme = false) { AskContent(current.value, {}, {}, { query = it }, {}, {}, {}, {}, map = map) }
            }
        }
        compose.onNodeWithText("見つかりませんでした", substring = true).assertIsDisplayed()
        compose.onNodeWithText("似た名前の場所を探しています").assertIsDisplayed()
        current.value = state.copy(asked = state.asked!!.copy(suggestions = listOf(HistorySuggestion("カットハウスみほん", 4, suggested))))
        compose.onNodeWithText("もしかして、この場所ですか？").assertIsDisplayed()
        compose.onNodeWithText("「カットハウスみほん」なら4件").performClick()
        assertEquals(suggested, query)
    }

    @Test
    fun `読み取れなかった言葉と、モデルが答えなかったことを伝える`() {
        show(answered("会社の近くの歯医者に行ったのはいつ？", byModel = false))
        compose.onNodeWithText("「会社の近く」は読み取れなかったため、条件に入れていません").assertExists()
        compose.onNodeWithText("Gemini Nanoが答えなかったため、決まった言い方だけで読み取りました").assertExists()
    }

    @Test
    fun `例をタップするか、入力して送ると聞ける`() {
        show(AskUiState(model = QuestionModelStatus.Ready))
        compose.onNodeWithText("先週末どれくらい歩いた？").performClick()
        assertEquals("先週末どれくらい歩いた？", asked)
        compose.onNodeWithContentDescription("聞く").assertIsNotEnabled()
        compose.onNodeWithText("記録について聞く").performTextInput("昨日は？")
        compose.onNodeWithContentDescription("聞く").assertIsEnabled()
        compose.onNodeWithText("昨日は？").performImeAction()
        assertEquals("昨日は？", asked)
        compose.onNodeWithText("質問も記録も、この端末の中だけで処理します").assertIsDisplayed()
    }

    @Test
    fun `モデルの状態の案内`() {
        val state = mutableStateOf(AskUiState(model = QuestionModelStatus.Downloadable()))
        compose.setContent {
            CompositionLocalProvider(LocalAppClock provides clock) {
                TrodeTheme(darkTheme = false) { AskContent(state.value, {}, {}, {}, {}, { downloads++ }, {}, {}) }
            }
        }
        compose.onNodeWithText("ダウンロード").performClick()
        assertEquals(1, downloads)
        state.value = AskUiState(model = QuestionModelStatus.Downloading(120_000_000))
        compose.onNodeWithText("Gemini Nanoをダウンロードしています（120MB）").assertIsDisplayed()
        state.value = AskUiState(model = QuestionModelStatus.Unsupported)
        compose.onNodeWithText("この端末ではGemini Nanoを使えないため、決まった言い方だけを読み取ります").assertIsDisplayed()
    }

    @Test
    fun `初めての説明では、送られるものを伝え、使わないなら戻る`() {
        var accepted = 0
        var back = 0
        compose.setContent { TrodeTheme(darkTheme = false) { AskNoticeDialog({ accepted++ }, { back++ }) } }
        compose.onNodeWithText("質問の文と記録は、端末の外に送りません", substring = true).assertExists()
        compose.onNodeWithText("利用状況は、Googleに送られます", substring = true).assertExists()
        compose.onNodeWithText("使わない").performClick()
        compose.onNodeWithText("OK").performClick()
        assertEquals(1 to 1, accepted to back)
    }

    @Test
    fun `条件を直す`() {
        val read = HistoryQuestionRules.read("今月の歯医者は？", HistoryVocabulary(), today).query
        compose.setContent {
            CompositionLocalProvider(LocalAppClock provides clock) {
                TrodeTheme(darkTheme = false) { Column { AskConditionForm(read, HistoryField.SUBJECT, emptyList()) { query = it } } }
            }
        }
        val list = compose.onNode(hasScrollToNodeAction())
        list.performScrollToNode(hasText("医療"))
        compose.onNodeWithText("医療").performClick()
        list.performScrollToNode(hasText("ほかの期間（例: 8月、去年の夏）"))
        compose.onNodeWithText("ほかの期間（例: 8月、去年の夏）").performTextInput("そのうち")
        compose.onNodeWithText("この条件で調べる").assertIsNotEnabled()
        compose.onNodeWithText("去年").performClick()
        compose.onNodeWithText("この条件で調べる").performClick()
        assertNull("選んでいた種類をもう一度押すと外れる", query?.kind)
        assertEquals("名前を変えなければ、ほかの言い方も探す条件のまま", read.words, query?.words)
        assertEquals("去年", query?.period?.label)
    }
}
