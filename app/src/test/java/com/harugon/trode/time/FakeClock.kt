package com.harugon.trode.time

import java.time.LocalDateTime
import java.time.ZoneId

/**
 * テスト用の時計（時刻・タイムゾーン・起動からの経過時間を決めて、進めたり変えたりできる）
 */
class FakeClock(
    var now: Long,
    var zoneId: ZoneId = ZoneId.of("Asia/Tokyo"),
    var elapsed: Long = 1_000_000L
) : AppClock {

    override fun millis(): Long = now
    override fun zone(): ZoneId = zoneId
    override fun elapsedRealtime(): Long = elapsed

    /** 時刻と起動からの経過時間を [ms] だけ進める */
    fun advance(ms: Long) {
        now += ms
        elapsed += ms
    }

    companion object {
        /** [zone] の [dateTime] を今とする時計 */
        fun at(dateTime: LocalDateTime, zone: ZoneId = ZoneId.of("Asia/Tokyo")): FakeClock =
            FakeClock(dateTime.atZone(zone).toInstant().toEpochMilli(), zone)
    }
}

/**
 * 時刻は端末の実際の時刻のまま、タイムゾーンだけを決めて変えられる時計（旅行でタイムゾーンが変わる場面）
 *
 * 記録が実際の時刻を基準に作られるテスト（今日から数えて何日前、など）で、タイムゾーンだけを変えたいときに使う。
 */
class TravelClock(var zoneId: ZoneId) : AppClock {
    override fun millis(): Long = System.currentTimeMillis()
    override fun zone(): ZoneId = zoneId
    override fun elapsedRealtime(): Long = android.os.SystemClock.elapsedRealtime()
}
