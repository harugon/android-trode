package com.harugon.trode.timeline

import android.util.LruCache
import com.harugon.trode.data.local.TimelineDayEntity
import com.harugon.trode.data.local.TimelineSnapshotDao
import com.harugon.trode.time.AppClock
import dagger.hilt.android.scopes.ActivityRetainedScoped
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/**
 * 日ごとの移動の経路（移動の線の地図・「ここにいつ来た」・市区町村の塗り分けで使う）
 *
 * 画面を開いている間（Activity の寿命）だけメモリに持ち、これらの画面で共有する。観測点・経路を複製して端末に残さない。
 */
@ActivityRetainedScoped
class HeatmapRepository @Inject constructor(
    private val timeline: TimelineRepository,
    private val snapshots: TimelineSnapshotDao,
    private val clock: AppClock
) {
    // 確定した日の見出しには作成・修正時刻も入る。削除や再判定で stale になった日は使わない。
    // 大きさは間引いた経路の点の数（1点は経度・緯度の16バイト。100万点で約16MB。取り込んだ何年分もの日を読み直さずに済む大きさ）。
    private val cache = object : LruCache<TimelineDayEntity, MovementLines.Day>(1_000_000) {
        override fun sizeOf(key: TimelineDayEntity, value: MovementLines.Day) = value.size + 32
    }

    suspend fun load(period: PlacesPeriod, progress: (Int, Int) -> Unit): List<MovementLines.Day> {
        val zone = clock.zone()
        val last = timeline.today(zone)
        val earliest = timeline.firstRecordedDate(zone) ?: return emptyList()
        val first = period.days?.let { maxOf(earliest, last.minusDays(it - 1)) } ?: earliest
        return loadRange(first, last, zone, progress)
    }

    suspend fun loadRange(
        first: LocalDate, last: LocalDate, zone: ZoneId, progress: (Int, Int) -> Unit
    ): List<MovementLines.Day> {
        if (first > last) return emptyList()
        val headers = snapshots.getDaysByLocalDate(first.toEpochDay(), last.toEpochDay())
            .filterNot { it.stale }.associateBy { it.localDate }
        val total = (last.toEpochDay() - first.toEpochDay() + 1).toInt()
        val days = mutableListOf<MovementLines.Day>()
        // 移動の経路には場所の名前が要らない。期間を通して1日分ずつだけ経路を復元する。
        for (offset in 0 until total) {
            currentCoroutineContext().ensureActive()
            val date = last.minusDays(offset.toLong())
            val header = headers[date.toEpochDay()]
            val day = header?.let { cache.get(it) } ?: MovementLines.day(
                timeline.buildDay(date, emptyList(), zone)
            ).also { if (header != null) cache.put(header, it) }
            // 位置がほとんど取れなかった移動（地下鉄）だけの日も、鉄道の乗りつぶしで使う
            if (day.size > 0 || day.vehicles.isNotEmpty()) days += day
            if (offset % 10 == 0) progress(offset + 1, total)
        }
        return days
    }
}
