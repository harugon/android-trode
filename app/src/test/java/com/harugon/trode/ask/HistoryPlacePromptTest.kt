package com.harugon.trode.ask

import com.harugon.trode.timeline.PlaceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 記録にある場所の名前から似た場所を選ばせる指示と、返事の読み方（返事は、小さな言語モデルが実際に返した形） */
class HistoryPlacePromptTest {
    private fun candidates(vararg places: HistoryCandidate) = HistoryCandidates("歯科", PlaceKind.MEDICAL, true, HistoryQuery(), places.toList(), emptyMap())
    private val three = candidates(HistoryCandidate("みほん\n矯正室", PlaceKind.MEDICAL), HistoryCandidate("いつもの店", null), HistoryCandidate("7番街ビル", null))

    private fun names(reply: String) = HistoryPlacePrompt.picked(reply, three).map { it.name }

    @Test
    fun `番号と名前と確かな種類を、1行ずつ見せる`() {
        val prompt = HistoryPlacePrompt.pick("最後に\n歯医者へ行ったのは？ ", three)
        assertTrue(prompt, prompt.endsWith("## 問題\n探しているもの: 歯科\n質問: 最後に 歯医者へ行ったのは？\n1. みほん 矯正室（医療）\n2. いつもの店\n3. 7番街ビル\n"))
        val check = HistoryPlacePrompt.check("みほん\n矯正室")
        assertTrue(check, check.endsWith("\nみほん 矯正室 ="))
        assertFalse("確かめるときは、探しているものを伏せる", "探しているもの" in check)
    }

    @Test
    fun `答えの番号だけを読む`() {
        assertEquals(listOf("みほん\n矯正室"), names("近い場所: みほん 矯正室=歯並びを治す歯科。同じ\n答え: [1]"))
        assertEquals(listOf("いつもの店", "7番街ビル"), names("答え：[3, 2]"))
        assertTrue(names("近い場所: 7番街ビル=オフィスビル。違う\n答え: []").isEmpty())
    }

    @Test
    fun `読めない返事・一覧にない番号・多すぎる番号は使わない`() {
        assertTrue("名前の中の数字を番号と読まない", names("近い場所: 7番街ビル=歯科。同じ").isEmpty())
        assertTrue(names("").isEmpty())
        assertTrue(names("答え: [1, 4]").isEmpty())
        assertTrue(names("答え: [0]").isEmpty())
        val many = candidates(*Array(10) { HistoryCandidate("場所$it", null) })
        assertEquals(3, HistoryPlacePrompt.picked("答え: [1, 2, 3]", many).size)
        assertTrue(HistoryPlacePrompt.picked("答え: [1, 2, 3, 4]", many).isEmpty())
    }

    private fun fits(reply: String, kind: PlaceKind? = null, facility: Boolean = true) =
        HistoryPlacePrompt.fits(reply, HistoryCandidates("探しもの", kind, facility, HistoryQuery(), emptyList(), emptyMap()))

    @Test
    fun `何の場所か分からない名前は捨てる`() {
        listOf("みほん矯正室 = 医療", " 理美容\n", "みほんシネコン = 娯楽（映画館）", "公園・観光。").forEach { assertTrue(it, fits(it)) }
        listOf("不明", "7番街ビル = 不明", "", "いつもの店 =").forEach { assertFalse(it, fits(it)) }
        listOf("名前からは分かりません", "みほんビル", "みほんビル = みほんビル", "運動公園の前", "飲食 買い物 理美容 医療 不明").forEach {
            assertFalse("一覧の種類を1つ答えていなければ、分かったとみなさない: $it", fits(it))
        }
    }

    @Test
    fun `探しているものと違う種類の場所は捨てる`() {
        assertTrue(fits("医療", PlaceKind.MEDICAL))
        assertTrue("医療の店を、理美容と答えることがある", fits("みほんアイケア = 理美容", PlaceKind.MEDICAL))
        assertFalse("歯医者を探していて、買い物の店を出さない", fits("角の店 = 買い物", PlaceKind.MEDICAL))
        assertTrue("人の家を探しているとき", fits("個人の家", facility = false))
        assertFalse("店や施設を探しているときは、人の家を出さない", fits("実家 = 個人の家"))
        PlaceKind.entries.forEach { kind -> assertTrue("$kind に当たる答えがある", KIND_WORDS.any { fits(it, kind) }) }
    }

    @Test
    fun `場所が多くても、長い名前があっても、渡す文は上限に収まる`() {
        val many = candidates(*Array(500) { HistoryCandidate("とても長い名前の場所".repeat(20), PlaceKind.MEDICAL) })
        val prompt = HistoryPlacePrompt.pick("歯医者は？", many)
        assertTrue("${prompt.length}文字", prompt.length < 3_200)
        assertTrue("見せていない場所は選べない", HistoryPlacePrompt.picked("答え: [${HistoryPlacePrompt.MAX_PLACES + 1}]", many).isEmpty())
    }

    private companion object {
        val KIND_WORDS = listOf("飲食", "買い物", "理美容", "医療", "学び", "運動", "娯楽", "公園・観光", "宿泊", "交通", "公共", "車")
    }
}
