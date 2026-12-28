package com.harugon.trode.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 自動バックアップが長くできていないことを知らせる判定 */
class BackupHealthPolicyTest {

    private val hour = 60 * 60 * 1000L
    private val day = 24 * hour
    private val now = 1_000 * day

    private fun state(lastSuccess: Long, failing: Boolean, setup: String = "1") =
        BackupTargetState(BackupTarget.FOLDER, setup, lastSuccess, failing)

    private val old = BackupBaseline("1", now - 100 * day)

    @Test
    fun `失敗が続いていれば3日で、失敗した記録がなくても7日で知らせる`() {
        assertNull(BackupHealthPolicy.problem(state(now - 3 * day + 1, failing = true), old, now))
        assertEquals(BackupProblem(BackupTarget.FOLDER, now - 3 * day, 3), BackupHealthPolicy.problem(state(now - 3 * day, failing = true), old, now))
        assertNull(BackupHealthPolicy.problem(state(now - 7 * day + 1, failing = false), old, now))
        assertEquals(7, BackupHealthPolicy.problem(state(now - 7 * day, failing = false), old, now)!!.days)
    }

    @Test
    fun `一度もできていなければ、使い始めた時刻から数える`() {
        assertNull(BackupHealthPolicy.problem(state(0, failing = true), BackupBaseline("1", now - 2 * day), now))
        assertEquals(BackupProblem(BackupTarget.FOLDER, 0, 4), BackupHealthPolicy.problem(state(0, failing = true), BackupBaseline("1", now - 4 * day), now))
    }

    @Test
    fun `端末の時計が戻されて未来になった成功の時刻は当てにしない`() {
        assertNotNull(BackupHealthPolicy.problem(state(now + 50 * day, failing = true), old, now))
    }

    @Test
    fun `数え始める時刻は、設定を変えたとき・見回りが長く空いたとき・時計が戻ったときに決め直す`() {
        val saved = BackupBaseline("1", now - 5 * day)
        fun baseline(setup: String = "1", saved: BackupBaseline? = BackupBaseline("1", now - 5 * day), checked: Long = now - hour) =
            BackupHealthPolicy.baseline(state(0, false, setup), saved, checked, now)
        assertEquals(saved, baseline())
        assertEquals(BackupBaseline("1", now), baseline(saved = null))
        assertEquals(BackupBaseline("2", now), baseline(setup = "2"))
        assertEquals(BackupBaseline("1", now), baseline(checked = now - 3 * day))
        assertEquals(BackupBaseline("1", now), baseline(saved = BackupBaseline("1", now + day)))
    }

    @Test
    fun `長く電源を切っていた後は、日数を数え直してから知らせる`() {
        val restarted = BackupHealthPolicy.baseline(state(now - 30 * day, failing = true), old, now - 20 * day, now)
        assertNull(BackupHealthPolicy.problem(state(now - 30 * day, failing = true), restarted, now))
        // それでも3日続けば、実際に最後にできた日からの日数で知らせる
        assertEquals(33, BackupHealthPolicy.problem(state(now - 30 * day, failing = true), restarted, now + 3 * day)!!.days)
    }

    @Test
    fun `同じ行き先は7日に1回まで、別の行き先が増えたらすぐ知らせる`() {
        val folder = BackupProblem(BackupTarget.FOLDER, 0, 3)
        val dropbox = BackupProblem(BackupTarget.DROPBOX, 0, 3)
        val notified = mapOf(BackupTarget.FOLDER to now - 7 * day + 1)
        assertFalse(BackupHealthPolicy.shouldNotify(emptyList(), emptyMap(), now))
        assertTrue(BackupHealthPolicy.shouldNotify(listOf(folder), emptyMap(), now))
        assertFalse(BackupHealthPolicy.shouldNotify(listOf(folder), notified, now))
        assertTrue(BackupHealthPolicy.shouldNotify(listOf(folder), notified, now + 1))
        assertTrue(BackupHealthPolicy.shouldNotify(listOf(folder, dropbox), notified, now))
    }
}
