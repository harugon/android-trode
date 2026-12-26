package com.harugon.trode.ui.replay

import com.harugon.trode.ui.DayReplay
import com.harugon.trode.ui.ReplaySpeed
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.replay.ReplayTestData.HOUR
import com.harugon.trode.ui.replay.ReplayTestData.MINUTE
import com.harugon.trode.ui.replay.ReplayTestData.gap
import com.harugon.trode.ui.replay.ReplayTestData.tripNorth
import com.harugon.trode.ui.replay.ReplayTestData.visit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReplayStatsTest {

    /** 家に1時間 → 30分で北へ 2.2km 歩く（タイムラインの距離は 2,000m）→ カフェに1時間 → 記録なし → 15分で 1.1km 戻る */
    private val walk = tripNorth(HOUR, HOUR + 30 * MINUTE, 35.0, 35.02).copy(distanceMeters = 2_000.0)
    private val back = tripNorth(3 * HOUR, 3 * HOUR + 15 * MINUTE, 35.02, 35.01).copy(distanceMeters = 1_000.0)
    private val day: List<TimelineItem> = listOf(
        visit(0, HOUR, lat = 35.0),
        walk,
        visit(HOUR + 30 * MINUTE, 2 * HOUR + 30 * MINUTE, lat = 35.02),
        gap(2 * HOUR + 30 * MINUTE, 3 * HOUR),
        back
    )
    private val replay = DayReplay.of(day, ReplaySpeed.X60)!!
    private val stats = ReplayStats(replay.items)

    private fun at(time: Long) = replay.frameAt(time).let { stats.at(it.item, it.time) }

    @Test
    fun `移動中は進んだ割合をタイムラインの距離に掛け、この日の移動はそれまでの移動を足す`() {
        val half = at(HOUR + 15 * MINUTE)
        assertEquals(1_000.0, half.tripDoneMeters!!, 1.0)
        assertEquals(2_000.0, half.tripTotalMeters!!, 0.0)
        assertEquals(1_000.0, half.dayDoneMeters, 1.0)
        assertEquals(3_000.0, half.dayTotalMeters, 0.0)

        val backHalf = at(3 * HOUR + 7 * MINUTE + 30_000)
        assertEquals(500.0, backHalf.tripDoneMeters!!, 1.0)
        assertEquals(2_500.0, backHalf.dayDoneMeters, 1.0)
    }

    @Test
    fun `移動中の速さは点の間の距離と時間から求める`() {
        // 1分ごとに約74m（2.22km を30分）なので、およそ 4.4km/h
        assertEquals(4.4, at(HOUR + 10 * MINUTE + 30_000).speedKmh!!, 0.1)
    }

    @Test
    fun `滞在中は着いてからの時間と何か所目かを出し、この日の移動は終わった移動の合計`() {
        val cafe = at(2 * HOUR)
        assertEquals(30 * MINUTE, cafe.visitElapsedMs)
        assertEquals(HOUR, cafe.visitTotalMs)
        assertEquals(2, cafe.visitIndex)
        assertEquals(2, cafe.visitCount)
        assertEquals(2_000.0, cafe.dayDoneMeters, 0.0)
        assertNull(cafe.speedKmh)

        val home = at(10 * MINUTE)
        assertEquals(1, home.visitIndex)
        assertEquals(0.0, home.dayDoneMeters, 0.0)
    }

    @Test
    fun `記録なしはこの日の移動だけ`() {
        val g = at(2 * HOUR + 45 * MINUTE)
        assertNull(g.visitIndex)
        assertNull(g.tripDoneMeters)
        assertEquals(2_000.0, g.dayDoneMeters, 0.0)
    }

    @Test
    fun `区間の外にも点がある移動（0時をまたぐ）は、区間の終わりで移動の距離に届く`() {
        // 23:55〜24:00 の区間だが、点は 23:50〜翌0:10 にある（日付をまたぐ移動で、日付の外の点も持つ）
        val start = 23 * HOUR + 55 * MINUTE
        val end = 24 * HOUR
        val points = (0..20).map { i -> ReplayTestData.point(23 * HOUR + 50 * MINUTE + i * MINUTE, 35.0 + 0.001 * i) }
        val trip = TimelineItem(
            kind = TimelineItem.Kind.TRIP, startTime = start, endTime = end, locations = points, distanceMeters = 3_000.0
        )
        val r = DayReplay.of(listOf(visit(23 * HOUR, start), trip), ReplaySpeed.X60)!!
        val s = ReplayStats(r.items)
        fun at(time: Long) = r.frameAt(time).let { s.at(it.item, it.time) }
        assertEquals(0.0, at(start).tripDoneMeters!!, 1.0)
        assertEquals(1_500.0, at(start + 150_000).tripDoneMeters!!, 1.0)
        assertEquals(3_000.0, at(end - 1).tripDoneMeters!!, 5.0)
        // 再生し終えたとき
        assertEquals(3_000.0, at(r.endTime).dayDoneMeters, 0.0)
    }

    @Test
    fun `信号待ちの揺れでは、止まっている間に距離が増えない`() {
        // 10分で北へ約1.1km → 10分止まって 5m ほど揺れる → 10分で北へ約1.1km
        val points = buildList {
            (0..10).forEach { i -> add(ReplayTestData.point(HOUR + i * MINUTE, 35.0 + 0.001 * i)) }
            (1..9).forEach { i -> add(ReplayTestData.point(HOUR + (10 + i) * MINUTE, 35.01 + if (i % 2 == 0) 0.00004 else -0.00004)) }
            (0..10).forEach { i -> add(ReplayTestData.point(HOUR + (20 + i) * MINUTE, 35.01 + 0.001 * i)) }
        }
        val trip = TimelineItem(
            kind = TimelineItem.Kind.TRIP, startTime = HOUR, endTime = HOUR + 30 * MINUTE,
            locations = points, distanceMeters = 2_220.0
        )
        val r = DayReplay.of(listOf(visit(0, HOUR), trip), ReplaySpeed.X60)!!
        val s = ReplayStats(r.items)
        fun done(time: Long) = r.frameAt(time).let { s.at(it.item, it.time) }.tripDoneMeters!!
        val stopped = done(HOUR + 11 * MINUTE)
        assertEquals(1_110.0, stopped, 15.0)
        assertEquals(stopped, done(HOUR + 15 * MINUTE), 0.0)
        assertEquals(stopped, done(HOUR + 19 * MINUTE), 0.0)
    }
}
