package com.harugon.trode.ui.screens

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.theme.LightColorScheme
import com.harugon.trode.ui.theme.activityColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1日のリプレイで、これから進む経路（地図で明るく描く部分）
 */
class ReplayRoutesTest {

    private val colors = activityColors(LightColorScheme, darkTheme = false, harmonize = false)
    private val minute = 60_000L

    private fun point(time: Long, lat: Double) = LocationEntity(
        fixTime = time, receivedAt = time, savedAt = time, latitude = lat, longitude = 139.0, provider = "GPS"
    )

    /** 1分ごとに北へ進む移動 */
    private fun trip(start: Int, end: Int, fromLat: Double, mode: MovementMode = MovementMode.WALKING) = TimelineItem(
        kind = TimelineItem.Kind.TRIP, startTime = start * minute, endTime = end * minute,
        locations = (start..end).map { point(it * minute, fromLat + 0.001 * (it - start)) }, mode = mode
    )

    private val walk = trip(10, 20, 35.0)
    private val ride = trip(30, 40, 35.01, MovementMode.BICYCLE)
    private val routes = ReplayRoutes(listOf(walk, ride), colors)

    @Test
    fun `動き始める前は、すべての移動がこれから進む経路`() {
        val ahead = routes.at(5 * minute)!!
        assertTrue(ahead.aheadCurrent.isEmpty())
        assertEquals(buildMapRoutes(listOf(walk, ride), colors), ahead.aheadLater)
    }

    @Test
    fun `移動の途中は、今いる位置から先と、後の移動`() {
        val ahead = routes.at(15 * minute + 30_000)!!
        val current = ahead.aheadCurrent.single()
        // 今いる位置（15分30秒）から始まり、移動の最後の点で終わる
        assertEquals(35.0055, current.points.first().latitude, 1e-9)
        assertEquals(35.01, current.points.last().latitude, 1e-9)
        assertEquals(6, current.points.size)
        assertEquals(buildMapRoutes(listOf(ride), colors), ahead.aheadLater)
    }

    @Test
    fun `後の移動は、今の移動が変わるまで同じものを使い回す`() {
        val a = routes.at(12 * minute)!!
        val b = routes.at(18 * minute)!!
        assertEquals(a.key, b.key)
        assertSame(a.aheadLater, b.aheadLater)
    }

    @Test
    fun `すべて通り終えたら、これから進む経路はない`() {
        val ahead = routes.at(45 * minute)!!
        assertTrue(ahead.aheadLater.isEmpty())
        assertTrue(ahead.aheadCurrent.isEmpty())
        assertNull(routes.at(null))
    }

    @Test
    fun `位置が取れなかった区間の途中は、残りも破線のまま`() {
        // 5分ごとに点がない（推定の区間）移動
        val sparse = TimelineItem(
            kind = TimelineItem.Kind.TRIP, startTime = 0, endTime = 20 * minute,
            locations = listOf(point(0, 35.0), point(minute, 35.001), point(15 * minute, 35.01), point(16 * minute, 35.011)),
            mode = MovementMode.VEHICLE
        )
        val ahead = ReplayRoutes(listOf(sparse), colors).at(8 * minute)!!
        assertTrue(ahead.aheadCurrent.any { it.isInferred && it.points.size == 2 })
        assertTrue(ahead.aheadCurrent.any { !it.isInferred && it.points.last().latitude == 35.011 })
    }

    @Test
    fun `通った経路は、前の移動と、今の移動の今いる位置まで`() {
        val before = routes.at(5 * minute)!!
        assertTrue(before.passedEarlier.isEmpty())
        assertTrue(before.passedCurrent.isEmpty())

        val mid = routes.at(15 * minute + 30_000)!!
        assertTrue(mid.passedEarlier.isEmpty())
        val passed = mid.passedCurrent.single()
        assertEquals(35.0, passed.points.first().latitude, 1e-9)
        assertEquals(35.0055, passed.points.last().latitude, 1e-9)
        // 通った分とこれから進む分を合わせると、地図の経路の点と、両方に入る今いる位置になる
        assertEquals(
            buildMapRoutes(listOf(walk), colors).single().points.size + 2,
            passed.points.size + mid.aheadCurrent.single().points.size
        )

        val riding = routes.at(35 * minute)!!
        assertEquals(buildMapRoutes(listOf(walk), colors), riding.passedEarlier)
        assertEquals(35.015, riding.passedCurrent.single().points.last().latitude, 1e-9)

        val done = routes.at(45 * minute)!!
        assertEquals(buildMapRoutes(listOf(walk, ride), colors), done.passedEarlier)
    }

