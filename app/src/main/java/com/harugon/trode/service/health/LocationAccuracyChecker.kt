package com.harugon.trode.service.health

import android.app.PendingIntent
import android.content.Context
import android.location.LocationManager
import android.util.Log
import com.google.android.gms.common.api.ResolvableApiException
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationSettingsRequest
import com.google.android.gms.location.SettingsClient
import com.harugon.trode.service.RecordingPermissions
import com.harugon.trode.service.ServiceStateManager
import com.harugon.trode.time.AppClock
import com.harugon.trode.tracker.TrackingConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 端末の「Google 位置情報の精度」を確かめ、オフならオンにする Google の標準ダイアログを用意する
 *
 * - 設定の状態は SettingsClient.isGoogleLocationAccuracyEnabled で直接読む
 * - ダイアログは、移動中・プローブ中と同じ高精度の要求で checkLocationSettings を呼び、
 *   満たしていないときに返る ResolvableApiException のものを使う
 * - 断られた時刻を残し、LocationAccuracyPromptPolicy の間隔を空けてから勧め直す
 *
 * ダイアログを出すのは画面（MainActivity）。ここは出すかどうかと、その結果の記録だけを受け持つ。
 */
@Singleton
class LocationAccuracyChecker @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsClient: SettingsClient,
    private val serviceStateManager: ServiceStateManager,
    private val clock: AppClock
) {
    companion object {
        private const val TAG = "LocationAccuracy"
        private const val PREFS_NAME = "location_accuracy_prefs"
        private const val KEY_DECLINED_AT = "declined_at"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * 今出すべき、設定をオンにするダイアログ
     *
     * オンになっている・勧めない時期・ダイアログを出せない（端末が対応していないなど）ときは null。
     */
    suspend fun promptToShow(now: Long = clock.millis()): PendingIntent? {
        val shouldCheck = LocationAccuracyPromptPolicy.shouldCheck(
            recordingEnabled = serviceStateManager.isServiceEnabled.value,
            locationPermitted = RecordingPermissions.hasLocation(context),
            locationEnabled = context.getSystemService(LocationManager::class.java)?.isLocationEnabled ?: false,
            lastDeclinedAt = prefs.getLong(KEY_DECLINED_AT, 0L),
            now = now
        )
        if (!shouldCheck) return null
        return try {
            if (settingsClient.isGoogleLocationAccuracyEnabled().await()) return null
            settingsClient.checkLocationSettings(highAccuracySettings()).await()
            // オフなのに要求を満たしていると返った（オンにするダイアログを出せない）
            Log.w(TAG, "Google 位置情報の精度がオフですが、設定を変えるダイアログがありません")
            null
        } catch (e: ResolvableApiException) {
            e.resolution
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 設定を変えられない（SETTINGS_CHANGE_UNAVAILABLE）・Google Play 開発者サービスが古いなど
            Log.w(TAG, "Google 位置情報の精度を確かめられませんでした", e)
            null
        }
    }

    /**
     * ダイアログの結果を残す（オンにしなかったら、しばらく勧めない）
     */
    fun onPromptResult(turnedOn: Boolean, now: Long = clock.millis()) {
        val editor = prefs.edit()
        if (turnedOn) editor.remove(KEY_DECLINED_AT) else editor.putLong(KEY_DECLINED_AT, now)
        editor.apply()
    }

    /**
     * 移動中・プローブ中と同じ高精度の要求
     *
     * 記録は止まらないので、「必須」ではなく「オンにすると良くなる」文面のダイアログにする
     * （setAlwaysShow は既定の false のまま）。
     */
    private fun highAccuracySettings(): LocationSettingsRequest =
        LocationSettingsRequest.Builder()
            .addLocationRequest(
                LocationRequest.Builder(TrackingConfig.PRIORITY_HIGH, TrackingConfig.INTERVAL_WALKING).build()
            )
            .build()
}
