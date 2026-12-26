package com.harugon.trode.ask

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.timeline.ArrivalBand
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.PlaceKind
import com.harugon.trode.timeline.VehicleKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 決まった言い方だけを読む方式（Gemini Nano を使えない端末・答えなかったとき） */
class HistoryQuestionRulesTest {
    private val today = LocalDate.of(2026, 12, 24)
    private val vocabulary = HistoryVocabulary(
        listOf("駅前歯科", "実家", "京都駅", "渋谷カフェ").mapIndexed { i, name ->
            PlaceEntity(placeId = i + 1L, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = name, createdAt = 0, updatedAt = 0)
        },
        noteTags = setOf("旅行"), placeTags = setOf("行きつけ")
    )

    private fun read(question: String, previous: HistoryQuery? = null) = HistoryQuestionRules.read(question, vocabulary, today, previous)
    private fun query(question: String) = read(question).query
    private val HistoryQuery.labels get() = words.map { it.label }

    @Test
    fun `画面に出す例の質問を読める`() {
        query("最後に歯医者へ行ったのはいつ？").let {
            assertEquals(HistoryAsk.LATEST, it.ask)
            assertEquals(PlaceKind.MEDICAL, it.kind)
            assertEquals(listOf("歯科"), it.labels)
        }
        query("先週末どれくらい歩いた？").let {
            assertEquals(HistorySubject.TRIP, it.subject)
            assertEquals(MovementMode.WALKING, it.mode)
            assertEquals(HistoryAsk.DISTANCE, it.ask)
            assertEquals("先週末", it.period.label)
        }
        query("今月の外食は？").let {
            assertEquals(PlaceKind.FOOD, it.kind)
            assertEquals(HistoryAsk.COUNT, it.ask)
        }
        query("今年いちばんよく行った場所は？").let {
            assertEquals(HistoryAsk.TOP_COUNT, it.ask)
            assertTrue(it.words.isEmpty())
        }
        query("昨日は何してた？").let {
            assertEquals(HistorySubject.VISIT, it.subject)
            assertEquals(HistoryAsk.LIST, it.ask)
            assertTrue(it.words.isEmpty())
        }
    }

    @Test
    fun `記録にある名前は、丸ごと1つの条件にする`() {
        query("駅前歯科に行った回数は？").let {
            assertEquals(listOf("駅前歯科"), it.labels)
            assertNull("名前で決まるので、種類では絞らない", it.kind)
            assertEquals(HistoryAsk.COUNT, it.ask)
        }
        assertEquals("東京都に京都は当てない", emptyList<String>(), HistoryVocabulary(listOf(place("京都"))).let { v ->
            HistoryQuestionRules.read("東京都庁", v, today).query.words.map { it.label }.filter { it == "京都" }
        })
    }

    private fun place(name: String) = PlaceEntity(latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = name, createdAt = 0, updatedAt = 0)

    @Test
    fun `手段と乗り物`() {
        assertEquals(VehicleKind.TRAIN, query("先月電車に乗った回数").vehicle)
        assertEquals("山手線", query("山手線に最後に乗ったのいつ？").ride)
        assertEquals("バス", query("高速バスに最後に乗ったのはいつ？").ride)
        assertEquals("自転車を車と読まない", MovementMode.BICYCLE, query("自転車で移動した距離は？").mode)
        assertNull(query("自転車で移動した距離は？").vehicle)
        query("通勤にかかった時間は今週合計でどれくらい？").let {
            assertEquals(HistorySubject.TRIP, it.subject)
            assertEquals(PlaceEntity.CATEGORY_WORK, it.category)
        }
        assertEquals(HistoryAsk.TOP_DAY, query("今年の夏にいちばん遠出した日は？").ask)
    }

    @Test
    fun `自宅・職場・時間帯`() {
        assertEquals(PlaceEntity.CATEGORY_HOME, query("夜遅くに帰ってきた日は？").category)
        assertEquals(setOf(ArrivalBand.NIGHT), query("夜に家にいた時間は？").bands)
        assertEquals(HistoryAsk.DURATION, query("先週は何時間仕事した？").ask)
        assertEquals("実家は自宅ではない", null, query("実家に帰ったのはいつ？").category)
    }

    @Test
    fun `メモとタグ`() {
        query("メモに誕生日って書いた日ある？").let {
            assertEquals(HistorySubject.NOTE, it.subject)
            assertEquals("誕生日", it.noteText)
        }
        assertEquals("桜", query("「桜」って書いたメモを探して").noteText)
        query("#旅行 の日は？").let {
            assertEquals(HistorySubject.NOTE, it.subject)
            assertEquals(listOf("旅行"), it.tags)
        }
        assertEquals("場所のタグなら、その場所の訪問", HistorySubject.VISIT, query("#行きつけ に行った回数").subject)
    }

    @Test
    fun `調べられない言い方は、条件に入れずに伝える`() {
        read("会社の近くでランチした店ってどこだっけ").let {
            assertEquals(listOf("会社の近く"), it.unread)
            assertNull("会社にいた記録と取り違えない", it.query.category)
            assertEquals(PlaceKind.FOOD, it.query.kind)
        }
        assertEquals(listOf("仕事帰り"), read("仕事帰りによく寄る店は？").unread)
        assertEquals(listOf("家と会社以外"), read("家と会社以外で一番長くいる場所は？").unread)
        assertEquals("比べられない", listOf("去年より"), read("去年より歩いてる？").unread)
        assertEquals("離れた2つの期間", listOf("今月"), read("去年の夏と今月に行った病院").unread)
        assertEquals("先月・今月", query("先月と今月で行った病院").period.label)
    }

    @Test
    fun `期間だけの質問は、前の質問の続き`() {
        val previous = query("今年歯医者に何回行った？")
        read("じゃあ去年は？", previous).query.let {
            assertEquals(listOf("歯科"), it.labels)
            assertEquals(HistoryAsk.COUNT, it.ask)
            assertEquals("去年", it.period.label)
        }
        assertTrue("別の質問なら続きにしない", read("昨日はどこにいた？", previous).query.words.isEmpty())
    }

    @Test
    fun `古い順に聞かれたら、並びも古い順`() {
        assertEquals(HistoryOrder.OLDEST, query("初めてスタバに行った日は？").order)
    }
}
