package com.harugon.trode.ui.screens.settings

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.i18n.txt

enum class SettingsGroup(@param:StringRes private val titleRes: Int) {
    BASIC(R.string.basics), DATA(R.string.data), MAINTENANCE(R.string.maintenance);

    val title: String get() = txt(titleRes)
}

/** カテゴリ名を変えても既存のルートと設定値は維持する。 */
enum class SettingsCategory(val route: String, @param:StringRes private val titleRes: Int, val group: SettingsGroup) {
    RECORDING("settings/recording", R.string.recording_and_sensors, SettingsGroup.BASIC),
    DISPLAY("settings/display", R.string.map_and_display, SettingsGroup.BASIC),
    PLACES("settings/places", R.string.places_and_trips, SettingsGroup.BASIC),
    REGIONS("settings/regions", R.string.region_data, SettingsGroup.BASIC),
    NOTIFICATIONS("settings/notifications", R.string.notifications_and_widgets, SettingsGroup.BASIC),
    DATA("settings/data", R.string.backup_and_data, SettingsGroup.DATA),
    WEBHOOK("settings/webhook", R.string.outside_connections, SettingsGroup.DATA),
    PRIVACY("settings/privacy", R.string.privacy, SettingsGroup.DATA),
    QUALITY("settings/quality", R.string.records_and_diagnostics, SettingsGroup.MAINTENANCE),
    ADVANCED("settings/advanced", R.string.advanced, SettingsGroup.MAINTENANCE),
    ABOUT("settings/about", R.string.about, SettingsGroup.MAINTENANCE);

    val title: String get() = txt(titleRes)

    companion object {
        const val MAP_STYLE_ROUTE = "settings/map_style"
        const val DELETE_ROUTE = "settings/delete"
        fun fromRoute(route: String?): SettingsCategory? = entries.firstOrNull {
            it.route == route || route?.startsWith(it.route + "/") == true
        }
    }
}
