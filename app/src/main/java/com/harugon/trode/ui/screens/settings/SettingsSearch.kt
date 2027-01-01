package com.harugon.trode.ui.screens.settings

import com.harugon.trode.BuildConfig
import com.harugon.trode.R
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.txt
import com.harugon.trode.region.RegionSearch
import com.harugon.trode.ui.navigation.Routes
import com.harugon.trode.ui.screens.settings.SettingsCategory.*
import java.text.Normalizer

/** 検索から開くときだけ、目的の見出しまで移動する。入力内容はルートに含めない。 */
internal enum class SettingsSection(val category: SettingsCategory) {
    THEME(DISPLAY), MAP_LANGUAGE(DISPLAY), PHOTOS(DISPLAY), POI(PLACES), TRIP(PLACES), WEBHOOK_OPTIONS(WEBHOOK),
    CRASHES(QUALITY), EVENTS(QUALITY), ACCURACY(ADVANCED), STAY(ADVANCED), UPDATE(ABOUT), CREDITS(ABOUT);

    val route = "${category.route}/$name"
}

internal data class SettingsResult(
    val title: String,
    val category: SettingsCategory,
    val aliases: String = "",
    val destination: String = category.route
) {
    constructor(title: String, section: SettingsSection, aliases: String) :
        this(title, section.category, aliases, section.route)
}

private val REGION_DATA_TITLE: String get() = txt(R.string.download_venue_data)
private val ANALYTICS_TITLE: String get() = txt(R.string.share_usage_information_2)

private val settingsIndex by localized {
    listOf(
        SettingsResult(txt(R.string.recording_permissions_and_battery), RECORDING, txt(R.string.gps_battery_location_optimization_power), Routes.ONBOARDING),
        SettingsResult(txt(R.string.use_wi_fi_to_tell_shops_and_stays_apart), RECORDING, txt(R.string.wifi_detection_delete_records_wireless)),
        SettingsResult(txt(R.string.light_or_dark), SettingsSection.THEME, txt(R.string.theme_dark_mode_light_mode_appearance)),
        SettingsResult(txt(R.string.use_wallpaper_colors), DISPLAY, txt(R.string.color_palette_dynamic_color)),
        SettingsResult(txt(R.string.map_style), DISPLAY, txt(R.string.mapbox_token_access_key_gsi_dark_map), SettingsCategory.MAP_STYLE_ROUTE),
        SettingsResult(txt(R.string.map_language), SettingsSection.MAP_LANGUAGE, txt(R.string.place_names_japanese_local_language)),
        SettingsResult(txt(R.string.show_photos_in_the_timeline), SettingsSection.PHOTOS, txt(R.string.photo_image_album)),
        SettingsResult(txt(R.string.home_and_work), PLACES, txt(R.string.house_office_company)),
        SettingsResult(txt(R.string.automatic_venue_names_and_search_source), SettingsSection.POI, txt(R.string.poi_openstreetmap_openpoi_fsq_foursquare)),
        SettingsResult(REGION_DATA_TITLE, REGIONS, txt(R.string.fsq_foursquare_country_region_japan_on)),
        SettingsResult(txt(R.string.automatic_train_or_car_detection_2), SettingsSection.TRIP, txt(R.string.line_road_via_route_vehicle_delete)),
        SettingsResult(txt(R.string.notification_settings), NOTIFICATIONS, txt(R.string.warning_lock_screen)),
        SettingsResult(txt(R.string.show_place_names_in_widgets), NOTIFICATIONS, txt(R.string.home_screen)),
        SettingsResult(txt(R.string.backup_and_restore), DATA, txt(R.string.automatic_save_recover_new_device), Routes.BACKUP),
        SettingsResult(txt(R.string.import_google_timeline), DATA, txt(R.string.import_migrate_load_location_history), Routes.IMPORT),
        SettingsResult(txt(R.string.edit_history), DATA, txt(R.string.edit_undo_revert), Routes.EDIT_HISTORY),
        SettingsResult(txt(R.string.export_data), DATA, txt(R.string.output_export_period_gpx_csv_json), Routes.EXPORT),
        SettingsResult(txt(R.string.delete_data), DATA, txt(R.string.erase_remove_everything_all), SettingsCategory.DELETE_ROUTE),
        SettingsResult(txt(R.string.send_with_webhook), WEBHOOK, txt(R.string.automatic_send_server)),
        SettingsResult(txt(R.string.webhook_settings_and_history), SettingsSection.WEBHOOK_OPTIONS, txt(R.string.url_signature_secret_destination)),
        SettingsResult(txt(R.string.lock_trode), PRIVACY, txt(R.string.app_lock_search_words)),
        SettingsResult(txt(R.string.permissions_and_what_is_sent_out_2), PRIVACY, txt(R.string.location_physical_activity_photos_access)),
        SettingsResult(ANALYTICS_TITLE, PRIVACY, txt(R.string.analytics_measurement_google_firebase)),
        SettingsResult(txt(R.string.privacy_policy), PRIVACY, txt(R.string.personal_information), Routes.PRIVACY),
        SettingsResult(txt(R.string.check_records), QUALITY, txt(R.string.record_quality_wrong_detection_check), Routes.quality()),
        SettingsResult(txt(R.string.recording_problems), QUALITY, txt(R.string.missing_records_gap_blank_fix_accuracy), Routes.recordProblems()),
        SettingsResult(txt(R.string.battery_use), QUALITY, txt(R.string.battery_usage)),
        SettingsResult(txt(R.string.battery_restrictions_and_power_saving), QUALITY, txt(R.string.battery_saver_sleep_doze_restriction)),
        SettingsResult(txt(R.string.crash_logs), SettingsSection.CRASHES, txt(R.string.crash_bug_send_crashlytics_firebase_anr)),
        SettingsResult(txt(R.string.also_send_recording_gaps), SettingsSection.CRASHES, txt(R.string.crashlytics_diagnosis_send_stop_cause)),
        SettingsResult(txt(R.string.recording_events), SettingsSection.EVENTS, txt(R.string.start_stop_restart_log)),
        SettingsResult(txt(R.string.accuracy_filter), SettingsSection.ACCURACY, txt(R.string.gps_error_fix)),
        SettingsResult(txt(R.string.time_to_count_as_a_stay), SettingsSection.STAY, txt(R.string.detection_stay_time)),
        SettingsResult(txt(R.string.smooth_routes), ADVANCED, txt(R.string.gps_smoothing)),
        SettingsResult(txt(R.string.apply_to_past_days_too), ADVANCED, txt(R.string.recalculate_rebuild_timeline)),
        SettingsResult(txt(R.string.diagnostics), ADVANCED, txt(R.string.steps_speed_accuracy_compare_recording), Routes.DIAGNOSTICS),
        SettingsResult(txt(R.string.version), ABOUT, "version"),
        SettingsResult(txt(R.string.update), SettingsSection.UPDATE, txt(R.string.automatic_update_app_update_install)),
        SettingsResult(txt(R.string.source_code), ABOUT, txt(R.string.github_repository)),
        SettingsResult(txt(R.string.map_and_venue_data_sources), SettingsSection.CREDITS, txt(R.string.license_copyright_wikipedia_national))
    )
}

