package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.VisitCorrectionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.random.Random

/**
 * 滞在の修正を何度も重ねたときの回帰テスト
 *
 * 画面（MainViewModel）と同じ手順で修正を作り、保存（TimelineMaterializer.correctVisits）と同じく
 * 重なる修正を範囲の外に切り詰めて（EditHistory.trimOutside）積み重ねる。乱数で操作の順番を変え、
 * 1回ごとに次のことを確かめる:
 * - 区間が時刻順で重ならず、切れ目が1分以内で、1日の最初から最後までを覆う
 * - 位置の点がある滞在は、中心が NaN にならない
 * - 今いる滞在（進行中）は、どう直しても最後に進行中の滞在として残る
 * - 直した操作の結果（分けた・時刻を直した・つなげた滞在）が、そのとおりの範囲で出る
 * - 保存している修正は、どれもタイムラインに直した滞在として出る
 * - 新しい方からすべて取り消すと、判定のままのタイムラインに戻る
 */
class VisitCorrectionsRegressionTest {

    private val minute = 60_000L

    /** 終わった日の範囲の終わり（判定の最後の区間の終わりと同じ） */
    private val PAST_END = 1439 * minute

    private fun points(startMin: Long, endMin: Long, lat: Double) = (startMin..endMin).map { m ->
        val t = m * minute
        LocationEntity(fixTime = t, receivedAt = t, savedAt = t, latitude = lat, longitude = 139.0, accuracy = 10f, provider = "GPS")
    }

    private fun visit(startMin: Long, endMin: Long, lat: Double, ongoing: Boolean = false) =
        VisitSegment(startMin * minute, endMin * minute, lat, 139.0, 30.0, points(startMin, endMin, lat), isOngoing = ongoing)

    private fun trip(startMin: Long, endMin: Long, fromLat: Double, toLat: Double, ongoing: Boolean = false) = TripSegment(
        startTime = startMin * minute,
        endTime = endMin * minute,
        mode = MovementMode.WALKING,
        points = (startMin..endMin).map { m ->
            val t = m * minute
            val lat = fromLat + (toLat - fromLat) * (m - startMin) / (endMin - startMin)
            LocationEntity(fixTime = t, receivedAt = t, savedAt = t, latitude = lat, longitude = 139.0, provider = "GPS")
        },
        distanceMeters = 1000.0,
        medianSpeedMps = 1.0,
        maxSpeedMps = 1.5,
        isOngoing = ongoing
    )

    private val home = 35.70
    private val cafe = 35.71
    private val shop = 35.72
    private val office = 35.73

    /** 終わった日（最後の滞在は0時まで。日の範囲の終わり [PAST_END] と同じ時刻で終わる） */
    private val pastDay = listOf(
        visit(0, 420, home), trip(420, 450, home, cafe), visit(450, 600, cafe), trip(600, 620, cafe, shop),
        visit(620, 700, shop), trip(700, 730, shop, home), visit(730, 1439, home)
    )

    /** 今日（今は 15:00。オフィスに滞在中） */
    private val today = listOf(
        visit(0, 420, home), trip(420, 450, home, cafe), visit(450, 600, cafe), trip(600, 620, cafe, office),
        visit(620, 900, office, ongoing = true)
    )

    // ============================================================
    // 画面と同じ手順で修正を作る
    // ============================================================

    private class Editor(val engine: List<TimelineSegment>, val rangeEnd: Long) {
        val corrections = mutableListOf<VisitCorrectionEntity>()
        private var nextId = 1L

        /** 1回の編集で消した修正と加えた修正（取り消しに使う） */
        data class Edit(val removed: List<VisitCorrectionEntity>, val addedIds: List<Long>, val label: String)

        val edits = mutableListOf<Edit>()

        fun view(): List<TimelineSegment> = VisitCorrections.apply(engine, corrections, 0, rangeEnd)

        fun visits() = view().filterIsInstance<VisitSegment>()

        /** TimelineMaterializer.correctVisits と同じく、重なる修正を範囲の外に切り詰めて加える */
        fun commit(range: TimeRange, add: List<VisitCorrectionEntity>, label: String) {
            val existing = corrections.filter { it.startTime < range.end && it.endTime > range.start }
            val (removed, kept) = EditHistory.trimOutside(existing, range)
            corrections.removeAll { c -> removed.any { it.correctionId == c.correctionId } }
            val added = (kept + add).map { it.copy(correctionId = nextId++) }
            corrections += added
            edits += Edit(removed, added.map { it.correctionId }, label)
        }

        fun undoLast() {
            val edit = edits.removeAt(edits.lastIndex)
            corrections.removeAll { it.correctionId in edit.addedIds }
            corrections += edit.removed
        }

        private fun c(start: Long, end: Long, openEnd: Boolean = false) =
            VisitCorrectionEntity(startTime = start, endTime = end, openEnd = openEnd, createdAt = 0)

