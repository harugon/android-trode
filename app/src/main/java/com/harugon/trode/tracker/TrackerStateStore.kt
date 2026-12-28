package com.harugon.trode.tracker

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * TrackerStateStore: 追跡状態の永続化ストア（SharedPreferences）
 *
 * アプリkill後の状態復元に必要な最小限の情報を保持する。
 *
 * 保存対象:
 * - lastEventId: 現在のセグメントID（再起動後のeventId連続性確保）
 * - lastActivityType: 最後のアクティビティタイプ（ARレシーバー復元）
 * - lastFixTime: 最後の位置取得時刻（ギャップ検出用）
 * - lastLat/Lon/Accuracy/Provider: 最後に採用した位置（フィルタ基準点復元）
 *
 * なぜSharedPreferencesか:
 * - DB（Room）より高速で同期的に読める
 * - ARレシーバーのonReceive内から安全に呼べる
 * - 少量のスカラー値なので十分
 */
@Singleton
class TrackerStateStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val TAG = "TrackerStateStore"
        private const val PREFS_NAME = "tracker_state_store"

        private const val KEY_LAST_EVENT_ID = "last_event_id"
        private const val KEY_LAST_ACTIVITY_TYPE = "last_activity_type"
        private const val KEY_LAST_AR_RECEIVED_AT = "last_ar_received_at"
        private const val KEY_LAST_FIX_TIME = "last_fix_time"
        private const val KEY_LAST_LAT = "last_lat"
        private const val KEY_LAST_LON = "last_lon"
        private const val KEY_LAST_ACCURACY = "last_accuracy"
        private const val KEY_LAST_PROVIDER = "last_provider"
        private const val KEY_LAST_RECEIVED_AT = "last_received_at"
    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // ═══════════════════════════════════════════════════════════
    // AR状態（ActivityRecognitionReceiver向け）
    // ═══════════════════════════════════════════════════════════

    /**
     * ARイベントのたびに最新のeventIdとactivityTypeを保存
     *
     * BroadcastReceiverのonReceiveから呼ばれる。apply()で非同期書き込み。
     */
    fun saveArState(eventId: String, activityType: String, receivedAt: Long) {
        prefs.edit()
            .putString(KEY_LAST_EVENT_ID, eventId)
            .putString(KEY_LAST_ACTIVITY_TYPE, activityType)
            .putLong(KEY_LAST_AR_RECEIVED_AT, receivedAt)
            .apply()
    }

    /** 位置から静止に切り替えたとき、再起動しても静止から始める（行動認識が届いた時刻は変えない） */
    fun saveActivityType(activityType: String) = prefs.edit().putString(KEY_LAST_ACTIVITY_TYPE, activityType).apply()

    /** 最後に行動認識が届いた時刻（分からなければ null） */
    fun loadLastArReceivedAt(): Long? = prefs.getLong(KEY_LAST_AR_RECEIVED_AT, 0L).takeIf { it > 0L }

    /**
     * AR状態を復元（プロセス再起動後の最初のARイベントで呼ぶ）
     *
     * @return 保存済み状態、または null（保存なし）
     */
    fun loadArState(): ArState? {
        val eventId = prefs.getString(KEY_LAST_EVENT_ID, null) ?: return null
        val activityType = prefs.getString(KEY_LAST_ACTIVITY_TYPE, null) ?: return null
        return ArState(eventId = eventId, activityType = activityType)
    }

    // ═══════════════════════════════════════════════════════════
    // 位置状態（TrackerController向け）
    // ═══════════════════════════════════════════════════════════

    /**
     * 採用された位置（isAdopted=true）のたびに最新位置を保存
     *
     * 位置情報と eventId を単一の Editor でまとめて書き込む。
     * 二回に分けると「位置は書かれたが eventId は未書き込み」という不整合が
     * プロセス kill のタイミングで起きるため、apply() を1回にまとめて原子的に保存する。
     * activityType は AR の方が正とするため変更しない。
     */
    fun saveLastLocation(
        fixTime: Long,
        latitude: Double,
        longitude: Double,
        accuracy: Float?,
        provider: String,
        receivedAt: Long,
        eventId: String?
    ) {
        prefs.edit()
            .putLong(KEY_LAST_FIX_TIME, fixTime)
            .putLong(KEY_LAST_LAT, java.lang.Double.doubleToRawLongBits(latitude))
            .putLong(KEY_LAST_LON, java.lang.Double.doubleToRawLongBits(longitude))
            .putFloat(KEY_LAST_ACCURACY, accuracy ?: -1f)
            .putString(KEY_LAST_PROVIDER, provider)
            .putLong(KEY_LAST_RECEIVED_AT, receivedAt)
            .also { editor -> if (eventId != null) editor.putString(KEY_LAST_EVENT_ID, eventId) }
            .apply()
    }

    /**
     * 最後の位置状態を復元
     *
     * @return 保存済み位置状態、または null（保存なし）
     */
    fun loadLastLocation(): LastLocationState? {
        val fixTime = prefs.getLong(KEY_LAST_FIX_TIME, 0L)
        if (fixTime == 0L) return null

        val latBits = prefs.getLong(KEY_LAST_LAT, 0L)
        val lonBits = prefs.getLong(KEY_LAST_LON, 0L)
        val accuracy = prefs.getFloat(KEY_LAST_ACCURACY, -1f).let { if (it < 0) null else it }
        val provider = prefs.getString(KEY_LAST_PROVIDER, null) ?: return null
        val receivedAt = prefs.getLong(KEY_LAST_RECEIVED_AT, 0L)
        val eventId = prefs.getString(KEY_LAST_EVENT_ID, null)

        return LastLocationState(
            fixTime = fixTime,
            latitude = java.lang.Double.longBitsToDouble(latBits),
            longitude = java.lang.Double.longBitsToDouble(lonBits),
            accuracy = accuracy,
            provider = provider,
            receivedAt = receivedAt,
            eventId = eventId
        )
    }

    /**
     * 全ての保存状態をクリア（サービス停止時など）
     */
    fun clear() {
        prefs.edit().clear().apply()
        Log.d(TAG, "状態クリア")
    }

    // ═══════════════════════════════════════════════════════════
    // データクラス
    // ═══════════════════════════════════════════════════════════

    data class ArState(
        val eventId: String,
        val activityType: String
    )

    data class LastLocationState(
        val fixTime: Long,
        val latitude: Double,
        val longitude: Double,
        val accuracy: Float?,
        val provider: String,
        val receivedAt: Long,
        val eventId: String?
    )
}
