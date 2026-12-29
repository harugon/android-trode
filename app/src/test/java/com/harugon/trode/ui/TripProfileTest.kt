package com.harugon.trode.ui

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.PressureSampleEntity
import com.harugon.trode.ui.screens.ChartScale
import com.harugon.trode.ui.screens.ProfileCursor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 移動の詳細のグラフに使う、速度・高度の推移
 */
class TripProfileTest {

    private val second = 1_000L

    private fun point(t: Long, lat: Double = 35.0, speedMs: Float? = null, altitude: Double? = null, lng: Double = 139.0) = LocationEntity(
        fixTime = t * second, receivedAt = t * second, savedAt = t * second,
        latitude = lat, longitude = lng, accuracy = 5f, speed = speedMs, altitude = altitude, provider = "GPS"
    )

    private fun profilePoint(t: Long, value: Double) = ProfilePoint(t * second, value)

    @Test
    fun `端末が測った速度があれば、km_h にして使う`() {
        val profile = TripProfiles.of(listOf(point(0, speedMs = 10f), point(10, speedMs = 20f)))
        assertEquals(listOf(36.0, 72.0), profile.speed.flatten().map { it.value }.map { Math.round(it * 10) / 10.0 })
        assertEquals(72.0, profile.maxSpeedKmh!!, 0.01)
        assertTrue(profile.hasSpeed)
    }

    @Test
    fun `測った速度がなければ、1つ前の点からの距離と時間で求める（先頭の点は使わない）`() {
        // 緯度 0.001 度 ≒ 111m を 10 秒で ≒ 40 km/h
        val profile = TripProfiles.of(listOf(point(0, lat = 35.0), point(10, lat = 35.001)))
        val values = profile.speed.flatten()
        assertEquals(1, values.size)
        assertEquals(40.0, values.single().value, 1.0)
        assertFalse(profile.hasSpeed)
    }

    @Test
    fun `測位の飛びで極端に速い値は使わない`() {
        val profile = TripProfiles.of(listOf(point(0, speedMs = 10f), point(1, lat = 36.0), point(2, speedMs = 12f)))
        assertEquals(2, profile.speed.flatten().size)
        assertTrue(profile.speed.flatten().all { it.value <= TripProfiles.MAX_SPEED_KMH })
    }

    @Test
    fun `位置が長く途切れたところで線を分ける`() {
        val profile = TripProfiles.of(
            listOf(point(0, speedMs = 5f), point(10, speedMs = 5f), point(10 + 4 * 60, speedMs = 5f), point(20 + 4 * 60, speedMs = 5f))
        )
        assertEquals(listOf(2, 2), profile.speed.map { it.size })
    }

    @Test
    fun `最頻速度は、止まっていた時間を除いて最も長く出ていた速度の刻み`() {
        // 0〜60秒は 97 km/h 前後、60〜80秒は 30 km/h 前後、そのあと止まっている
        val kmh = { v: Double -> (v / 3.6).toFloat() }
        val profile = TripProfiles.of(
            listOf(
                point(0, speedMs = kmh(96.0)), point(30, speedMs = kmh(98.0)), point(60, speedMs = kmh(97.0)),
                point(70, speedMs = kmh(31.0)), point(80, speedMs = kmh(29.0)),
                point(81, speedMs = 0f), point(200, speedMs = 0f)
            )
        )
        assertEquals(97.5, profile.modalSpeedKmh!!, 0.01)
    }

    @Test
    fun `ずっと止まっていれば最頻速度はない`() {
        val profile = TripProfiles.of(listOf(point(0, speedMs = 0f), point(10, speedMs = 0.1f)))
        assertNull(profile.modalSpeedKmh)
    }

    @Test
    fun `高度は分かる点だけを使い、2点そろえばグラフにする`() {
        val profile = TripProfiles.of(listOf(point(0, altitude = 10.0), point(10), point(20, altitude = 14.0)))
        assertEquals(listOf(10.0, 14.0), profile.altitude.flatten().map { it.value })
        assertTrue(profile.hasAltitude)
        assertFalse(TripProfiles.of(listOf(point(0, altitude = 10.0), point(10))).hasAltitude)
    }

    @Test
    fun `点がなければ何もない`() {
        val profile = TripProfiles.of(emptyList())
        assertFalse(profile.hasSpeed)
        assertFalse(profile.hasAltitude)
        assertNull(profile.maxSpeedKmh)
    }

    @Test
    fun `グラフの目盛りはきりのよい刻みで、値の範囲を含む`() {
        val speed = ChartScale.of(0.0, 118.0)
        assertEquals(0.0, speed.low, 0.0)
        assertTrue(speed.high >= 118.0)
        assertEquals(listOf(0.0, 50.0, 100.0, 150.0), speed.ticks)

        val altitude = ChartScale.of(3.2, 13.4)
        assertTrue(altitude.low <= 3.2 && altitude.high >= 13.4)
        assertTrue(altitude.ticks.size in 3..7)

        // 値が1つだけ（平らな線）でも範囲を作る
        val flat = ChartScale.of(50.0, 50.0)
        assertTrue(flat.high > flat.low)
    }

