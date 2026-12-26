package com.harugon.trode.ask

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.PlaceKind
import com.harugon.trode.timeline.VehicleKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** モデルの返事の読み方（返事は、小さな言語モデルが実際に返したもの） */
class HistoryPromptTest {
    private val today = LocalDate.of(2026, 12, 24)
    private val vocabulary = HistoryVocabulary(listOf("駅前歯科", "実家", "京都駅", "渋谷カフェ").mapIndexed { i, name ->
        PlaceEntity(placeId = i + 1L, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = name, createdAt = 0, updatedAt = 0)
    })

    private fun read(question: String, reply: String) = HistoryPrompt.toQuestion(reply, question, vocabulary, today)
    private val HistoryQuery.labels get() = words.map { it.label }

    @Test
    fun `渡すのは指示と質問だけ`() {
        val prompt = HistoryPrompt.of("先月\nスタバに何回行った？ ")
        assertTrue(prompt.endsWith("\n\n質問: 先月 スタバに何回行った？\n"))
        assertFalse("記録にある名前は渡さない", "駅前歯科" in prompt)
    }

    @Test
    fun `前後に飾りがあっても読む`() {
        val read = read(
            "髪を切ったのっていつだったかな",
            """```json { "subject": "visit", "answer": "latest", "place": "髪", "kind": "medical", "base": "none", "period": "" } ```"""
        )!!
        assertTrue(read.byModel)
        assertEquals("「髪」だけでなく「髪を切った」の対応表を使い、モデルの種類の思い違いは使わない", listOf("美容院"), read.query.labels)
        assertNull(read.query.kind)
        assertEquals(HistoryAsk.LATEST, read.query.ask)
    }

    @Test
    fun `引用符が余っていても、項目を拾う`() {
        val read = read("札幌にいたのは何日間？", "{\"subject\":\"visit\",\"answer\":\"duration\",\"place\":\"札幌\",\"kind\":\"none\",\"base\":\"none\",\"period\":\"\"\"}")!!
        assertEquals(listOf("札幌"), read.query.labels)
        assertEquals(HistoryAsk.COUNT, read.query.ask)
    }

    @Test
    fun `読めない返事は使わない`() {
        assertNull(read("昨日は？", "すみません、分かりません。"))
        assertNull(read("昨日は？", ""))
        assertNull(read("昨日は？", """{"subject":"unknown","answer":"?","place":""}"""))
    }

    @Test
    fun `場所と種類を合わせて使う`() {
        read("名古屋で泊まったところはどこだった？", """{"subject":"visit","answer":"top_places","place":"名古屋","kind":"lodging","base":"none","period":""}""")!!.query.let {
            assertEquals(listOf("名古屋"), it.labels)
            assertEquals(PlaceKind.LODGING, it.kind)
            assertEquals(HistoryAsk.LIST, it.ask)
        }
    }

    @Test
    fun `モデルが落とした条件を、黙って捨てない`() {
        // 「千葉」を場所と違う項目に書いた
        val chiba = read("千葉でラーメン食べた店を全部出して", """{ "subject": "visit", "answer": "list", "place": "ラーメン食べた店", "kind": "food", "base": "千葉", "period": "" }""")!!
        assertEquals(listOf("ラーメン"), chiba.query.labels)
        assertEquals(listOf("千葉"), chiba.unread)
        // 質問と違う表記に直した
        val grandma = read("おばあちゃんちに最後に行ったのはいつ？", """{ "subject": "visit", "answer": "latest", "place": "おばあちゃん家", "kind": "none", "base": "home", "period": "" }""")!!
        assertEquals(listOf("おばあちゃんち"), grandma.query.labels)
        assertNull(grandma.query.category)
        val yokohama = read("横浜に行くときは電車が多い？車が多い？", """{ "subject": "trip", "answer": "", "place": "", "kind": "transit", "base": "", "period": "" }""")!!
        assertEquals(VehicleKind.TRAIN, yokohama.query.vehicle)
        assertEquals(listOf("横浜"), yokohama.unread)
    }

    @Test
    fun `質問にない言葉は、条件に入れない`() {
        val read = read("お正月はどこで過ごした？", """{"subject":"visit","answer":"list","place":"実家","kind":"outing","base":"home","period":"お正月"}""")!!
        assertTrue(read.query.words.isEmpty())
        assertNull(read.query.kind)
        assertNull(read.query.category)
        assertEquals("お正月", read.query.period.label)
    }

    @Test
    fun `調べるものは、質問の言葉を優先する`() {
        read("釣りに行ったのは去年何回？", """{"subject":"trip","answer":"count","place":"釣り","kind":"sports","base":"none","period":"去年"}""")!!.query.let {
            assertEquals(HistorySubject.VISIT, it.subject)
            assertEquals(listOf("釣り"), it.labels)
        }
        read("図書館で過ごした時間は？", """{"subject":"note","answer":"duration","place":"図書館","kind":"learning","base":"none","period":""}""")!!.query.let {
            assertEquals("メモのことは聞かれていない", HistorySubject.VISIT, it.subject)
            assertEquals(listOf("図書館"), it.labels)
        }
        read("先週末は何キロ歩いた？", """{"subject":"visit","answer":"distance","place":"","kind":"none","base":"none","period":"先週末"}""")!!.query.let {
            assertEquals(HistorySubject.TRIP, it.subject)
            assertEquals(MovementMode.WALKING, it.mode)
        }
        assertEquals(
            "誕生日",
            read("メモに誕生日って書いた日ある？", """{ "subject": "note", "answer": "list", "place": "", "kind": "none", "base": "none", "period": "" }""")!!.query.noteText
        )
    }

    @Test
    fun `聞かれていない「いちばん」「初めて」を答えない`() {
        assertEquals(
            HistoryAsk.LIST,
            read("パン屋に行くのはだいたい何時ごろ？", """{ "subject": "visit", "answer": "top_days", "place": "パン屋", "kind": "food", "base": "none", "period": "" }""")!!.query.ask
        )
        assertEquals(HistoryAsk.TOP_COUNT, read("火曜日はどこに行くことが多い？", """{ "subject": "visit", "answer": "top_places", "place": "", "kind": "", "base": "", "period": "火曜日" }""")!!.query.ask)
        assertEquals(HistoryAsk.LATEST, read("スタバ行った？", """{"subject":"visit","answer":"first","place":"スタバ","kind":"food","base":"none","period":""}""")!!.query.ask)
    }

    @Test
    fun `読めない期間は伝える`() {
        val read = read("入社したころに行ってたカフェは？", """{"subject":"visit","answer":"list","place":"カフェ","kind":"food","base":"none","period":"入社したころ"}""")
        assertNotNull(read)
        assertTrue(read!!.unread.any { "入社" in it })
    }
}
