package com.harugon.trode.tracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GnssSnapshotTest {

    private val l1 = 1_575_420_000f
    private val l5 = 1_176_450_000f

    @Test
    fun `使った衛星の上位4機の電波の強さを平均する`() {
        val satellites = listOf(
            GnssSatellite(45f, usedInFix = true, carrierFrequencyHz = l1, svid = 1),
            GnssSatellite(40f, usedInFix = true, carrierFrequencyHz = l5, svid = 2),
            GnssSatellite(35f, usedInFix = true, carrierFrequencyHz = l1, svid = 3),
            GnssSatellite(30f, usedInFix = true, carrierFrequencyHz = l5, svid = 4),
            GnssSatellite(20f, usedInFix = true, carrierFrequencyHz = l1, svid = 5), // 上位4機に入らない
            GnssSatellite(50f, usedInFix = false, carrierFrequencyHz = l1, svid = 6), // 使っていない
            GnssSatellite(0f, usedInFix = false, svid = 7) // 受信していない
        )
        val s = GnssSnapshots.summarize(satellites, elapsedMs = 1_000)
        assertEquals(5, s.used)
        assertEquals(6, s.visible)
        assertEquals(37.5f, s.cn0Top4!!, 1e-6f)
        assertEquals(2, s.l5Used)
        assertEquals(1_000L, s.elapsedMs)
    }

    @Test
    fun `みちびきは衛星ごとに数え、高さは使った衛星の中央値にする`() {
        fun sat(constellation: Int, svid: Int, elevation: Float, used: Boolean = true, hz: Float = l1) =
            GnssSatellite(30f, used, hz, constellation, svid, elevation)
        val s = GnssSnapshots.summarize(
            listOf(
                sat(GnssSnapshots.QZSS, 194, 80f), sat(GnssSnapshots.QZSS, 194, 80f, hz = l5), sat(GnssSnapshots.QZSS, 195, 60f, used = false),
                sat(1, 194, 20f), sat(1, 7, 40f), sat(1, 8, 0f)
            ), elapsedMs = 0
        )
        assertEquals("2つの周波数で受けた1機と、使っていない1機", 1, s.qzssUsed)
        assertEquals("高さが分からない衛星は除く", 40f, s.elevation!!, 1e-6f)
        assertEquals(android.location.GnssStatus.CONSTELLATION_QZSS, GnssSnapshots.QZSS)
        assertNull(GnssSnapshots.summarize(listOf(GnssSatellite(30f, usedInFix = true)), elapsedMs = 0).elevation)
    }

    @Test
    fun `2つの周波数で受けた衛星は1機と数え、電波の強さは強いほうを使う`() {
        val gps = 1
        val galileo = 6
        val s = GnssSnapshots.summarize(
            listOf(
                GnssSatellite(40f, usedInFix = true, carrierFrequencyHz = l1, constellation = gps, svid = 3),
                GnssSatellite(36f, usedInFix = true, carrierFrequencyHz = l5, constellation = gps, svid = 3),
                GnssSatellite(20f, usedInFix = true, carrierFrequencyHz = l1, constellation = gps, svid = 8),
                GnssSatellite(30f, usedInFix = true, carrierFrequencyHz = l5, constellation = gps, svid = 8),
                // 番号が同じでも、種類が違えば別の衛星
                GnssSatellite(26f, usedInFix = true, carrierFrequencyHz = l1, constellation = galileo, svid = 3),
                // L1 は受けているが、測位に使ったのは L5 だけ
                GnssSatellite(50f, usedInFix = false, carrierFrequencyHz = l1, constellation = galileo, svid = 5),
                GnssSatellite(24f, usedInFix = true, carrierFrequencyHz = l5, constellation = galileo, svid = 5),
                GnssSatellite(28f, usedInFix = false, carrierFrequencyHz = l1, constellation = galileo, svid = 9),
                GnssSatellite(22f, usedInFix = false, carrierFrequencyHz = l5, constellation = galileo, svid = 9)
            ), elapsedMs = 0
        )
        assertEquals(4, s.used)
        assertEquals(5, s.visible)
        assertEquals("40・30・26・24 の平均", 30f, s.cn0Top4!!, 1e-6f)
        assertEquals(3, s.l5Used)
    }

    @Test
    fun `周波数が分からなければ、L5 の数は 0 ではなく null`() {
        fun l5Used(vararg hz: Float?) = GnssSnapshots.summarize(hz.mapIndexed { i, it -> GnssSatellite(30f, usedInFix = true, carrierFrequencyHz = it, svid = i) }, elapsedMs = 0).l5Used
        assertNull(l5Used(null, null))
        assertEquals("L1 だけの端末", 0, l5Used(l1, l1))
        assertEquals("一部だけ分かる", 1, l5Used(null, l5))
    }

    @Test
    fun `使った衛星がなければ電波の強さは null`() {
        val s = GnssSnapshots.summarize(listOf(GnssSatellite(25f, usedInFix = false)), elapsedMs = 0)
        assertEquals(0, s.used)
        assertEquals(1, s.visible)
        assertNull(s.cn0Top4)
        assertEquals(0, s.l5Used)
    }

    @Test
    fun `数値でない電波の強さは数えない`() {
        val s = GnssSnapshots.summarize(
            listOf(GnssSatellite(Float.NaN, usedInFix = true, svid = 1), GnssSatellite(33f, usedInFix = true, svid = 2)),
            elapsedMs = 0
        )
        assertEquals(33f, s.cn0Top4!!, 1e-6f)
        assertEquals(1, s.visible)
    }

    @Test
    fun `L5 帯の判定`() {
        assertTrue(GnssSnapshots.isL5(l5))
        assertFalse(GnssSnapshots.isL5(l1))
        assertFalse(GnssSnapshots.isL5(1_207_140_000f)) // E5b
        assertFalse(GnssSnapshots.isL5(null))
    }

    @Test
    fun `測位の時刻から離れた状態は添えない`() {
        val s = GnssSnapshot(used = 8, visible = 20, cn0Top4 = 35f, l5Used = 0, elapsedMs = 10_000)
        assertEquals(s, GnssSnapshots.forFix(s, 14_000))
        assertEquals(s, GnssSnapshots.forFix(s, 7_000))
        assertNull(GnssSnapshots.forFix(s, 16_000))
        assertNull(GnssSnapshots.forFix(null, 10_000))
    }
}
