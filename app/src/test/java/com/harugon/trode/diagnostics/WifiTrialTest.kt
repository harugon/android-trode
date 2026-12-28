package com.harugon.trode.diagnostics

import android.content.Context
import android.net.wifi.ScanResult
import android.net.wifi.WifiSsid
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.data.local.AccessPoint
import com.harugon.trode.data.local.WifiLinkEntity
import com.harugon.trode.data.local.WifiScanEntity
import com.harugon.trode.data.local.WifiTrialDatabase
import com.harugon.trode.timeline.CommuteFixture
import com.harugon.trode.tracker.LocationSummary
import com.harugon.trode.tracker.WifiLinkChanges
import com.harugon.trode.tracker.WifiStayRecorder
import com.harugon.trode.tracker.WifiStaySchedule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 滞在中の Wi-Fi の記録（いつ残すか・何を残すか・似かた・削除） */
@RunWith(RobolectricTestRunner::class)
class WifiTrialTest {
    private val minute = 60_000L

    private fun fix(at: Long, meters: Double = 0.0, accuracy: Float = 20f) =
        LocationSummary(35.0 + meters / 111_320, 139.0, accuracy, at * minute, null, at * minute, "FUSED")

    @Test
    fun `同じ場所に3分いたら残し、10分ごとに6回まで、動いたら数え直す`() {
        val schedule = WifiStaySchedule()
        val taken = (0L..90L).filter { t -> schedule.isDue(t * minute, fix(t, if (t % 2 == 0L) 30.0 else 0.0), false).also { if (it) schedule.sampled(t * minute) } }
        assertEquals(listOf(3L, 13L, 23L, 33L, 43L, 53L), taken)
        assertFalse(schedule.isDue(91 * minute, fix(91, 300.0), false))
        assertTrue(schedule.isDue(94 * minute, fix(94, 300.0), false))
    }

    @Test
    fun `歩いている・乗り物・位置の途切れ・粗い位置では残さない`() {
        val walking = WifiStaySchedule()
        assertTrue((0L..30L).none { walking.isDue(it * minute, fix(it, it * 70.0), false) })
        val riding = WifiStaySchedule()
        assertTrue((0L..30L).none { riding.isDue(it * minute, fix(it), true) })
        val lost = WifiStaySchedule()
        lost.isDue(0, fix(0), false)
        assertFalse(lost.isDue(10 * minute, fix(1), false))
        assertFalse(lost.isDue(10 * minute, fix(10, accuracy = 800f), false))
        assertTrue("戻れば、同じ場所の続き", lost.isDue(11 * minute, fix(11), false))
    }

    private fun result(bssid: String, name: String, level: Int, ageMs: Long) = ScanResult().apply {
        BSSID = bssid
        this.level = level
        timestamp = (100_000 - ageMs) * 1000
        ScanResult::class.java.getMethod("setWifiSsid", WifiSsid::class.java).invoke(this, WifiSsid.fromBytes(name.toByteArray()))
    }

    @Test
    fun `新しく見えたものだけを残し、位置の利用を断っているものとスマートフォンのテザリングは除く`() {
        val found = WifiStayRecorder.accessPointsOf(
            listOf(
                result("00:AA:00:00:00:01", "shop", -60, 1_000), result("00:aa:00:00:00:02", "old", -40, 90_000),
                result("00:aa:00:00:00:03", "home_nomap", -40, 0), result("00:aa:00:00:00:07", "HOME_NOMAP", -40, 0), result("00:aa:00:00:00:04", "x_optout_y", -40, 0),
                result("02:aa:00:00:00:05", "花子のiPhone", -40, 0), result("02:aa:00:00:00:06", "AndroidAP_1234", -40, 0)
            ), 100_000
        )
        assertEquals(listOf(AccessPoint("00:aa:00:00:00:01", -60, 0)), found)
        assertEquals(found, WifiScanEntity(time = 0, accessPoints = WifiScanEntity.encode(found)).decode())
    }

