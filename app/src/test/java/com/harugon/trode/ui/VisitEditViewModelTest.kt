package com.harugon.trode.ui

import androidx.lifecycle.viewModelScope
import com.harugon.trode.data.local.EditHistoryEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.diagnostics.QualityKind
import com.harugon.trode.timeline.CommuteFixture
import com.harugon.trode.timeline.VisitEdits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 滞在の編集画面の保存が、1件の編集として残り、取り消せて、古い内容で上書きしないこと */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class VisitEditViewModelTest {
    private lateinit var f: CommuteFixture
    private lateinit var model: MainViewModel
    private val notices = Channel<EditNotice>(Channel.UNLIMITED)

    @Before
    fun setUp() = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        f = CommuteFixture()
        f.recordTrack(day = 10)
        Unit
    }

    /** 10日のタイムラインを開く */
    private fun open() {
        model = f.mainViewModel(day = 10)
        f.scope.launch { model.timelineItems.collect {} }
        f.scope.launch { model.itemChecks.collect {} }
        f.scope.launch(Dispatchers.Unconfined) { model.notices.collect { notices.send(it) } }
    }

    @After
    fun tearDown() {
        runBlocking { model.viewModelScope.coroutineContext.job.cancelAndJoin() }
        f.close()
        Dispatchers.resetMain()
    }

    private suspend fun items(fits: (List<TimelineItem>) -> Boolean) = checkNotNull(withTimeoutOrNull(20_000) { model.timelineItems.first(fits) }) {
        "一覧が期待どおりにならない: ${model.timelineItems.value.map { listOf(it.kind, java.util.Date(it.startTime), java.util.Date(it.endTime), it.placeId) }}"
    }.sortedBy { it.startTime }

    /** 朝の移動のあとの滞在（8:20 から日の終わりまで） */
    private suspend fun afternoon() = items { it.size == 3 }.last()

    private suspend fun saved(): VisitSave = withTimeout(20_000) { model.visitSave.first { it != VisitSave.Idle && it != VisitSave.Saving } }

    private suspend fun notice() = withTimeout(20_000) { notices.receive() }

    private suspend fun edits(): List<EditHistoryEntity> = f.db.editHistoryDao().getActiveAfter(0)

    private suspend fun corrections() = f.db.timelineSnapshotDao().getVisitCorrections(f.at(f.date(10), 0), f.at(f.date(11), 0))

    @Test
    fun `分割は1件の編集で、後半の滞在先を選び終えるまでお知らせを待ち、1操作で元に戻せる`() = runBlocking<Unit> {
        open()
        val visit = afternoon()
        val at = f.at(f.date(10), 14)
        model.splitVisit(visit, at, chooseSecond = true)
        assertEquals(VisitSave.Saved(at), saved())
        val second = items { all -> all.any { it.startTime == at } }.last()
        assertEquals(second, model.awaitVisitAt(at))
        assertEquals(visit.endTime, second.endTime)
        assertEquals(1, edits().size)
        model.leaveVisitEdit(finished = false)
        assertTrue("続きの画面に隠れるうちは出さない", notices.tryReceive().isFailure)

        model.leaveVisitEdit(finished = true)
        val notice = notice()
        assertEquals("滞在を2件に分割しました" to "元に戻す", notice.message to notice.actionLabel)
        notice.perform(model::undo)
        val undone = items { all -> all.none { it.startTime == at } }.last()
        assertEquals("分ける前と同じ1件に戻る", visit.endTime to visit.placeId, undone.endTime to undone.placeId)
        assertEquals(visit.startTime.toDouble(), undone.startTime.toDouble(), 5 * 60_000.0)
        assertTrue(corrections().isEmpty())
    }

    @Test
    fun `変えていない時刻は編集を残さず、開いている間に変わった滞在は上書きせずに読み直す`() = runBlocking<Unit> {
        open()
        val visit = afternoon()
        model.retimeVisit(visit, visit.startTime, visit.endTime)
        assertTrue(saved() is VisitSave.Failed)
        assertTrue(edits().isEmpty() && corrections().isEmpty())
        model.leaveVisitEdit(finished = true)

        val later = visit.startTime + 10 * 60_000
        model.retimeVisit(visit, later, visit.endTime)
        assertEquals(VisitSave.Saved(), saved())
        assertEquals("滞在の時刻を変更しました", notice().message)
        items { all -> all.any { it.startTime == later } }
        model.leaveVisitEdit(finished = true)

        // 前に開いた画面のまま、古い時刻をもとに保存しようとした
        model.retimeVisit(visit, visit.startTime + 20 * 60_000, visit.endTime)
        assertEquals(VisitSave.Stale, saved())
        assertEquals(1, edits().size)
        assertEquals(later, model.reloadVisit(visit)?.startTime)
    }

    @Test
    fun `結合は間の移動も1件の滞在にし、続けて押しても1回だけ保存して、元に戻せる`() = runBlocking<Unit> {
        open()
        val visit = afternoon()
        val (previous, next) = model.joinableParts(visit)
        assertEquals(listOf(TimelineItem.Kind.VISIT, TimelineItem.Kind.TRIP, TimelineItem.Kind.VISIT), previous.map { it.kind })
        assertTrue(next.isEmpty())
        repeat(2) { model.joinVisits(previous, previous.first()) }
        assertEquals(VisitSave.Saved(), saved())
        val joined = items { it.size == 1 }.single()
        assertEquals(listOf(previous.first().startTime, visit.endTime, 1L), listOf(joined.startTime, joined.endTime, joined.placeId))
        assertEquals(1, edits().size)
        notice().perform(model::undo)
        assertEquals(listOf<Long?>(1, 2), items { it.size == 3 }.filter { it.isVisit }.map { it.placeId })
        assertTrue(corrections().isEmpty())
    }

    @Test
    fun `見通しは保存せずに計算し、置ける範囲は表示中の日の中にする`() = runBlocking<Unit> {
        open()
        val visit = afternoon()
        val later = visit.startTime + 30 * 60_000
        val shown = model.visitPreview()(VisitEdits.retime(visit.span, later, visit.endTime)!!)
        assertTrue("$shown", shown!!.any { it.isVisit && it.startTime == later && it.endTime == visit.endTime })
        assertTrue(edits().isEmpty() && corrections().isEmpty())
        assertEquals(f.at(f.date(10), 0) to visit.endTime, model.retimeRange().let { it.start to it.end })
        assertEquals(3, model.timelineItems.value.size)
    }

    @Test
    fun `まだ確かめていない区間に確認を付け、保留にすると外れ、元に戻すとまた出る`() = runBlocking<Unit> {
        // 着いた場所（2）のすぐ隣にもう1つの場所があり、朝の移動は電車か車か決めきれなかった
        f.db.placeDao().insertPlace(PlaceEntity(placeId = 3, latitude = 35.2001, longitude = 139.0, radiusMeters = 50.0, name = "隣の店", createdAt = 0, updatedAt = 0))
        f.db.tripRouteDao().insert(f.route(10, null).copy(evidence = "samples=30;rail=0.5;railOnly=0.1;road=0.9;stops=2;stationStops=1;offStationStops=1;stations=2"))
        open()
        val visit = afternoon()
        val place = TimelineItem.Kind.VISIT to visit.startTime
        suspend fun checks(fits: (Map<Pair<TimelineItem.Kind, Long>, QualityKind>) -> Boolean) = withTimeout(20_000) { model.itemChecks.first(fits) }
        val both = checks { it.size == 2 }
        assertEquals(mapOf(place to QualityKind.PLACE, (TimelineItem.Kind.TRIP to f.morning(10)) to QualityKind.VEHICLE), both)
        assertTrue(model.isPlaceAsked(visit))
        model.holdPlace(visit)
        assertEquals(VisitSave.Saved(), saved())
        assertNull(checks { place !in it }[place])
        assertTrue("保留は編集に残さない", edits().isEmpty())
        val notice = notice()
        assertEquals("元に戻す", notice.actionLabel)
        notice.perform(model::undo)
        checks { place in it }

        model.leaveVisitEdit(finished = true)
        model.confirmPlace(visit)
        assertEquals(VisitSave.Saved(), saved())
        checks { place !in it }
        assertEquals(listOf("VISIT" to visit.placeId), f.db.confirmationDao().getBetween(visit.startTime, visit.endTime).map { it.target to it.placeId })
    }
}
