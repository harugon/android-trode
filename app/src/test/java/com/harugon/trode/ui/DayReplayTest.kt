package com.harugon.trode.ui

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.timeline.MovementMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1日のリプレイ（再生した時間と実際の時刻の対応）
 */
class DayReplayTest {

    private val minute = 60_000L
    private val hour = 60 * minute

    private fun point(t: Long, lat: Double, lng: Double = 139.0) = LocationEntity(
        fixTime = t, receivedAt = t, savedAt = t,
        latitude = lat, longitude = lng, accuracy = 5f, provider = "GPS"
    )

    private fun visit(start: Long, end: Long, lat: Double = 35.0) = TimelineItem(
        kind = TimelineItem.Kind.VISIT, startTime = start, endTime = end,
        centerLatitude = lat, centerLongitude = 139.0, placeName = "場所$lat"
    )

    private fun trip(start: Long, end: Long, fromLat: Double, toLat: Double) = TimelineItem(
        kind = TimelineItem.Kind.TRIP, startTime = start, endTime = end, mode = MovementMode.WALKING,
        locations = listOf(point(start, fromLat), point(end, toLat))
    )

    private fun gap(start: Long, end: Long) = TimelineItem(kind = TimelineItem.Kind.GAP, startTime = start, endTime = end)

    /** 家に8時間 → 30分歩く → カフェに2時間 */
    private val day = listOf(
        visit(0, 8 * hour, lat = 35.0),
        trip(8 * hour, 8 * hour + 30 * minute, 35.0, 35.01),
        visit(8 * hour + 30 * minute, 10 * hour + 30 * minute, lat = 35.01)
    )

    @Test
    fun `滞在は長くても詰め、移動は倍率で実際の時間に比例して再生する`() {
        val replay = DayReplay.of(day, ReplaySpeed.X300)!!
        // 8時間の滞在 → 1.2秒、30分の移動 → 30分 ÷ 300 = 6秒、2時間の滞在 → 1.2秒
        assertEquals(1_200.0 + 6_000.0 + 1_200.0, replay.totalPlayMs, 0.01)
        assertEquals(0L, replay.startTime)
        assertEquals(10 * hour + 30 * minute, replay.endTime)
    }

    @Test
    fun `短い滞在も少しは止まり、短い移動も動いたと分かる長さにする`() {
        assertEquals(DayReplay.MIN_VISIT_PLAY_MS, DayReplay.playLength(visit(0, minute), ReplaySpeed.X1200), 0.01)
        assertEquals(DayReplay.MIN_TRIP_PLAY_MS, DayReplay.playLength(trip(0, minute, 35.0, 35.001), ReplaySpeed.X1200), 0.01)
        assertTrue(DayReplay.playLength(gap(0, 5 * hour), ReplaySpeed.X60) <= DayReplay.MAX_GAP_PLAY_MS)
    }

    @Test
    fun `再生の位置と実際の時刻は行き来できる（移動の中は比例する）`() {
        val replay = DayReplay.of(day, ReplaySpeed.X300)!!
        // 移動の真ん中（再生 1.2秒 + 3秒）は 8:15
        assertEquals(8 * hour + 15 * minute, replay.timeAt(1_200.0 + 3_000.0))
        assertEquals(1_200.0 + 3_000.0, replay.progressOf(8 * hour + 15 * minute), 0.01)
        // 範囲の外は端にする
        assertEquals(0.0, replay.progressOf(-hour), 0.0)
        assertEquals(replay.totalPlayMs, replay.progressOf(20 * hour), 0.0)
        assertEquals(replay.endTime, replay.timeAt(replay.totalPlayMs + 1_000.0))
    }

