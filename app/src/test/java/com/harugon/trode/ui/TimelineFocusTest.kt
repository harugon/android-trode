package com.harugon.trode.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 詳細を開いた区間を、作り直したタイムラインから探し直す
 */
class TimelineFocusTest {

    private val minute = 60_000L

    private fun visit(start: Long, end: Long, placeId: Long? = 1) =
        TimelineItem(kind = TimelineItem.Kind.VISIT, startTime = start * minute, endTime = end * minute, placeId = placeId)

    private fun trip(start: Long, end: Long) =
        TimelineItem(kind = TimelineItem.Kind.TRIP, startTime = start * minute, endTime = end * minute)

    private fun gap(start: Long, end: Long) =
        TimelineItem(kind = TimelineItem.Kind.GAP, startTime = start * minute, endTime = end * minute)

    private fun focusOf(item: TimelineItem) = TimelineFocus.of(item)!!

    @Test
    fun `同じ区間がそのまま残っていれば、その区間を選ぶ`() {
        val target = visit(60, 120)
        val items = listOf(trip(120, 140), target, trip(40, 60))
        assertSame(target, focusOf(target).matchIn(items))
    }

    @Test
    fun `再計算で境目がずれても、時間が重なる同じ種類の区間を選ぶ`() {
        val focus = focusOf(visit(60, 120))
        val shifted = visit(55, 118)
        val items = listOf(trip(118, 140), shifted, trip(40, 55))
        assertSame(shifted, focus.matchIn(items))
    }

    @Test
    fun `重なる区間が複数あれば、同じ場所を優先し、そのうえで重なりの長いものを選ぶ`() {
        val focus = TimelineFocus(TimelineItem.Kind.VISIT, 60 * minute, 120 * minute, placeId = 2)
        val other = visit(60, 110, placeId = 1)
        val samePlace = visit(110, 125, placeId = 2)
        assertSame(samePlace, focus.matchIn(listOf(samePlace, other)))

        val noPlace = TimelineFocus(TimelineItem.Kind.VISIT, 60 * minute, 120 * minute)
        assertSame(other, noPlace.matchIn(listOf(samePlace, other)))
    }

    @Test
    fun `種類が違う区間や、重ならない区間は選ばない（削除された・移動に変わった）`() {
        val focus = focusOf(visit(60, 120))
        assertNull(focus.matchIn(listOf(trip(60, 120))))
        assertNull(focus.matchIn(listOf(visit(120, 180), visit(0, 60))))
        assertNull(focus.matchIn(emptyList()))
    }

    @Test
    fun `長さのない進行中の区間は、その時刻を含む区間を同じものとみなす`() {
        val focus = TimelineFocus(TimelineItem.Kind.VISIT, 90 * minute, 90 * minute, placeId = 1)
        val grown = visit(90, 100)
        assertSame(grown, focus.matchIn(listOf(grown)))
    }

    @Test
    fun `見つからないときに一覧を合わせる先は、時刻が最も近い区間（記録なしを含む）`() {
        val focus = focusOf(visit(60, 120))
        val items = listOf(trip(200, 210), gap(125, 150), trip(0, 30))
        assertEquals(gap(125, 150), focus.nearestIn(items))
        assertNull(focus.nearestIn(emptyList()))
    }

    @Test
    fun `画面の状態に保存した文字列から同じ区間に戻せる`() {
        val visit = TimelineFocus(TimelineItem.Kind.VISIT, 1_000L, 2_000L, placeId = 7)
        val trip = TimelineFocus(TimelineItem.Kind.TRIP, 3_000L, 4_000L)
        assertEquals(visit, TimelineFocus.decode(visit.encode()))
        assertEquals(trip, TimelineFocus.decode(trip.encode()))
    }

    @Test
    fun `読めない文字列や記録なしの区間からは戻さない`() {
        assertNull(TimelineFocus.decode(null))
        assertNull(TimelineFocus.decode(""))
        assertNull(TimelineFocus.decode("VISIT|x|2|"))
        assertNull(TimelineFocus.decode("GAP|1|2|"))
        assertNull(TimelineFocus.decode("UNKNOWN|1|2|"))
        assertNull(TimelineFocus.of(gap(0, 10)))
    }

    @Test
    fun `詳細の表示は、読み終える前は読み込み中、読み終えて見つからなければ見つからない`() {
        val target = visit(60, 120)
        val focus = focusOf(target)
        assertEquals(TimelineDetail.Hidden, TimelineDetail.resolve(null, listOf(target), ready = true))
        assertEquals(TimelineDetail.Loading(focus), TimelineDetail.resolve(focus, emptyList(), ready = false))
        assertEquals(TimelineDetail.Shown(focus, target), TimelineDetail.resolve(focus, listOf(target), ready = true))
        assertEquals(TimelineDetail.Missing(focus), TimelineDetail.resolve(focus, listOf(trip(60, 120)), ready = true))
        // 読めなかったときは「見つからない（削除された）」と言わない
        assertEquals(TimelineDetail.Failed(focus), TimelineDetail.resolve(focus, emptyList(), ready = true, failed = true))
        assertEquals(focus, TimelineDetail.Failed(focus).focus)
        assertNull(TimelineDetail.Hidden.focus)
        // 読み込み中でも、すでに見つかれば出す（同じ日の読み直し）
        assertTrue(TimelineDetail.resolve(focus, listOf(target), ready = false) is TimelineDetail.Shown)
    }
}
