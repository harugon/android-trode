package com.harugon.trode.tracker

import com.harugon.trode.service.filter.StorageFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 動き出しの取りこぼし対策のテスト
 */
class MotionPolicyTest {

    private val lat = 35.681236
    private val lon = 139.767125
    private val metersPerDegLat = 111_320.0

    private fun north(m: Double) = lat + m / metersPerDegLat

    // ============================================================
    // 出発の兆候
    // ============================================================

    @Test
    fun 精度の良いGPS速度が歩く速さを超えたら出発の兆候() {
        assertTrue(MotionPolicy.isDepartureSign(lat, lon, lat, lon, accuracy = 10f, speed = 2.0f))
    }

    @Test
    fun 滞在中心から明らかに離れたら出発の兆候() {
        assertTrue(MotionPolicy.isDepartureSign(lat, lon, north(120.0), lon, accuracy = 15f, speed = null))
    }

    @Test
    fun 屋内のぶれ程度の移動では出発と判定しない() {
        assertFalse(MotionPolicy.isDepartureSign(lat, lon, north(40.0), lon, accuracy = 20f, speed = 0.3f))
    }

    @Test
    fun 精度の悪い点は離れていても出発の根拠にしない() {
        assertFalse(MotionPolicy.isDepartureSign(lat, lon, north(500.0), lon, accuracy = 300f, speed = null))
    }

    @Test
    fun 精度の範囲内の距離は出発と判定しない() {
        // 精度45mの点が85m離れていても、精度の2倍（90m）以内なのでぶれの範囲
        assertFalse(MotionPolicy.isDepartureSign(lat, lon, north(85.0), lon, accuracy = 45f, speed = null))
    }

    // ============================================================
    // 静止への降格（信号待ち対策）
    // ============================================================

    @Test
    fun 信号待ち程度の短い静止では静止モードに降格しない() {
        // 30秒間にARの静止判定が3回来ても、2分経っていなければ降格しない
        assertFalse(MotionPolicy.shouldApplyDowngrade(toStill = true, pendingSinceElapsedMs = 0, stableCount = 3, nowElapsedMs = 30_000))
    }

    @Test
    fun 二分以上静止が続いたら静止モードに降格する() {
        assertTrue(MotionPolicy.shouldApplyDowngrade(toStill = true, pendingSinceElapsedMs = 0, stableCount = 5, nowElapsedMs = 130_000))
    }

    @Test
    fun 静止以外への降格は従来どおり() {
        assertTrue(MotionPolicy.shouldApplyDowngrade(toStill = false, pendingSinceElapsedMs = 0, stableCount = 3, nowElapsedMs = 20_000))
    }

    // ============================================================
    // プローブ中の取得設定
    // ============================================================

    @Test
    fun プローブ中は高頻度_高精度で測位する() {
        val state = TrackerState(
            intervalMs = TrackingConfig.INTERVAL_STILL,
            priority = TrackingConfig.PRIORITY_STILL,
            probeUntilElapsedMs = 120_000
        )
        assertEquals(TrackingConfig.PROBE_INTERVAL_MS to TrackingConfig.PRIORITY_HIGH, state.effectiveRequest(60_000))
        assertEquals(TrackingConfig.INTERVAL_STILL to TrackingConfig.PRIORITY_STILL, state.effectiveRequest(130_000))
    }

    @Test
    fun 精度の良い位置で静止を確認できたプローブは一分で空振りとして終える() {
        assertEquals(ProbeVerdict.CONTINUE, MotionPolicy.probeVerdict(0, sawMovement = false, goodFixCount = 6, nowElapsedMs = 30_000))
        assertEquals(ProbeVerdict.STILL_CONFIRMED, MotionPolicy.probeVerdict(0, sawMovement = false, goodFixCount = 6, nowElapsedMs = 60_000))
    }

    @Test
    fun 動きがあったプローブは早期終了しない() {
        assertEquals(ProbeVerdict.CONTINUE, MotionPolicy.probeVerdict(0, sawMovement = true, goodFixCount = 0, nowElapsedMs = 90_000))
        assertEquals(ProbeVerdict.CONTINUE, MotionPolicy.probeVerdict(0, sawMovement = true, goodFixCount = 20, nowElapsedMs = 90_000))
    }

