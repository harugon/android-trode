package com.harugon.trode.analytics

import com.harugon.trode.analytics.AnalyticsEvent.HealthCheck
import com.harugon.trode.analytics.AnalyticsEvent.Reason
import com.harugon.trode.analytics.AnalyticsEvent.Target
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.diagnostics.GapReason
import com.harugon.trode.diagnostics.RecordingGap
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VisitSegment
import com.harugon.trode.ui.navigation.Routes
import com.harugon.trode.ui.navigation.screenOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 前の24時間の、記録の途切れと判定の手直しの数え方 */
class HealthReporterTest {
    private val hour = 3_600_000L
    private val now = 100 * hour
    private val since = now - 24 * hour

    private fun gap(from: Double, hours: Double, reason: GapReason) =
        RecordingGap(since + (from * hour).toLong(), since + ((from + hours) * hour).toLong(), reason)

    @Test
    fun `記録していない日は使っていないと分かる`() {
        assertEquals("not_used", HealthReporter.recording(null, since, now).params["result"])
    }

    @Test
    fun `途切れは時間で数え、止めていた時間と更新は失敗にしない`() {
        val gaps = listOf(
            gap(0.0, 10.0, GapReason.STOPPED),
            gap(11.0, 1.0, GapReason.UPDATED),
            gap(13.0, 0.5, GapReason.CRASH),
            gap(15.0, 2.0, GapReason.KILLED)
        )
        assertEquals(
            HealthCheck(Target.RECORDING, total = 14, failed = 3, reason = Reason.PROCESS_KILLED),
            HealthReporter.recording(gaps, since, now)
        )
        assertEquals(HealthCheck(Target.RECORDING, 24, 0), HealthReporter.recording(emptyList(), since, now))
    }

    @Test
    fun `記録がオンなのに1点も届いていなければ、丸ごと途切れたと数える`() {
        assertEquals(HealthCheck(Target.RECORDING, 24, 24, Reason.UNKNOWN), HealthReporter.silent(null, since, now))
        assertEquals(HealthCheck(Target.RECORDING, 24, 24, Reason.UNKNOWN), HealthReporter.silent(since - 50 * hour, since, now))
        assertEquals(HealthCheck(Target.RECORDING, 5, 5, Reason.UNKNOWN), HealthReporter.silent(now - 5 * hour, since, now))
        // 始めたばかり
        assertEquals("not_used", HealthReporter.silent(now - 60_000, since, now).params["result"])
    }

    @Test
    fun `手直しした移動と、名前の付かなかった滞在を数える`() {
        fun trip(corrected: Boolean, ongoing: Boolean = false) = TimelineEntry(
            TripSegment(since, now, MovementMode.WALKING, emptyList(), 100.0, 1.0, 2.0, isOngoing = ongoing, isCorrected = corrected)
        )
        fun visit(place: PlaceEntity?) = TimelineEntry(VisitSegment(since, now, 0.0, 0.0, 50.0, emptyList()), place)
        val base = PlaceEntity(latitude = 0.0, longitude = 0.0, radiusMeters = 50.0, createdAt = 0, updatedAt = 0)
        val result = HealthReporter.judgements(
            listOf(
                trip(true), trip(false), trip(false, ongoing = true),
                visit(null), visit(base.copy(addressShort = "住所だけ")), visit(base.copy(poiName = "カフェ")),
                visit(base.copy(autoCategory = PlaceEntity.CATEGORY_HOME)), visit(base.copy(name = "いつもの店"))
            )
        )
        assertEquals(listOf(HealthCheck(Target.TRIP_DETECTION, 2, 1), HealthCheck(Target.PLACE_NAME, 5, 2)), result)
    }

    @Test
    fun `画面の名前には座標や番号を入れない`() {
        assertEquals(AnalyticsEvent.Screen.HERE, screenOf(Routes.HERE))
        // 引数の入ったルートは、どの画面とも一致しないので送らない
        assertNull(screenOf(Routes.here(35.0, 139.0)))
        assertNull(screenOf(Routes.place(12)))
    }
}