    @Test
    fun `位置が取れなかった区間の途中は、通った側も破線`() {
        val sparse = TimelineItem(
            kind = TimelineItem.Kind.TRIP, startTime = 0, endTime = 20 * minute,
            locations = listOf(point(0, 35.0), point(minute, 35.001), point(15 * minute, 35.01), point(16 * minute, 35.011)),
            mode = MovementMode.VEHICLE
        )
        val passed = ReplayRoutes(listOf(sparse), colors).at(8 * minute)!!.passedCurrent
        assertTrue(passed.any { it.isInferred && it.points.size == 2 })
        assertTrue(passed.any { !it.isInferred && it.points.first().latitude == 35.0 })
    }

    @Test
    fun `日付をまたぐ移動は、区間の始めと終わりで切る`() {
        // 0時（ここでは10分）をまたいで、前の日の点（5分〜）と次の日の点（〜25分）も持つ移動。区間は 10〜20分
        val crossing = TimelineItem(
            kind = TimelineItem.Kind.TRIP, startTime = 10 * minute, endTime = 20 * minute,
            locations = (5..25).map { point(it * minute, 35.0 + 0.001 * (it - 5)) }, mode = MovementMode.WALKING
        )
        val replay = ReplayRoutes(listOf(crossing), colors)

        val before = replay.at(8 * minute)!!
        val later = before.aheadLater.single()
        assertEquals(35.005, later.points.first().latitude, 1e-9)
        assertEquals(35.015, later.points.last().latitude, 1e-9)

        // 区間の終わりの少し前でも、通った経路は区間の中まで（日付の外の点まで一気に描かない）
        val nearEnd = replay.at(19 * minute + 30_000)!!
        assertEquals(35.005, nearEnd.passedCurrent.single().points.first().latitude, 1e-9)
        assertEquals(35.0145, nearEnd.passedCurrent.single().points.last().latitude, 1e-9)
        assertEquals(35.015, nearEnd.aheadCurrent.single().points.last().latitude, 1e-9)

        val done = replay.at(20 * minute)!!
        assertTrue(done.aheadCurrent.isEmpty() && done.aheadLater.isEmpty())
        assertEquals(35.015, done.passedEarlier.single().points.last().latitude, 1e-9)
    }

    @Test
    fun `日付をまたぐ移動の境が点の間にあれば、境の時刻の位置で切る`() {
        val crossing = TimelineItem(
            kind = TimelineItem.Kind.TRIP, startTime = 10 * minute + 30_000, endTime = 12 * minute + 30_000,
            locations = (9..14).map { point(it * minute, 35.0 + 0.001 * (it - 9)) }, mode = MovementMode.WALKING
        )
        val route = ReplayRoutes(listOf(crossing), colors).at(0)!!.aheadLater.single()
        assertEquals(listOf(35.0015, 35.002, 35.003, 35.0035), route.points.map { it.latitude }.map { Math.round(it * 1e6) / 1e6 })
    }

    @Test
    fun `同じ時刻なら同じものを返し、時刻が変われば作り直す`() {
        val a = routes.at(15 * minute)!!
        assertSame(a, routes.at(15 * minute))
        val b = routes.at(16 * minute)!!
        assertTrue(a !== b)
        assertSame(b, routes.at(16 * minute))
    }

    @Test
    fun `経路を作り直したら、番号が変わる`() {
        val again = ReplayRoutes(listOf(walk, ride), colors)
        val a = routes.at(15 * minute)!!
        val b = again.at(15 * minute)!!
        assertEquals(a.key, b.key)
        assertTrue(a.generation != b.generation)
    }

    @Test
    fun `長い移動は、今いる位置の近くだけを毎回書き直し、つなげると全体になる`() {
        val long = trip(0, 1_000, 30.0)
        val r = ReplayRoutes(listOf(long, trip(1_100, 1_110, 32.0)), colors)
        val a = r.at(500 * minute + 30_000)!!
        val b = r.at(510 * minute)!!
        // 同じまとまりの中では、遠い部分を書き直さない
        assertEquals(a.key, b.key)
        assertSame(a.aheadLater, b.aheadLater)
        assertSame(a.passedEarlier, b.passedEarlier)
        assertTrue(a.aheadCurrent.single().points.size <= 2 * ReplayRoutes.BLOCK + 1)
        assertTrue(a.passedCurrent.single().points.size <= 2 * ReplayRoutes.BLOCK + 1)
        // 近い部分の終わりと、遠い部分の始めは同じ点
        assertEquals(a.aheadCurrent.single().points.last(), a.aheadLater.first().points.first())
        assertEquals(a.passedEarlier.last().points.last(), a.passedCurrent.single().points.first())
        assertEquals(31.0, a.aheadLater.first().points.last().latitude, 1e-9)
        assertEquals(30.0, a.passedEarlier.first().points.first().latitude, 1e-9)
        assertTrue(r.at(700 * minute)!!.key != a.key)
    }
}