    private fun stay(hour: Int, placeId: Long, meters: Double = 0.0) =
        WifiStay(hour * 60 * minute, (hour * 60 + 50) * minute, placeId, 35.0 + meters / 111_320, 139.0, false, 0, emptyMap())

    private fun scan(hour: Int, min: Int, vararg levels: Pair<String, Int>) =
        WifiScanEntity(time = (hour * 60 + min) * minute, accessPoints = WifiScanEntity.encode(levels.map { AccessPoint(it.first, it.second, 2412) }))

    @Test
    fun `同じ店は似て、隣の店は似ない。持ち歩くルーターとテザリングは比べない`() {
        val shop = "00:00:00:00:00:01"
        val next = "00:00:00:00:02:01"
        val router = "00:00:00:00:99:01"
        val phone = "02:00:00:00:77:01"
        val report = WifiTrialReport.of(
            listOf(
                scan(1, 5, shop to -45, next to -85, router to -30, phone to -30), scan(1, 15, shop to -55, router to -30),
                scan(2, 5, shop to -50, next to -80, router to -30), scan(3, 5, next to -45, shop to -90, router to -30),
                scan(4, 5, router to -30)
            ),
            listOf(stay(1, 1), stay(2, 1, 10.0), stay(3, 2, 30.0), stay(4, 3, 5_000.0), stay(5, 1))
        )
        assertEquals(5, report.scans)
        assertEquals("Wi-Fi のない滞在は数えない", 4, report.stays.size)
        assertEquals("遠い場所とは比べない", 3, report.pairs.size)
        assertTrue(report.same.single() > 0.7)
        assertTrue(report.different.toString(), report.different.all { it < 0.4 })
        assertEquals("持ち歩くルーターと、1回だけ見えたテザリング", 2, report.dropped)
        assertEquals(setOf("2:00:00:00:00:0", "2:00:00:00:02:0"), report.stays.flatMap { it.levels.keys }.toSet())
        assertFalse(report.text(java.time.ZoneOffset.UTC).contains("00:00:00"))
    }

    @Test
    fun `1台が SSID ごとに出す番号は1台と数え、チャンネルが変わっても同じ機器とみなす`() {
        fun radio(bssid: String, mhz: Int = 5180) = AccessPoint(bssid, -50, mhz).radio
        assertEquals("最後の桁を変える機器", radio("00:11:22:33:44:50"), radio("00:11:22:33:44:5f"))
        assertEquals("最初の2桁を変える機器", radio("00:11:22:33:44:50"), radio("06:11:22:33:44:50"))
        assertEquals("チャンネルの自動の変更", radio("00:11:22:33:44:50"), radio("00:11:22:33:44:50", 5500))
        assertTrue("別の帯", radio("00:11:22:33:44:50") != radio("00:11:22:33:44:50", 2412))
        assertTrue("隣の機器", radio("00:11:22:33:44:50") != radio("00:11:22:33:44:60"))
    }

    @Test
    fun `業務用の機器の仮想の番号は残し、建物じゅうで共有する番号は外す`() {
        val virtual = "06:11:22:33:44:50"
        val shared = "00:11:22:33:55:50"
        val scans = listOf(scan(1, 5, virtual to -50, shared to -45), scan(2, 5, virtual to -52, shared to -50), scan(3, 5, shared to -48))
        val far = WifiTrialReport.of(scans, listOf(stay(1, 1), stay(2, 1), stay(3, 2, 300.0)))
        assertEquals(1, far.dropped)
        assertTrue(far.same.single() > 0.9)
        assertEquals("近い店どうしでは、共有かどうか分からないので残る", 0, WifiTrialReport.of(scans, listOf(stay(1, 1), stay(2, 1), stay(3, 2, 60.0))).dropped)
    }

