package com.harugon.trode.tracker

import com.harugon.trode.data.local.ActivityEntity

/**
 * センサー入力イベント
 *
 * SensorCollector → TrackerController への入力
 */
sealed class SensorEvent {

    /**
     * AR（ActivityRecognition）からのサンプル
     */
    data class ActivitySample(
        val eventId: String,
        val type: String,
        val confidence: Int,
        val detectedAt: Long,
        val receivedAt: Long,
        val receivedElapsedMs: Long,
        val top3Json: String?,
        val source: String
    ) : SensorEvent()

    /**
     * GPSからの位置サンプル
     *
     * @property gnss その測位のときの衛星の受信の状態（GNSS が動いていなかった・取れない端末では null）
     */
    data class LocationSample(
        val location: android.location.Location,
        val receivedAt: Long,
        val receivedElapsedMs: Long,
        val eventIdSnapshot: String?,
        val gnss: GnssSnapshot? = null
    ) : SensorEvent()

    /**
     * 動き出しの兆候（モーションセンサー等）
     *
     * 静止中に受け取ったら、移動の確定を待たずにプローブ（一時的な高頻度測位）を始める。
     *
     * @property ignoresCooldown 直前のプローブが空振りでも抑制しない（車につながったなど、確かな兆候）
     */
    data class MotionTrigger(
        val reason: String,
        val elapsedMs: Long,
        val ignoresCooldown: Boolean = false
    ) : SensorEvent()

    /**
     * 車の移動を1秒ごとに測ってよいかが変わった（FastFixMonitor）
     */
    data class FastFixes(val enabled: Boolean) : SensorEvent()

    /**
     * 死活監視タイマーからのティック
     */
    data class HealthTick(
        val elapsedMs: Long
    ) : SensorEvent()

    /**
     * サービス開始イベント
     */
    data class ServiceStart(
        val initialEventId: String,
        val initialActivityType: String = ActivityEntity.TYPE_UNKNOWN
    ) : SensorEvent()

    /**
     * サービス停止イベント
     */
    object ServiceStop : SensorEvent()
}

/**
 * 制御コマンド
 *
 * TrackerController → SensorCollector への出力
 */
sealed class TrackingCommand {

    /**
     * LocationRequestを更新
     */
    data class UpdateLocationRequest(
        val intervalMs: Long,
        val priority: Int
    ) : TrackingCommand()

    /** 通常の設定変更と区別する。受信までに測位が復旧した場合は破棄する。 */
    data class RetryLocationUpdates(val session: Long, val lastFix: Long) : TrackingCommand()

    /**
     * 即時位置取得をリクエスト
     */
    data class RequestSingleFix(
        val priority: Int,
        val eventId: String
    ) : TrackingCommand()

    /**
     * 位置更新を停止
     */
    object StopLocationUpdates : TrackingCommand()

    /**
     * 位置更新を開始
     */
    data class StartLocationUpdates(
        val intervalMs: Long,
        val priority: Int
    ) : TrackingCommand()
}

/**
 * ジオコードリクエスト
 *
 * TrackerController → StillAddressGeocoder への出力
 */
data class GeocodeRequest(
    val eventId: String,
    val stillLocations: List<android.location.Location>,
    val currentLocation: android.location.Location,
    val stillStartElapsedMs: Long
)
