package com.harugon.trode.tracker

import android.util.Log
import com.harugon.trode.BuildConfig
import com.harugon.trode.data.local.ActivityDao
import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.data.local.EventGeocodeDao
import com.harugon.trode.data.local.EventGeocodeEntity
import com.harugon.trode.data.local.LocationDao
import com.harugon.trode.data.local.LocationEntity
import javax.inject.Inject
import javax.inject.Singleton

/**
 * PersistenceWriter: DB書き込み専任（直接suspend呼び出し方式）
 *
 * TrackerController → PersistenceWriter.suspend fun → DB
 *     DB書き込みがsuspend関数として呼び出し元コルーチン内で完結するため、
 *     コルーチンが完了すれば必ずDBに書かれている。
 *
 * 設計原則:
 * - TrackerControllerへの依存を持たない（循環依存解消）
 * - startListening/stopListeningなし（ライフサイクル管理不要）
 * - 各メソッドはsuspend + try-catchで安全に呼べる
 * - 戻り値で成否を返す（コールバック不要）
 */
@Singleton
class PersistenceWriter @Inject constructor(
    private val locationDao: LocationDao,
    private val activityDao: ActivityDao,
    private val eventGeocodeDao: EventGeocodeDao
) {
    companion object {
        private const val TAG = "PersistenceWriter"
    }

    // ═══════════════════════════════════════════════════════════
    // 位置保存
    // ═══════════════════════════════════════════════════════════

    /**
     * 位置データをDBに保存する
     *
     * isAdoptedフラグに関わらず全件保存（Raw観測ログとして）。
     *
     * @return 保存した行のID（保存失敗時は null）。採用かどうかは entity.isAdopted で判断する
     */
    suspend fun persistLocation(entity: LocationEntity): Long? {
        return try {
            val rawId = locationDao.insert(entity)

            // 座標は機微な情報なので、リリースビルドのログには出さない
            if (BuildConfig.DEBUG) {
                val logPrefix = if (entity.isAdopted) "採用" else "却下"
                Log.d(
                    TAG,
                    "$logPrefix: (${entity.latitude.fmt(5)}, ${entity.longitude.fmt(5)}) " +
                            "acc=${entity.accuracy?.fmt(1)}m eventId=${entity.eventId?.take(8)}"
                )
            }

            rawId

        } catch (e: Exception) {
            Log.e(TAG, "位置保存失敗: ${e.message}", e)
            null
        }
    }

    /**
     * 却下済みの点を採用に戻す
     */
    suspend fun markLocationAdopted(rawId: Long): Boolean {
        return try {
            locationDao.markAdopted(rawId)
            Log.d(TAG, "却下点を採用に変更: rawId=$rawId")
            true
        } catch (e: Exception) {
            Log.e(TAG, "採用への変更失敗: ${e.message}", e)
            false
        }
    }

    // ═══════════════════════════════════════════════════════════
    // アクティビティ保存
    // ═══════════════════════════════════════════════════════════

    /**
     * アクティビティデータをDBに保存する
     *
     * @return 保存成功かどうか
     */
    suspend fun persistActivity(entity: ActivityEntity): Boolean {
        return try {
            activityDao.insert(entity)

            Log.d(
                TAG,
                "アクティビティ保存: ${entity.mostType} (${entity.mostConfidence}%) " +
                        "eventId=${entity.eventId.take(8)}"
            )

            true

        } catch (e: Exception) {
            Log.e(TAG, "アクティビティ保存失敗: ${e.message}", e)
            false
        }
    }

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