    @Test
    fun `平均線が測った値の範囲の外でも、縦軸の範囲に入れる`() {
        // 測った速度は 20〜40 km/h だが、推定の区間を含めた平均は 55 km/h
        val scale = ChartScale.forValues(listOf(20.0, 40.0), floorAtZero = true, average = 55.0)
        assertEquals(0.0, scale.low, 0.0)
        assertTrue(scale.high >= 55.0)

        val altitude = ChartScale.forValues(listOf(10.0, 14.0), floorAtZero = false, average = 5.0)
        assertTrue(altitude.low <= 5.0 && altitude.high >= 14.0)

        val withoutAverage = ChartScale.forValues(listOf(10.0, 14.0), floorAtZero = false)
        assertTrue(withoutAverage.low > 5.0)
    }

    @Test
    fun `選んだ時刻の位置は、前後の点を時刻の割合で補間する`() {
        val points = listOf(point(0, lat = 35.0, lng = 139.0), point(10, lat = 35.01, lng = 139.02), point(30, lat = 35.01, lng = 139.04))
        // 0〜10秒の4割
        val between = TripProfiles.positionAt(points, 4 * second)!!
        assertEquals(35.004, between.latitude, 1e-9)
        assertEquals(139.008, between.longitude, 1e-9)
        // 記録の点の時刻なら、その点
        assertEquals(TripPosition(35.01, 139.02), TripProfiles.positionAt(points, 10 * second))
        // 10〜30秒の半分
        assertEquals(139.03, TripProfiles.positionAt(points, 20 * second)!!.longitude, 1e-9)
    }

    @Test
    fun `移動の範囲の外の時刻は端の点、点がなければ位置はない`() {
        val points = listOf(point(10, lat = 35.0), point(20, lat = 36.0))
        assertEquals(TripPosition(35.0, 139.0), TripProfiles.positionAt(points, 0))
        assertEquals(TripPosition(36.0, 139.0), TripProfiles.positionAt(points, 99 * second))
        assertEquals(TripPosition(35.0, 139.0), TripProfiles.positionAt(listOf(point(10, lat = 35.0)), 15 * second))
        assertNull(TripProfiles.positionAt(emptyList(), 0))
    }

    @Test
    fun `グラフで選んだ時刻は、いちばん近い記録の点に合わせる（途切れをまたいでも探す）`() {
        val segments = listOf(listOf(profilePoint(0, 1.0), profilePoint(10, 2.0)), listOf(profilePoint(300, 3.0)))
        assertEquals(profilePoint(10, 2.0), ProfileCursor.nearest(segments, 12 * second))
        assertEquals(profilePoint(300, 3.0), ProfileCursor.nearest(segments, 200 * second))
        // 同じだけ離れていれば先の点
        assertEquals(profilePoint(0, 1.0), ProfileCursor.nearest(segments, 5 * second))
        assertNull(ProfileCursor.nearest(emptyList(), 0))
    }

    @Test
    fun `選んだ時刻の値は線の上で補間し、線のない時刻は値がない`() {
        val segments = listOf(listOf(profilePoint(0, 10.0), profilePoint(10, 20.0)), listOf(profilePoint(300, 50.0)))
        assertEquals(15.0, ProfileCursor.valueAt(segments, 5 * second)!!, 1e-9)
        assertEquals(10.0, ProfileCursor.valueAt(segments, 0)!!, 1e-9)
        assertEquals(20.0, ProfileCursor.valueAt(segments, 10 * second)!!, 1e-9)
        // 点が1つだけの区切りは、その時刻だけ値がある
        assertEquals(50.0, ProfileCursor.valueAt(segments, 300 * second)!!, 1e-9)
        // 途切れの間・範囲の外
        assertNull(ProfileCursor.valueAt(segments, 100 * second))
        assertNull(ProfileCursor.valueAt(segments, 400 * second))
    }

    @Test
    fun `読み上げの操作では、選んだ時刻から一定の幅だけ進めた・戻した点を選ぶ`() {
        val segments = listOf((0L..10L).map { profilePoint(it * 10, it.toDouble()) })
        val step = 25 * second
        // 選んでいなければ、後へは最初・前へは最後の点
        assertEquals(0L, ProfileCursor.step(segments, null, forward = true, stepMs = step)!!.time)
        assertEquals(100 * second, ProfileCursor.step(segments, null, forward = false, stepMs = step)!!.time)
        // 25秒以上進めた最初の点（20秒の点から45秒以降 → 50秒）
        assertEquals(50 * second, ProfileCursor.step(segments, 20 * second, forward = true, stepMs = step)!!.time)
        assertEquals(0L, ProfileCursor.step(segments, 20 * second, forward = false, stepMs = step)!!.time)
        // 端までの点が足りなければ端の点、すでに端なら選ばない
        assertEquals(100 * second, ProfileCursor.step(segments, 90 * second, forward = true, stepMs = step)!!.time)
        assertNull(ProfileCursor.step(segments, 100 * second, forward = true, stepMs = step))
        assertNull(ProfileCursor.step(segments, 0, forward = false, stepMs = step))
    }