    @Test
    fun 測位が足りないプローブは一分では終えず二分で判断不能として終える() {
        // 未測位・精度不足は「移動なし」の根拠にならない
        assertEquals(ProbeVerdict.CONTINUE, MotionPolicy.probeVerdict(0, sawMovement = false, goodFixCount = 1, nowElapsedMs = 60_000))
        assertEquals(ProbeVerdict.CONTINUE, MotionPolicy.probeVerdict(0, sawMovement = false, goodFixCount = 0, nowElapsedMs = 119_000))
        assertEquals(ProbeVerdict.INCONCLUSIVE, MotionPolicy.probeVerdict(0, sawMovement = false, goodFixCount = 0, nowElapsedMs = 120_000))
    }

    @Test
    fun 一分を過ぎてから精度の良い位置が揃えばその時点で静止を確認できる() {
        assertEquals(ProbeVerdict.STILL_CONFIRMED, MotionPolicy.probeVerdict(0, sawMovement = false, goodFixCount = 3, nowElapsedMs = 90_000))
    }

    @Test
    fun `判断不能の後は一回だけ短い待ちで再試行し、続いたら空振りと同じだけ待つ`() {
        assertEquals(TrackingConfig.PROBE_INCONCLUSIVE_COOLDOWN_MS, MotionPolicy.cooldownAfterInconclusive(1))
        assertEquals(TrackingConfig.PROBE_FALSE_ALARM_COOLDOWN_MS, MotionPolicy.cooldownAfterInconclusive(2))
        assertTrue(TrackingConfig.PROBE_INCONCLUSIVE_COOLDOWN_MS < TrackingConfig.PROBE_FALSE_ALARM_COOLDOWN_MS)
    }

    // ============================================================
    // 位置からの昇格（連続した動き）
    // ============================================================

    @Test
    fun まっすぐ離れていく動きは移動として筋が通る() {
        assertTrue(MotionPolicy.isConsistentMovement(netM = 110.0, pathM = 116.0, accuracy = 10f))
    }

    @Test
    fun 行って戻る跳びは移動として扱わない() {
        assertFalse(MotionPolicy.isConsistentMovement(netM = 3.0, pathM = 300.0, accuracy = 10f))
    }

    @Test
    fun 精度の範囲のぶれは移動として扱わない() {
        // 精度20mの点が30m離れただけでは、精度の2倍（40m）に届かない
        assertFalse(MotionPolicy.isConsistentMovement(netM = 30.0, pathM = 30.0, accuracy = 20f))
        assertFalse(MotionPolicy.isConsistentMovement(netM = 15.0, pathM = 15.0, accuracy = 5f))
    }

    @Test
    fun 玄関を出た直後の小さな動きもプローブ中は動きとして拾う() {
        // 出発の兆候（80m）には届かない50mの移動でも、プローブ中は動きありと判定する
        assertFalse(MotionPolicy.isDepartureSign(lat, lon, north(50.0), lon, accuracy = 12f, speed = null))
        assertTrue(MotionPolicy.isMovementDuringProbe(lat, lon, north(50.0), lon, accuracy = 12f, speed = null))
        // 歩き始めのゆっくりした速度も拾う
        assertTrue(MotionPolicy.isMovementDuringProbe(lat, lon, lat, lon, accuracy = 12f, speed = 1.0f))
    }

    @Test
    fun 室内のぶれはプローブ中でも動きとみなさない() {
        assertFalse(MotionPolicy.isMovementDuringProbe(lat, lon, north(25.0), lon, accuracy = 20f, speed = 0.2f))
    }

    // ============================================================
    // 保存フィルタ: 本物の高速移動を捨てない
    // ============================================================

    @Test
    fun GPS速度が計算速度を裏付ければ高速移動として採用する() {
        // 新幹線: 計算上 105m/s（測位誤差込み）、GPS速度 88m/s、精度8m
        assertTrue(StorageFilter.isFastMovementConfirmed(105.0, gpsSpeedMps = 88f, accuracy = 8f))
    }

    @Test
    fun GPS速度が低いままの跳びはワープとして扱う() {
        // 位置だけが飛んだ: 計算上 150m/s だが GPS速度は 0.5m/s
        assertFalse(StorageFilter.isFastMovementConfirmed(150.0, gpsSpeedMps = 0.5f, accuracy = 8f))
    }

    @Test
    fun 精度が悪いとGPS速度を裏付けに使わない() {
        assertFalse(StorageFilter.isFastMovementConfirmed(105.0, gpsSpeedMps = 100f, accuracy = 80f))
    }

    @Test
    fun 直前の却下点と整合する点は参照点の再設定に使える() {
        // 10秒で150m（15m/s）: 整合
        assertTrue(StorageFilter.isConsistentPair(150.0, 10_000))
        // 10秒で5km: 整合しない
        assertFalse(StorageFilter.isConsistentPair(5_000.0, 10_000))
    }
}
