package com.harugon.trode.service.filter

import com.harugon.trode.data.local.LocationEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 保存時の判定（StorageFilter）のうち、測位の間隔が短いときの跳び判定
 *
 * 自転車・車は3秒ごとに測位するが、届く間隔は前後して3秒を切ることがある。
 */
class StorageFilterTest {

    private val filter = StorageFilter()
    private val t0 = 1_800_000_000_000L

    /** 緯度方向に meters だけ北の点（1度 ≒ 111,195m） */
    private fun north(meters: Double) = 35.0 + meters / 111_195.0

    private fun previous() = LocationEntity(
        fixTime = t0,
        receivedAt = t0,
        savedAt = t0,
        latitude = 35.0,
        longitude = 139.0,
        accuracy = 8f,
        provider = LocationEntity.PROVIDER_FUSED
    )

    @Test
    fun `3秒を切った間隔でも、ありえない跳びは却下する`() {
        // 2.6秒で2km（3秒未満でも判定する）
        val result = filter.validate(LocationFix(t0 + 2_600, north(2_000.0), 139.0, accuracy = 8f), previous())

        assertEquals(RejectReason.WARP, result.rejectReason)
        assertTrue(result.issues.any { it.type == FilterIssueType.TIME_TOO_SHORT })
    }

    @Test
    fun `3秒を切った間隔の普通の移動は採用する`() {
        // 2.6秒で40m（車で約15m/s）
        val result = filter.validate(LocationFix(t0 + 2_600, north(40.0), 139.0, accuracy = 8f), previous())

        assertTrue(result.isAdopted)
        assertTrue(result.issues.any { it.type == FilterIssueType.TIME_TOO_SHORT })
    }

    @Test
    fun `3秒を切った間隔では3秒とみなして速さを測り、新幹線の速さを跳びにしない`() {
        // 2.6秒で230m（約88m/s）。点の間で測ると100m/sを超えて見えるが、3秒とみなすと約77m/s
        val result = filter.validate(LocationFix(t0 + 2_600, north(230.0), 139.0, accuracy = 8f), previous())

        assertTrue(result.isAdopted)
    }

    @Test
    fun `3秒以上の間隔の判定はこれまでどおり`() {
        val warp = filter.validate(LocationFix(t0 + 3_000, north(2_000.0), 139.0, accuracy = 8f), previous())
        val normal = filter.validate(LocationFix(t0 + 3_000, north(45.0), 139.0, accuracy = 8f), previous())

        assertEquals(RejectReason.WARP, warp.rejectReason)
        assertTrue(normal.isAdopted)
        assertTrue(normal.issues.none { it.type == FilterIssueType.TIME_TOO_SHORT })
    }
}