    @Test
    fun `なぞる手応えの目盛りは端から端まで決まった数にし、範囲の外は端の目盛り`() {
        val start = 0L
        val end = 24 * 60 * second
        assertEquals(0, ProfileCursor.scrubTick(start, start, end))
        assertEquals(0, ProfileCursor.scrubTick(59 * second, start, end))
        assertEquals(1, ProfileCursor.scrubTick(60 * second, start, end))
        assertEquals(ProfileCursor.SCRUB_TICKS - 1, ProfileCursor.scrubTick(end, start, end))
        assertEquals(ProfileCursor.SCRUB_TICKS - 1, ProfileCursor.scrubTick(end + 10 * second, start, end))
        assertEquals(0, ProfileCursor.scrubTick(-10 * second, start, end))
        // 長さのない移動でも落ちない
        assertEquals(0, ProfileCursor.scrubTick(5, 5, 5))
    }

    // ── 上り下り ──

    /** 30分で 100m 上って 60m 下る道（5秒ごと。GPS は ±3m 揺れる） */
    private fun height(t: Long) = if (t <= 900) 200 + 100.0 * t / 900 else 300 - 60.0 * (t - 900) / 900

    private val hill = (0L..1800L step 5).map { point(it, altitude = height(it) + 3 * Math.sin(it * 0.7), speedMs = 10f) }

    private fun pressure(height: (Long) -> Double) = (-60L..1860L step 10).map {
        PressureSampleEntity(
            time = it * second, elapsedMs = 0, receivedAt = 0, sampleCount = 10, sessionId = 1,
            pressure = (1013.25 * Math.pow(1 - height(it) / 44_330, 5.255)).toFloat()
        )
    }

    @Test
    fun `気圧があれば高さをならし、累積の上り・下りと最高・最低地点を求める`() {
        val profile = TripProfiles.of(hill, pressure { height(it.coerceIn(0, 1800)) })
        val climb = profile.climb!!
        assertEquals(100.0, climb.up, 4.0)
        assertEquals(60.0, climb.down, 4.0)
        assertEquals(900.0, climb.highest.time / 1000.0, 60.0)
        assertEquals(300.0, climb.highest.value, 3.0)
        assertEquals(0.0, climb.lowest.time / 1000.0, 60.0)
        profile.altitude.flatten().forEach { assertEquals(height(it.time / second), it.value, 2.5) }
    }

    @Test
    fun `気圧がない移動・平らな移動では、上り下りを出さない`() {
        val gpsOnly = TripProfiles.of(hill)
        assertNull(gpsOnly.climb)
        assertTrue(gpsOnly.hasAltitude)
        val flat = (0L..1800L step 5).map { point(it, altitude = 20 + 3 * Math.sin(it * 0.7)) }
        assertNull(TripProfiles.of(flat, pressure { 20.0 }).climb)
    }

    /** 0〜10分に [first]、20〜30分に [second] の高さ（分 → m）の道。間の10分は位置が取れない（気圧は取れ続ける） */
    private fun withTunnel(first: (Double) -> Double, second: (Double) -> Double): TripProfile {
        fun height(t: Long): Double {
            val m = t.coerceIn(0, 1800) / 60.0
            return if (m <= 10) first(m) else if (m >= 20) second(m - 20) else first(10.0) + (second(0.0) - first(10.0)) * (m - 10) / 10
        }
        val points = ((0L..600L step 5) + (1200L..1800L step 5)).map { point(it, altitude = height(it), speedMs = 10f) }
        return TripProfiles.of(points, pressure(::height))
    }

    @Test
    fun `位置が途切れた前後の高さの差は、累積の上り下りに数えない`() {
        // 平らな道 → トンネルの中で 100m 上る → 平らな道
        val flat = withTunnel({ 100.0 }, { 200.0 })
        assertEquals(2, flat.altitude.size)
        assertNull(flat.climb)

        // 30m 上る → トンネルの中で 100m 上る → 20m 下る。続けて記録できた区間ごとに数えて足す
        val climb = withTunnel({ 100 + 3 * it }, { 230 - 2 * it }).climb!!
        assertEquals(30.0, climb.up, 1.0)
        assertEquals(20.0, climb.down, 1.0)
        // 最高・最低地点は、記録のある点の全体から選ぶ
        assertEquals(230.0, climb.highest.value, 1.0)
        assertEquals(100.0, climb.lowest.value, 1.0)
    }

    @Test
    fun `短い途切れ（3分まで）は、続けて記録できたとみなして数える`() {
        val points = hill.filter { it.fixTime / second !in 401..579 }
        assertEquals(1, TripProfiles.of(points).altitude.size)
        assertEquals(100.0, TripProfiles.of(points, pressure { height(it.coerceIn(0, 1800)) }).climb!!.up, 4.0)
    }
}
