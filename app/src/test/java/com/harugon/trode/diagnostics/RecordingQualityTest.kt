package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.QualityFix
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import com.harugon.trode.timeline.*
import org.junit.Assert.*
import org.junit.Test

class RecordingQualityTest {
    private val minute = 60_000L
    private val end = 5 * minute
    private val trip = TripSegment(0, end, MovementMode.VEHICLE, emptyList(), 450.0, 1.5, 2.0)
    private val steps = DaySteps(listOf(StepInterval(0, end, 450, StepInterval.Kind.COUNTED)), emptyList())
    private val visit = VisitSegment(0, end, 35.0, 139.0, 80.0, (0..5).map {
        LocationEntity(fixTime = it * minute, receivedAt = 0, savedAt = 0, latitude = 35.0 + it * 0.0002,
            longitude = 139.0, accuracy = 10f, provider = "GPS")
    })

    private fun check(segment: TimelineSegment, samples: DaySteps = steps) = RecordingQuality.check(
        listOf(TimelineEntry(segment)), emptyList(), samples, emptyList(), emptyList()
    )

    @Test
    fun 低速で歩数が多い乗り物を候補にし修正済みと推定と歩数不足を除く() {
        assertEquals(QualityKind.MODE, check(trip).single().kind)
        assertTrue(check(trip.copy(mode = MovementMode.WALKING)).isEmpty())
        assertTrue(check(trip.copy(isCorrected = true)).isEmpty())
        assertTrue(check(trip.copy(inference = TripInference.UNDERGROUND)).isEmpty())
        assertTrue(check(trip.copy(medianSpeedMps = 10.0)).isEmpty())
        assertTrue(check(trip, DaySteps.NONE).isEmpty())
        assertTrue(check(trip, steps.copy(uncounted = listOf(UncountedSpan(minute, 2 * minute)))).isEmpty())
        val corrected = VehicleKindCorrectionEntity(startTime = 0, endTime = end, kind = VehicleKind.TRAIN.name, createdAt = 0)
        assertTrue(RecordingQuality.check(listOf(TimelineEntry(trip)), emptyList(), steps, emptyList(), listOf(corrected)).isEmpty())
    }

    @Test
    fun 滞在中に歩行と位置変化の両方があるときだけ候補にする() {
        assertEquals(QualityKind.VISIT, check(visit).single().kind)
        assertTrue(check(visit.copy(isCorrected = true)).isEmpty())
        assertTrue(check(visit.copy(points = visit.points.map { it.copy(latitude = 35.0) })).isEmpty())
        assertTrue(check(visit, steps.copy(intervals = listOf(StepInterval(0, 2 * minute, 450, StepInterval.Kind.COUNTED)))).isEmpty())
    }

    @Test
    fun 単発の却下と測位の空白を飛ばして連続した精度低下と位置の飛びだけまとめる() {
        val poor = "POOR_ACCURACY"
        val fixes = listOf(poor, null, poor, poor, poor, poor, "WARP", "WARP", null, "WARP")
            .mapIndexed { i, reason -> QualityFix(i * minute, reason) } + QualityFix(20 * minute, "WARP")
        val issues = RecordingQuality.fixIssues(fixes)
        assertEquals(listOf(QualityKind.ACCURACY, QualityKind.JUMP), issues.map { it.kind })
        assertEquals(2 * minute, issues.first().start)
        assertEquals(5 * minute, issues.first().end)
        assertTrue(RecordingQuality.check(listOf(TimelineEntry(visit.copy(isCorrected = true))), emptyList(),
            steps, issues, emptyList()).none { it.kind == QualityKind.ACCURACY })
    }

    @Test
    fun 自分で停止した時間と更新を除いて問題のある途切れだけを出す() {
        val gaps = listOf(GapReason.STOPPED, GapReason.UPDATED, GapReason.CRASH).mapIndexed { i, reason ->
            RecordingGap(i * 60 * minute, (i + 1) * 60 * minute, reason)
        }
        val issues = RecordingQuality.check(listOf(TimelineEntry(trip)), gaps, steps, emptyList(), emptyList())
        assertEquals(GapReason.CRASH.label, issues.single().reason)
    }
}
