package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.WifiLinkEntity
import com.harugon.trode.data.local.WifiScanEntity
import com.harugon.trode.data.local.WifiTrialDatabase
import com.harugon.trode.time.AppClock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/** Wi-Fi の記録（滞在中に見えた一覧と、つないだ Wi-Fi の変化）を足す・読む・消す窓口（1回分は多くても2KBほどなので、期限では消さない） */
@Singleton
class WifiTrialStore @Inject constructor(
    db: WifiTrialDatabase,
    private val clock: AppClock
) {
    private val dao = db.scans()
    private val links = db.links()
    private val lock = Mutex()

    /** 消した範囲（消す前に受け取った結果が、あとから保存されて戻らないようにする。続けて消したときのため、すべて覚えておく） */
    private val deleted = mutableListOf<LongRange>()

    suspend fun insert(scan: WifiScanEntity) = lock.withLock {
        if (deleted.none { scan.time in it }) dao.insert(scan)
    }

    suspend fun insert(link: WifiLinkEntity) = lock.withLock {
        if (deleted.none { link.time in it }) links.insert(link)
    }

    suspend fun getLinksBetween(startTime: Long, endTime: Long): List<WifiLinkEntity> = links.getBetween(startTime, endTime)

    suspend fun getBetween(startTime: Long, endTime: Long): List<WifiScanEntity> = dao.getBetween(startTime, endTime)

    suspend fun deleteBetween(startTime: Long, endTime: Long) = lock.withLock {
        val range = startTime..minOf(endTime, clock.millis())
        deleted.removeAll { it.first >= range.first && it.last <= range.last }
        deleted += range
        dao.deleteBetween(startTime, endTime)
        links.deleteBetween(startTime, endTime)
        // つながったままの途中を消したとき（その間に変化がなくても）、消した間もつながっていたと数えないよう、そこから見はじめたことにする
        if (links.getBetween(Long.MIN_VALUE, startTime).lastOrNull()?.event == WifiLinkEntity.CONNECTED) {
            links.insert(WifiLinkEntity(time = range.last + 1, event = WifiLinkEntity.START))
        }
    }

    suspend fun deleteAll() = deleteBetween(Long.MIN_VALUE, Long.MAX_VALUE)
}