    @Test
    fun `古いものも残り、記録を消すとその間の Wi-Fi も消えて戻らない`() = runBlocking<Unit> {
        val f = CommuteFixture()
        try {
            val now = f.clock.millis()
            f.wifi.insert(WifiScanEntity(time = now - 400 * 24 * 60 * minute, accessPoints = "a/-50"))
            f.wifi.insert(WifiScanEntity(time = now - minute, accessPoints = "a/-50"))
            assertEquals(listOf(now - 400 * 24 * 60 * minute, now - minute), f.wifi.getBetween(0, now).map { it.time })
            f.timeline.deleteAllRecords()
            f.wifi.insert(WifiScanEntity(time = now - minute, accessPoints = "a/-50"))
            assertTrue(f.wifi.getBetween(0, now).isEmpty())
        } finally {
            f.close()
        }
    }

    @Test
    fun `続けて別の時間を消しても、先に消した分があとから戻らない`() = runBlocking<Unit> {
        val f = CommuteFixture()
        try {
            val now = f.clock.millis()
            f.wifi.deleteBetween(now - 60_000, now - 50_000)
            f.wifi.deleteBetween(now - 30_000, now - 20_000)
            // 消す前に受け取っていて、保存が遅れた分
            for (ago in listOf(55_000L, 40_000L, 25_000L)) f.wifi.insert(WifiScanEntity(time = now - ago, accessPoints = WifiScanEntity.encode(listOf(AccessPoint("00:00:00:00:00:01", -50, 5180)))))
            assertEquals(listOf(now - 40_000), f.wifi.getBetween(0, Long.MAX_VALUE).map { it.time })
        } finally {
            f.close()
        }
    }

