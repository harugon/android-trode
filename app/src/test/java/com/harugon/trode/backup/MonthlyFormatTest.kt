package com.harugon.trode.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 月ごとのバックアップの名前と、古いものの選び方 */
class MonthlyFormatTest {

    private fun base(n: Int) = "trode-base-202612%02dT000000Z.zip".format(n)
    private fun month(m: String, n: Int) = MonthlyFormat.monthFileName(m, "%064x".format(n).reversed())

    @Test
    fun `名前で本体と月のファイルを見分ける`() {
        assertEquals("trode-base-20261228T003000Z.zip", MonthlyFormat.baseFileName(1_798_417_800_000L))
        assertTrue(MonthlyFormat.isBaseFile(base(1)))
        assertTrue(MonthlyFormat.isMonthFile(month("2026-03", 1)))
        assertTrue(MonthlyFormat.isMonthFile(month(MonthlyFormat.OTHER, 1)))
        for (name in listOf("trode-backup-20261022-0930.zip", "memo.txt", "trode-2026-03.zip")) {
            assertFalse(MonthlyFormat.isBaseFile(name) || MonthlyFormat.isMonthFile(name))
        }
    }

    @Test
    fun `月は UTC の月初から翌月初の前までで選ぶ`() {
        assertEquals("t >= 1796083200000 AND t < 1798761600000", MonthlyFormat.monthCondition("t", "2026-12"))
    }

    @Test
    fun `残す本体が使う月は消さず、使わなくなった月と古い本体だけを消す`() {
        val sets = (1..9).map { BackupSet(base(it), listOf(month("2026-11", 0), month("2026-12", it)), complete = true) }
        val existing = sets.flatMap { it.files + it.name }.toSet() + "memo.txt"
        val prune = MonthlyFormat.prune(MonthlyLedger(emptyList(), sets), existing)
        assertEquals(sets.drop(2), prune.kept)
        assertEquals(listOf(base(1), base(2)), prune.bases)
        assertEquals(listOf(month("2026-12", 1), month("2026-12", 2)), prune.months)
    }

    @Test
    fun `途中で終わった本体は残す数に数えない`() {
        val sets = listOf(BackupSet(base(1), listOf("a"), true), BackupSet(base(2), listOf("b"), false), BackupSet(base(3), listOf("c"), true))
        val prune = MonthlyFormat.prune(MonthlyLedger(emptyList(), sets), setOf(base(1), base(2), base(3)), keep = 2)
        assertEquals(listOf(base(1), base(3)), prune.kept.map { it.name })
        assertEquals(listOf(base(2)), prune.bases)
    }

    @Test
    fun `台帳にない本体があるときは、月のファイルを消さない`() {
        val sets = listOf(BackupSet(base(2), listOf(month("2026-12", 2)), true))
        val prune = MonthlyFormat.prune(MonthlyLedger(emptyList(), sets), setOf(base(1), base(2), month("2026-12", 1), month("2026-12", 2)))
        assertEquals(emptyList<String>(), prune.months)
        assertEquals(emptyList<String>(), prune.bases)
    }
}