    @Test
    fun `移動中は経路の上を、滞在中は滞在の中心を示す`() {
        val replay = DayReplay.of(day, ReplaySpeed.X300)!!
        val moving = replay.frameAt(8 * hour + 15 * minute)
        assertEquals(TimelineItem.Kind.TRIP, moving.item.kind)
        assertEquals(35.005, moving.position!!.latitude, 1e-9)

        val staying = replay.frameAt(9 * hour)
        assertSame(day[2], staying.item)
        assertEquals(35.01, staying.position!!.latitude, 1e-9)
    }

    @Test
    fun `記録なしの区間では地点を示さない`() {
        val items = listOf(visit(0, hour), gap(hour, 3 * hour), visit(3 * hour, 4 * hour, lat = 36.0))
        val replay = DayReplay.of(items, ReplaySpeed.X300)!!
        val frame = replay.frameAt(2 * hour)
        assertEquals(TimelineItem.Kind.GAP, frame.item.kind)
        assertNull(frame.position)
    }

    @Test
    fun `画面の一覧の新しい順でも、時刻の順に再生する`() {
        val replay = DayReplay.of(day.reversed(), ReplaySpeed.X300)!!
        assertEquals(0L, replay.startTime)
        assertSame(day[0], replay.frameAt(0).item)
    }

    @Test
    fun `速さを変えても、同じ時刻から続けられる`() {
        val time = 8 * hour + 10 * minute
        val slow = DayReplay.of(day, ReplaySpeed.X60)!!
        val fast = DayReplay.of(day, ReplaySpeed.X1200)!!
        assertEquals(time, slow.timeAt(slow.progressOf(time)))
        assertEquals(time, fast.timeAt(fast.progressOf(time)))
        assertTrue("遅い方が長く再生する", slow.totalPlayMs > fast.totalPlayMs)
    }

    @Test
    fun `地点の分かる区間がなければ再生しない`() {
        assertNull(DayReplay.of(emptyList(), ReplaySpeed.X300))
        assertNull(DayReplay.of(listOf(gap(0, hour)), ReplaySpeed.X300))
        // 長さのない区間（始まったばかりの進行中の区間）は使わない
        assertNull(DayReplay.of(listOf(visit(hour, hour)), ReplaySpeed.X300))
        assertNotNull(DayReplay.of(listOf(visit(0, hour)), ReplaySpeed.X300))
    }

    @Test
    fun `速さは遅い順に並び、初めは 60倍。保存した値から戻せる`() {
        assertEquals(ReplaySpeed.entries.sortedBy { it.rate }, ReplaySpeed.entries)
        assertEquals(ReplaySpeed.X60, ReplaySpeed.DEFAULT)
        assertEquals("60倍", ReplaySpeed.X60.label)
        ReplaySpeed.entries.forEach { assertEquals(it, ReplaySpeed.fromKey(it.key)) }
        assertEquals(ReplaySpeed.DEFAULT, ReplaySpeed.fromKey(null))
        assertEquals(ReplaySpeed.DEFAULT, ReplaySpeed.fromKey("unknown"))
        // 1・3・5倍はナビだけ
        assertEquals(listOf(ReplaySpeed.X1, ReplaySpeed.X3, ReplaySpeed.X5), ReplaySpeed.NAVIGATION_CHOICES - ReplaySpeed.CHOICES.toSet())
    }

    @Test
    fun `シークで滞在と移動の境目をまたいだときだけ区間が変わったと分かる`() {
        val replay = DayReplay.of(day, ReplaySpeed.X300)!!
        // 家の中で動かしても変わらない
        assertEquals(false, replay.crossesItem(hour, 7 * hour))
        // 家 → 移動
        assertTrue(replay.crossesItem(7 * hour, 8 * hour + 10 * minute))
        // 移動 → カフェ、カフェ → 家（戻る向きも）
        assertTrue(replay.crossesItem(8 * hour + 10 * minute, 9 * hour))
        assertTrue(replay.crossesItem(9 * hour, hour))
        // まだ時刻がない（最初の操作）は返さない
        assertEquals(false, replay.crossesItem(null, hour))
    }
}
