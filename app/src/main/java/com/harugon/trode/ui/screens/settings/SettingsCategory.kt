package com.harugon.trode.ui.screens.settings

enum class SettingsGroup(val title: String) {
    BASIC("基本設定"), DATA("データ管理"), MAINTENANCE("メンテナンス")
}

/** カテゴリ名を変えても既存のルートと設定値は維持する。 */
enum class SettingsCategory(val route: String, val title: String, val group: SettingsGroup) {
    RECORDING("settings/recording", "記録とセンサー", SettingsGroup.BASIC),
    DISPLAY("settings/display", "地図と表示", SettingsGroup.BASIC),
    PLACES("settings/places", "場所と移動", SettingsGroup.BASIC),
    REGIONS("settings/regions", "地域データ", SettingsGroup.BASIC),
    NOTIFICATIONS("settings/notifications", "通知とウィジェット", SettingsGroup.BASIC),
    DATA("settings/data", "バックアップとデータ", SettingsGroup.DATA),
    WEBHOOK("settings/webhook", "外部連携", SettingsGroup.DATA),
    PRIVACY("settings/privacy", "プライバシー", SettingsGroup.DATA),
    QUALITY("settings/quality", "記録の確認と診断", SettingsGroup.MAINTENANCE),
    ADVANCED("settings/advanced", "詳細設定", SettingsGroup.MAINTENANCE),
    ABOUT("settings/about", "アプリについて", SettingsGroup.MAINTENANCE);

    companion object {
        const val MAP_STYLE_ROUTE = "settings/map_style"
        const val DELETE_ROUTE = "settings/delete"
        fun fromRoute(route: String?): SettingsCategory? = entries.firstOrNull {
            it.route == route || route?.startsWith(it.route + "/") == true
        }
    }
}
