package com.harugon.trode.widget

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VisitSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteSketchTest {

    private fun loc(lat: Double, lon: Double, t: Long = 0L) =
        LocationEntity(fixTime = t, receivedAt = t, savedAt = t, latitude = lat, longitude = lon, accuracy = 5f, provider = "GPS")

    private fun trip(mode: MovementMode, vararg points: Pair<Double, Double>) = TimelineEntry(
        TripSegment(0, 1, mode, points.mapIndexed { i, (lat, lon) -> loc(lat, lon, i.toLong()) }, 1000.0, 1.0, 1.0)
    )

    private fun visit(lat: Double, lon: Double) = TimelineEntry(VisitSegment(0, 1, lat, lon, 30.0, emptyList()))

    @Test
    fun `記録がなければ何も描かない`() {
        assertTrue(RouteSketches.of(emptyList()).isEmpty)
    }

    @Test
    fun `移動は手段ごとの線に、滞在は点になる`() {
        val sketch = RouteSketches.of(
            listOf(
                visit(35.0, 139.0),
                trip(MovementMode.WALKING, 35.0 to 139.0, 35.001 to 139.001),
                trip(MovementMode.VEHICLE, 35.001 to 139.001, 35.01 to 139.02),
                visit(35.01, 139.02)
            )
        )
        assertFalse(sketch.isEmpty)
        assertEquals(listOf(MovementMode.WALKING, MovementMode.VEHICLE), sketch.strokes.map { it.mode })
        assertEquals(2, sketch.stops.size)
    }

    @Test
    fun `点が1つしかない移動は線にしない`() {
        val sketch = RouteSketches.of(listOf(trip(MovementMode.WALKING, 35.0 to 139.0)))
        assertTrue(sketch.strokes.isEmpty())
    }

    @Test
    fun `長い移動は点を間引き、最初と最後は残す`() {
        val points = (0 until 1000).toList()
        val thinned = RouteSketches.thin(points, RouteSketches.MAX_POINTS_PER_STROKE)
        assertEquals(RouteSketches.MAX_POINTS_PER_STROKE, thinned.size)
        assertEquals(0, thinned.first())
        assertEquals(999, thinned.last())
        assertEquals(thinned.sorted(), thinned)
    }

    @Test
    fun `図は余白の内側に、縦横の比を保って収まる`() {
        val sketch = RouteSketches.sample()
        val t = sketch.fit(300f, 150f, 10f)
        val all = sketch.strokes.flatMap { it.points } + sketch.stops
        for (p in all) {
            assertTrue(t.x(p) in 9.99f..290.01f)
            assertTrue(t.y(p) in 9.99f..140.01f)
        }
        // 東へ進むほど右、北へ進むほど上
        val west = all.minBy { it.x }
        val east = all.maxBy { it.x }
        assertTrue(t.x(west) < t.x(east))
        val south = all.minBy { it.y }
        val north = all.maxBy { it.y }
        assertTrue(t.y(north) < t.y(south))
    }

    @Test
    fun `同じ場所にいただけなら、わずかなずれを大きく見せない`() {
        val sketch = RouteSketches.of(listOf(trip(MovementMode.WALKING, 35.0 to 139.0, 35.00001 to 139.00001)))
        val t = sketch.fit(300f, 150f, 10f)
        val (a, b) = sketch.strokes.single().points
        // 0.00001度（約1m）のずれは、幅 130px に対して 2px に満たない
        assertTrue(kotlin.math.abs(t.y(a) - t.y(b)) < 2f)
    }

    @Test
    fun `経路のウィジェットは決まった間隔ごとに描き、強制なら間隔にかかわらず描く`() {
        val schedule = RouteWidgetSchedule(minIntervalMs = 1000L)
        assertTrue(schedule.shouldRender(key = "A", now = 100L, force = false))
        schedule.rendered("A", 100L)
        assertFalse(schedule.shouldRender(key = "A", now = 500L, force = false))
        assertTrue(schedule.shouldRender(key = "A", now = 500L, force = true))
        assertTrue(schedule.shouldRender(key = "A", now = 1100L, force = false))
        // 端末の時計が戻されたときは描く
        assertTrue(schedule.shouldRender(key = "A", now = 50L, force = false))
    }

    @Test
    fun `記録の状態か日付が変わったら、間隔を待たずに描く`() {
        val schedule = RouteWidgetSchedule(minIntervalMs = 10 * 60_000L)
        val day1 = java.time.LocalDate.of(2026, 12, 16)
        val day2 = day1.plusDays(1)
        val recording = com.harugon.trode.service.WidgetRefreshGate.Key(com.harugon.trode.service.RecordingStatus.values().first(), day1)
        val t0 = 1_000_000L
        schedule.rendered(recording, t0)
        // 23:59 に描いたあと、0:00 に日付が変わったら10分待たない
        assertTrue(schedule.shouldRender(recording.copy(day = day2), now = t0 + 60_000L, force = false))
        // 記録の状態が変わったときも待たない
        val other = com.harugon.trode.service.RecordingStatus.values().last()
        assertTrue(schedule.shouldRender(recording.copy(status = other), now = t0 + 60_000L, force = false))
        // 同じ状態・同じ日なら間隔を待つ
        assertFalse(schedule.shouldRender(recording, now = t0 + 60_000L, force = false))
    }

    @Test
    fun `幅が狭いか文字が大きいときは、記録の状態と要約を2段にする`() {
        // 最小の幅（110dp）では2段
        assertTrue(RouteWidgetLayout.stacksHeader(WidgetLayouts.NARROW_WIDTH, fontScale = 1f))
        // 4×2（250dp）なら1段、文字を2倍にすると2段
        assertFalse(RouteWidgetLayout.stacksHeader(WidgetLayouts.WIDE_WIDTH, fontScale = 1f))
        assertTrue(RouteWidgetLayout.stacksHeader(WidgetLayouts.WIDE_WIDTH, fontScale = 2f))
        // 2段にすると1段目の高さが増える
        assertTrue(RouteWidgetLayout.headerHeight(true, 1f) > RouteWidgetLayout.headerHeight(false, 1f))
    }
}
