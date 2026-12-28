package com.harugon.trode.tracker

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.LocationManager
import android.util.Log
import com.harugon.trode.time.AppClock
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 衛星の受信の状態（GnssStatus）を受け取り、最新の要約を持っておく
 *
 * - 受け取り口を登録するだけで、GNSS を動かしはしない（位置の取得で GNSS が動いている間だけ状態が届く）。
 *   そのため電池をほとんど使わない
 * - 記録中だけ登録する（SensorCollector の開始・停止に合わせる）
 * - 正確な位置の権限（ACCESS_FINE_LOCATION）がないと受け取れない（おおよその位置だけなら何もしない）
 *
 * 位置を受け取ったときに [forFix] で、その測位の時刻に近い状態を測位点に添える。
 */
@Singleton
class GnssStatusMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val clock: AppClock
) {
    companion object {
        private const val TAG = "GnssStatusMonitor"
    }

    private val locationManager by lazy { context.getSystemService(LocationManager::class.java) }

    @Volatile
    private var latest: GnssSnapshot? = null

    /** 登録したか（メインスレッドだけで読み書きする） */
    private var registered = false

    private val callback = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            val satellites = (0 until status.satelliteCount).map { i ->
                GnssSatellite(
                    cn0DbHz = status.getCn0DbHz(i),
                    usedInFix = status.usedInFix(i),
                    carrierFrequencyHz = if (status.hasCarrierFrequencyHz(i)) status.getCarrierFrequencyHz(i) else null,
                    constellation = status.getConstellationType(i),
                    svid = status.getSvid(i),
                    elevationDegrees = status.getElevationDegrees(i)
                )
            }
            latest = GnssSnapshots.summarize(satellites, clock.elapsedRealtime())
        }

        override fun onStopped() {
            // GNSS が止まった。古い状態を次の Wi-Fi・基地局だけの測位に添えない
            latest = null
        }
    }

    /** 受け取りを始める（記録の開始時。メインスレッドから） */
    @SuppressLint("MissingPermission")
    fun start() {
        if (registered) return
        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            Log.d(TAG, "正確な位置の権限がないため、衛星の状態は受け取らない")
            return
        }
        registered = try {
            locationManager?.registerGnssStatusCallback(context.mainExecutor, callback) ?: false
        } catch (e: SecurityException) {
            Log.w(TAG, "衛星の状態の受け取りを登録できませんでした: ${e.message}")
            false
        }
    }

    /** 受け取りをやめる（記録の停止時。メインスレッドから） */
    fun stop() {
        if (registered) {
            try {
                locationManager?.unregisterGnssStatusCallback(callback)
            } catch (e: Exception) {
                Log.w(TAG, "衛星の状態の受け取りを解除できませんでした: ${e.message}")
            }
            registered = false
        }
        latest = null
    }

    /**
     * 測位に添える衛星の状態（その測位のときに GNSS が動いていなければ null）
     *
     * @param fixElapsedMs 測位の時刻（起動からの経過時間。Location.elapsedRealtimeNanos から。取れなければ受け取った時刻）
     */
    fun forFix(fixElapsedMs: Long): GnssSnapshot? = GnssSnapshots.forFix(latest, fixElapsedMs)
}
