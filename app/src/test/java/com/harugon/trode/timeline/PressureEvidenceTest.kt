package com.harugon.trode.timeline

import com.harugon.trode.data.local.PressureSampleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PressureEvidenceTest {

    private val minute = 60_000L

    private fun sample(min: Long, pressure: Float, session: Long = 1L) = PressureSampleEntity(
        time = min * minute, elapsedMs = min * minute, receivedAt = min * minute,
        pressure = pressure, sampleCount = 10, sessionId = session
    )

    @Test
    fun 前後の地上より気圧が高ければ地下にいた() {
        // 10分〜30分が位置の空白。地上 1013hPa、地下（約20m）は 1015.4hPa
        val evidence = PressureEvidence(
            listOf(sample(8, 1013.0f), sample(10, 1013.0f)) +
                    (12L..28L step 2).map { sample(it, 1015.4f) } +
                    listOf(sample(30, 1013.0f), sample(32, 1013.0f))
        )
        assertEquals(2.4, evidence.riseDuring(10 * minute, 30 * minute)!!, 0.01)
        assertTrue(evidence.suggestsUnderground(10 * minute, 30 * minute))
    }

    @Test
    fun 天気でゆっくり変わっただけなら地下とみなさない() {
        // 20分で 1.5hPa 上がり続けた（前後を結んだ線の上にある）
        val evidence = PressureEvidence((8L..32L step 2).map { sample(it, 1013.0f + (it - 8) * 0.0625f) })
        assertEquals(0.0, evidence.riseDuring(10 * minute, 30 * minute)!!, 0.01)
        assertFalse(evidence.suggestsUnderground(10 * minute, 30 * minute))
    }

    @Test
    fun 値が足りない_登録が変わったときは分からない() {
        val gapOnly = PressureEvidence(listOf(sample(10, 1013f), sample(20, 1015f), sample(30, 1013f)))
        assertNull(gapOnly.riseDuring(10 * minute, 30 * minute)) // 途中の値が1つだけ
        val noAfter = PressureEvidence(listOf(sample(10, 1013f), sample(15, 1015f), sample(20, 1015f)))
        assertNull(noAfter.riseDuring(10 * minute, 30 * minute))
        val sessionChanged = PressureEvidence(
            listOf(sample(10, 1013f), sample(15, 1016f, session = 2), sample(20, 1016f, session = 2), sample(30, 1013f))
        )
        assertNull(sessionChanged.riseDuring(10 * minute, 30 * minute))
        assertFalse(sessionChanged.suggestsUnderground(10 * minute, 30 * minute))
        assertNull(PressureEvidence.of(emptyList()))
    }

    @Test
    fun 気圧が変わった短い間に値が多く残っても_時間の長さで判定する() {
        // 10分〜40分が位置の空白で、ほとんど地上にいた。途中の1分半だけ地下道をくぐった（その間は10秒ごとに値が残る）
        fun at(ms: Long, pressure: Float) = PressureSampleEntity(
            time = ms, elapsedMs = ms, receivedAt = ms, pressure = pressure, sampleCount = 10, sessionId = 1L
        )
        val underpass = (0 until 10).map { at(13 * minute + it * 10_000L, 1014.5f) }
        val ground = listOf(12L, 15L, 20L, 25L, 30L, 35L).map { at(it * minute, 1013.0f) }
        val evidence = PressureEvidence(
            listOf(sample(0, 1013.0f), sample(5, 1013.0f), sample(10, 1013.0f)) + ground + underpass +
                    listOf(sample(40, 1013.0f), sample(45, 1013.0f), sample(50, 1013.0f))
        )
        // 値の数では地下道の値が多い（10 対 6）が、時間では3分ほど
        assertEquals(0.0, evidence.riseDuring(10 * minute, 40 * minute)!!, 0.01)
        assertFalse(evidence.suggestsUnderground(10 * minute, 40 * minute))
    }

    @Test
    fun 階段を下りきるまで位置が取れていても_前の地上の気圧を基準にする() {
        // 10分〜30分が位置の空白。位置は階段を下りている間（9分〜10分）も取れていて、空白が始まったときには地下にいた。
        // 階段の間は気圧が変わるので10秒ごとに値が残り、空白の直前の値は地下の値になる
        fun at(ms: Long, pressure: Float) = PressureSampleEntity(
            time = ms, elapsedMs = ms, receivedAt = ms, pressure = pressure, sampleCount = 10, sessionId = 1L
        )
        val stairsDown = (0..6).map { at(9 * minute + it * 10_000L, 1013.0f + 2.4f * it / 6) }
        val stairsUp = (0..6).map { at(30 * minute + it * 10_000L, 1015.4f - 2.4f * it / 6) }
        val evidence = PressureEvidence(
            listOf(sample(0, 1013.0f), sample(5, 1013.0f)) + stairsDown +
                    (12L..28L step 4).map { sample(it, 1015.4f) } +
                    stairsUp + listOf(sample(36, 1013.0f), sample(40, 1013.0f))
        )
        assertEquals(2.4, evidence.riseDuring(10 * minute, 30 * minute)!!, 0.1)
        assertTrue(evidence.suggestsUnderground(10 * minute, 30 * minute))
    }

    @Test
    fun 重みを付けた中央値は_重みの合計のちょうど半分の値() {
        // 3割の重みの値と7割の重みの値 → 7割の方（値が2つでも低い側に寄らない）
        assertEquals(2.4, PressureEvidence.weightedMedian(listOf(0.0 to 3.0, 2.4 to 7.0))!!, 1e-9)
        assertEquals(0.0, PressureEvidence.weightedMedian(listOf(0.0 to 7.0, 2.4 to 3.0))!!, 1e-9)
        // ちょうど半分の境目なら前後の平均
        assertEquals(1.2, PressureEvidence.weightedMedian(listOf(0.0 to 5.0, 2.4 to 5.0))!!, 1e-9)
        // 順不同・重み 0 の値は数えない
        assertEquals(3.0, PressureEvidence.weightedMedian(listOf(3.0 to 2.0, 9.0 to 0.0, 1.0 to 1.0, 5.0 to 1.0))!!, 1e-9)
        assertNull(PressureEvidence.weightedMedian(emptyList()))
    }

    @Test
    fun 途中の値が2つだけでも_長くいた方の気圧で判定する() {
        // 10分〜20分が位置の空白。途中の値は2つだけ（12分に地上、16分から地下で変わらない）。
        // 判定する8分（11〜19分）のうち、地下の値が表すのは5分、地上の値が表すのは3分
        val evidence = PressureEvidence(
            listOf(sample(5, 1013.0f), sample(10, 1013.0f), sample(12, 1013.0f), sample(16, 1015.4f), sample(20, 1013.0f), sample(25, 1013.0f))
        )
        assertEquals(2.4, evidence.riseDuring(10 * minute, 20 * minute)!!, 0.01)
        assertTrue(evidence.suggestsUnderground(10 * minute, 20 * minute))
    }

    @Test
    fun 空白の間に気圧が途切れていたら分からない() {
        // 10分〜40分が位置の空白。途中の値は12分と38分だけ（間の26分は端末が眠って値が届かなかった）
        val evidence = PressureEvidence(
            listOf(sample(5, 1013.0f), sample(10, 1013.0f), sample(12, 1015.4f), sample(38, 1015.4f), sample(40, 1013.0f), sample(45, 1013.0f))
        )
        assertNull(evidence.riseDuring(10 * minute, 40 * minute))
        assertFalse(evidence.suggestsUnderground(10 * minute, 40 * minute))
        // 5分ごとに値が残っていれば分かる
        val continuous = PressureEvidence(
            listOf(sample(5, 1013.0f), sample(10, 1013.0f)) + (12L..37L step 5).map { sample(it, 1015.4f) } +
                    listOf(sample(40, 1013.0f), sample(45, 1013.0f))
        )
        assertTrue(continuous.suggestsUnderground(10 * minute, 40 * minute))
    }

    // ---- 地下と、地上の谷を見分ける（気圧の形） ----

    /** 10分〜30分が位置の空白。前後は地上 1013hPa、途中は [riseAt]（空白の始まりからの分 → 上がり方 hPa）を1分ごと */
    @Test
    fun 空白の前の地上の気圧が1点しかなければ分からない() {
        // 10分〜30分が位置の空白。前の10分は、記録を始めたばかりで9分の値しかない
        val samples = listOf(sample(9, 1013.0f)) + (11L..29L).map { sample(it, 1015.4f) } +
                listOf(sample(30, 1013.0f), sample(35, 1013.0f), sample(40, 1013.0f))
        val evidence = PressureEvidence(samples)
        assertNull(evidence.riseDuring(10 * minute, 30 * minute))
        assertFalse(evidence.suggestsUnderground(10 * minute, 30 * minute))
        // 5分前の値もあれば分かる
        val withBefore = PressureEvidence(listOf(sample(5, 1013.0f)) + samples)
        assertTrue(withBefore.suggestsUnderground(10 * minute, 30 * minute))
    }

    private fun gapWith(riseAt: (Double) -> Double) = PressureEvidence(
        listOf(sample(0, 1013.0f), sample(5, 1013.0f), sample(10, 1013.0f)) +
                (11L..29L).map { sample(it, (1013.0 + riseAt((it - 10).toDouble())).toFloat()) } +
                listOf(sample(30, 1013.0f), sample(35, 1013.0f), sample(40, 1013.0f))
    )

    @Test
    fun 位置の取れない間に谷へ下りて上っただけなら_地下とみなさない() {
        // 20分かけて 60m 下りて上る（山の形）。上がり方の中央値は 0.8hPa を超える
        val valley = gapWith { m -> 7.2 * (1 - kotlin.math.abs(m / 10 - 1)) }
        assertTrue(valley.riseDuring(10 * minute, 30 * minute)!! > PressureEvidence.UNDERGROUND_MIN_RISE_HPA)
        assertFalse(valley.suggestsUnderground(10 * minute, 30 * minute))
        // 浅い谷（15m）も同じ
        val shallow = gapWith { m -> 1.8 * (1 - kotlin.math.abs(m / 10 - 1)) }
        assertFalse(shallow.suggestsUnderground(10 * minute, 30 * minute))
        // 谷底へ急に下りて、低いまま位置が戻った（前後を結んだ線からの上がり方は一様に減っていく）
        val stayLow = PressureEvidence(
            listOf(sample(0, 1013.0f), sample(5, 1013.0f), sample(10, 1013.0f)) +
                    (11L..29L).map { sample(it, 1020.2f) } +
                    listOf(sample(30, 1020.2f), sample(35, 1020.2f), sample(40, 1020.2f))
        )
        assertFalse(stayLow.suggestsUnderground(10 * minute, 30 * minute))
    }

    @Test
    fun 駅の間で深さが変わる地下鉄は_地下とみなす() {
        // 15m から 35m までゆっくり深くなり、また 15m に戻る（1.8〜4.2hPa）
        val subway = gapWith { m -> 1.8 + 2.4 * (1 - kotlin.math.abs(m / 10 - 1)) }
        assertTrue(subway.suggestsUnderground(10 * minute, 30 * minute))
        // 駅（15m）と駅の間（35m）を坂で行き来する
        val stations = gapWith { m -> if ((m.toInt() / 4) % 2 == 0) 1.8 else 4.2 }
        assertTrue(stations.suggestsUnderground(10 * minute, 30 * minute))
        // 深さが変わらなければなおさら
        assertTrue(gapWith { 2.4 }.suggestsUnderground(10 * minute, 30 * minute))
    }

    @Test
    fun 位置が取れなくなってから地下へ下りるまで地上を歩いても_地下とみなす() {
        // 空白の最初の4分は地上（駅前の建物の中）、そのあと1分で 20m 下りて地下鉄
        val subway = gapWith { m -> if (m < 4) 0.0 else if (m < 5) 2.4 * (m - 4) else 2.4 }
        assertTrue(subway.suggestsUnderground(10 * minute, 30 * minute))
    }

    @Test
    fun `高いところにいた時間の割合は、区間の端も含めて数える`() {
        // 4分の区間のうち、最初の90秒だけ約10m高い
        val start = 20 * 60_000L
        val evidence = PressureEvidence((0L..44 * 60_000L step 10_000).map { time ->
            PressureSampleEntity(
                time = time, elapsedMs = time, receivedAt = time, sampleCount = 1, sessionId = 1L,
                pressure = if (time in start..start + 90_000) 1011.8f else 1013f
            )
        })
        assertEquals(0.375, evidence.raisedFraction(start, start + 4 * 60_000L, 0.6)!!, 0.03)
    }
}
