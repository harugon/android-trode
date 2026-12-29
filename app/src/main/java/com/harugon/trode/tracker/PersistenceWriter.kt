package com.harugon.trode.tracker

import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatatypeMismatchException
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import android.util.Log
import com.harugon.trode.BuildConfig
import com.harugon.trode.data.local.ActivityDao
import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.data.local.EventGeocodeDao
import com.harugon.trode.data.local.EventGeocodeEntity
import com.harugon.trode.data.local.LocationDao
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.time.AppClock
import com.harugon.trode.time.SystemAppClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * PersistenceWriter: DB書き込み専任（直接suspend呼び出し方式）
 *
 * TrackerController → PersistenceWriter.suspend fun → DB
 *     DB書き込みがsuspend関数として呼び出し元コルーチン内で完結するため、
 *     コルーチンが完了すれば必ずDBに書かれている。
 *
 * 書けなかった記録（端末の空き容量がない・DB が使用中など）は捨てない:
 *     1. 空き容量がなければ、予備（StorageReserve）を手放して書き直す
 *     2. それでも書けなければメモリで待たせ（PendingRecords）、次の保存・見回りのときに届いた順に書く
 *
 * 設計原則:
 * - TrackerControllerへの依存を持たない（循環依存解消）
 * - startListening/stopListeningなし（ライフサイクル管理不要）
 * - 戻り値で結果を返す（コールバック不要）
 */
