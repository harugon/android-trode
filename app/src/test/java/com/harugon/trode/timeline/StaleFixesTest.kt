package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos

/**
 * トンネルで衛星が途切れた間に届く、古い位置の除去（[StaleFixes]）
 *
 * 東へまっすぐ走る車を、x（東へ進んだ距離、メートル）と y（道からの横のずれ）で表す。
 */
class StaleFixesTest {

    private val lat0 = 35.0
    private val lon0 = 138.0
    private val metersPerDegLon = 111_320.0 * cos(Math.toRadians(lat0))

    /** 衛星で測った、東へ走る点 */
    private fun driving(second: Int, x: Double, speed: Float) = LocationEntity(
        fixTime = second * 1000L, receivedAt = second * 1000L, savedAt = second * 1000L,
        latitude = lat0, longitude = lon0 + x / metersPerDegLon,
        accuracy = 3.8f, speed = speed, bearing = 90f, speedAccuracy = 0.8f, bearingAccuracy = 2f,
        gnssUsed = 70, gnssVisible = 88, gnssCn0 = 47f,
        provider = LocationEntity.PROVIDER_FUSED
    )

    /** 衛星で測っていない点（基地局・Wi-Fi） */
    private fun network(second: Int, x: Double, accuracy: Float = 100f, y: Double = 0.0, gnssUsed: Int? = 0) =
        driving(second, x, 0f).copy(
            latitude = lat0 + y / 111_320.0,
            accuracy = accuracy, speed = null, bearing = null, speedAccuracy = null, bearingAccuracy = null,
            gnssUsed = gnssUsed, gnssVisible = 0, gnssCn0 = null
        )

    private fun x(p: LocationEntity) = (p.longitude - lon0) * metersPerDegLon

    /** [seconds] を3秒ごとに、[speed] で走る点（時刻 0 で x = 0） */
    private fun drive(seconds: IntRange, speed: Double) = (seconds step 3).map { driving(it, it * speed, speed.toFloat()) }

    /**
     * 時速130km で走り、300〜440秒はトンネル。中では、入口の少し手前の位置が精度100mで6回届く
     * （実際の報告と同じ形。保存時の判定は100mを超えた点だけを却下するので、採用されている）
     */
    private val speed = 36.0
    private val stale = (334..361 step 5).map { network(it, 300 * speed - 80) }
    private val tunnel = drive(0..300, speed) + stale + drive(441..900, speed)

    @Test
    fun `入口の手前に止まったままの位置を除く`() {
        assertEquals(6, stale.size)
        assertEquals(tunnel - stale.toSet(), StaleFixes.remove(tunnel))
    }

    @Test
    fun `精度がよいと申告した古い位置も除く`() {
        val late = network(311, 300 * speed - 45, accuracy = 23.6f)
        val points = drive(0..300, speed) + late + drive(318..600, speed)
        assertEquals(points - late, StaleFixes.remove(points))
    }

    @Test
    fun `出口より先の位置が届いて、あとから出口に戻る点を除く`() {
        val ahead = (364..370 step 3).map { network(it, 376 * 20.0 + 130) }
        val points = drive(0..300, 20.0) + ahead + (376..600 step 3).map { driving(it, it * 20.0, 20f) }
        assertEquals(points - ahead.toSet(), StaleFixes.remove(points))
    }

    @Test
    fun `トンネルの中で逆戻りせず、出口の先の経路もずれない`() {
        val trip = TimelineEngine.build(tunnel, emptyList(), 0L, Long.MAX_VALUE / 2, Long.MAX_VALUE / 2)
            .filterIsInstance<TripSegment>().single()

        assertTrue("逆戻り", trip.points.zipWithNext().all { (a, b) -> x(b) > x(a) })
        val worst = trip.points.maxOf { abs(x(it) - it.fixTime / 1000.0 * speed) }
        assertTrue("経路のずれ ${worst}m", worst < 5.0)
    }

    @Test
    fun `確定した日の描き直しでも除く`() {
        assertTrue(TimelineEngine.preprocess(tunnel).none { it.speed == null })
        assertTrue(TimelineEngine.pathPoints(TimelineEngine.preprocess(tunnel), tunnel, 100f).none { it.speed == null })
    }

    @Test
    fun `不具合の報告に、除いた理由を残す`() {
        val decisions = StayDecisions()
        StaleFixes.remove(tunnel, decisions)
        val decision = decisions.within(0L..900_000L).single()
        assertEquals(334_000L to 359_000L, decision.start to decision.end)
        assertTrue(decision.text, "6点" in decision.text)
    }

    // ============================================================
    // 残す点
    // ============================================================

    @Test
    fun `前後の走りと合う位置は残す`() {
        // 地下の駅の Wi-Fi のように、進んだ先の正しい位置が届いたとき（道から少し横にずれている）
        val stations = listOf(network(345, 345 * speed + 60, accuracy = 50f, y = 40.0), network(400, 400 * speed - 70, accuracy = 80f, y = -50.0))
        val points = drive(0..300, speed) + stations + drive(441..900, speed)
        assertSame(points, StaleFixes.remove(points))
    }

    @Test
    fun `同じ途切れの中でも、合わない位置だけを除く`() {
        val good = network(400, 400 * speed, accuracy = 50f)
        val points = drive(0..300, speed) + stale + good + drive(441..900, speed)
        // 古い位置から正しい位置までの速さではなく、前後の測った点との間で判定する
        val far = points.map { if (it in stale) it.copy(longitude = lon0 + (300 * speed - 400) / metersPerDegLon) else it }
        assertEquals(drive(0..300, speed) + good + drive(441..900, speed), StaleFixes.remove(far))
    }

    @Test
    fun `途中で止まっていたかもしれないときは残す`() {
        // 走って地下の駐車場に入り、20分いて、走って出た
        val parked = (330..1500 step 60).map { network(it, 300 * 15.0 + 100, accuracy = 40f) }
        val points = drive(0..300, 15.0) + parked + (1530..1800 step 3).map { driving(it, 300 * 15.0 + 200 + (it - 1530) * 15.0, 15f) }
        assertSame(points, StaleFixes.remove(points))
    }

    @Test
    fun `走っていないとき・記録の端・衛星の状態が分からない点は残す`() {
        val walking = drive(0..60, 1.3) + network(66, 500.0) + drive(72..120, 1.3)
        assertSame(walking, StaleFixes.remove(walking))

        val leading = stale + drive(441..900, speed)
        assertSame(leading, StaleFixes.remove(leading))
        val trailing = drive(0..300, speed) + stale
        assertSame(trailing, StaleFixes.remove(trailing))

        val unknown = tunnel.map { if (it in stale) it.copy(gnssUsed = null) else it }
        assertSame(unknown, StaleFixes.remove(unknown))
    }
}