    @Test
    fun `本体の DB とは別の、バックアップに入らない場所に置く`() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = WifiTrialDatabase.open(context)
        db.scans().insert(WifiScanEntity(time = 1, accessPoints = "a/-50"))
        assertEquals(1, db.scans().getBetween(0, 2).size)
        db.close()
        assertTrue(java.io.File(context.noBackupFilesDir, "wifi_trial.db").exists())
    }

    @Test
    fun `つなぐ先が変わったときだけ残し、名前は残さない`() {
        val changes = WifiLinkChanges<String>()
        val home = "00:AA:00:00:00:01"
        val first = changes.connected("a", 1, home, "home", 5180)!!
        assertEquals(WifiLinkEntity(time = 1, event = WifiLinkEntity.CONNECTED, bssid = "00:aa:00:00:00:01", mhz = 5180), first)
        assertEquals("電波の強さだけが変わった", null, changes.connected("a", 2, home, "home", 5180))
        assertEquals("別の機器に切り替わった", "00:aa:00:00:00:02", changes.connected("a", 3, "00:aa:00:00:00:02", "home", 2412)?.bssid)
        assertEquals("番号を読めない", WifiLinkEntity.UNREADABLE, changes.connected("a", 4, "02:00:00:00:00:00", "<unknown ssid>", 2412)?.event)
        assertEquals(WifiLinkEntity(time = 5, event = WifiLinkEntity.EXCLUDED), changes.connected("b", 5, home, "花子のiPhone", 2412))
        assertEquals("移る前の Wi-Fi が切れた", null, changes.lost("a", 6))
        assertEquals(WifiLinkEntity.LOST, changes.lost("b", 7)?.event)
        assertEquals("つなぎ直したら、同じ機器でも残す", first.copy(time = 8), changes.connected("c", 8, home, "home", 5180))
    }

    private fun link(at: Long, event: String) =
        WifiLinkEntity(time = at * minute, event = event, bssid = "00:aa:00:00:00:01".takeIf { event == WifiLinkEntity.CONNECTED })

    private fun visit(from: Long, to: Long, placeId: Long, meters: Double = 0.0) =
        WifiStay(from * minute, to * minute, placeId, 35.0 + meters / 111_320, 139.0, false, 0, emptyMap())

    @Test
    fun `つないだまま分かれた滞在・途中で切れた回数・出発から切れるまでを数える`() {
        val r = WifiLinkReport.of(
            listOf(
                link(0, WifiLinkEntity.START), link(5, WifiLinkEntity.CONNECTED), link(30, WifiLinkEntity.LOST),
                link(31, WifiLinkEntity.CONNECTED), link(50, WifiLinkEntity.CONNECTED), link(122, WifiLinkEntity.LOST),
                link(200, WifiLinkEntity.UNREADABLE), link(210, WifiLinkEntity.STOP)
            ),
            listOf(visit(0, 60, 1), visit(70, 120, 2, 80.0), visit(195, 220, 3))
        )
        assertEquals("機器の切り替えは続き", 2, r.connections)
        assertEquals(1, r.unreadable)
        assertEquals(2, r.stays)
        assertEquals(listOf(1L to 2L), r.split.map { it.first.placeId to it.second.placeId })
        assertEquals(1, r.drops)
        assertEquals(1, r.rejoined)
        assertEquals(listOf(2 * minute), r.leaveDelays)
        assertEquals("2分後（1件）", r.leaveSummary)
    }

    @Test
    fun `持ち歩くルーターと、アプリが落ちていた間は、つないだままと数えない`() {
        val visits = listOf(visit(0, 60, 1), visit(90, 150, 2, 5_000.0))
        val router = WifiLinkReport.of(listOf(link(5, WifiLinkEntity.CONNECTED), link(140, WifiLinkEntity.LOST)), visits)
        assertEquals(listOf(0, 0, 0), listOf(router.stays, router.split.size, router.drops))
        val killed = WifiLinkReport.of(
            listOf(link(5, WifiLinkEntity.CONNECTED), link(100, WifiLinkEntity.START), link(101, WifiLinkEntity.CONNECTED), link(149, WifiLinkEntity.STOP)),
            listOf(visit(0, 60, 1), visit(90, 150, 1))
        )
        assertTrue(killed.split.isEmpty())
    }

    @Test
    fun `途中の記録だけを消したら、その間もつながっていたとは数えない`() = runBlocking<Unit> {
        val f = CommuteFixture()
        try {
            val now = f.clock.millis() / minute
            f.wifi.insert(link(now - 100, WifiLinkEntity.CONNECTED))
            f.wifi.insert(link(now - 60, WifiLinkEntity.LOST))
            f.wifi.insert(link(now - 50, WifiLinkEntity.CONNECTED))
            f.wifi.insert(link(now - 10, WifiLinkEntity.LOST))
            f.wifi.deleteBetween((now - 70) * minute, (now - 40) * minute)
            assertEquals(listOf("CONNECTED", "START", "LOST"), f.wifi.getLinksBetween(0, Long.MAX_VALUE).map { it.event })
            f.wifi.deleteAll()
            assertTrue(f.wifi.getLinksBetween(0, Long.MAX_VALUE).isEmpty())
        } finally {
            f.close()
        }
    }

    @Test
    fun `変化のない時間だけを消しても、つながったままなら区切り、切れたあとなら何も足さない`() = runBlocking<Unit> {
        val f = CommuteFixture()
        try {
            val now = f.clock.millis() / minute
            f.wifi.insert(link(now - 100, WifiLinkEntity.CONNECTED))
            f.wifi.insert(link(now - 40, WifiLinkEntity.LOST))
            f.wifi.deleteBetween((now - 30) * minute, (now - 20) * minute)
            assertEquals(listOf("CONNECTED", "LOST"), f.wifi.getLinksBetween(0, Long.MAX_VALUE).map { it.event })
            f.wifi.deleteBetween((now - 80) * minute, (now - 60) * minute)
            assertEquals(listOf("CONNECTED", "START", "LOST"), f.wifi.getLinksBetween(0, Long.MAX_VALUE).map { it.event })
        } finally {
            f.close()
        }
    }
}
