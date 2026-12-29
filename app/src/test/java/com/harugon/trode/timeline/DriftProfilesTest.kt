package com.harugon.trode.timeline

import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.StepSampleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.cos

/** 場所ごとの位置のずれの癖 */
class DriftProfilesTest {

    private val minute = 60_000L
    private val day = 24 * 60 * minute
    private val start = 1_700_000_000_000L

    private fun point(time: Long, east: Double, north: Double = 0.0, accuracy: Float = 12f, speed: Float = 0f) = LocationEntity(
        fixTime = time, receivedAt = time, savedAt = time, latitude = 35.0 + north / 111_320.0,
        longitude = 135.0 + east / (111_320.0 * cos(Math.toRadians(35.0))), accuracy = accuracy, speed = speed, provider = LocationEntity.PROVIDER_FUSED
    )

    /** [n] 日目の滞在（東へ 90m ずれた点が [drifted] 個） */
    private fun stay(n: Int, drifted: Int = 6, speed: Float = 0f, steps: StepEvidence? = null): DriftProfiles.Sample {
        val from = start + n * day
        val points = (0 until 30).map { point(from + it * minute, east = if (it < drifted) 90.0 else 5.0, speed = speed) }
        return DriftProfiles.sample(1, from, 35.0, 135.0, points, steps)
    }

    private val learned get() = DriftProfiles.learn(listOf(stay(0), stay(1)))!!

    private fun accuracyOf(p: LocationEntity, steps: StepEvidence? = null, activities: List<ActivityEntity> = emptyList()) =
        learned.soften(listOf(p), steps, activities).single().accuracy!!.toDouble()

    @Test
    fun `いつもずれる方向の点だけ、精度を悪く見積もる`() {
        assertEquals(90.0, accuracyOf(point(start, east = 85.0)), 1.0)
        assertEquals("反対の方向", 12.0, accuracyOf(point(start, east = -85.0)), 0.0)
        assertEquals("中心の近く", 12.0, accuracyOf(point(start, east = 10.0)), 0.0)
        assertEquals("覚えたずれより遠く", 12.0, accuracyOf(point(start, east = 200.0)), 0.0)
        assertEquals("元から精度が悪い", 95.0, accuracyOf(point(start, east = 85.0, accuracy = 95f)), 0.0)
    }

    @Test
    fun `位置と点の数は変えない`() {
        val points = listOf(point(start, 85.0), point(start + minute, 5.0))
        val softened = learned.soften(points, null, emptyList())
        assertEquals(points.map { Triple(it.fixTime, it.latitude, it.longitude) }, softened.map { Triple(it.fixTime, it.latitude, it.longitude) })
    }

    @Test
    fun `1回の滞在だけ・少ない点では覚えない`() {
        assertNull(DriftProfiles.learn(listOf(stay(0, drifted = 20))))
        assertNull(DriftProfiles.learn(listOf(stay(0, drifted = 3), stay(1, drifted = 3))))
        assertNotNull(DriftProfiles.learn(listOf(stay(0), stay(1))))
    }

    private fun walking(from: Long, minutes: Int) = StepEvidence(
        (0..minutes * 6).map { StepSampleEntity(time = from + it * 10_000L, elapsedMs = it * 10_000L + minute, receivedAt = 0, steps = it * 15L, sessionId = 1) },
        recordedBefore = false
    )

    @Test
    fun `歩いていた時間からは覚えない`() {
        assertNull(DriftProfiles.learn(listOf(stay(0, speed = 1.2f), stay(1, speed = 1.2f))))
        val walked = listOf(0, 1).map { stay(it, steps = walking(start + it * day - 2 * minute, 40)) }
        assertNull(DriftProfiles.learn(walked))
    }

    @Test
    fun `歩数か行動認識で動いたと分かる点には使わない`() {
        val p = point(start + 5 * minute, east = 85.0)
        assertEquals("歩数", 12.0, accuracyOf(p, steps = walking(start, 10)), 0.0)
        fun activity(type: String) = ActivityEntity(
            eventId = "e", detectedAt = p.fixTime - 30_000, receivedAt = 0, savedAt = 0, mostType = type, mostConfidence = 90, source = "AR_UPDATES"
        )
        assertEquals("行動認識", 12.0, accuracyOf(p, activities = listOf(activity(ActivityEntity.TYPE_WALKING))), 0.0)
        assertEquals("静止", 90.0, accuracyOf(p, activities = listOf(activity(ActivityEntity.TYPE_STILL))), 1.0)
        assertEquals("歩数がなく、動いている速さ", 12.0, accuracyOf(p.copy(speed = 1.2f)), 0.0)
    }
}
