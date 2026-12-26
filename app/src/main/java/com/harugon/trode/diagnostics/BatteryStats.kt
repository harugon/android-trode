package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.BatterySampleEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 1日の電池の減り方
 *
 * @property drainPerHour 充電していない間の、1時間あたりの減り（%）
 * @property coveredMs 減り方を測れた時間（充電していない・記録の間隔が空きすぎていない時間）
 */
data class DailyBattery(
    val date: LocalDate,
    val drainPerHour: Double,
    val coveredMs: Long,
    val recordingShare: Double
) {
    /** 1日あたりに直した減り（%） */
    val drainPerDay: Double get() = drainPerHour * 24
}

/**
 * 電池残量の記録（15分ごと）から、充電していない間の減り方を日ごとに求める
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object BatteryStats {

    /** これ以上空いた2つの記録の間は測らない（端末の電源が切れていた等） */
    const val MAX_INTERVAL_MS = 60 * 60 * 1000L

    /** これより短い時間しか測れなかった日は出さない */
    const val MIN_COVERED_MS = 2 * 60 * 60 * 1000L

    fun daily(samples: List<BatterySampleEntity>, zone: ZoneId): List<DailyBattery> {
        data class Acc(var drop: Int = 0, var ms: Long = 0, var recordingMs: Long = 0)
        val byDay = sortedMapOf<LocalDate, Acc>()
        samples.sortedBy { it.time }.zipWithNext().forEach { (a, b) ->
            val interval = b.time - a.time
            if (interval <= 0 || interval > MAX_INTERVAL_MS) return@forEach
            if (a.charging || b.charging || b.level > a.level) return@forEach
            val acc = byDay.getOrPut(Instant.ofEpochMilli(a.time).atZone(zone).toLocalDate()) { Acc() }
            acc.drop += a.level - b.level
            acc.ms += interval
            if (a.recording) acc.recordingMs += interval
        }
        return byDay.filter { it.value.ms >= MIN_COVERED_MS }.map { (date, acc) ->
            DailyBattery(
                date = date,
                drainPerHour = acc.drop / (acc.ms / 3_600_000.0),
                coveredMs = acc.ms,
                recordingShare = acc.recordingMs.toDouble() / acc.ms
            )
        }
    }
}
