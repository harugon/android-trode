package com.harugon.trode.diagnostics

import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.PowerManager
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 端末の電池まわりの状態を読む（どれも権限は要らない）
 */
@Singleton
class PowerStateReader @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val TAG = "PowerStateReader"
    }

    private val power get() = context.getSystemService(PowerManager::class.java)

    fun read(): PowerState {
        val power = power
        val bucket = try {
            context.getSystemService(UsageStatsManager::class.java)?.appStandbyBucket
        } catch (e: Exception) {
            Log.w(TAG, "アプリの制限の段階を読めませんでした: ${e.message}")
            null
        }
        return PowerState(
            standbyBucket = bucket,
            powerSave = power?.isPowerSaveMode ?: false,
            locationPowerSaveMode = power?.locationPowerSaveMode ?: PowerManager.LOCATION_MODE_NO_CHANGE
        )
    }

    /** 端末がスリープ（Doze）しているか */
    fun isDeviceIdle(): Boolean = power?.isDeviceIdleMode ?: false
}