        // MainViewModel.splitVisit
        fun split(v: VisitSegment, at: Long) = commit(
            TimeRange(v.startTime, v.endTime),
            listOf(c(v.startTime, at), c(at, v.endTime, openEnd = v.isOngoing)),
            "split ${v.startTime / 60_000}-${v.endTime / 60_000} at ${at / 60_000}"
        )

        // MainViewModel.retimeVisit（進行中の滞在は到着だけ）
        fun retime(v: VisitSegment, start: Long, end: Long) {
            val e = if (v.isOngoing) v.endTime else end
            commit(
                TimeRange(minOf(start, v.startTime), maxOf(e, v.endTime)),
                listOf(c(start, e, openEnd = v.isOngoing)),
                "retime ${v.startTime / 60_000}-${v.endTime / 60_000} to ${start / 60_000}-${e / 60_000}"
            )
        }

        // MainViewModel.joinVisits
        fun join(first: VisitSegment, second: VisitSegment) = commit(
            TimeRange(first.startTime, second.endTime),
            listOf(c(first.startTime, second.endTime, openEnd = second.isOngoing)),
            "join ${first.startTime / 60_000}-${second.endTime / 60_000}"
        )

        // MainViewModel.resetVisit
        fun reset(v: VisitSegment) = commit(TimeRange(v.startTime, v.endTime), emptyList(), "reset ${v.startTime / 60_000}")
    }

    // ============================================================
    // 不変条件
    // ============================================================

    private fun shape(segments: List<TimelineSegment>) = segments.joinToString(" ") {
        val kind = when (it) {
            is VisitSegment -> if (it.isCorrected) "V*" else "V"
            is TripSegment -> "T"
            is GapSegment -> "G"
        }
        "$kind${it.startTime / minute}-${it.endTime / minute}${if (it is VisitSegment && it.isOngoing) "…" else ""}"
    }

    private fun checkInvariants(editor: Editor, history: String) {
        val view = editor.view()
        val context = "\n操作: $history\n結果: ${shape(view)}"
        if (view.isEmpty()) fail("区間がない$context")
        assertEquals("1日の最初から始まる$context", editor.engine.first().startTime, view.first().startTime)
        assertEquals("1日の最後まで覆う$context", editor.engine.last().endTime, view.last().endTime)
        view.zipWithNext().forEach { (a, b) ->
            assertTrue("時刻順で重ならない$context", a.endTime <= b.startTime)
            assertTrue("切れ目は1分以内$context", b.startTime - a.endTime <= VisitCorrections.MIN_FRAGMENT_MS)
        }
        view.forEach { s ->
            assertTrue("長さのない区間がない$context", s.endTime > s.startTime)
            if (s is VisitSegment) assertFalse("滞在の中心が NaN にならない$context", s.latitude.isNaN() || s.longitude.isNaN())
        }
        val engineLast = editor.engine.last()
        if (engineLast is VisitSegment && engineLast.isOngoing) {
            val last = view.last()
            assertTrue("今いる滞在は進行中の滞在として残る$context", last is VisitSegment && last.isOngoing)
        }
        // 保存している修正は、どれもその範囲の直した滞在として出る（日の範囲で切り詰め・重なりは先の修正を優先）
        var lastEnd = Long.MIN_VALUE
        editor.corrections.sortedBy { it.startTime }.forEach { c ->
            val start = maxOf(c.startTime, lastEnd)
            val end = minOf(c.endTime, editor.rangeEnd)
            if (end - start < VisitCorrections.MIN_FRAGMENT_MS) return@forEach
            assertTrue(
                "修正 ${c.startTime / minute}-${c.endTime / minute} が直した滞在として出る$context",
                view.any { it is VisitSegment && it.isCorrected && it.startTime == start && it.endTime >= end }
            )
            lastEnd = end
        }
    }

    private fun assertVisit(editor: Editor, start: Long, end: Long, history: String) {
        val view = editor.view()
        assertTrue(
            "滞在 ${start / minute}-${end / minute} がある\n操作: $history\n結果: ${shape(view)}",
            view.any { it is VisitSegment && it.startTime == start && it.endTime == end }
        )
    }

    // ============================================================
    // 決まった手順
    // ============================================================

    @Test
    fun `同じ滞在を2回分けると3つになり、取り消すと順に戻る`() {
        val e = Editor(pastDay, PAST_END)
        val cafeVisit = e.visits()[1]
        e.split(cafeVisit, 500 * minute)
        e.split(e.visits().first { it.startTime == 500 * minute }, 560 * minute)
        assertEquals(
            "V0-420 T420-450 V*450-500 V*500-560 V*560-600 T600-620 V620-700 T700-730 V730-1439",
            shape(e.view())
        )
        e.undoLast()
        assertEquals("V0-420 T420-450 V*450-500 V*500-600 T600-620 V620-700 T700-730 V730-1439", shape(e.view()))
        e.undoLast()
        assertEquals(pastDay, e.view())
    }