@Singleton
class PersistenceWriter @Inject constructor(
    private val locationDao: LocationDao,
    private val activityDao: ActivityDao,
    private val eventGeocodeDao: EventGeocodeDao,
    private val pending: PendingRecords = PendingRecords(),
    private val reserve: StorageReserve? = null,
    private val clock: AppClock = SystemAppClock
) {
    companion object {
        private const val TAG = "PersistenceWriter"

        /** 待っていた記録を、1つのトランザクションで書く件数 */
        private const val CHUNK_SIZE = 200
    }

    // ═══════════════════════════════════════════════════════════
    // 位置・アクティビティの保存
    // ═══════════════════════════════════════════════════════════

    /**
     * 位置データをDBに保存する
     *
     * isAdoptedフラグに関わらず全件保存（Raw観測ログとして）。採用かどうかは entity.isAdopted で判断する。
     */
    suspend fun persistLocation(entity: LocationEntity): SavedRecord<LocationEntity> {
        val record = SavedRecord(entity)
        save { pending.locations.addLast(record) }

        // 座標は機微な情報なので、リリースビルドのログには出さない
        if (BuildConfig.DEBUG) {
            val logPrefix = if (entity.isAdopted) "採用" else "却下"
            Log.d(
                TAG,
                "$logPrefix: (${entity.latitude.fmt(5)}, ${entity.longitude.fmt(5)}) " +
                        "acc=${entity.accuracy?.fmt(1)}m eventId=${entity.eventId?.take(8)} ${record.state}"
            )
        }
        return record
    }

    /**
     * アクティビティデータをDBに保存する
     */
    suspend fun persistActivity(entity: ActivityEntity): SavedRecord<ActivityEntity> {
        val record = SavedRecord(entity)
        save { pending.activities.addLast(record) }
        Log.d(
            TAG,
            "アクティビティ: ${entity.mostType} (${entity.mostConfidence}%) " +
                    "eventId=${entity.eventId.take(8)} ${record.state}"
        )
        return record
    }

    /**
     * 却下済みの点を採用に戻す
     */
    suspend fun markLocationAdopted(record: SavedRecord<LocationEntity>): Boolean = pending.exclusive {
        val rawId = record.rowId
        if (rawId == null) {
            // まだ書いていないので、書く内容を変える
            record.entity = record.entity.copy(isAdopted = true, rejectReason = null)
            return@exclusive !record.isLost
        }
        try {
            withReserve { locationDao.markAdopted(rawId) }
            Log.d(TAG, "却下点を採用に変更: rawId=$rawId")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "採用への変更失敗: ${e.message}", e)
            false
        }
    }

    /** 待っている記録があれば書いてみる（見回りから呼ぶ。新しい記録が届かない間も、空きが戻ったら書けるように） */
    suspend fun flushPending() {
        if (pending.failure.value != null) save {}
    }

    /**
     * [enqueue] で列の最後に入れてから、待っている記録を届いた順にすべて書く
     *
     * 書けなければ列に残し、次に呼ばれたときに書く。
     */
    private suspend fun save(enqueue: () -> Unit) = pending.exclusive {
        // 書き終えたかが分からないまま中断すると、二重に保存するおそれがあるので、途中で止めない
        withContext(NonCancellable) {
            enqueue()
            try {
                writeAll(pending.locations) { locationDao.insertAll(it) }
                writeAll(pending.activities) { activityDao.insertAll(it) }
                pending.onSaved()
            } catch (e: Exception) {
                Log.e(TAG, "保存できないため、メモリで待たせます: ${e.message}", e)
                pending.onFailed(clock.millis(), storageFull = e is SQLiteException && isStorageFull(e))
            }
        }
    }

    private suspend fun <T> writeAll(queue: ArrayDeque<SavedRecord<T>>, insert: suspend (List<T>) -> List<Long>) {
        var size = CHUNK_SIZE
        while (queue.isNotEmpty()) {
            val chunk = queue.take(size)
            try {
                val ids = withReserve { insert(chunk.map { it.entity }) }
                chunk.zip(ids).forEach { (record, id) ->
                    record.rowId = id
                    record.state = SavedRecord.State.SAVED
                }
            } catch (e: Exception) {
                if (isRetryable(e)) throw e
                // 書き直しても保存できない記録が混ざっている。1件ずつにして、その記録だけを捨てる（ほかを巻き込まない）
                if (chunk.size > 1) {
                    size = 1
                    continue
                }
                Log.e(TAG, "保存できない記録を捨てました: ${e.message}", e)
                chunk.single().state = SavedRecord.State.LOST
            }
            repeat(chunk.size) { queue.removeFirst() }
        }
    }

    /** 空き容量がなくて書けなければ、予備を手放してもう一度書く */
    private suspend fun <T> withReserve(write: suspend () -> T): T = try {
        write()
    } catch (e: SQLiteException) {
        if (!isStorageFull(e) || reserve?.release() != true) throw e
        write()
    }

    /**
     * 時間を置けば書けるかもしれない失敗か（空き容量・入出力・使用中・DB が閉じているなど）
     *
     * 捨ててよいのは、記録の中身の問題で、書き直しても同じだとわかっているときだけにする。
     */
    private fun isRetryable(e: Exception): Boolean =
        e !is SQLiteConstraintException && e !is SQLiteDatatypeMismatchException

    /** 原因が空き容量か（空きがないと、入出力の失敗として届くこともある） */
    private fun isStorageFull(e: SQLiteException): Boolean =
        e is SQLiteFullException || (isRetryable(e) && reserve?.isExhausted() == true)

    // ═══════════════════════════════════════════════════════════
    // ジオコード保存
    // ═══════════════════════════════════════════════════════════

    /**
     * ジオコードデータをDBに保存（UPSERT）する
     *
     * @return 保存成功かどうか
     */
    suspend fun persistGeocode(entity: EventGeocodeEntity): Boolean {
        return try {
            eventGeocodeDao.upsert(entity)

            // 住所は機微な情報なので、リリースビルドのログには出さない
            if (BuildConfig.DEBUG) {
                Log.d(
                    TAG,
                    "ジオコード保存: ${entity.getFormattedAddress()} " +
                            "eventId=${entity.eventId.take(8)}"
                )
            }

            true

        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "ジオコード保存失敗: ${e.message}", e)
            false
        }
    }

    // ═══════════════════════════════════════════════════════════
    // Helper
    // ═══════════════════════════════════════════════════════════

    private fun Double.fmt(digits: Int): String = "%.${digits}f".format(this)
    private fun Float.fmt(digits: Int): String = "%.${digits}f".format(this)
}
