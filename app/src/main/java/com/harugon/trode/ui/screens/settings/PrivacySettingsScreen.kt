package com.harugon.trode.ui.screens.settings

import com.harugon.trode.lock.DeviceAuth
import com.harugon.trode.lock.AuthResult
import android.Manifest
import com.harugon.trode.BuildConfig
import com.harugon.trode.R
import com.harugon.trode.analytics.AnalyticsConsent
import android.content.pm.PackageManager
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.i18n.txt
import com.harugon.trode.service.RecordingPermissions
import com.harugon.trode.timeline.PoiSource
import com.harugon.trode.ui.PhotoAccess
import com.harugon.trode.ui.SettingsOverviewViewModel
import com.harugon.trode.ui.SettingsViewModel
import com.harugon.trode.ui.components.LocalMapSettings
import com.harugon.trode.ui.navigation.Routes

@Composable
internal fun PrivacySettingsScreen(
    onBack: (() -> Unit)?,
    onNavigate: (String) -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
    overview: SettingsOverviewViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val poi by viewModel.poiLookupEnabled.collectAsStateWithLifecycle()
    val source by viewModel.poiSource.collectAsStateWithLifecycle()
    val osmFallback by viewModel.osmFallback.collectAsStateWithLifecycle()
    val route by viewModel.routeLookupEnabled.collectAsStateWithLifecycle()
    val dropbox by overview.dropbox.collectAsStateWithLifecycle()
    val webhook by overview.webhook.collectAsStateWithLifecycle()
    val crash by overview.crashEnabled.collectAsStateWithLifecycle()
    val gapReports by overview.gapReportsEnabled.collectAsStateWithLifecycle()
    val map = LocalMapSettings.current
    // カスタム地図では、名前ではなく実際の通信先を出す
    val mapSource = map.custom.let { custom ->
        if (custom != null && custom.hosts.isEmpty()) txt(R.string.cm_local)
        else txt(R.string.gets_maps_of_the_area_shown_from, custom?.hosts?.joinToString() ?: map.label)
    }
    val appLock by viewModel.appLockEnabled.collectAsStateWithLifecycle()
    var canLock by remember { mutableStateOf(viewModel.canUseAppLock()) }
    var permissions by remember { mutableStateOf("") }
    LifecycleResumeEffect(context) {
        canLock = viewModel.canUseAppLock()
        val background = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val location = when {
            !RecordingPermissions.hasLocation(context) -> txt(R.string.not_allowed)
            else -> (if (background) txt(R.string.all_the_time) else txt(R.string.only_while_in_use)) +
                if (RecordingPermissions.isApproximateOnly(context)) txt(R.string.approximate) else txt(R.string.precise)
        }
        val activity = if (RecordingPermissions.hasActivityRecognition(context)) txt(R.string.allow) else txt(R.string.not_allowed)
        val notifications = NotificationManagerCompat.from(context).areNotificationsEnabled().onOff()
        val photos = when (viewModel.photoAccess()) {
            PhotoAccess.FULL -> txt(R.string.all_allowed)
            PhotoAccess.PARTIAL -> txt(R.string.some_allowed)
            PhotoAccess.NONE -> txt(R.string.not_allowed)
        }
        permissions = txt(R.string.location_physical_activity_notifications, location, activity, notifications, photos)
        onPauseOrDispose { }
    }
    SettingsScaffold(SettingsCategory.PRIVACY.title, onBack) {
        item {
            SettingsCard {
                SettingsClickableItem(
                    Icons.Default.Security, txt(R.string.check_or_change_device_permissions), permissions,
                    { context.startActivity(overview.health.fallbackIntent()) }, showChevron = false
                )
                SettingsDivider()
                SettingsClickableItem(
                    Icons.Default.PrivacyTip, txt(R.string.privacy_policy), txt(R.string.what_is_saved_what_is_sent_and_how_to),
                    { onNavigate(Routes.PRIVACY) }
                )
            }
        }
        item { SettingsSectionHeader(txt(R.string.app_lock)) }
        item {
            AppLockCard(appLock, canLock) { enable ->
                if (!canLock) {
                    viewModel.setAppLockEnabled(false)
                } else {
                    // 入れるときも外すときも、本人かを確かめてから変える（開いたまま渡した相手に外されない）
                    DeviceAuth.show(context, txt(if (enable) R.string.turn_on_app_lock else R.string.turn_off_app_lock)) { result ->
                        if (result == AuthResult.OK) viewModel.setAppLockEnabled(enable)
                    }
                }
            }
        }
        item { SettingsSectionHeader(txt(R.string.what_is_sent_out_2)) }
        item {
            SettingsCard {
                SettingsClickableItem(
                    Icons.Default.Map, txt(R.string.showing_maps), mapSource,
                    { onNavigate(SettingsCategory.MAP_STYLE_ROUTE) }
                )
                SettingsDivider()
                SettingsClickableItem(
                    Icons.Default.Storefront, txt(R.string.automatic_venue_names),
                    when {
                        !poi -> txt(R.string.off)
                        source == PoiSource.FSQ_OS_PLACES && osmFallback ->
                            txt(R.string.on_searches_on_this_device_in_countries, source.label, PoiSource.OPEN_STREET_MAP.label)
                        source == PoiSource.FSQ_OS_PLACES -> txt(R.string.on_searches_on_this_device_no, source.label)
                        else -> txt(R.string.on_sends_coordinates_of_places_you, source.label)
                    },
                    { onNavigate(SettingsSection.POI.route) }
                )
                SettingsDivider()
                SettingsClickableItem(
                    Icons.Default.Train, txt(R.string.automatic_train_or_car_detection_2),
                    if (route) txt(R.string.on_sends_part_of_your_routes_to) else txt(R.string.off),
                    { onNavigate(SettingsSection.TRIP.route) }
                )
                SettingsDivider()
                SettingsClickableItem(
                    Icons.Default.Webhook, "Webhook",
                    if (webhook.isReady) txt(R.string.on_sends_your_timeline, webhook.detail.label) else txt(R.string.off),
                    { onNavigate(SettingsCategory.WEBHOOK.route) }
                )
                if (BuildConfig.DROPBOX_APP_KEY.isNotEmpty()) {
                    SettingsDivider()
                    SettingsClickableItem(
                        Icons.Default.Backup, "Dropbox",
                        if (dropbox.active) txt(R.string.on_backs_up_selected_records) else txt(R.string.off),
                        { onNavigate(Routes.BACKUP) }
                    )
                }
                if (overview.crashAvailable) {
                    SettingsDivider()
                    SettingsClickableItem(
                        Icons.Default.BugReport, txt(R.string.send_crash_reports),
                        if (crash && gapReports) txt(R.string.on_also_sends_recording_gaps) else crash.onOff(),
                        { onNavigate(SettingsSection.CRASHES.route) }
                    )
                }
            }
        }
        if (overview.analytics.isAvailable) item {
            val consent by overview.analytics.consent.collectAsStateWithLifecycle()
            SettingsCard {
                SettingsToggleItem(
                    Icons.Default.Analytics, txt(R.string.share_usage_information_2),
                    txt(R.string.sends_the_screens_and_features_you_use),
                    checked = consent == AnalyticsConsent.GRANTED,
                    onCheckedChange = overview.analytics::answer
                )
            }
        }
        item { SettingsFootnote(txt(R.string.even_when_automatic_lookup_is_off)) }
    }
}

/**
 * @param canLock 端末に画面ロックがあるか。なければオンにはできない（オンのまま画面ロックをなくしたときは、オフにだけできる）
 */
@Composable
internal fun AppLockCard(enabled: Boolean, canLock: Boolean, onChange: (Boolean) -> Unit) {
    SettingsCard {
        SettingsToggleItem(
            Icons.Default.Lock, txt(R.string.lock_trode),
            if (canLock) txt(R.string.app_lock_description) else txt(R.string.app_lock_needs_screen_lock),
            checked = enabled,
            onCheckedChange = onChange,
            enabled = canLock || enabled
        )
        SettingsFootnote(txt(R.string.app_lock_limits))
    }
}