    @Test
    fun `分けてからつなげ直すと、1つの直した滞在になる`() {
        val e = Editor(pastDay, PAST_END)
        e.split(e.visits()[1], 520 * minute)
        val (a, b) = e.visits().let { it[1] to it[2] }
        e.join(a, b)
        assertEquals("V0-420 T420-450 V*450-600 T600-620 V620-700 T700-730 V730-1439", shape(e.view()))
        assertEquals("修正は1つにまとまる", 1, e.corrections.size)
    }

    @Test
    fun `今いる滞在を分けた後半の到着を直しても、進行中のまま`() {
        val e = Editor(today, 900 * minute)
        e.split(e.visits().last(), 850 * minute)
        e.retime(e.visits().last(), 860 * minute, 900 * minute)
        assertVisit(e, 860 * minute, 900 * minute, "split→retime")
        val last = e.view().last() as VisitSegment
        assertTrue(last.isOngoing)
    }

    @Test
    fun `前の滞在の終わりを今いる滞在の大半まで延ばしても、今いる滞在は記録なしにならない`() {
        val e = Editor(today, 900 * minute)
        // カフェに 13:20 までいたことにする（オフィスの滞在 10:20〜15:00 の大半を覆う）
        e.retime(e.visits()[1], 450 * minute, 800 * minute)
        val last = e.view().last()
        assertTrue("最後はオフィスの滞在（進行中）: ${shape(e.view())}", last is VisitSegment && last.isOngoing)
        assertEquals(office, (last as VisitSegment).latitude, 1e-9)
    }

    @Test
    fun `移動を挟む3つの滞在を、前からつなげても後ろからつなげても同じになる`() {
        val forward = Editor(pastDay, PAST_END).apply {
            join(visits()[1], visits()[2])
            join(visits()[1], visits()[2])
        }
        val backward = Editor(pastDay, PAST_END).apply {
            join(visits()[2], visits()[3])
            join(visits()[1], visits()[2])
        }
        assertEquals(shape(forward.view()), shape(backward.view()))
        assertVisit(forward, 450 * minute, 1439 * minute, "join×2")
    }

    // ============================================================
    // 乱数で操作を重ねる
    // ============================================================

    @Test
    fun `終わった日に操作を重ねても壊れず、すべて取り消すと元に戻る`() = fuzz(pastDay, PAST_END, seed = 1)

    @Test
    fun `今日（滞在中）に操作を重ねても壊れず、すべて取り消すと元に戻る`() = fuzz(today, 900 * minute, seed = 2)

    private fun fuzz(engine: List<TimelineSegment>, rangeEnd: Long, seed: Int) {
        val random = Random(seed)
        repeat(300) { run ->
            val e = Editor(engine, rangeEnd)
            val history = mutableListOf<String>()
            repeat(8) {
                val visits = e.visits().filter { it.endTime - it.startTime >= 4 * minute }
                if (visits.isEmpty()) return@repeat
                val v = visits[random.nextInt(visits.size)]
                val index = e.visits().indexOf(v)
                val durationMin = (v.endTime - v.startTime) / minute
                when (random.nextInt(5)) {
                    0 -> {
                        val at = v.startTime + (1 + random.nextLong(durationMin - 1)) * minute
                        e.split(v, at)
                        assertVisit(e, v.startTime, at, (history + "split").joinToString(" → "))
                    }
                    1 -> {
                        val start = (v.startTime + random.nextLong(-30, minOf(30, durationMin / 2)) * minute).coerceAtLeast(0)
                        val end = (v.endTime + random.nextLong(-minOf(30, durationMin / 2), 30) * minute).coerceAtMost(rangeEnd)
                        if (end - start < 2 * minute) return@repeat
                        e.retime(v, start, end)
                        assertVisit(e, start, if (v.isOngoing) v.endTime else end, (history + "retime").joinToString(" → "))
                    }
                    2 -> {
                        val next = e.visits().getOrNull(index + 1) ?: return@repeat
                        e.join(v, next)
                        assertVisit(e, v.startTime, next.endTime, (history + "join").joinToString(" → "))
                    }
                    3 -> if (v.isCorrected) e.reset(v) else return@repeat
                    4 -> {
                        if (e.edits.isEmpty()) return@repeat
                        e.undoLast()
                        history += "undo"
                        checkInvariants(e, "run=$run " + history.joinToString(" → "))
                        return@repeat
                    }
                }
                history += e.edits.last().label
                checkInvariants(e, "run=$run " + history.joinToString(" → "))
            }
            while (e.edits.isNotEmpty()) e.undoLast()
            assertEquals("run=$run すべて取り消すと判定のまま: ${history.joinToString(" → ")}", engine, e.view())
        }
    }
}
