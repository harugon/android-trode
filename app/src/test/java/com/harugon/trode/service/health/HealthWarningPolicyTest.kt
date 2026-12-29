package com.harugon.trode.service.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthWarningPolicyTest {

    private val hour = 60 * 60 * 1000L
    private val now = 1_000 * hour

    private val healthy = DeviceHealthState(
        recordingEnabled = true,
        locationEnabled = true,
        backgroundLocationGranted = true,
        backgroundRestricted = false,
        standbyRestricted = false,
        ignoringBatteryOptimizations = true,
        locationLimitedWhenScreenOff = false,
        isSamsung = false,
        recordingStalled = false
    )

    @Test
    fun `問題がなければ警告しない`() {
        assertEquals(emptyList<HealthIssue>(), HealthWarningPolicy.detect(healthy, samsungAdviceSeen = false))
    }

    @Test
    fun `記録を止めているときは警告しない`() {
        val state = healthy.copy(recordingEnabled = false, ignoringBatteryOptimizations = false, isSamsung = true)
        assertEquals(emptyList<HealthIssue>(), HealthWarningPolicy.detect(state, samsungAdviceSeen = false))
    }

    @Test
    fun `検出した問題は記録が完全に止まるものから順に並ぶ`() {
        val state = healthy.copy(
            ignoringBatteryOptimizations = false,
            locationEnabled = false,
            locationLimitedWhenScreenOff = true,
            backgroundLocationGranted = false
        )
        assertEquals(
            listOf(
                HealthIssue.LOCATION_OFF,
                HealthIssue.BACKGROUND_LOCATION,
                HealthIssue.BATTERY_OPTIMIZATION,
                HealthIssue.LOCATION_POWER_SAVE
            ),
            HealthWarningPolicy.detect(state, samsungAdviceSeen = false)
        )
    }

    @Test
    fun `空き容量が残りわずかなら保存できなくなる前に知らせ、保存できなくなったらそちらだけを知らせる`() {
        val limit = HealthWarningPolicy.LOW_STORAGE_BYTES
        assertEquals(emptyList<HealthIssue>(), HealthWarningPolicy.detect(healthy.copy(freeBytes = limit), samsungAdviceSeen = false))
        val low = healthy.copy(freeBytes = limit - 1)
        assertEquals(listOf(HealthIssue.STORAGE_LOW), HealthWarningPolicy.detect(low, samsungAdviceSeen = false))
        assertEquals(listOf(HealthIssue.SAVE_FAILED), HealthWarningPolicy.detect(low.copy(saveFailing = true), samsungAdviceSeen = false))
    }

    @Test
    fun `記録に必要な権限がなければ最初に警告する`() {
        val state = healthy.copy(recordingPermissionsGranted = false, ignoringBatteryOptimizations = false)
        assertEquals(
            listOf(HealthIssue.PERMISSION_MISSING, HealthIssue.BATTERY_OPTIMIZATION),
            HealthWarningPolicy.detect(state, samsungAdviceSeen = false)
        )
    }

    @Test
    fun `Galaxyのスリープ設定は初回だけ案内し、その後は問題があるときだけ案内する`() {
        val galaxy = healthy.copy(isSamsung = true)
        assertEquals(listOf(HealthIssue.SAMSUNG_SLEEP), HealthWarningPolicy.detect(galaxy, samsungAdviceSeen = false))
        assertEquals(emptyList<HealthIssue>(), HealthWarningPolicy.detect(galaxy, samsungAdviceSeen = true))
        assertEquals(
            listOf(HealthIssue.SAMSUNG_SLEEP),
            HealthWarningPolicy.detect(galaxy.copy(recordingStalled = true), samsungAdviceSeen = true)
        )
        assertEquals(
            listOf(HealthIssue.BATTERY_OPTIMIZATION, HealthIssue.SAMSUNG_SLEEP),
            HealthWarningPolicy.detect(galaxy.copy(ignoringBatteryOptimizations = false), samsungAdviceSeen = true)
        )
    }

    @Test
    fun `Galaxy以外では記録が途切れてもスリープ設定を案内しない`() {
        assertEquals(
            emptyList<HealthIssue>(),
            HealthWarningPolicy.detect(healthy.copy(recordingStalled = true), samsungAdviceSeen = false)
        )
    }

    @Test
    fun `一度も OK を押していなければすぐ表示する`() {
        assertTrue(HealthWarningPolicy.shouldShow(listOf(HealthIssue.BATTERY_OPTIMIZATION), 0L, emptySet(), now))
    }

    @Test
    fun `OK を押してから24時間は同じ問題を再表示しない`() {
        val issues = listOf(HealthIssue.BATTERY_OPTIMIZATION)
        val acked = issues.toSet()
        assertFalse(HealthWarningPolicy.shouldShow(issues, now - 23 * hour, acked, now))
        assertTrue(HealthWarningPolicy.shouldShow(issues, now - 24 * hour, acked, now))
    }

    @Test
    fun `OK を押した後に増えた問題は24時間を待たずに表示する`() {
        val acked = setOf(HealthIssue.BATTERY_OPTIMIZATION)
        val issues = listOf(HealthIssue.BATTERY_OPTIMIZATION, HealthIssue.LOCATION_POWER_SAVE)
        assertTrue(HealthWarningPolicy.shouldShow(issues, now - hour, acked, now))
    }

    @Test
    fun `問題が減っただけなら再表示しない`() {
        val acked = setOf(HealthIssue.BATTERY_OPTIMIZATION, HealthIssue.LOCATION_POWER_SAVE)
        assertFalse(HealthWarningPolicy.shouldShow(listOf(HealthIssue.BATTERY_OPTIMIZATION), now - hour, acked, now))
    }

    @Test
    fun `問題がなければ表示しない`() {
        assertFalse(HealthWarningPolicy.shouldShow(emptyList(), 0L, emptySet(), now))
    }

    @Test
    fun `端末の時計が戻された場合は表示する`() {
        val issues = listOf(HealthIssue.BATTERY_OPTIMIZATION)
        assertTrue(HealthWarningPolicy.shouldShow(issues, now + hour, issues.toSet(), now))
    }

    @Test
    fun `通知は同じ問題について24時間に1回まで`() {
        val issues = listOf(HealthIssue.BATTERY_OPTIMIZATION)
        assertTrue(HealthWarningPolicy.shouldNotify(issues, 0L, emptySet(), 0L, emptySet(), now))
        assertFalse(HealthWarningPolicy.shouldNotify(issues, 0L, emptySet(), now - hour, issues.toSet(), now))
        assertTrue(HealthWarningPolicy.shouldNotify(issues, 0L, emptySet(), now - 24 * hour, issues.toSet(), now))
    }

    @Test
    fun `OK を押した後の24時間は通知しない`() {
        val issues = listOf(HealthIssue.BATTERY_OPTIMIZATION)
        assertFalse(HealthWarningPolicy.shouldNotify(issues, now - hour, issues.toSet(), 0L, emptySet(), now))
    }

    @Test
    fun `通知した後に問題が増えたら、もう一度通知する`() {
        val notified = setOf(HealthIssue.BATTERY_OPTIMIZATION)
        val issues = listOf(HealthIssue.BATTERY_OPTIMIZATION, HealthIssue.LOCATION_POWER_SAVE)
        assertTrue(HealthWarningPolicy.shouldNotify(issues, 0L, emptySet(), now - hour, notified, now))
    }

    @Test
    fun `案内で Galaxy の設定をしたと答えた人には、記録が途切れたときだけもう一度案内する`() {
        val galaxy = healthy.copy(isSamsung = true)
        fun detect(state: DeviceHealthState) = HealthWarningPolicy.detect(state, samsungAdviceSeen = false, samsungConfirmed = true)
        assertEquals(emptyList<HealthIssue>(), detect(galaxy))
        assertEquals(listOf(HealthIssue.BATTERY_OPTIMIZATION), detect(galaxy.copy(ignoringBatteryOptimizations = false)))
        assertEquals(listOf(HealthIssue.SAMSUNG_SLEEP), detect(galaxy.copy(recordingStalled = true)))
    }
}
