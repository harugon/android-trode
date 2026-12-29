package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.PressureSampleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.pow
import kotlin.math.sin

/**
 * 移動の点の高さに、海面からの高さを選ぶ決まりを確かめる
 */
class TrackAltitudesTest {

    private fun point(altitude: Double?, msl: Double? = null) = LocationEntity(
        fixTime = 0,
        receivedAt = 0,
        savedAt = 0,
        latitude = 35.68,
        longitude = 139.76,
        altitude = altitude,
        mslAltitude = msl,
        provider = LocationEntity.PROVIDER_FUSED
    )

    @Test
    fun `海面からの高さがあればそれを使う`() {
        assertEquals(listOf(40.0, 41.0), TrackAltitudes.of(listOf(point(77.0, 40.0), point(78.0, 41.0))))
    }

    @Test
    fun `海面からの高さのない点は、同じ移動の差の中央値を引く`() {
        val points = listOf(
            point(80.0),
            point(77.0, 40.0),
            point(78.0, 41.5),
            point(79.0, 42.0),
            point(null)
        )

        // 差は 37・36.5・37 で、中央値は 37
        assertEquals(listOf(43.0, 40.0, 41.5, 42.0, null), TrackAltitudes.of(points))
    }

    @Test
    fun `両方の分かる点がなければ、楕円体からの高さをそのまま使う`() {
        assertEquals(listOf(80.0, null), TrackAltitudes.of(listOf(point(80.0), point(null))))
    }

    @Test
    fun `高度がなく海面からの高さだけの点も使う`() {
        assertEquals(listOf(12.0), TrackAltitudes.of(listOf(point(null, 12.0))))
    }

    // ── 気圧も使った高さ ──

    private val start = 1_700_000_000_000L

    private fun hPa(height: Double) = (1013.25 * (1 - height / 44_330.0).pow(5.255)).toFloat()

    /** 5秒ごとの点（[height] は秒 → 高さ） */
    private fun track(seconds: Int, height: (Int) -> Double?) = (0..seconds step 5).map { t ->
        LocationEntity(
            fixTime = start + t * 1000L, receivedAt = 0, savedAt = 0, latitude = 35.0, longitude = 139.0,
            accuracy = 5f, mslAltitude = height(t), provider = "GPS"
        )
    }

    /** 10秒ごとの気圧（[height] は秒 → 気圧の表す高さ） */
    private fun pressure(seconds: Int, session: (Int) -> Long = { 1L }, height: (Int) -> Double) = (-60..seconds + 60 step 10).map { t ->
        PressureSampleEntity(time = start + t * 1000L, elapsedMs = 0, receivedAt = 0, pressure = hPa(height(t)), sampleCount = 10, sessionId = session(t))
    }

    /** GPS の揺れ（±[size]m。平均は 0） */
    private fun noise(t: Int, size: Double) = size * sin(t * 0.7)

    @Test
    fun `気圧があれば、GPS の揺れをならし、天気による気圧のずれは GPS に合わせる`() {
        // 60分で 0 → 300m の坂。GPS は ±4m 揺れ、気圧の高さは全体が 80m ずれ、1時間に 8m ずつ動く
        fun hill(t: Int) = 300.0 * t / 3600
        val heights = TrackAltitudes.withPressure(track(3600) { hill(it) + noise(it, 4.0) }, pressure(3600) { hill(it) + 80 + 8.0 * it / 3600 })!!
        heights.forEachIndexed { i, h -> assertEquals(hill(i * 5), h!!, 1.0) }
    }

    @Test
    fun `気圧の記録がない・途中で途切れた・登録が変わった移動では、気圧を使わない`() {
        val points = track(1200) { 50.0 }
        assertNull(TrackAltitudes.withPressure(points, emptyList()))
        assertNull(TrackAltitudes.withPressure(points, pressure(1200) { 50.0 }.filter { it.time < start + 300_000L || it.time > start + 900_000L }))
        assertNull(TrackAltitudes.withPressure(points, pressure(1200, session = { if (it < 600) 1L else 2L }) { 50.0 }))
        assertNull(TrackAltitudes.withPressure(emptyList(), pressure(60) { 50.0 }))
    }

    @Test
    fun `気圧を調整した客室では、気圧が高さを表さないので使わない`() {
        // 20分で 9000m まで上がるが、客室の気圧は 1800m までしか下がらない
        assertNull(TrackAltitudes.withPressure(track(1200) { 9000.0 * it / 1200 }, pressure(1200) { 1800.0 * it / 1200 }))
        // 短い上り下りに、客室の気圧がついてこない
        assertNull(TrackAltitudes.withPressure(track(1200) { 60 * sin(it / 30.0) }, pressure(1200) { 0.0 }))
    }

    @Test
    fun `高度のない点は、気圧があっても高さを作らない`() {
        val heights = TrackAltitudes.withPressure(track(600) { if (it == 300) null else 20.0 }, pressure(600) { 20.0 })!!
        assertNull(heights[60])
        assertEquals(20.0, heights[59]!!, 0.1)
    }

    @Test
    fun `累積の上り下りは、10m 以上続けて上った・下ったところだけを数える`() {
        assertEquals(TrackAltitudes.Climb(0.0, 0.0), TrackAltitudes.climb(emptyList()))
        // 平らな道の揺れは、いくら続いても数えない
        assertEquals(TrackAltitudes.Climb(0.0, 0.0), TrackAltitudes.climb((0..1000).map { noise(it, 4.9) }))
        // 途中の小さな上下は、大きな上りの一部とみなす
        assertEquals(TrackAltitudes.Climb(100.0, 0.0), TrackAltitudes.climb(listOf(0.0, 40.0, 32.0, 100.0)))
        // 上って、下って、また上る
        assertEquals(TrackAltitudes.Climb(130.0, 80.0), TrackAltitudes.climb(listOf(5.0, 0.0, 50.0, 100.0, 60.0, 20.0, 25.0, 50.0)))
        // 下りから始まる
        assertEquals(TrackAltitudes.Climb(0.0, 90.0), TrackAltitudes.climb(listOf(100.0, 95.0, 102.0, 12.0)))
    }
}
