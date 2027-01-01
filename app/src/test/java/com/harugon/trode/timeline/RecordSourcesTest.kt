package com.harugon.trode.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 統計で、Trode の記録と取り込んだ記録を足し合わせないこと */
class RecordSourcesTest {
    private val d1 = LocalDate.of(2026, 12, 1)
    private val trip = listOf(TimelineEntry(TripSegment(0, 1, MovementMode.WALKING, emptyList(), 1000.0, 1.0, 1.0)))
    private val gap = listOf(TimelineEntry(GapSegment(0, 1)))

    @Test
    fun `両方あれば選んだ方だけを残し、もう片方の日は日付を残して空にする`() {
        val days = listOf(d1 to trip, d1.plusDays(1) to trip, d1.plusDays(2) to trip)
        val imported = setOf(d1, d1.plusDays(1))

        val trode = RecordSources.pick(days, imported, RecordSource.TRODE)
        assertEquals(RecordSource.TRODE, trode.source)
        assertEquals(2, trode.otherDays)
        assertEquals(days.map { it.first }, trode.days.map { it.first })
        assertEquals(listOf(0, 0, 1), trode.days.map { it.second.size })

        val google = RecordSources.pick(days, imported, RecordSource.GOOGLE_TIMELINE)
        assertEquals(RecordSource.GOOGLE_TIMELINE, google.source)
        assertEquals(1, google.otherDays)
        assertEquals(listOf(1, 1, 0), google.days.map { it.second.size })
    }

    @Test
    fun `片方しかなければ、選んだ方でなくても、ある方を出す`() {
        // 2日目は記録なしだけなので、Trode の記録がある日とは数えない
        val onlyGoogle = RecordSources.pick(listOf(d1 to trip, d1.plusDays(1) to gap), setOf(d1), RecordSource.TRODE)
        assertEquals(RecordSource.GOOGLE_TIMELINE, onlyGoogle.source)
        assertEquals(0, onlyGoogle.otherDays)

        val onlyTrode = RecordSources.pick(listOf(d1 to trip), emptySet(), RecordSource.GOOGLE_TIMELINE)
        assertEquals(RecordSource.TRODE, onlyTrode.source)
        assertEquals(listOf(d1 to trip), onlyTrode.days)
    }

    @Test
    fun `記録がなければ、Trode の空の期間として扱う`() {
        val empty = RecordSources.pick(listOf(d1 to emptyList()), emptySet(), RecordSource.GOOGLE_TIMELINE)
        assertEquals(RecordSource.TRODE, empty.source)
        assertTrue(empty.days.single().second.isEmpty())
    }
}
