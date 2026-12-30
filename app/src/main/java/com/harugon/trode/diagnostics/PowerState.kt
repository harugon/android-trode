package com.harugon.trode.diagnostics

import android.app.usage.UsageStatsManager
import android.os.PowerManager
import com.harugon.trode.R
import com.harugon.trode.i18n.txt

/**
 * 記録に関わる、端末の電池まわりの状態（記録が途切れた理由の手がかり）
 *
 * どれもアプリが権限なしで読める。
 * - [standbyBucket]: システムがこのアプリをどれだけ制限しているか（アプリのスタンバイバケット。使う頻度で変わる）
 * - [powerSave]: 省電力モード
 * - [locationPowerSaveMode]: 省電力モードのときの位置情報の扱い（省電力モードでなければ常に「変えない」）
 *
 * 端末のスリープ（Doze）は頻繁に切り替わるので、ここには入れず別の出来事（DEVICE_IDLE）として残す。
 * android.* は定数だけを使う（JVMユニットテストで検証できる）。
 */
data class PowerState(
    val standbyBucket: Int?,
    val powerSave: Boolean,
    val locationPowerSaveMode: Int
) {
    /** recording_events.detail に残す形 */
    fun encode(): String =
        "bucket=${standbyBucket ?: ""};saver=${if (powerSave) 1 else 0};location=$locationPowerSaveMode"

    /** 記録を止めたり遅らせたりしうる状態の短い説明（なければ空） */
    val problems: List<String>
        get() = listOfNotNull(
            if (powerSave && locationPowerSaveMode != PowerManager.LOCATION_MODE_NO_CHANGE) {
                txt(R.string.battery_saver_is_on, PowerLabels.locationMode(locationPowerSaveMode))
            } else {
                null
            },
            if (PowerLabels.isRestrictive(standbyBucket)) txt(R.string.the_system_is_restricting_the_app, PowerLabels.bucket(standbyBucket)) else null
        )

    /** 出来事の一覧に出す説明 */
    fun describe(): String = listOf(
        txt(R.string.app_restriction, PowerLabels.bucket(standbyBucket)),
        txt(R.string.battery_saver) + if (powerSave) txt(R.string.on_location, PowerLabels.locationMode(locationPowerSaveMode)) else txt(R.string.off)
    ).joinToString(txt(R.string.dot_separator))

    companion object {
        /** [encode] で残した形を読む（読めなければ null） */
        fun decode(detail: String?): PowerState? {
            if (detail == null) return null
            val values = detail.split(';').mapNotNull {
                val key = it.substringBefore('=', "")
                if (key.isEmpty()) null else key to it.substringAfter('=')
            }.toMap()
            val saver = values["saver"] ?: return null
            return PowerState(
                standbyBucket = values["bucket"]?.toIntOrNull(),
                powerSave = saver == "1",
                locationPowerSaveMode = values["location"]?.toIntOrNull() ?: PowerManager.LOCATION_MODE_NO_CHANGE
            )
        }
    }
}

/**
 * 電池まわりの状態の説明
 */
object PowerLabels {

    /** 制限の対象外（電池の最適化から外したアプリなど。定数は公開されていない） */
    private const val STANDBY_BUCKET_EXEMPTED = 5

    fun bucket(bucket: Int?): String = when (bucket) {
        null -> txt(R.string.unknown)
        STANDBY_BUCKET_EXEMPTED -> txt(R.string.exempt_no_restrictions)
        UsageStatsManager.STANDBY_BUCKET_ACTIVE -> txt(R.string.active_no_restrictions)
        UsageStatsManager.STANDBY_BUCKET_WORKING_SET -> txt(R.string.working_set_light_restrictions)
        UsageStatsManager.STANDBY_BUCKET_FREQUENT -> txt(R.string.frequent_some_restrictions)
        UsageStatsManager.STANDBY_BUCKET_RARE -> txt(R.string.rare_strong_restrictions)
        UsageStatsManager.STANDBY_BUCKET_RESTRICTED -> txt(R.string.restricted_can_barely_run)
        else -> txt(R.string.other_2, bucket)
    }

    /**
     * 記録の見回り・再開が大きく遅れうる段階か
     *
     * 「まれに使う」「制限」では、バックグラウンドの処理（15分ごとの見回りなど）が大きく間引かれる。
     */
    fun isRestrictive(bucket: Int?): Boolean =
        bucket == UsageStatsManager.STANDBY_BUCKET_RARE || bucket == UsageStatsManager.STANDBY_BUCKET_RESTRICTED

    fun locationMode(mode: Int): String = when (mode) {
        PowerManager.LOCATION_MODE_NO_CHANGE -> txt(R.string.no_change)
        PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF -> txt(R.string.gps_stops_while_the_screen_is_off)
        PowerManager.LOCATION_MODE_ALL_DISABLED_WHEN_SCREEN_OFF -> txt(R.string.location_stops_while_the_screen_is_off)
        PowerManager.LOCATION_MODE_FOREGROUND_ONLY -> txt(R.string.only_the_app_on_screen_can_use_location)
        PowerManager.LOCATION_MODE_THROTTLE_REQUESTS_WHEN_SCREEN_OFF -> txt(R.string.location_is_throttled_while_the_screen)
        else -> txt(R.string.other_2, mode)
    }

    /** 端末のスリープ（Doze）の出来事の detail */
    fun idleDetail(idle: Boolean): String = if (idle) "1" else "0"

    fun isIdle(detail: String?): Boolean = detail == "1"
}