private fun normalized(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase()

internal fun matchesRecordingToggle(query: String): Boolean {
    val text = normalized(query).trim()
    return txt(R.string.location_recording).contains(text) || text in listOf(txt(R.string.start), txt(R.string.stop), txt(R.string.stop_recording), txt(R.string.start_recording_2), txt(R.string.pause_recording), txt(R.string.recording_off))
}

internal fun searchSettings(
    query: String,
    dropboxAvailable: Boolean = BuildConfig.DROPBOX_APP_KEY.isNotEmpty(),
    analyticsAvailable: Boolean = BuildConfig.FIREBASE_AVAILABLE,
    updatesAvailable: Boolean = false
): List<SettingsResult> {
    val text = normalized(query).trim()
    if (text.isEmpty()) return emptyList()
    val words = text.split(Regex("\\s+"))
    val categories = SettingsCategory.entries.filter { text in it.title }.map { SettingsResult(it.title, it) }
    return (settingsIndex + categories).filter { result ->
        if (result.destination == SettingsSection.UPDATE.route && !updatesAvailable) return@filter false
        if (result.title == ANALYTICS_TITLE && !analyticsAvailable) return@filter false
        val extra = if (dropboxAvailable && result.destination == Routes.BACKUP) txt(R.string.dropbox) else ""
        val terms = normalized(result.title + " " + result.aliases + extra)
        // 国や州の名前（例: フランス）では、地域データへ案内する
        if (result.title == REGION_DATA_TITLE && RegionSearch.isPlaceName(query)) return@filter true
        words.all { it in terms || it in result.category.title } && words.any { it in terms }
    }.sortedByDescending { text in normalized(it.title) }
}
